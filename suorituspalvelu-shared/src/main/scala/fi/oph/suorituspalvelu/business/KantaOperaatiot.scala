package fi.oph.suorituspalvelu.business

import com.fasterxml.jackson.databind.{DeserializationFeature, ObjectMapper, SerializationFeature}
import com.fasterxml.jackson.datatype.jdk8.Jdk8Module
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule
import com.fasterxml.jackson.module.scala.DefaultScalaModule
import fi.oph.suorituspalvelu.business.KantaOperaatiot.{MAPPER, XMLMAPPER}
import org.skyscreamer.jsonassert.{JSONCompare, JSONCompareMode}
import slick.jdbc.{GetResult, JdbcBackend, SetParameter}
import slick.jdbc.PostgresProfile.api.*
import com.github.tminglei.slickpg.utils.PlainSQLUtils.mkArraySetParameter

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.duration.{Duration, DurationInt}
import org.slf4j.LoggerFactory
import fi.oph.suorituspalvelu.util.DBUtil.runBlocking

import java.time.{Instant, LocalDate, Month}
import java.util.UUID
import com.fasterxml.jackson.dataformat.xml.XmlMapper
import fi.oph.suorituspalvelu.mankeli.HarkinnanvaraisuudenSyy
import slick.jdbc.JdbcBackend.JdbcDatabaseDef

implicit val setStringArray: SetParameter[Seq[String]] = mkArraySetParameter[String]("varchar")

implicit val strList: GetResult[List[String]] = GetResult[List[String]](r =>
  val array = r.rs.getArray(r.skip.currentPos)
  if(array==null)
    List.empty
  else
    array.getArray
      .asInstanceOf[Array[Any]]
      .toList
      .map(_.toString())
)

implicit val getInstant: GetResult[Instant] = GetResult[Instant](r => r.nextTimestamp().toInstant)

case class SiirtotiedostoOperaatio(
  id: Int,
  uuid: String,
  windowStart: Instant,
  windowEnd: Instant,
  runStart: Instant,
  runEnd: Option[Instant],
  paivittaiset: Boolean,
  entityTotals: Map[String, Int],
  success: Option[Boolean],
  errorMessage: Option[String]
)

object KantaOperaatiot {

  /**
   * Keskeneräisen ysiluokan arvioitu valmistumisvuosi määräytyy nykyhetken lukuvuodesta: ennen elokuuta kuluva vuosi,
   * elokuusta alkaen seuraava vuosi. Sama vuosi on tarkastusnäkymän vuosirajaimen oletusarvo.
   */
  def arvioituValmistumisvuosi(nykyhetki: LocalDate): Int =
    if (nykyhetki.getMonth.compareTo(Month.AUGUST) >= 0) nykyhetki.getYear + 1
    else nykyhetki.getYear

  val MAPPER: ObjectMapper = {
    val mapper = new ObjectMapper()
    mapper.registerModule(DefaultScalaModule)
    mapper.registerModule(new JavaTimeModule())
    mapper.registerModule(new Jdk8Module()) // tämä on java.util.Optional -kenttiä varten
    mapper.configure(DeserializationFeature.FAIL_ON_IGNORED_PROPERTIES, true)
    mapper.configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, true)
    mapper
  }

  val XMLMAPPER: ObjectMapper = {
    val mapper = new XmlMapper()
    mapper.registerModule(DefaultScalaModule)
    mapper.registerModule(new JavaTimeModule())
    mapper.configure(DeserializationFeature.FAIL_ON_IGNORED_PROPERTIES, false)
    mapper.configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
    mapper.configure(SerializationFeature.INDENT_OUTPUT, true)
    mapper.configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true)
    mapper
  }

  enum KantaEntiteetit:
    case AMMATILLINEN_TUTKINTO, AMMATILLISEN_TUTKINNON_OSA, AMMATILLISEN_TUTKINNON_OSAALUE, PERUSOPETUKSEN_OPPIMAARA,
    NUORTEN_PERUSOPETUKSEN_OPPIAINEEN_OPPIMAARA, PERUSOPETUKSEN_VUOSILUOKKA, PERUSOPETUKSEN_OPPIAINE, TUVA, TELMA,
    YOTUTKINTO, PERUSOPETUKSEN_OPISKELUOIKEUS, AMMATILLINEN_OPISKELUOIKEUS, GENEERINEN_OPISKELUOIKEUS
}

class KantaOperaatiot(db: JdbcDatabaseDef) {

  final val DB_TIMEOUT = 30.seconds
  val LOG = LoggerFactory.getLogger(classOf[KantaOperaatiot])

  def getUUID(): UUID =
    UUID.randomUUID()

  private def dataHasChanged(existingJsonData: Seq[String], existingXmlData: Seq[String], jsonData: Seq[String], xmlData: Seq[String]): Boolean = {
    val xmlChanged = existingXmlData.length != xmlData.length ||
      existingXmlData.sorted.zip(xmlData.sorted).exists((existingItem, newItem) => {
        val existingAsJson = MAPPER.writeValueAsString(XMLMAPPER.readValue(existingItem, classOf[Map[Any, Any]]))
        val newAsJson = MAPPER.writeValueAsString(XMLMAPPER.readValue(newItem, classOf[Map[Any, Any]]))
        !JSONCompare.compareJSON(existingAsJson, newAsJson, JSONCompareMode.NON_EXTENSIBLE).passed()
      })
    val jsonChanged = existingJsonData.length != jsonData.length ||
      existingJsonData.sorted.zip(jsonData.sorted).exists((existingItem, newItem) =>
        !JSONCompare.compareJSON(existingItem, newItem, JSONCompareMode.NON_EXTENSIBLE).passed()
      )
    xmlChanged || jsonChanged
  }

  private def shouldUpdateExistingVersion(henkiloOid: String, lahdeJarjestelma: Lahdejarjestelma, lahdeTunniste: String, lahdeVersio: Int, jsonData: Seq[String], xmlData: Seq[String]): DBIOAction[Boolean, NoStream, Effect] =
    sql"""
      SELECT data_json, data_xml
      FROM versiot
      WHERE henkilo_oid=${henkiloOid}
        AND lahdejarjestelma=${lahdeJarjestelma.nimi}
        AND lahdetunniste=${lahdeTunniste}
        AND upper(voimassaolo)='infinity'::timestamptz
    """.as[(Seq[String], Seq[String])].map(result =>
      result.headOption match {
        case Some(existingJsonData, existingXmlData) => {
          val hasChanged = dataHasChanged(existingJsonData, existingXmlData, jsonData, xmlData)
          if (!hasChanged) {
            LOG.info(s"Ei tarvetta päivittää versiota henkilölle, koska haetut tiedot ovat samat kuin kannasta löytyneellä voimassa olevalla versiolla (henkiloOid=$henkiloOid, lahdeJarjestelma=${lahdeJarjestelma.nimi}, lahdeTunniste=$lahdeTunniste, lahdeVersio=$lahdeVersio).")
          }
          hasChanged
        }
        case None => {
          LOG.error(s"Yritetään päivittää versiota, mutta voimassaolevaa versiota ei löydy henkilölle (henkiloOid=$henkiloOid, lahdeJarjestelma=${lahdeJarjestelma.nimi}, lahdeTunniste=$lahdeTunniste, lahdeVersio=${lahdeVersio}).")
          false
        }
      }
    )

  private def isNewVersion(henkiloOid: String, lahdeJarjestelma: Lahdejarjestelma, lahdeTunniste: String, jsonData: Seq[String], xmlData: Seq[String], fetchedAt: Instant): DBIOAction[Boolean, NoStream, Effect] =
    sql"""
      SELECT to_json(lower(voimassaolo)::timestamptz)#>>'{}' as alku, data_json, data_xml
      FROM versiot
      WHERE henkilo_oid=${henkiloOid}
        AND lahdejarjestelma=${lahdeJarjestelma.nimi}
        AND lahdetunniste=${lahdeTunniste}
        AND upper(voimassaolo)='infinity'::timestamptz
    """.as[(String, Seq[String], Seq[String])].map(result =>
      result.headOption match {
        case Some(alku, existingJsonData, existingXmlData) =>
          if (fetchedAt.toEpochMilli <= Instant.parse(alku).toEpochMilli)
            LOG.info(s"Ei tarvetta tallentaa uutta versiota, koska aikaisemmin tallennettu versio on uudempi (henkiloOid=$henkiloOid, lahdeJarjestelma=${lahdeJarjestelma.nimi}, lahdeTunniste=$lahdeTunniste).")
            false
          else {
            val hasChanged = dataHasChanged(existingJsonData, existingXmlData, jsonData, xmlData)
            if (!hasChanged) {
              LOG.info(s"Ei tarvetta tallentaa uutta versiota henkilölle, koska haetut tiedot ovat samat kuin kannasta löytyneellä voimassa olevalla versiolla (henkiloOid=$henkiloOid, lahdeJarjestelma=${lahdeJarjestelma.nimi}, lahdeTunniste=$lahdeTunniste).")
            } else {
              LOG.info(s"Henkilön tiedot lähdejärjestelmässä ovat muuttuneet (henkiloOid=$henkiloOid, lahdeJarjestelma=${lahdeJarjestelma.nimi}, lahdeTunniste=$lahdeTunniste).")
            }
            hasChanged
          }
        case None => true
      }
    )

  private def findExistingVersionByLahdeVersio(henkiloOid: String, lahdeJarjestelma: Lahdejarjestelma, lahdeTunniste: String, lahdeVersio: Int): DBIOAction[Option[String], NoStream, Effect] =
    sql"""
      SELECT tunniste::text
      FROM versiot
      WHERE henkilo_oid=${henkiloOid}
        AND lahdejarjestelma=${lahdeJarjestelma.nimi}
        AND lahdetunniste=${lahdeTunniste}
        AND lahdeversio=${lahdeVersio}
    """.as[String].headOption

  private def discontinuePreviousVersionedVersion(
    henkiloOid: String,
    lahdeJarjestelma: Lahdejarjestelma,
    lahdeTunniste: String,
    lahdeVersio: Int,
    timestamp: Instant
  ): DBIOAction[Int, NoStream, Effect] =
    sqlu"""
      UPDATE versiot
      SET voimassaolo=tstzrange(lower(voimassaolo), ${timestamp.toString}::timestamptz)
      WHERE henkilo_oid=${henkiloOid}
        AND lahdejarjestelma=${lahdeJarjestelma.nimi}
        AND lahdetunniste=${lahdeTunniste}
        AND lahdeversio < ${lahdeVersio}
        AND upper(voimassaolo) > ${timestamp.toString}::timestamptz
    """

  private def discontinueCurrentVersion(
    henkiloOid: String,
    lahdeJarjestelma: Lahdejarjestelma,
    lahdeTunniste: String,
    timestamp: Instant
  ): DBIOAction[Int, NoStream, Effect] =
    sqlu"""
      UPDATE versiot
      SET voimassaolo=tstzrange(lower(voimassaolo), ${timestamp.toString}::timestamptz)
      WHERE henkilo_oid=${henkiloOid}
        AND lahdejarjestelma=${lahdeJarjestelma.nimi}
        AND lahdetunniste=${lahdeTunniste}
        AND upper(voimassaolo) = 'infinity'::timestamptz
    """

  private def insertNewVersion(
                                henkiloOid: String,
                                lahdeJarjestelma: Lahdejarjestelma,
                                jsonData: Seq[String],
                                xmlData: Seq[String],
                                timestamp: Instant,
                                lahdeTunniste: String,
                                lahdeVersio: Option[Int]
  ): DBIOAction[Option[VersioEntiteetti], NoStream, Effect] =
    val tunniste = getUUID()
    LOG.info(s"Luodaan uusi versio $tunniste henkilölle $henkiloOid (lahdeJarjestelma=$lahdeJarjestelma, lahdeVersio=$lahdeVersio)")
    sql"""
      WITH subsequent_version AS (
        SELECT lower(voimassaolo) as loppu
        FROM versiot
        WHERE henkilo_oid=${henkiloOid}
          AND lahdejarjestelma=${lahdeJarjestelma.nimi}
          AND lahdetunniste=${lahdeTunniste}
          AND ${lahdeVersio}::integer IS NOT NULL
          AND lahdeversio > ${lahdeVersio}
        ORDER BY lahdeversio ASC
        LIMIT 1
      )
      INSERT INTO versiot(tunniste, henkilo_oid, voimassaolo, lahdejarjestelma, lahdetunniste, lahdeversio, data_json, data_xml, luontihetki, paivityshetki)
      VALUES(
        ${tunniste.toString}::uuid,
        ${henkiloOid},
        tstzrange(${timestamp.toString}::timestamptz, COALESCE((SELECT loppu FROM subsequent_version), 'infinity'::timestamptz)),
        ${lahdeJarjestelma.nimi},
        ${lahdeTunniste},
        ${lahdeVersio},
        ${jsonData}::jsonb[],
        ${xmlData}::xml[],
        now(),
        now()
      )
      RETURNING jsonb_build_object(
        'tunniste', tunniste,
        'henkiloOid', henkilo_oid,
        'alku', to_json(lower(voimassaolo)::timestamptz)#>>'{}',
        'loppu', CASE WHEN upper(voimassaolo)='infinity'::timestamptz THEN null ELSE to_json(upper(voimassaolo)::timestamptz)#>>'{}' END,
        'lahdeJarjestelma', lahdejarjestelma,
        'lahdeTunniste', lahdetunniste,
        'lahdeVersio', lahdeversio,
        'parserVersio', parser_versio,
        'luontiHetki', to_json(luontihetki::timestamptz)#>>'{}',
        'paivitysHetki', to_json(paivityshetki::timestamptz)#>>'{}',
        'parserointiHetki', to_json(parserointihetki::timestamptz)#>>'{}'
      )::text
    """.as[String].head.map(json => Some(MAPPER.readValue(json, classOf[VersioEntiteetti])))

  private def updateVersion(
    henkiloOid: String,
    lahdeJarjestelma: Lahdejarjestelma,
    jsonData: Seq[String],
    xmlData: Seq[String],
    lahdeTunniste: String,
    lahdeVersio: Int
  ): DBIOAction[Option[VersioEntiteetti], NoStream, Effect] = {
      LOG.info(s"Päivitetään lähdejärjestelmän ${lahdeJarjestelma.nimi} tiedot henkilölle $henkiloOid (lahdeTunniste=$lahdeTunniste, lahdeVersio=$lahdeVersio)")
      sql"""
      UPDATE versiot
      SET data_json=${jsonData}::jsonb[],
          data_xml=${xmlData}::xml[],
          paivityshetki = now()
      WHERE henkilo_oid=${henkiloOid}
        AND lahdejarjestelma=${lahdeJarjestelma.nimi}
        AND lahdetunniste=${lahdeTunniste}
        AND lahdeversio=${lahdeVersio}
      RETURNING jsonb_build_object(
        'tunniste', tunniste,
        'henkiloOid', henkilo_oid,
        'alku', to_json(lower(voimassaolo)::timestamptz)#>>'{}',
        'loppu', CASE WHEN upper(voimassaolo)='infinity'::timestamptz THEN null ELSE to_json(upper(voimassaolo)::timestamptz)#>>'{}' END,
        'lahdeJarjestelma', lahdejarjestelma,
        'lahdeTunniste', lahdetunniste,
        'lahdeVersio', lahdeversio,
        'parserVersio', parser_versio,
        'luontiHetki', to_json(luontihetki::timestamptz)#>>'{}',
        'paivitysHetki', to_json(paivityshetki::timestamptz)#>>'{}',
        'parserointiHetki', to_json(parserointihetki::timestamptz)#>>'{}'
      )::text
    """.as[String].head.map(json => Some(MAPPER.readValue(json, classOf[VersioEntiteetti])))
  }

  def tallennaJarjestelmaVersio(henkiloOid: String, lahdeJarjestelma: Lahdejarjestelma, jsonData: Seq[String], xmlData: Seq[String], voimassaolonAlku: Instant, lahdeTunniste: String, lahdeVersio: Option[Int]): Option[VersioEntiteetti] =
    val insertHenkiloAction = sqlu"INSERT INTO henkilot(oid) VALUES (${henkiloOid}) ON CONFLICT DO NOTHING"
    val lockHenkiloAction = sql"""SELECT 1 FROM henkilot WHERE oid=${henkiloOid} FOR UPDATE"""
    val timestamp = Instant.ofEpochMilli(voimassaolonAlku.toEpochMilli)

    // KOSKI is versioned, others are not
    val isVersionedSource = lahdeJarjestelma == Lahdejarjestelma.KOSKI
    if (isVersionedSource && lahdeVersio.isEmpty)
      throw new IllegalArgumentException(s"lahdeVersio vaaditaan versioitavalle lähteelle $lahdeJarjestelma")
    if (!isVersionedSource && lahdeVersio.isDefined)
      throw new IllegalArgumentException(s"lahdeVersio ei sallittu versioimattomalle lähteelle $lahdeJarjestelma")

    val upsertAction = DBIO.sequence(Seq(insertHenkiloAction, lockHenkiloAction.as[Int])).flatMap(_ =>
      lahdeVersio match {
        case Some(lahdeVersio) =>
          // Versioned: check if same lahdeversio already exists
          findExistingVersionByLahdeVersio(henkiloOid, lahdeJarjestelma, lahdeTunniste, lahdeVersio).flatMap {
            case Some(existingTunniste) =>
              shouldUpdateExistingVersion(henkiloOid, lahdeJarjestelma, lahdeTunniste, lahdeVersio, jsonData, xmlData).flatMap {
                case true => updateVersion(henkiloOid, lahdeJarjestelma, jsonData, xmlData, lahdeTunniste, lahdeVersio)
                case false => DBIO.successful(None)
              }
            case None =>
              discontinuePreviousVersionedVersion(henkiloOid, lahdeJarjestelma, lahdeTunniste, lahdeVersio, timestamp).flatMap(_ =>
                insertNewVersion(henkiloOid, lahdeJarjestelma, jsonData, xmlData, timestamp, lahdeTunniste, Some(lahdeVersio))
              )
          }
        case None =>
          // Unversioned: check if this is a new version based on timestamp and data comparison
          isNewVersion(henkiloOid, lahdeJarjestelma, lahdeTunniste, jsonData, xmlData, timestamp).flatMap {
            case false =>
              DBIO.successful(None)
            case true =>
              discontinueCurrentVersion(henkiloOid, lahdeJarjestelma, lahdeTunniste, timestamp).flatMap(_ =>
                insertNewVersion(henkiloOid, lahdeJarjestelma, jsonData, xmlData, timestamp, lahdeTunniste, lahdeVersio)
              )
          }
      }
    )
    db.runBlocking(upsertAction.transactionally, Duration.Inf)

  def haeHenkilonVersiot(henkiloOid: String): Vector[VersioEntiteetti] = {
    db.runBlocking(
        sql"""
        SELECT jsonb_build_object(
          'tunniste', versiot.tunniste,
          'henkiloOid', versiot.henkilo_oid,
          'alku',to_json(lower(voimassaolo)::timestamptz)#>>'{}',
          'loppu', CASE WHEN upper(voimassaolo)='infinity'::timestamptz THEN null ELSE to_json(upper(voimassaolo)::timestamptz)#>>'{}' END,
          'lahdeJarjestelma', versiot.lahdejarjestelma,
          'lahdeTunniste', versiot.lahdetunniste,
          'lahdeVersio', versiot.lahdeversio,
          'parserVersio', versiot.parser_versio,
          'luontiHetki', to_json(versiot.luontihetki::timestamptz)#>>'{}',
          'paivitysHetki', to_json(versiot.paivityshetki::timestamptz)#>>'{}',
          'parserointiHetki', to_json(versiot.parserointihetki::timestamptz)#>>'{}'
        )::text AS versio
        FROM versiot where henkilo_oid = $henkiloOid""".as[String], DB_TIMEOUT)
      .map(json => MAPPER.readValue(json, classOf[VersioEntiteetti]))
  }

  def haeJsonData(versio: VersioEntiteetti): Seq[String] =
    db.runBlocking(
      sql"""SELECT data_json::text[]
            FROM versiot
            WHERE tunniste=${versio.tunniste.toString}::UUID""".as[Seq[String]], DB_TIMEOUT).head

  def haeXmlData(versio: VersioEntiteetti): Seq[String] =
    db.runBlocking(
      sql"""SELECT data_xml::text[]
              FROM versiot
              WHERE tunniste=${versio.tunniste.toString}::UUID""".as[Seq[String]], DB_TIMEOUT).head

  def haeVersiot(lahdeJarjestelma: Lahdejarjestelma): Seq[VersioEntiteetti] = {
    val operation = sql"""SELECT jsonb_build_object('tunniste', tunniste,
              'henkiloOid', henkilo_oid,
              'alku',to_json(lower(voimassaolo)::timestamptz)#>>'{}',
              'loppu', CASE WHEN upper(voimassaolo)='infinity'::timestamptz THEN null ELSE to_json(upper(voimassaolo)::timestamptz)#>>'{}' END,
              'lahdeJarjestelma', lahdejarjestelma,
              'lahdeTunniste', lahdetunniste,
              'lahdeVersio', lahdeversio,
              'parserVersio', parser_versio,
              'luontiHetki', to_json(luontihetki::timestamptz)#>>'{}',
              'paivitysHetki', to_json(paivityshetki::timestamptz)#>>'{}',
              'parserointiHetki', to_json(parserointihetki::timestamptz)#>>'{}'
            )::text AS versio
            FROM versiot
            WHERE lahdejarjestelma=${lahdeJarjestelma.nimi}""".as[String]
    db.runBlocking(operation, 180.seconds)
      .map(json => MAPPER.readValue(json, classOf[VersioEntiteetti]))
  }

  def tallennaVersioonLiittyvatEntiteetit(versio: VersioEntiteetti, opiskeluoikeudet: Set[Opiskeluoikeus], lahtokoulut: Seq[Lahtokoulu], parserVersio: Int): Unit = {
    LOG.info(s"Tallennetaan versioon $versio liittyvät opiskeluoikeudet (${opiskeluoikeudet.size} kpl)")
    val lockHenkiloAction = sql"""SELECT 1 FROM henkilot WHERE oid=${versio.henkiloOid} FOR UPDATE""" // ei tarvita inserttiä henkilöt-tauluun, jos on versio niin on myös henkilö
    val updateVersionAction = lockHenkiloAction.as[Int].flatMap(_ =>
      sql"""
           UPDATE versiot
           SET opiskeluoikeudet=${MAPPER.writeValueAsString(Container(opiskeluoikeudet))}::jsonb, parser_versio=${parserVersio}, parserointihetki=now()
           WHERE tunniste=${versio.tunniste.toString}::uuid RETURNING upper(voimassaolo)='infinity'::timestamptz""".as[Boolean])
    val updateLahtokoulutAction = updateVersionAction.flatMap(isNewestVersion => {
      // lähtökoulut tallennetaan vain viimeisimmälle versiolle, ts. ne pitää päivittää ainoastaan kun tallennetaan uusin versio (voimassaolon loppu == infinity)
      if(!isNewestVersion.head)
        DBIO.successful(Seq.empty[DBIO[Int]])
      else {
        DBIO.sequence(
          sqlu"""DELETE FROM lahtokoulut WHERE henkilo_oid=${versio.henkiloOid} AND lahdejarjestelma=${versio.lahdeJarjestelma.nimi} AND lahdetunniste=${versio.lahdeTunniste}""" +: lahtokoulut.map(lahtokoulu =>
          sqlu"""
              INSERT INTO lahtokoulut (versio_tunniste, henkilo_oid, lahdejarjestelma, lahdetunniste, suorituksen_alku, suorituksen_loppu, oppilaitos_oid, valmistumisvuosi, luokka, tila, arvosanapuuttuu, suoritustyyppi)
              VALUES(
                ${versio.tunniste.toString}::uuid,
                ${versio.henkiloOid},
                ${versio.lahdeJarjestelma.nimi},
                ${versio.lahdeTunniste},
                ${lahtokoulu.suorituksenAlku.toString}::date,
                ${lahtokoulu.suorituksenLoppu.map(ov => ov.toString).orNull}::date,
                ${lahtokoulu.oppilaitosOid},
                ${lahtokoulu.valmistumisvuosi},
                ${lahtokoulu.luokka},
                ${lahtokoulu.tila.toString},
                ${lahtokoulu.arvosanaPuuttuu},
                ${lahtokoulu.suoritusTyyppi.toString})
              """))
      }
    })
    db.runBlocking(updateLahtokoulutAction.transactionally, Duration.Inf)
  }

  private def haeSuorituksetInternal(versioTunnisteetQuery: slick.jdbc.SQLActionBuilder): Seq[(VersioEntiteetti, String)] = {
    db.runBlocking(
        (sql"""
          WITH w_versiotunnisteet(tunniste) AS ("""
          concat
          versioTunnisteetQuery
          concat
          sql""")
          SELECT
            jsonb_build_object(
              'tunniste', versiot.tunniste,
              'henkiloOid', versiot.henkilo_oid,
              'alku',to_json(lower(versiot.voimassaolo)::timestamptz)#>>'{}',
              'loppu', CASE WHEN upper(voimassaolo)='infinity'::timestamptz THEN null ELSE to_json(upper(voimassaolo)::timestamptz)#>>'{}' END,
              'lahdeJarjestelma', versiot.lahdejarjestelma,
              'lahdeTunniste', versiot.lahdetunniste,
              'lahdeVersio', versiot.lahdeversio,
              'parserVersio', versiot.parser_versio,
              'luontiHetki', to_json(versiot.luontihetki::timestamptz)#>>'{}',
              'paivitysHetki', to_json(versiot.paivityshetki::timestamptz)#>>'{}',
              'parserointiHetki', to_json(versiot.parserointihetki::timestamptz)#>>'{}'
            )::text AS versio,
            COALESCE(opiskeluoikeudet, '{"opiskeluoikeudet":[]}'::jsonb) AS opiskeluoikeudet
          FROM w_versiotunnisteet JOIN versiot ON w_versiotunnisteet.tunniste=versiot.tunniste;
        """).as[(String, String)], DB_TIMEOUT).map((versioJson, opiskeluoikeusContainer) =>
        (MAPPER.readValue(versioJson, classOf[VersioEntiteetti]), opiskeluoikeusContainer)
      )
  }

  /**
   * Hakee henkilön suoritukset tietyllä ajanhetkellä
   *
   * HUOM: Älä kutsu tätä metodia suoraan, ellei tarkoituksena ole nimenomaan käsitellä raakamuotoista dataa.
   * Käytä sen sijaan [[fi.oph.suorituspalvelu.parsing.OpiskeluoikeusParsingService#haeSuorituksetAjanhetkella]],
   * joka huolehtii myös on-demand-parseroinnista ja parserVersion hallinnasta.
   */
  def haeSuorituksetAjanhetkellaUnparsed(henkiloOid: String, timestamp: Instant, useKoskiSkipTable: Boolean = false): Map[VersioEntiteetti, String] = {
    val versioTunnisteetQuery = if (useKoskiSkipTable)
      sql"""SELECT tunniste FROM versiot WHERE henkilo_oid=${henkiloOid} AND ${timestamp.toString}::timestamptz <@ voimassaolo
           AND NOT EXISTS (SELECT 1 FROM koski_opiskeluoikeus_skip WHERE koski_opiskeluoikeus_skip.henkilo_oid = versiot.henkilo_oid AND koski_opiskeluoikeus_skip.opiskeluoikeus_oid = versiot.lahdetunniste)"""
    else
      sql"""SELECT tunniste FROM versiot WHERE henkilo_oid=${henkiloOid} AND ${timestamp.toString}::timestamptz <@ voimassaolo"""

    haeSuorituksetInternal(versioTunnisteetQuery).toMap
  }

  def lisaaKoskiSkip(henkiloOid: String, opiskeluoikeusOid: String, selite: String) = {
    val upsertAction = sqlu"""INSERT INTO koski_opiskeluoikeus_skip (henkilo_oid, opiskeluoikeus_oid, selite, aikaleima) VALUES (${henkiloOid}, ${opiskeluoikeusOid}, ${selite}, now()) ON CONFLICT (henkilo_oid, opiskeluoikeus_oid) DO NOTHING"""
    db.runBlocking(upsertAction.transactionally, DB_TIMEOUT)
  }

  def haeVersio(tunniste: UUID): Option[VersioEntiteetti] =
    db.runBlocking(
        sql"""SELECT jsonb_build_object(
                'tunniste', tunniste,
                'henkiloOid', henkilo_oid,
                'alku',to_json(lower(voimassaolo)::timestamptz)#>>'{}',
                'loppu', CASE WHEN upper(voimassaolo)='infinity'::timestamptz THEN null ELSE to_json(upper(voimassaolo)::timestamptz)#>>'{}' END,
                'lahdeJarjestelma', lahdejarjestelma,
                'lahdeTunniste', lahdetunniste,
                'lahdeVersio', lahdeversio,
                'parserVersio', parser_versio,
                'luontiHetki', to_json(luontihetki::timestamptz)#>>'{}',
                'paivitysHetki', to_json(paivityshetki::timestamptz)#>>'{}',
                'parserointiHetki', to_json(parserointihetki::timestamptz)#>>'{}'
              )::text AS versio
              FROM versiot
              WHERE tunniste=${tunniste.toString}::UUID""".as[String], DB_TIMEOUT)
      .map(json => MAPPER.readValue(json, classOf[VersioEntiteetti])).headOption

  private def haeLahtokoulunOppilaatStatement(nykyhetki: LocalDate, rajaaOhjattavuudenMukaan: Boolean, oppilaitosOid: String, valmistumisVuosi: Option[Int], luokka: Option[String], kesken: Boolean, arvosanaPuuttuu: Boolean, lahtokouluTyypit: Option[Set[LahtokouluTyyppi]]): slick.jdbc.SQLActionBuilder = {
    val arvioituValmistumisvuosi = KantaOperaatiot.arvioituValmistumisvuosi(nykyhetki)

    // Lähtökoulun näkyvyys päättyy heti kun henkilön ajallisesti seuraava lähtökoulu (mikä tahansa oppilaitos ja tyyppi) on
    // alkanut, ks. KoskiUtil.luoTarkastusnakymanLahtokouluAuthorizations. Ehto lisätään vain kun tulokset rajataan ohjattavuuden
    // mukaan, ja ylätason AND-ehtona jotta kyselyoptimoija voi toteuttaa sen anti-joinina.
    //
    // Lähtökoulu jonka loppupäivä on ennen alkupäivää ei katkaise muita. Tällainen syntyy kun virkailija syöttää käsin jo
    // vahvistetun oppimäärän (alkupäivä on syöttöpäivä, loppupäivä aiempi vahvistuspäivä), eikä se kuvaa siirtymistä uuteen
    // kouluun. Ilman rajausta vanhan oppimäärän syöttäminen poistaisi henkilön nykyisen koulun listalta.
    //
    // Katkaisu huomioi vain samalle henkilö-oidille tallennetut lähtökoulut, koska aliakset ovat vain ONR:ssä:
    //  - Tarkastusnäkymän henkilölistalta toiselle oidille tallennetun lähtökoulun katkaisemat henkilöt poistetaan
    //    jälkikäteen ONR:stä haettujen aliasten perusteella (ks. UIService.haeOhjattavat).
    //  - Rajaimissa (vuodet, luokat) aliaksia ei huomioida, koska ne pitäisi hakea koko oppilaitoksen henkilöille
    //    jokaisella rajainten latauksella. Rajain voi siis harvinaisessa tapauksessa tarjota vuoden tai luokan jonka
    //    listalta henkilö on poistettu.
    val seuraavaEiAlkanut =
      if (rajaaOhjattavuudenMukaan)
        sql"""
          AND NOT EXISTS (
            SELECT 1 FROM lahtokoulut seuraava
            WHERE seuraava.henkilo_oid=l.henkilo_oid
            AND (seuraava.suorituksen_alku, COALESCE(seuraava.suorituksen_loppu, 'infinity'::date)) > (l.suorituksen_alku, COALESCE(l.suorituksen_loppu, 'infinity'::date))
            AND seuraava.suorituksen_alku <= ${nykyhetki.toString}::date
            AND (seuraava.suorituksen_loppu IS NULL OR seuraava.suorituksen_loppu >= seuraava.suorituksen_alku)
          )"""
      else sql""

    sql"""
        WITH
        -- Muodostetaan oppilaslistojen vuosirajaukset ja valinnainen ohjattavuuden näkyvyysraja, ts. päättymispäivää
        -- seuraavan vuoden tammikuun loppuun, tai siihen asti kun henkilön seuraava lähtökoulu alkaa.
        henkilot_loppu AS NOT MATERIALIZED (
          SELECT
            henkilo_oid,
            CASE
              WHEN tila=${SuoritusTila.KESKEN.toString}
                AND suorituksen_loppu IS NULL
                AND suoritustyyppi=${LahtokouluTyyppi.VUOSILUOKKA_9.toString}
              THEN ARRAY[$arvioituValmistumisvuosi]

              WHEN tila=${SuoritusTila.KESKEN.toString}
                AND suorituksen_loppu IS NULL
              THEN ARRAY(
                SELECT generate_series(
                  least(extract(year from suorituksen_alku)::int + 1, ${nykyhetki.getYear}),
                  greatest(extract(year from suorituksen_alku)::int + 1, ${nykyhetki.getYear})
                )
              )

              ELSE ARRAY[valmistumisvuosi]
            END as vuodet,
            luokka,
            suorituksen_alku,
            suoritustyyppi,
            CASE
              WHEN suorituksen_loppu IS NULL THEN 'infinity'::date
              ELSE (SELECT DATE_TRUNC('year', suorituksen_loppu) + INTERVAL '1 year 1 months') -- ohjausvastuun loppua seuraavan vuoden tammikuun loppu
            END as loppu
          FROM lahtokoulut l
          WHERE oppilaitos_oid=$oppilaitosOid
          AND (${luokka.isEmpty} OR luokka=${luokka.getOrElse("")})
          AND (${!kesken} OR (tila=${SuoritusTila.KESKEN.toString} AND suoritustyyppi=${LahtokouluTyyppi.VUOSILUOKKA_9.toString})) -- kesken-vipu tehty opoja varten => näytetään vain ysejä
          AND (${!arvosanaPuuttuu} OR (arvosanapuuttuu AND tila=${SuoritusTila.VALMIS.toString} AND suoritustyyppi=${LahtokouluTyyppi.VUOSILUOKKA_9.toString})) -- arvosanaPuuttuu-vipu tehty opoja varten => näytetään vain ysejä
          AND (${lahtokouluTyypit.isEmpty} OR suoritustyyppi = ANY(ARRAY[#${lahtokouluTyypit.map(_.map(p => s"'$p'").mkString(",")).getOrElse("")}]::varchar[]))""".concat(seuraavaEiAlkanut).concat(sql"""
        )
        -- Haetaan oppilaitoksen oppilaat vuosi- ja muiden rajausten perusteella.
        SELECT henkilo_oid, luokka, vuodet, suorituksen_alku, suoritustyyppi
        FROM henkilot_loppu
        WHERE (${!rajaaOhjattavuudenMukaan} OR loppu > ${nykyhetki.toString}::date)
          AND (${valmistumisVuosi.isEmpty} OR vuodet @> ARRAY[#${valmistumisVuosi.getOrElse(0)}])
       """)
  }

  /**
   * Palauttaa oppilaitoksen oppilaat valmistumisvuoden ja muiden hakurajausten perusteella.
   * Keskeneräisen ysiluokan arvioitu valmistumisvuosi määräytyy nykyhetken lukuvuodesta:
   * ennen elokuuta kuluva vuosi, elokuusta alkaen seuraava vuosi.
   *
   * Jos ohjattavuusrajaus on käytössä, palautetaan vain henkilöt jotka lähettävien katselijalla on oikeus nähdä
   * tarkastusnäkymässä ohjausvelvollisuuden tai jälkitarkastelun perusteella:
   *  - Ohjausvelvollisuudella on alkamispäivä (tämä on tyypillisesti perusteena olevan suorituksen alkamispäivä)
   *  - Ohjausvelvollisuuden perusteena olevan suorituksen valmistumisen tai keskeytymisen jälkeen lähettävien katselijoilla
   *    on oikeus tarkastaa henkilön tilanne loppumisvuotta seuraavan vuoden tammikuun loppuun asti (jälkitarkastelu)
   *  - Näkyvyys (ohjausvelvollisuus tai jälkitarkastelu) päättyy heti sinä päivänä kun henkilö aloittaa ajallisesti seuraavassa
   *    lähtökoulussa (mikä tahansa oppilaitos ja lähtökoulutyyppi), eli jälkitarkastelu koskee vain henkilön viimeisintä
   *    lähtökoulua. Sama sääntö on toteutettu henkilökohtaista tarkistusta varten, ks. [[fi.oph.suorituspalvelu.parsing.koski.KoskiUtil.luoTarkastusnakymanLahtokouluAuthorizations]].
   *    Katkaisu tehdään vain saman henkilö-oidin lähtökoulujen perusteella. Lähtökoulu jonka loppupäivä on ennen
   *    alkupäivää (käsin syötetty, jo vahvistettu oppimäärä) ei katkaise muita. Aliaksille tallennetut lähtökoulut
   *    huomioidaan tarkastusnäkymän henkilölistassa palvelukerroksessa.
   *  - Nykyhetki-parametrin avulla tarkastelu voidaan tehdä tietyllä ajanhetkellä, esim perusopetuksen jälkeisen koulutuksen yhteishaun leikkuripäivänä
   *
   * @param nykyhetki             tarkastelupäivä sekä valmistumisvuoden että näkyvyyden laskentaan
   * @param rajaaOhjattavuudenMukaan rajataanko tulokset oppilaitoksen ohjausvelvollisuuden tai jälkitarkastelun piiriin
   * @param oppilaitosOid         oppilaitoksen tunniste jonka oppilaita haetaan
   * @param valmistumisVuosi      valmistumisvuosirajaus
   * @param luokka                luokka (ei luokka-aste)
   * @param kesken                jos tämä true haetaan vain ysiluokkalaisia joiden ohjausvelvollisuuden perusteena oleva suoritus on kesken, muutoin haetaan kaikkia
   * @param arvosanaPuuttuu       jos tämä true haetaan vain ysiluokkalaisia joiden ohjausvelvollisuuden perusteena on perusopetuksen suorittaminen ja henkilöllä ei ole perusopetuksen oppimäärän suoritusta jolta löytyvät kaikki yhteisten aineiden arvosanat (ei siis tarvitse olla sama suoritus jos henkilö esim. vaihtanut koulua)
   *                              jos false niin haetaan kaikkia
   */
  def haeLahtokoulunOppilaat(
    nykyhetki: LocalDate,
    rajaaOhjattavuudenMukaan: Boolean,
    oppilaitosOid: String,
    valmistumisVuosi: Option[Int],
    luokka: Option[String],
    kesken: Boolean,
    arvosanaPuuttuu: Boolean,
    lahtokouluTyypit: Set[LahtokouluTyyppi]
  ): Set[(String, Option[String])] = {
    haeLahtokoulunOppilaidenLahtokoulut(nykyhetki, rajaaOhjattavuudenMukaan, oppilaitosOid, valmistumisVuosi, luokka, kesken, arvosanaPuuttuu, lahtokouluTyypit)
      .map(o => (o.henkiloOid, o.luokka))
  }

  /**
   * Sama haku kuin [[haeLahtokoulunOppilaat]], mutta palauttaa myös tiedot joilla osuman perusteena oleva lähtökoulu
   * voidaan yksilöidä (alkupäivä ja tyyppi).
   */
  def haeLahtokoulunOppilaidenLahtokoulut(
    nykyhetki: LocalDate,
    rajaaOhjattavuudenMukaan: Boolean,
    oppilaitosOid: String,
    valmistumisVuosi: Option[Int],
    luokka: Option[String],
    kesken: Boolean,
    arvosanaPuuttuu: Boolean,
    lahtokouluTyypit: Set[LahtokouluTyyppi]
  ): Set[LahtokoulunOppilas] = {
    val s = sql"""SELECT henkilo_oid, luokka, suorituksen_alku::text, suoritustyyppi FROM (""".concat(
      haeLahtokoulunOppilaatStatement(nykyhetki, rajaaOhjattavuudenMukaan, oppilaitosOid, valmistumisVuosi, luokka, kesken, arvosanaPuuttuu, Some(lahtokouluTyypit))).concat(
      sql""") AS oppilaat""")
    db.runBlocking(s.as[(String, Option[String], String, String)], DB_TIMEOUT)
      .map((henkiloOid, luokka, alku, tyyppi) => LahtokoulunOppilas(henkiloOid, luokka, LocalDate.parse(alku), LahtokouluTyyppi.valueOf(tyyppi))).toSet
  }

  /**
   * Palauttaa vuodet joille löytyy hakurajaukset täyttäviä oppilaita, ks. haeLahtokoulunOppilaat.
   */
  def haeVuodet(nykyhetki: LocalDate, rajaaOhjattavuudenMukaan: Boolean, oppilaitosOid: String, lahtokouluTyypit: Option[Set[LahtokouluTyyppi]]): Set[String] =
    val s = sql"""SELECT DISTINCT UNNEST(vuodet)::text FROM (""".concat(
      haeLahtokoulunOppilaatStatement(nykyhetki, rajaaOhjattavuudenMukaan, oppilaitosOid, None, None, false, false, lahtokouluTyypit)).concat(
      sql""") AS vuodet_data""")
    db.runBlocking(s.as[String], DB_TIMEOUT).toSet

  /**
   * Palauttaa luokat joille löytyy hakurajaukset täyttäviä oppilaita, ks. haeLahtokoulunOppilaat.
   */
  def haeLuokat(nykyhetki: LocalDate, rajaaOhjattavuudenMukaan: Boolean, oppilaitosOid: String, valmistumisVuosi: Int, lahtokouluTyypit: Option[Set[LahtokouluTyyppi]]): Set[String] = {
    val s = sql"""SELECT DISTINCT luokka FROM (""".concat(
      haeLahtokoulunOppilaatStatement(nykyhetki, rajaaOhjattavuudenMukaan, oppilaitosOid, Some(valmistumisVuosi), None, false, false, lahtokouluTyypit)).concat(
      sql""") AS luokat""")
    db.runBlocking(s.as[String], DB_TIMEOUT).toSet
  }

  def haeLahtokoulut(henkiloOidit: Set[String]): Set[Lahtokoulu] =
    db.runBlocking(
        (sql"""
          SELECT
            jsonb_build_object(
              'suorituksenAlku', suorituksen_alku,
              'suorituksenLoppu', suorituksen_loppu,
              'oppilaitosOid', oppilaitos_oid,
              'valmistumisvuosi', valmistumisvuosi,
              'luokka', luokka,
              'tila', tila,
              'arvosanaPuuttuu', arvosanapuuttuu,
              'suoritusTyyppi', suoritustyyppi
            )::text AS data
          FROM lahtokoulut
          WHERE henkilo_oid=ANY(${henkiloOidit.toSeq})
        """).as[String], DB_TIMEOUT)
      .map(data => MAPPER.readValue(data, classOf[Lahtokoulu])).toSet

  def haeLahtokoulutHenkiloittain(henkiloOidit: Set[String]): Map[String, Set[Lahtokoulu]] =
    db.runBlocking(
        (sql"""
          SELECT
            henkilo_oid,
            jsonb_build_object(
              'suorituksenAlku', suorituksen_alku,
              'suorituksenLoppu', suorituksen_loppu,
              'oppilaitosOid', oppilaitos_oid,
              'valmistumisvuosi', valmistumisvuosi,
              'luokka', luokka,
              'tila', tila,
              'arvosanaPuuttuu', arvosanapuuttuu,
              'suoritusTyyppi', suoritustyyppi
            )::text AS data
          FROM lahtokoulut
          WHERE henkilo_oid=ANY(${henkiloOidit.toSeq})
        """).as[(String, String)], DB_TIMEOUT)
      .map((henkiloOid, data) => (henkiloOid, MAPPER.readValue(data, classOf[Lahtokoulu])))
      .groupMap(_._1)(_._2).view.mapValues(_.toSet).toMap

  def haePKOppilaitokset(lahtokouluTyypit: Set[LahtokouluTyyppi]): Set[String] =
    db.runBlocking(
      sql"""
          SELECT DISTINCT oppilaitos_oid
          FROM lahtokoulut
          WHERE suoritustyyppi = ANY(ARRAY[#${lahtokouluTyypit.map(p => s"'$p'").mkString(",")}]::varchar[])
        """.as[String], DB_TIMEOUT).toSet

  def haeHenkilotJaLuokat(nykyhetki: LocalDate, rajaaOhjattavuudenMukaan: Boolean, oppilaitosOid: String, valmistumisVuosi: Int, lahtokouluTyypit: Option[Set[LahtokouluTyyppi]]): Set[(String, String)] =
    val s = sql"""SELECT DISTINCT henkilo_oid, luokka FROM (""".concat(
      haeLahtokoulunOppilaatStatement(nykyhetki, rajaaOhjattavuudenMukaan, oppilaitosOid, Some(valmistumisVuosi), None, false, false, lahtokouluTyypit)).concat(
      sql""") AS henkilotjaluokat""")
    db.runBlocking(s.as[(String, String)], DB_TIMEOUT).toSet

  /**
   * Päättää version voimassaolon ilman että tilalle tallennetaan uutta versiota (käsin syötetyn suorituksen poisto), ja
   * poistaa samalla versioon liittyvät lähtökoulut.
   *
   * Lähtökoulut-taulua luetaan tarkistamatta onko versio voimassa (tarkastusnäkymän lista ja rajaimet, seuraavan lähtökoulun
   * aiheuttama katkaisu, aliasten lähtökoulut, hakemuspalvelulle palautettavat lähtökoulut), joten taulussa saa olla vain
   * voimassaolevien versioiden lähtökouluja. Kun versio korvataan uudella, vanhat lähtökoulut poistetaan uuden version
   * tallennuksen yhteydessä (ks. tallennaVersioonLiittyvatEntiteetit). Poistossa uutta versiota ei tule, joten lähtökoulut
   * pitää poistaa tässä. Muuten poistettu suoritus näkyisi edelleen lähtökouluna ja katkaisisi henkilön muiden lähtökoulujen
   * näkyvyyden.
   *
   * Lähtökoulut poistetaan samalla avaimella (henkilö, lähdejärjestelmä, lähdetunniste) jolla ne tallennetaan, ei version
   * tunnisteella. Version tallennus ja sen lähtökoulujen tallennus ovat eri transaktioissa, joten jos jälkimmäinen epäonnistuu,
   * taulussa on edellisen version lähtökoulut edellisen version tunnisteella. Päätettävä versio on aina avaimensa ainoa
   * voimassaoleva versio (voimassaolon tarkistus alla ja versiot-taulun exclusion constraint), joten päättämisen jälkeen
   * millään avaimen lähtökoululla ei ole voimassaolevaa versiota.
   *
   * @param tunniste  päätettävän version tunniste
   * @return          true jos voimassaolo päätettiin, false jos versio ei ollut voimassa (tai sitä ei ole)
   */
  def paataVersionVoimassaolo(tunniste: UUID): Boolean =
    LOG.info(s"päätetään version $tunniste voimassaolo")
    val paataVoimassaoloAction = sql"""
          UPDATE versiot SET voimassaolo=tstzrange(lower(voimassaolo), now())
          WHERE tunniste=${tunniste.toString}::uuid AND upper(voimassaolo)='infinity'::timestamptz
          RETURNING henkilo_oid, lahdejarjestelma, lahdetunniste""".as[(String, String, String)]
    val poistaLahtokoulutAction = paataVoimassaoloAction.flatMap(avaimet =>
      DBIO.sequence(avaimet.map((henkiloOid, lahdejarjestelma, lahdetunniste) =>
        sqlu"""DELETE FROM lahtokoulut WHERE henkilo_oid=$henkiloOid AND lahdejarjestelma=$lahdejarjestelma AND lahdetunniste=$lahdetunniste"""))
        .map(_ => avaimet.nonEmpty))
    db.runBlocking(poistaLahtokoulutAction.transactionally, DB_TIMEOUT)

  def haeHenkilonYliajot(henkiloOid: String, hakuOid: String): Seq[AvainArvoYliajo] = {
    db.runBlocking(
      sql"""
        SELECT
          avain,
          arvo,
          henkilo_oid,
          haku_oid,
          virkailija_oid,
          selite
        FROM yliajot
        WHERE henkilo_oid = ${henkiloOid}
          AND haku_oid = ${hakuOid}
          AND upper(voimassaolo)='infinity'::timestamptz
        ORDER BY lower(voimassaolo) DESC
      """.as[(String, String, String, String, String, String)]
        .map(rows => rows.map {
          case (avain, arvo, henkiloOid, hakuOid, virkailijaOid, selite) =>
            AvainArvoYliajo(avain, Option.apply(arvo), henkiloOid, hakuOid, virkailijaOid, selite)
        })
    , DB_TIMEOUT)
  }

  def tallennaYliajot(yliajot: Seq[AvainArvoYliajo], tallennusHetki: Instant = Instant.now): Unit = {

    // Päivitetään mahdollisten vanhojen versioiden voimassaolo loppumaan yliajon alkuhetkeen
    val updateOldVersionsAction = DBIO.sequence(
      yliajot.map { yliajo =>
        sqlu"""
        UPDATE yliajot
        SET voimassaolo = tstzrange(lower(voimassaolo), ${tallennusHetki.toString}::timestamptz)
        WHERE henkilo_oid = ${yliajo.henkiloOid}
          AND haku_oid = ${yliajo.hakuOid}
          AND avain = ${yliajo.avain}
          AND upper(voimassaolo) = 'infinity'::timestamptz
        """
      }
    )

    // Luodaan uudet yliajot
    val insertNewVersionsAction = DBIO.sequence(
      yliajot.map { yliajo =>
        sqlu"""
        INSERT INTO yliajot (
          avain,
          arvo,
          henkilo_oid,
          haku_oid,
          virkailija_oid,
          selite,
          voimassaolo
        ) VALUES (
          ${yliajo.avain},
          ${yliajo.arvo},
          ${yliajo.henkiloOid},
          ${yliajo.hakuOid},
          ${yliajo.virkailijaOid},
          ${yliajo.selite},
          tstzrange(${tallennusHetki.toString}::timestamptz, 'infinity'::timestamptz)
        )
        """
      }
    )

    // Suoritetaan operaatiot samassa transaktiossa
    db.runBlocking(
      DBIO.seq(updateOldVersionsAction, insertNewVersionsAction).transactionally
    , Duration.Inf)
  }

  // Lisätään yliajo jolla ei arvoa
  def poistaYliajo(henkiloOid: String, hakuOid: String, avain: String, virkailijaOid: String, selite: String, poistoHetki: Instant = Instant.now): Unit = {
    tallennaYliajot(Seq(AvainArvoYliajo(avain, None, henkiloOid, hakuOid, virkailijaOid, selite)), poistoHetki)
  }

  def haeYliajoMuutokset(henkiloOid: String, hakuOid: String, avain: String): Seq[AvainArvoYliajoMuutos] = {
    db.runBlocking(
      sql"""
        SELECT
          arvo,
          to_json(lower(voimassaolo)::timestamptz)#>>'{}' as luotu,
          virkailija_oid,
          selite
        FROM yliajot
        WHERE henkilo_oid = ${henkiloOid}
          AND haku_oid = ${hakuOid}
          AND avain = ${avain}
      """.as[(String, String, String, String)]
        .map(rows => rows.map {
          case (arvo, luotu, virkailijaOid, selite) =>
            AvainArvoYliajoMuutos(Option.apply(arvo), Instant.parse(luotu), virkailijaOid, selite)
        })
    , DB_TIMEOUT)
      .reverse
  }

  /**
   * Hakee session CAS-tiketin tunnisteella
   */
  def getSessionIdByMappingId(mappingId: String): Option[String] =
    val action =
      sql"""
            SELECT session_id
            FROM cas_client_session
            WHERE mapped_ticket_id = $mappingId
          """.as[String]
    db.runBlocking(action, DB_TIMEOUT).find(v => true)

  /**
   * Poistaa CAS-sessiomappauksen sessio id:n perusteella
   */
  def deleteCasMappingBySessionId(sessionId: String): Unit =
    val action =
      sqlu"""
            DELETE
            FROM cas_client_session
            WHERE session_id = $sessionId
          """
    db.runBlocking(action, DB_TIMEOUT)

  /**
   * Lisää kantaan mappauksen palvelun sessiosta CAS-sessioon
   */
  def addMappingForSessionId(mappingId: String, sessionId: String): Unit = {
    val insertAction =
      sqlu"""INSERT INTO cas_client_session (mapped_ticket_id, session_id) VALUES ($mappingId, $sessionId)
             ON CONFLICT (mapped_ticket_id) DO NOTHING"""
    db.runBlocking(insertAction, DB_TIMEOUT)
  }

  /**
   * Päivittää jobin tilan
   */
  def updateJobStatus(id: UUID, name: String, progress: BigDecimal, udpated: Instant = Instant.now()): Unit = {
    val insertAction =
      sqlu"""INSERT INTO task_status (task_instance, task_name, progress, lastupdated) VALUES (${id.toString}, $name, $progress, ${udpated.toString}::timestamptz)
             ON CONFLICT (task_instance) DO UPDATE SET progress=$progress, lastupdated=now()"""
    db.runBlocking(insertAction, DB_TIMEOUT)
  }

  /**
   * Hakee viimeisimpien jobien tiedot
   */
  def getLastJobStatuses(name: Option[String], tunniste: Option[UUID], limit: Int): List[Job] = {
    db.runBlocking(
      sql"""SELECT task_instance, task_name, progress, to_json(lastupdated)#>>'{}'
            FROM task_status
            WHERE (${tunniste.isEmpty} OR task_instance=${tunniste.map(_.toString).getOrElse("NULL")})
            AND (${name.isEmpty} OR task_name=${name.getOrElse("NULL")})
            ORDER BY lastupdated DESC
            LIMIT ${limit}""".as[(String, String, BigDecimal, String)]
        .map(rows => rows.map {
          case (tunniste, nimi, progress, lastUpdated) =>
            Job(UUID.fromString(tunniste), nimi, progress, Instant.parse(lastUpdated))
        }), DB_TIMEOUT).toList
  }

  def haeHakemuksenHarkinnanvaraisuusYliajot(hakemusOid: String): Seq[HarkinnanvaraisuusYliajo] = {
    db.runBlocking(
      sql"""
        SELECT
          virkailija_oid,
          hakemus_oid,
          hakukohde_oid,
          harkinnanvaraisuuden_syy,
          selite
        FROM harkinnanvaraisuus_yliajot
        WHERE hakemus_oid = ${hakemusOid}
          AND harkinnanvaraisuuden_syy IS NOT NULL
          AND upper(voimassaolo)='infinity'::timestamptz
        ORDER BY lower(voimassaolo) DESC
      """.as[(String, String, String, String, String)]
        .map(rows => rows.map {
          case (virkailijaOid, hakemusOid, hakukohdeOid, harkinnanvaraisuudenSyy, selite) =>
            HarkinnanvaraisuusYliajo(
              hakemusOid = hakemusOid,
              hakukohdeOid = hakukohdeOid,
              harkinnanvaraisuudenSyy = Option.apply(harkinnanvaraisuudenSyy).map(HarkinnanvaraisuudenSyy.valueOf),
              virkailijaOid = virkailijaOid,
              selite = selite
            )
        }), DB_TIMEOUT)
  }

  def tallennaHarkinnanvaraisuusYliajot(yliajot: Seq[HarkinnanvaraisuusYliajo], tallennusHetki: Instant = Instant.now): Unit = {
    // Päivitetään mahdollisten vanhojen versioiden voimassaolo loppumaan yliajon alkuhetkeen
    val updateOldVersionsAction = DBIO.sequence(
      yliajot.map { yliajo =>
        sqlu"""
        UPDATE harkinnanvaraisuus_yliajot
        SET voimassaolo = tstzrange(lower(voimassaolo), ${tallennusHetki.toString}::timestamptz)
        WHERE hakemus_oid = ${yliajo.hakemusOid}
          AND hakukohde_oid = ${yliajo.hakukohdeOid}
          AND upper(voimassaolo) = 'infinity'::timestamptz
        """
      }
    )

    // Luodaan uudet yliajot
    val insertNewVersionsAction = DBIO.sequence(
      yliajot.map { yliajo =>
        sqlu"""
        INSERT INTO harkinnanvaraisuus_yliajot (
          hakemus_oid,
          hakukohde_oid,
          harkinnanvaraisuuden_syy,
          virkailija_oid,
          selite,
          voimassaolo
        ) VALUES (
          ${yliajo.hakemusOid},
          ${yliajo.hakukohdeOid},
          ${yliajo.harkinnanvaraisuudenSyy.map(_.toString).orNull},
          ${yliajo.virkailijaOid},
          ${yliajo.selite},
          tstzrange(${tallennusHetki.toString}::timestamptz, 'infinity'::timestamptz)
        )
        """
      }
    )

    db.runBlocking(
      DBIO.seq(updateOldVersionsAction, insertNewVersionsAction).transactionally, Duration.Inf)
  }

  private def haeSiirtotiedostoOperaatio(id: Int): SiirtotiedostoOperaatio = {
    val rows = db.runBlocking(
      sql"""
        SELECT json_build_object(
          'id',          id,
          'uuid',        uuid,
          'windowStart', to_char(window_start AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS"Z"'),
          'windowEnd',   to_char(window_end   AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS"Z"'),
          'runStart',    to_char(run_start    AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS"Z"'),
          'runEnd',      to_char(run_end      AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS"Z"'),
          'paivittaiset', paivittaiset,
          'entityTotals', COALESCE(info->'entityTotals', '{}'::jsonb),
          'success',     success,
          'errorMessage', error_message
        )::text
        FROM siirtotiedostot
        WHERE id = $id
      """.as[String], DB_TIMEOUT)
    MAPPER.readValue(rows.head, classOf[SiirtotiedostoOperaatio])
  }

  //Päivittäiset tiedot muodostetaan, jos kaksi ehtoa täyttyy:
  //1. Samana päivänä ei ole vielä muodostettu päivittäisiä niin että koko suoritus on päättynyt onnistuneesti
  //2. Päivittäisten muodostusta ei ole aloitettu viimeisen 3 tunnin aikana
  def onkoKaynnissaOlevaOperaatio(): Boolean = {
    val result = db.runBlocking(
      sql"""
        SELECT EXISTS(
          SELECT 1 FROM siirtotiedostot
          WHERE run_start >= now() - interval '3 hours'
            AND run_end IS NULL
        )
      """.as[Boolean], DB_TIMEOUT)
    result.head
  }

  def aloitaSiirtotiedostoOperaatio(uuid: String): SiirtotiedostoOperaatio = {
    val idResult = db.runBlocking(
      sql"""
        INSERT INTO siirtotiedostot(id, uuid, window_start, window_end, run_start, paivittaiset)
        SELECT nextval('siirtotiedosto_id_seq'),
               $uuid,
               (SELECT window_end FROM siirtotiedostot WHERE success = true ORDER BY id DESC LIMIT 1),
               now(),
               now(),
               (not exists(select 1 from siirtotiedostot where run_start >= now()::date and success and paivittaiset)
                and not exists(select 1 from siirtotiedostot where run_start >= now() - interval '6 hours' and paivittaiset and run_end is null))
        RETURNING id
      """.as[Int], DB_TIMEOUT)
    haeSiirtotiedostoOperaatio(idResult.head)
  }

  def paataSiirtotiedostoOperaatio(
    id: Int,
    success: Boolean,
    errorMessage: Option[String],
    entityTotals: Map[String, Int]
  ): Unit = {
    val infoJson = MAPPER.writeValueAsString(Map("entityTotals" -> entityTotals))
    db.runBlocking(
      sqlu"""
        UPDATE siirtotiedostot
        SET run_end       = now(),
            success       = $success,
            error_message = ${errorMessage.orNull},
            info          = $infoJson::jsonb
        WHERE id = $id
      """, DB_TIMEOUT)
  }

  def haeMuuttuneetHenkiloOidit(
    windowStart: Instant,
    windowEnd: Instant,
    pageSize: Int,
    afterHenkiloOid: Option[String] = None
  ): Seq[(String, Instant)] = {
    LOG.info(s"Haetaan muuttuneet henkilöt $windowStart - $windowEnd. $pageSize per sivu, afterHenkiloOid = $afterHenkiloOid")
    val baseQuery = sql"""SELECT henkilo_oid, MAX(parserointihetki) FROM versiot
          WHERE parserointihetki >= ${windowStart.toString}::timestamptz
            AND parserointihetki < ${windowEnd.toString}::timestamptz
            AND upper(voimassaolo) = 'infinity'::timestamptz"""
    val withKeyset = afterHenkiloOid match {
      case Some(oid) => baseQuery.concat(sql" AND henkilo_oid > $oid")
      case None      => baseQuery
    }
    db.runBlocking(
      withKeyset.concat(sql" GROUP BY henkilo_oid ORDER BY henkilo_oid ASC LIMIT $pageSize").as[(String, Instant)], DB_TIMEOUT)
  }

  def poistaHarkinnanvaraisuusYliajo(
    hakemusOid: String,
    hakukohdeOid: String,
    virkailijaOid: String,
    selite: String,
    poistoHetki: Instant = Instant.now
  ): Unit = {
    tallennaHarkinnanvaraisuusYliajot(
      Seq(HarkinnanvaraisuusYliajo(
        hakemusOid = hakemusOid,
        hakukohdeOid = hakukohdeOid,
        harkinnanvaraisuudenSyy = None,
        virkailijaOid = virkailijaOid,
        selite = selite
      )),
      poistoHetki
    )
  }
}
