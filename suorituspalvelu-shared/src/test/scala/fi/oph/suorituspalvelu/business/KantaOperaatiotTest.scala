package fi.oph.suorituspalvelu.business

import com.zaxxer.hikari.{HikariConfig, HikariDataSource}
import fi.oph.suorituspalvelu.parsing.koski.{Kielistetty, KoskiErityisenTuenPaatos, KoskiKoodi, KoskiKotiopetusjakso, KoskiLisatiedot, KoskiOpiskeluoikeusJakso, KoskiOpiskeluoikeusTila, KoskiParser, KoskiToSuoritusConverter}
import fi.oph.suorituspalvelu.DevDbConfig
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.{AfterAll, AfterEach, Assertions, BeforeAll, BeforeEach, Test, TestInstance}
import org.junit.jupiter.api.TestInstance.Lifecycle
import org.testcontainers.postgresql.PostgreSQLContainer
import slick.jdbc.JdbcBackend.Database
import org.postgresql.ds.PGSimpleDataSource
import org.slf4j.LoggerFactory
import slick.jdbc.PostgresProfile.api.*

import java.time.{Instant, LocalDate}
import scala.concurrent.duration.DurationInt
import java.util.concurrent.Executors
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.util.Random
import fi.oph.suorituspalvelu.business.LahtokouluTyyppi.{TUVA, VUOSILUOKKA_9}
import fi.oph.suorituspalvelu.business.SuoritusTila.{KESKEN, VALMIS}
import fi.oph.suorituspalvelu.business.TestDataUtil
import fi.oph.suorituspalvelu.business.testsupport.TestUtil.DUMMY_KOODISTOPROVIDER
import fi.oph.suorituspalvelu.integration.KoskiIntegration
import fi.oph.suorituspalvelu.mankeli.HarkinnanvaraisuudenSyy
import fi.oph.suorituspalvelu.parsing.OpiskeluoikeusParsingService

import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

@TestInstance(Lifecycle.PER_CLASS)
class KantaOperaatiotTest {

  private val NOW = LocalDate.parse("2025-03-01")

  val DATABASE_NAME = DevDbConfig.databaseName
  val CONNECTION_POOL_SIZE = 20

  implicit val executionContext: ExecutionContext = ExecutionContext.fromExecutor(Executors.newFixedThreadPool(64))

  private val LOG = LoggerFactory.getLogger(classOf[KantaOperaatiotTest])

  var postgres: PostgreSQLContainer = new PostgreSQLContainer(DevDbConfig.postgresImage)
    postgres.withDatabaseName(DATABASE_NAME)
    postgres.withUsername(DevDbConfig.username)
    postgres.withPassword(DevDbConfig.password)
    postgres.withLogConsumer(frame => LOG.info(frame.getUtf8StringWithoutLineEnding))

  private def getDatasource() =
    val ds: PGSimpleDataSource = new PGSimpleDataSource()
    ds.setServerNames(Array("localhost"))
    ds.setDatabaseName(DATABASE_NAME)
    ds.setPortNumbers(Array(postgres.getMappedPort(5432)))
    ds.setUser(DevDbConfig.username)
    ds.setPassword(DevDbConfig.password)
    ds

  private def getHikariDatasource() =
    val config = new HikariConfig()
    config.setMaximumPoolSize(CONNECTION_POOL_SIZE)
    config.setMinimumIdle(CONNECTION_POOL_SIZE)
    config.setDataSource(getDatasource())
    new HikariDataSource(config)

  val rand = Random
  var kantaOperaatiot: KantaOperaatiot = null
  var opiskeluoikeusParsingService: OpiskeluoikeusParsingService = null
  var database: Database = null

  @BeforeAll def setup(): Unit =
    postgres.start()
    database = Database.forDataSource(getHikariDatasource(), None)
    kantaOperaatiot = KantaOperaatiot(database)
    opiskeluoikeusParsingService = OpiskeluoikeusParsingService(kantaOperaatiot, null, null, null)

  @AfterAll def teardown(): Unit =
    postgres.stop()

  @BeforeEach def setupTest(): Unit =
    val flyway = Flyway.configure()
      .dataSource(getDatasource())
      .outOfOrder(true)
      .load()
    val result = flyway.migrate()
    LOG.info(result.migrationsExecuted + "")

  @AfterEach def teardownTest(): Unit = {
    Await.result(database.run(
      sqlu"""
            --DROP FUNCTION get_tyyppi(text, text);
            DROP TABLE cas_client_session;
            DROP TABLE spring_session_attributes;
            DROP TABLE spring_session;
            DROP TABLE task_status;
            DROP TABLE scheduled_tasks;
            DROP TABLE lahtokoulut;
            DROP TABLE versiot;
            DROP TABLE flyway_schema_history;
            DROP TABLE henkilot;
            DROP TABLE yliajot;
            DROP TABLE harkinnanvaraisuus_yliajot;
            DROP TABLE koski_opiskeluoikeus_skip;
            DROP TABLE siirtotiedostot;
            DROP SEQUENCE siirtotiedosto_id_seq;
          """), 5.seconds)
  }

  /**
   * Apumetodit deserialisoitujen opiskeluoikeuksien hakemiseen kannasta. Suoritusten lukeminen case classien parsinnan
   * kanssa on mahdollista vain OpiskeluoikeusParsingServicen kautta, joten käytetään sitä suoritusten hakemiseen.
   */

  private def haeSuorituksetAjanhetkella(henkiloOid: String, timestamp: Instant, useKoskiSkipTable: Boolean = false): Map[VersioEntiteetti, Set[Opiskeluoikeus]] =
    opiskeluoikeusParsingService.haeSuorituksetAjanhetkella(henkiloOid, timestamp, useKoskiSkipTable)

  private def haeSuoritukset(henkiloOid: String): Map[VersioEntiteetti, Set[Opiskeluoikeus]] =
    opiskeluoikeusParsingService.haeSuoritukset(henkiloOid)

  /**
   * Testataan että versio tallentuu ja luetaan oikein.
   */
  @Test def testVersioEiVersioNumeroaRoundtrip(): Unit =
    val HENKILONUMERO = "1.2.3"

    // tallennetaan versio
    val data = "{\"attr\": \"value\"}"
    val ennenTallennusta = Instant.now()
    val versio = this.kantaOperaatiot.tallennaJarjestelmaVersio(HENKILONUMERO, Lahdejarjestelma.YTR, Seq(data), Seq.empty, Instant.now(), "YTR", None).get
    val jalkeen = Instant.now()

    // data palautuu
    Assertions.assertEquals(Seq(data), this.kantaOperaatiot.haeJsonData(versio))

    // luontihetki on asetettu
    Assertions.assertTrue(versio.luontiHetki.isDefined, "luontiHetki pitäisi olla asetettu")
    Assertions.assertFalse(versio.luontiHetki.get.isBefore(ennenTallennusta.minusSeconds(1)), "luontiHetki ei saa olla ennen tallennusta")
    Assertions.assertFalse(versio.luontiHetki.get.isAfter(jalkeen.plusSeconds(1)), "luontiHetki ei saa olla tallennuksen jälkeen")

    // paivityshetki on asetettu
    Assertions.assertTrue(versio.paivitysHetki.isDefined, "paivitysHetki pitäisi olla asetettu")
    Assertions.assertFalse(versio.paivitysHetki.get.isBefore(ennenTallennusta.minusSeconds(1)), "paivitysHetki ei saa olla ennen tallennusta")
    Assertions.assertFalse(versio.paivitysHetki.get.isAfter(jalkeen.plusSeconds(1)), "paivitysHetki ei saa olla tallennuksen jälkeen")

    // parserointihetki on None kunnes entiteetit tallennetaan
    Assertions.assertEquals(None, versio.parserointiHetki, "parserointiHetki on None kunnes tallennaVersioonLiittyvatEntiteetit on kutsuttu")

  /**
   * Testataan että json-datan muuttuessa henkilölle tallennetaan uusi versio.
   */
  @Test def testEiVersioNumeroaUusiVersioLuodaanKunJsonDataMuuttuu(): Unit =
    val HENKILONUMERO = "1.2.3"

    // tallennetaan versio
    Assertions.assertTrue(this.kantaOperaatiot.tallennaJarjestelmaVersio(HENKILONUMERO, Lahdejarjestelma.YTR, Seq("{\"attr\": \"value1\"}"), Seq.empty, Instant.now(), "YTR", None).isDefined)
    Assertions.assertTrue(this.kantaOperaatiot.tallennaJarjestelmaVersio(HENKILONUMERO, Lahdejarjestelma.YTR, Seq("{\"attr\": \"value2\"}"), Seq.empty, Instant.now(), "YTR", None).isDefined)

  /**
   * Testataan että jos henkiölle tallennetaan uudestaan viimeisin json-data niin uutta versiota ei luoda.
   */
  @Test def testEiVersioNumeroaUuttaVersiotaEiLuodaKunJsonDataEiMuutu(): Unit =
    val HENKILONUMERO = "1.2.3"

    // tallennetaan versio
    val originalData = "{\"attr\": \"value\", \"arr\": [1, 2]}"
    val originalVersio = this.kantaOperaatiot.tallennaJarjestelmaVersio(HENKILONUMERO, Lahdejarjestelma.YTR, Seq(originalData), Seq.empty, Instant.now(), "YTR", None)
    Assertions.assertTrue(originalVersio.isDefined)

    // yritetään tallentaa uusi versio samalla datalla
    val duplicateData = "{\"arr\": [2, 1], \"attr\": \"value\"}"
    val duplicateVersio = this.kantaOperaatiot.tallennaJarjestelmaVersio(HENKILONUMERO, Lahdejarjestelma.YTR, Seq(duplicateData), Seq.empty, Instant.now(), "YTR", None)
    Assertions.assertTrue(duplicateVersio.isEmpty)

  /**
   * Testataan että xml-datan muuttuessa henkilölle tallennetaan uusi versio.
   */
  @Test def testEiVersioNumeroaUusiVersioLuodaanKunXmlDataMuuttuu(): Unit =
    val HENKILONUMERO = "1.2.3"

    // tallennetaan versio
    Assertions.assertTrue(this.kantaOperaatiot.tallennaJarjestelmaVersio(HENKILONUMERO, Lahdejarjestelma.VIRTA, Seq.empty, Seq("<ulompi><sisempi>arvo1</sisempi><sisempi attr=\"arvo\">arvo2</sisempi></ulompi>"), Instant.now(), "VIRTA", None).isDefined)
    Assertions.assertTrue(this.kantaOperaatiot.tallennaJarjestelmaVersio(HENKILONUMERO, Lahdejarjestelma.VIRTA, Seq.empty, Seq("<ulompi><sisempi>arvo1</sisempi><sisempi attr=\"muuttunut\">arvo2</sisempi></ulompi>"), Instant.now(), "VIRTA", None).isDefined)

  /**
   * Testataan että jos henkilölle tallennetaan uudestaan viimeisin xml-data niin uutta versiota ei luoda.
   */
  @Test def testEiVersioNumeroaUuttaVersiotaEiLuodaKunXmlDataEiMuutu(): Unit =
    val HENKILONUMERO = "1.2.3"

    // tallennetaan versio
    val originalData = "<ulompi><sisempi>arvo1</sisempi><sisempi>arvo2</sisempi></ulompi>"
    val originalVersio = this.kantaOperaatiot.tallennaJarjestelmaVersio(HENKILONUMERO, Lahdejarjestelma.VIRTA, Seq.empty, Seq(originalData), Instant.now(), "VIRTA", None)
    Assertions.assertTrue(originalVersio.isDefined)

    // yritetään tallentaa uusi versio samalla datalla (vaikka tagien järjestys eri)
    val duplicateData = "<ulompi><sisempi>arvo2</sisempi><sisempi>arvo1</sisempi></ulompi>"
    val duplicateVersio = this.kantaOperaatiot.tallennaJarjestelmaVersio(HENKILONUMERO, Lahdejarjestelma.VIRTA, Seq.empty, Seq(duplicateData), Instant.now(), "VIRTA", None)
    Assertions.assertTrue(duplicateVersio.isEmpty)

  /**
   * Testataan että jos henkilölle tallennetaan uudestaan viimeisin json-data niin uutta versiota ei luoda.
   */
  @Test def testEiVersioNumeroaUuttaVersiotaEiLuodaKunUudempiVersioTallennettu(): Unit =
    val HENKILONUMERO = "1.2.3"

    // tallennetaan versio
    val originalData = "{\"attr\": \"value\", \"arr\": [1, 2]}"
    val originalVersio = this.kantaOperaatiot.tallennaJarjestelmaVersio(HENKILONUMERO, Lahdejarjestelma.YTR, Seq(originalData), Seq.empty, Instant.now(), "YTR", None)
    Assertions.assertTrue(originalVersio.isDefined)

    // yritetään tallentaa uusi versio samalla datalla
    val staleData = "{\"arr\": [2, 1], \"attr\": \"value\"}"
    val staleVersio = this.kantaOperaatiot.tallennaJarjestelmaVersio(HENKILONUMERO, Lahdejarjestelma.YTR, Seq(staleData), Seq.empty, Instant.now().minusSeconds(10), "YTR", None)
    Assertions.assertTrue(staleVersio.isEmpty)

  /**
   * Testataan että kun samalla henkilöllä tallennetaan versioita rinnakkain syntyy katkeamaton voimassaolohistoria
   */
  @Test def testEiVersioNumeroaVoimassaoloPerakkain(): Unit =
    val HENKILONUMERO = "1.2.3"

    // tallennetaan rinnakkain suuri joukko versioita
    val tallennusOperaatiot = Range(0, 500).map(i => () => {
      Thread.sleep((Math.random()*50).asInstanceOf[Int])
      this.kantaOperaatiot.tallennaJarjestelmaVersio(HENKILONUMERO, Lahdejarjestelma.YTR, Seq("{\"attr\": \"value" + i + "\"}"), Seq.empty, Instant.now(), "YTR", None)
    })

    val versiot = Await.result(Future.sequence(tallennusOperaatiot.map(op => Future {op ()})), 20.seconds)
      .filter(o => o.isDefined) // versiota ei välttämättä tallenneta jos uudempi jos tallennettu
      .map(o => this.kantaOperaatiot.haeVersio(o.get.tunniste))
      .sortBy(_.get.alku)

    // ainakin 1/5 yrityksistä pitäisi onnistua (eli uusin versio), muuten jotain pahasti pielessä
    Assertions.assertTrue(versiot.size>=100)

    // testataan että versioista muodostuu katkeamaton jatkumo ja viimeisin versio voimassa
    (Seq(None) ++ versiot).zip(versiot ++ Seq(None)).foreach(pair => {
      val (earlier, later) = pair
      (earlier, later) match
        case (Some(earlier), Some(later)) => Assertions.assertEquals(earlier.loppu.get, later.alku)
        case (Some(earlier), None) => Assertions.assertTrue(earlier.loppu.isEmpty)
        case (None, Some(later)) => // ensimmäinen versio
        case (None, None) => Assertions.fail()
    })

  /**
   * Testataan että versioitu versio voidaan lisätä olemassa olevien versioiden väliin.
   * Uuden version loppu pitäisi olla seuraavan version alku, ja edellisen version loppu pitäisi päivittyä.
   */
  @Test def testVersionumeroituVoidaanLisataValiin(): Unit =
    val HENKILONUMERO = "1.2.3"
    val OO_NUMERO = "1.2.3"
    val baseTime = Instant.now()

    // Tallennetaan versio 1 (ensimmäinen)
    val versio1 = this.kantaOperaatiot.tallennaJarjestelmaVersio(
      HENKILONUMERO, Lahdejarjestelma.KOSKI, Seq("{\"versio\": 1}"), Seq.empty,
      baseTime, OO_NUMERO, Some(1)
    ).get
    Assertions.assertTrue(versio1.loppu.isEmpty, "Ensimmäisen version loppu pitäisi olla infinity")

    // Tallennetaan versio 3 (kolmas, mutta lisätään ennen versiota 2)
    val versio3 = this.kantaOperaatiot.tallennaJarjestelmaVersio(
      HENKILONUMERO, Lahdejarjestelma.KOSKI, Seq("{\"versio\": 3}"), Seq.empty,
      baseTime.plusSeconds(20), OO_NUMERO, Some(3)
    ).get
    Assertions.assertTrue(versio3.loppu.isEmpty, "Uusimman version loppu pitäisi olla infinity")

    // Tarkistetaan että versio 1:n loppu päivittyi
    val versio1Paivitetty = this.kantaOperaatiot.haeVersio(versio1.tunniste).get
    Assertions.assertEquals(Some(versio3.alku), versio1Paivitetty.loppu, "Version 1 loppu pitäisi olla version 3 alku")

    // Nyt lisätään versio 2 väliin
    val versio2 = this.kantaOperaatiot.tallennaJarjestelmaVersio(
      HENKILONUMERO, Lahdejarjestelma.KOSKI, Seq("{\"versio\": 2}"), Seq.empty,
      baseTime.plusSeconds(10), OO_NUMERO, Some(2)
    ).get

    // Tarkistetaan että versio 2:n loppu on versio 3:n alku
    Assertions.assertEquals(Some(versio3.alku), versio2.loppu, "Version 2 loppu pitäisi olla version 3 alku")

    // Tarkistetaan että versio 1:n loppu päivittyi version 2 alkuun
    val versio1LopullinenTila = this.kantaOperaatiot.haeVersio(versio1.tunniste).get
    Assertions.assertEquals(Some(versio2.alku), versio1LopullinenTila.loppu, "Version 1 loppu pitäisi olla version 2 alku")

    // Tarkistetaan että versio 3 on edelleen uusin (loppu infinity)
    val versio3LopullinenTila = this.kantaOperaatiot.haeVersio(versio3.tunniste).get
    Assertions.assertTrue(versio3LopullinenTila.loppu.isEmpty, "Version 3 loppu pitäisi olla edelleen infinity")

  @Test def testVersionumeroituVersioPaivitetaanKunDataMuuttuuMuttaAikaleimaEiMuutu(): Unit =
    val HENKILONUMERO = "1.2.3"
    val OO_NUMERO = "1.2.3"
    val baseTime = Instant.now()

    // Tallennetaan versio
    val alkuperainenVersio = this.kantaOperaatiot.tallennaJarjestelmaVersio(
      HENKILONUMERO, Lahdejarjestelma.KOSKI, Seq("{\"attr\": \"alkuperainen\"}"), Seq.empty,
      baseTime, OO_NUMERO, Some(1)
    ).get

    // Tallennetaan uudella datalla (sama lahdeVersio) - olemassaoleva versio päivitetään.
    val uusiVersio = this.kantaOperaatiot.tallennaJarjestelmaVersio(
      HENKILONUMERO, Lahdejarjestelma.KOSKI, Seq("{\"attr\": \"paivitetty\"}"), Seq.empty,
      baseTime, OO_NUMERO, Some(1)
    ).get

    Assertions.assertEquals(alkuperainenVersio.copy(paivitysHetki = uusiVersio.paivitysHetki), uusiVersio, "Päivityksessä palautuu sama versio kuin aiemmin samalla lähdeversiolla tallennettaessa")
    Assertions.assertEquals(alkuperainenVersio.luontiHetki, uusiVersio.luontiHetki, "luontiHetki ei muutu päivityksessä")
    Assertions.assertTrue(uusiVersio.paivitysHetki.get.isAfter(alkuperainenVersio.paivitysHetki.get) || uusiVersio.paivitysHetki.get.equals(alkuperainenVersio.paivitysHetki.get), "paivitysHetki päivittyy")

    val jsonData = this.kantaOperaatiot.haeJsonData(alkuperainenVersio)
    Assertions.assertEquals(Seq("{\"attr\": \"paivitetty\"}"), jsonData, "Alkuperäinen data päivitettiin")

  @Test def testVersionumeroituVersioEiPaivitetaKunDataEiMuutuJaAikaleimaMuuttuu(): Unit =
    val HENKILONUMERO = "1.2.3"
    val OO_NUMERO = "1.2.3"
    val baseTime = Instant.now()

    // Tallennetaan versio
    val alkuperainenVersio = this.kantaOperaatiot.tallennaJarjestelmaVersio(
      HENKILONUMERO, Lahdejarjestelma.KOSKI, Seq("{\"attr\": \"alkuperainen\"}"), Seq.empty,
      baseTime, OO_NUMERO, Some(1)
    ).get

    // Yritetään tallennetaan samalla datalla ja lahdeVersiolla - ei tehdä mitään.
    val uusiVersio = this.kantaOperaatiot.tallennaJarjestelmaVersio(
      HENKILONUMERO, Lahdejarjestelma.KOSKI, Seq("{\"attr\": \"alkuperainen\"}"), Seq.empty,
      baseTime.plusSeconds(10), OO_NUMERO, Some(1)
    )

    Assertions.assertTrue(uusiVersio.isEmpty)

    val jsonData = this.kantaOperaatiot.haeJsonData(alkuperainenVersio)
    Assertions.assertEquals(Seq("{\"attr\": \"alkuperainen\"}"), jsonData, "Data säilyy samana")

  /**
   * Testataan että kun samalla henkilöllä tallennetaan versioita rinnakkain syntyy katkeamaton voimassaolohistoria
   */
  @Test def testVersionumeroituVoimassaoloPerakkain(): Unit =
    val HENKILONUMERO = "1.2.3"
    val versioNumerot = AtomicInteger()
    val firstVersionAlku = Instant.now().minusSeconds(60*60*24)

    // tallennetaan rinnakkain suuri joukko versioita
    val tallennusOperaatiot = Range(0, 500).map(i => () => {
      Thread.sleep((Math.random()*50).asInstanceOf[Int])
      val versioNumero = versioNumerot.incrementAndGet()
      this.kantaOperaatiot.tallennaJarjestelmaVersio(HENKILONUMERO, Lahdejarjestelma.KOSKI, Seq("{\"attr\": \"value" + i + "\"}"), Seq.empty, firstVersionAlku.plusSeconds(versioNumero), "2.3.4", Some(versioNumero))
    })

    val versiot = Await.result(Future.sequence(tallennusOperaatiot.map(op => Future {op ()})), 20.seconds)
      .map(o => this.kantaOperaatiot.haeVersio(o.get.tunniste))
      .sortBy(v => v.get.alku)

    // testataan että versioista muodostuu katkeamaton jatkumo ja viimeisin versio voimassa
    (Seq(None) ++ versiot).zip(versiot ++ Seq(None)).foreach(pair => {
      val (earlier, later) = pair
      (earlier, later) match
        case (Some(earlier), Some(later)) =>
          Assertions.assertTrue(earlier.lahdeVersio.get+1==later.lahdeVersio.get)
          Assertions.assertEquals(earlier.loppu.get, later.alku)
        case (Some(earlier), None) => Assertions.assertTrue(earlier.loppu.isEmpty)
        case (None, Some(later)) => // ensimmäinen versio
        case (None, None) => Assertions.fail()
    })

  @Test def testHaeVersiot(): Unit =
    val koskiVersio1 = this.kantaOperaatiot.tallennaJarjestelmaVersio("1.2.3", Lahdejarjestelma.KOSKI, Seq("{\"attr\": \"value1\"}"), Seq.empty, Instant.now(), "1.2.3", Some(1)).get
    val koskiVersio2 = this.kantaOperaatiot.tallennaJarjestelmaVersio("2.3.4", Lahdejarjestelma.KOSKI, Seq("{\"attr\": \"value1\"}"), Seq.empty, Instant.now(), "2.3.4", Some(1)).get
    val ytrVersio = this.kantaOperaatiot.tallennaJarjestelmaVersio("1.2.3", Lahdejarjestelma.YTR, Seq("{\"attr\": \"value1\"}"), Seq.empty, Instant.now(), "YTR", None).get

    Assertions.assertEquals(Set(koskiVersio1, koskiVersio2), this.kantaOperaatiot.haeVersiot(Lahdejarjestelma.KOSKI).toSet)

  @Test def testParserVersioRoundtrip(): Unit =
    val HENKILONUMERO = "1.2.246.562.24.99977766655"
    val PARSER_VERSIO = 42

    // tallennetaan versio - parserVersio pitäisi olla None
    val versio = this.kantaOperaatiot.tallennaJarjestelmaVersio(HENKILONUMERO, Lahdejarjestelma.KOSKI, Seq("{\"attr\": \"value\"}"), Seq.empty, Instant.now(), "1.2.3", Some(1)).get
    Assertions.assertEquals(None, versio.parserVersio)

    // haetaan versio ja tarkistetaan että parserVersio on edelleen None
    val haettuVersioEnnen = this.kantaOperaatiot.haeHenkilonVersiot(HENKILONUMERO).head
    Assertions.assertEquals(None, haettuVersioEnnen.parserVersio)

    // parserointiHetki on None ennen entiteettien tallentamista
    Assertions.assertEquals(None, haettuVersioEnnen.parserointiHetki)

    // tallennetaan opiskeluoikeudet parserVersiolla
    val ennenEntiteettienTallennusta = Instant.now()
    this.kantaOperaatiot.tallennaVersioonLiittyvatEntiteetit(versio, Set.empty, Seq.empty, PARSER_VERSIO)
    val entiteettienTallennuksenJalkeen = Instant.now()

    // haetaan versio ja tarkistetaan että parserVersio on nyt asetettu
    val haettuVersioJalkeen = this.kantaOperaatiot.haeHenkilonVersiot(HENKILONUMERO).head
    Assertions.assertEquals(Some(PARSER_VERSIO), haettuVersioJalkeen.parserVersio)

    // parserointiHetki on asetettu entiteettien tallennuksen aikaväliin
    Assertions.assertTrue(haettuVersioJalkeen.parserointiHetki.isDefined, "parserointiHetki pitäisi olla asetettu")
    Assertions.assertFalse(haettuVersioJalkeen.parserointiHetki.get.isBefore(ennenEntiteettienTallennusta.minusSeconds(1)), "parserointiHetki ei saa olla ennen tallennusta")
    Assertions.assertFalse(haettuVersioJalkeen.parserointiHetki.get.isAfter(entiteettienTallennuksenJalkeen.plusSeconds(1)), "parserointiHetki ei saa olla tallennuksen jälkeen")

    // tarkistetaan myös haeVersiot-metodin kautta
    val haetutVersiot = this.kantaOperaatiot.haeVersiot(Lahdejarjestelma.KOSKI).filter(_.henkiloOid == HENKILONUMERO)
    Assertions.assertEquals(1, haetutVersiot.size)
    Assertions.assertEquals(Some(PARSER_VERSIO), haetutVersiot.head.parserVersio)

  /**
   * Testataan että minimaalinen suoritus tallentuu ja luetaan oikein.
   */
  @Test def testSuoritusRoundtrip(): Unit =
    val HENKILONUMERO = "2.3.4"

    // tallennetaan versio ja suoritukset
    val versio = this.kantaOperaatiot.tallennaJarjestelmaVersio(HENKILONUMERO, Lahdejarjestelma.KOSKI, Seq.empty, Seq.empty, Instant.now(), "1.2.3", Some(1)).get
    val suoritukset = PerusopetuksenOppimaara(UUID.randomUUID(), None, Oppilaitos(Kielistetty(None, None, None), "3.4.5"), None, Koodi("arvo", "koodisto", Some(1)), SuoritusTila.KESKEN, Koodi("arvo", "koodisto", Some(1)), Set.empty, None, None, None, None, Seq(PerusopetuksenOppiaine(UUID.randomUUID(), Kielistetty(Some("äidinkieli"), None, None), Koodi("arvo", "koodisto", None), Koodi("10", "koodisto", None), Some(Koodi("FI", "kielivalikoima", None)), true, None, None)), List.empty, false, false, None)
    val opiskeluoikeus = PerusopetuksenOpiskeluoikeus(UUID.randomUUID(), Some("4.5.6"), "opiskeluoikeusoid1", Set(suoritukset), None, VALMIS, List.empty)
    this.kantaOperaatiot.tallennaVersioonLiittyvatEntiteetit(versio, Set(opiskeluoikeus), Seq.empty, ParserVersions.KOSKI)

    // suoritus palautuu kun haetaan henkilönumerolla
    val haetutSuoritusEntiteetit = haeSuoritukset(HENKILONUMERO)
    Assertions.assertEquals(Map(versio.copy(parserVersio = Some(ParserVersions.KOSKI), parserointiHetki = haetutSuoritusEntiteetit.keys.head.parserointiHetki) -> Set(opiskeluoikeus)), haetutSuoritusEntiteetit)

  /**
   * Testataan että vanhat suoritukset poistetaan kun uudet suoritukset tallennetaan, ts. ei synny suoritusten
   * unionia.
   */
  @Test def testVanhatSuorituksetPoistetaanUusienTieltä(): Unit =
    val HENKILONUMERO1 = "1.2.246.562.24.99988877766"
    val HENKILONUMERO2 = "1.2.246.562.24.88877766655"
    val OPPILAITOSOID1 = "1.2.246.562.10.00000000123"
    val OPPILAITOSOID2 = "1.2.246.562.10.00000000234"
    val OPISKELUOIKEUSOID1 = "1.2.246.562.15.12345678901"
    val OPISKELUOIKEUSOID2 = "1.2.246.562.15.09876543210"

    // tallennetaan versio ja suoritukset henkilölle 1
    val versio1 = this.kantaOperaatiot.tallennaJarjestelmaVersio(HENKILONUMERO1, Lahdejarjestelma.KOSKI, Seq.empty, Seq.empty, Instant.now(), "1.2.3", Some(1)).get
    val suoritus1 = PerusopetuksenOppimaara(UUID.randomUUID(), None, Oppilaitos(Kielistetty(None, None, None), OPPILAITOSOID1), None, Koodi("arvo", "koodisto", Some(1)), SuoritusTila.KESKEN, Koodi("arvo", "koodisto", Some(1)), Set.empty, None, None, None, None, Seq(PerusopetuksenOppiaine(UUID.randomUUID(), Kielistetty(Some("äidinkieli"), None, None), Koodi("arvo", "koodisto", None), Koodi("10", "koodisto", None), Some(Koodi("FI", "kielivalikoima", None)), true, None, None)), List.empty, false, false, None)
    val opiskeluoikeus1 = PerusopetuksenOpiskeluoikeus(UUID.randomUUID(), Some(OPISKELUOIKEUSOID1), OPPILAITOSOID1, Set(suoritus1), None, VALMIS, List.empty)
    this.kantaOperaatiot.tallennaVersioonLiittyvatEntiteetit(versio1, Set(opiskeluoikeus1), Seq.empty, ParserVersions.KOSKI)

    // tallennetaan versio henkilölle 2
    val versio2 = this.kantaOperaatiot.tallennaJarjestelmaVersio(HENKILONUMERO2, Lahdejarjestelma.KOSKI, Seq.empty, Seq.empty, Instant.now(), "1.2.3", Some(1)).get

    // tallennetaan suoritukset kerran ja sitten toisen kerran henkilölle 2
    this.kantaOperaatiot.tallennaVersioonLiittyvatEntiteetit(versio2, Set(opiskeluoikeus1), Seq.empty, ParserVersions.KOSKI)
    val suoritus2 = PerusopetuksenOppimaara(UUID.randomUUID(), None, Oppilaitos(Kielistetty(None, None, None), OPPILAITOSOID2), None, Koodi("arvo", "koodisto", Some(1)), SuoritusTila.KESKEN, Koodi("arvo", "koodisto", Some(1)), Set.empty, None, None, None, None, Seq(PerusopetuksenOppiaine(UUID.randomUUID(), Kielistetty(Some("englanti"), None, None), Koodi("arvo", "koodisto", None), Koodi("10", "koodisto", None), Some(Koodi("EN", "kielivalikoima", None)), true, None, None)), List.empty, false, false, None)
    val opiskeluoikeus2 = PerusopetuksenOpiskeluoikeus(UUID.randomUUID(), Some(OPISKELUOIKEUSOID2), OPPILAITOSOID2, Set(suoritus2), None, VALMIS, List.empty)
    this.kantaOperaatiot.tallennaVersioonLiittyvatEntiteetit(versio2, Set(opiskeluoikeus2), Seq.empty, ParserVersions.KOSKI)

    // henkilön 2 uudet suoritukset palautuvat kun haetaan henkilönumerolla
    val haetutSuoritusEntiteetit2 = haeSuoritukset(HENKILONUMERO2)
    Assertions.assertEquals(Map(versio2.copy(parserVersio = Some(ParserVersions.KOSKI), parserointiHetki = haetutSuoritusEntiteetit2.keys.head.parserointiHetki) -> Set(opiskeluoikeus2)), haetutSuoritusEntiteetit2)

    // henkilön 1 suoritukset ennallaan
    val haetutSuoritusEntiteetit1 = haeSuoritukset(HENKILONUMERO1)
    Assertions.assertEquals(Map(versio1.copy(parserVersio = Some(ParserVersions.KOSKI), parserointiHetki = haetutSuoritusEntiteetit1.keys.head.parserointiHetki) -> Set(opiskeluoikeus1)), haetutSuoritusEntiteetit1)


  /**
   * Testataan että henkilön osittainen KOSKI-suoritussetti säilyy muuttumattomana kun se tallennetaan ja luetaan
   */
  @Test def testAitoKoskiDataSuorituksetOsajoukkoRoundtrip(): Unit = {
    Seq(
      "/1_2_246_562_24_40483869857b.json"
    ).foreach(fileName => {
      val splitData = KoskiIntegration.splitKoskiDataByHenkilo(this.getClass.getResourceAsStream(fileName))
      splitData.foreach(henkilo => {
        val opiskeluoikeudet = henkilo.opiskeluoikeudet.flatMap {
          case Right(opiskeluoikeus) =>
            val versio = this.kantaOperaatiot.tallennaJarjestelmaVersio(henkilo.oppijaOid, Lahdejarjestelma.KOSKI, Seq.empty, Seq.empty, opiskeluoikeus.aikaleima, opiskeluoikeus.oid, Some(opiskeluoikeus.versioNumero)).get
            val koskiOpiskeluoikeus = KoskiParser.parseKoskiData(opiskeluoikeus.data)
            val oo: Set[Opiskeluoikeus] = KoskiToSuoritusConverter.parseOpiskeluoikeudet(Seq(koskiOpiskeluoikeus), DUMMY_KOODISTOPROVIDER).toSet
            this.kantaOperaatiot.tallennaVersioonLiittyvatEntiteetit(versio, oo, Seq.empty, ParserVersions.KOSKI)
            oo
          case Left(ex) => throw ex
        }.toSet

        val haetutOpiskeluoikeudet = haeSuoritukset(henkilo.oppijaOid)
        Assertions.assertEquals(opiskeluoikeudet, haetutOpiskeluoikeudet.head._2);
      })
    })
  }

  /**
   * Testataan että suoritukset tallentuvat ja luetaan oikein oikealla KOSKI-datalla. Tämän testin tulisi kattaa kaikki
   * erityyppiset KOSKI-suoritukset.
   */
  @Test def testAitoKoskiDataSuorituksetRoundtrip(): Unit = {
    Seq(
      "/1_2_246_562_24_40483869857.json",
      "/1_2_246_562_24_30563266636.json",
      "/1_2_246_562_15_94501385358.json"
    ).foreach(fileName => {
      val splitData = KoskiIntegration.splitKoskiDataByHenkilo(this.getClass.getResourceAsStream(fileName))
      splitData.foreach(henkilo => {
        val opiskeluoikeudet = henkilo.opiskeluoikeudet.flatMap {
          case Right(opiskeluoikeus) =>
            val versio = this.kantaOperaatiot.tallennaJarjestelmaVersio(henkilo.oppijaOid, Lahdejarjestelma.KOSKI, Seq.empty, Seq.empty, opiskeluoikeus.aikaleima, opiskeluoikeus.oid, Some(opiskeluoikeus.versioNumero)).get
            val koskiOpiskeluoikeus = KoskiParser.parseKoskiData(opiskeluoikeus.data)
            val oo: Set[Opiskeluoikeus] = KoskiToSuoritusConverter.parseOpiskeluoikeudet(Seq(koskiOpiskeluoikeus), DUMMY_KOODISTOPROVIDER).toSet
            this.kantaOperaatiot.tallennaVersioonLiittyvatEntiteetit(versio, oo, Seq.empty, ParserVersions.KOSKI)
            oo
          case Left(ex) => throw ex
        }.toSet

        val haetutOpiskeluoikeudet = haeSuoritukset(henkilo.oppijaOid).flatMap(_._2).toSet
        Assertions.assertEquals(opiskeluoikeudet, haetutOpiskeluoikeudet);
      })
    })
  }

  /**
   * Testataan että kun versiota ei ole vielä parsittu (parserVersio puuttuu), haeSuorituksetAjanhetkellaUnparsed palauttaa
   * version tyhjällä opiskeluoikeusjoukolla. On-demand-parserointi tapahtuu OpiskeluoikeusParsingService-tasolla.
   */
  @Test def testPalautetaanVersioTyhjillaOpiskeluoikeuksillaKunEiParsittu(): Unit =
    val HENKILONUMERO = "2.3.4"

    // tallennetaan versio ilman parserausta
    val versio = this.kantaOperaatiot.tallennaJarjestelmaVersio(HENKILONUMERO, Lahdejarjestelma.KOSKI, Seq("{\"attr\": \"value1\"}"), Seq.empty, Instant.now(), "1.2.3", Some(1)).get

    // varmistetaan että parserVersio on None
    Assertions.assertEquals(None, versio.parserVersio)

    // haetaan suoritukset - palautuu versio tyhjällä opiskeluoikeusjoukolla
    val haetutSuoritusEntiteetit = kantaOperaatiot.haeSuorituksetAjanhetkellaUnparsed(HENKILONUMERO, Instant.now)
    Assertions.assertEquals(Map(versio -> "{\"opiskeluoikeudet\": []}"), haetutSuoritusEntiteetit)

  /**
   * Testataan (hyvin karkealla tavalla) suoritusten tallennuksen ja haun suorituskykyä.
   */
  @Test def testExampleDataSuorituksetRoundtripPerformance(): Unit =
    val HENKILONUMERO = "2.3.4."
    val iterations = 100

    val startSave = Instant.now()
    val opiskeluoikeudet = KoskiIntegration.splitKoskiDataByHenkilo(this.getClass.getResourceAsStream("/1_2_246_562_24_40483869857.json")).iterator.next()._2
    (1 to iterations).foreach(i => {
      opiskeluoikeudet.foreach {
        case Right(opiskeluoikeus) =>
          val versio = this.kantaOperaatiot.tallennaJarjestelmaVersio(HENKILONUMERO + i, Lahdejarjestelma.KOSKI, Seq("{\"attr\": \"value\"}"), Seq.empty, opiskeluoikeus.aikaleima, opiskeluoikeus.oid, Some(opiskeluoikeus.versioNumero)).get
          val oo = KoskiToSuoritusConverter.parseOpiskeluoikeudet(Seq(KoskiParser.parseKoskiData(opiskeluoikeus.data)), DUMMY_KOODISTOPROVIDER)
          this.kantaOperaatiot.tallennaVersioonLiittyvatEntiteetit(versio, oo.toSet, Seq.empty, ParserVersions.KOSKI)
        case Left(ex) => throw ex
      }
    })
    val saveDuration = Instant.now().toEpochMilli - startSave.toEpochMilli
    Assertions.assertTrue(saveDuration< 50 * iterations);

    val readStart = Instant.now()
    (1 to iterations).foreach(i => {
      val haetutSuoritukset = haeSuoritukset(HENKILONUMERO + i)
    })
    val readDuration = Instant.now().toEpochMilli - readStart.toEpochMilli
    Assertions.assertTrue(readDuration < 10 * iterations);

  @Test def testPerusopetuksenOpiskeluoikeusEqualityAfterPersisting(): Unit =
    val HENKILONUMERO1 = "1.2.246.562.24.99988877766"
    val HENKILONUMERO2 = "1.2.246.562.24.88877766655"
    val OPPILAITOSOID1 = "1.2.246.562.10.00000000123"
    val OPPILAITOSOID2 = "1.2.246.562.10.00000000234"
    val OPISKELUOIKEUSOID1 = "1.2.246.562.15.12345678901"
    val OPISKELUOIKEUSOID2 = "1.2.246.562.15.09876543210"

    val versio = this.kantaOperaatiot.tallennaJarjestelmaVersio(HENKILONUMERO1, Lahdejarjestelma.KOSKI, Seq("{\"attr\": \"value\"}"), Seq.empty, Instant.now(), "1.2.3", Some(1)).get

    val suoritus1 = PerusopetuksenOppimaara(UUID.randomUUID(), None, Oppilaitos(Kielistetty(None, None, None), OPPILAITOSOID1), None, Koodi("arvo", "koodisto", Some(1)), SuoritusTila.KESKEN, Koodi("arvo", "koodisto", Some(1)), Set.empty, None, None, None, None, Seq(PerusopetuksenOppiaine(UUID.randomUUID(), Kielistetty(Some("äidinkieli"), None, None), Koodi("arvo", "koodisto", None), Koodi("10", "koodisto", None), Some(Koodi("FI", "kielivalikoima", None)), true, None, None)), List.empty, false, false, None)
    val lisatiedot = KoskiLisatiedot(Some(List(KoskiErityisenTuenPaatos(Some(true)))), Some(false), Some(List(KoskiKotiopetusjakso("2023-08-24", Some("2024-01-22")))))
    val tilat = KoskiOpiskeluoikeusTila(List(KoskiOpiskeluoikeusJakso(LocalDate.parse("2024-06-03"), KoskiKoodi("opiskelu", "tilakoodisto", Some(6), Kielistetty(None, None, None), None)), KoskiOpiskeluoikeusJakso(LocalDate.parse("2024-11-09"), KoskiKoodi("joulunvietto", "tilakoodisto", Some(6), Kielistetty(None, None, None), None))))
    val opiskeluoikeus1 = PerusopetuksenOpiskeluoikeus(UUID.randomUUID(), Some(OPISKELUOIKEUSOID1), OPPILAITOSOID1, Set(suoritus1), Some(lisatiedot), KESKEN, List.empty)

    val suoritus2 = PerusopetuksenOppimaara(UUID.randomUUID(), None, Oppilaitos(Kielistetty(None, None, None), OPPILAITOSOID2), None, Koodi("toinenarvo", "koodisto", Some(1)), SuoritusTila.KESKEN, Koodi("arvo", "koodisto", Some(1)), Set.empty, None, None, None, None, Seq(PerusopetuksenOppiaine(UUID.randomUUID(), Kielistetty(Some("englanti"), None, None), Koodi("arvo", "koodisto", None), Koodi("10", "koodisto", None), Some(Koodi("EN", "kielivalikoima", None)), true, None, None)), List.empty, false, false, None)
    val lisatiedot2 = KoskiLisatiedot(Some(List(KoskiErityisenTuenPaatos(Some(false)))), Some(true), None)
    val tilat2 = KoskiOpiskeluoikeusTila(List(KoskiOpiskeluoikeusJakso(LocalDate.parse("2022-07-02"), KoskiKoodi("hengailu", "tilakoodisto", Some(6), Kielistetty(None, None, None), None)), KoskiOpiskeluoikeusJakso(LocalDate.parse("2022-10-09"), KoskiKoodi("juhannusvalmistelut", "tilakoodisto", Some(6), Kielistetty(None, None, None), None))))
    val opiskeluoikeus2 = PerusopetuksenOpiskeluoikeus(UUID.randomUUID(), Some(OPISKELUOIKEUSOID2), OPPILAITOSOID2, Set(suoritus2), Some(lisatiedot2), KESKEN, List.empty)

    // tallennetaan molemmat versioon liittyvät opiskeluoikeudet
    this.kantaOperaatiot.tallennaVersioonLiittyvatEntiteetit(versio, Set(opiskeluoikeus1, opiskeluoikeus2), Seq.empty, ParserVersions.KOSKI)

    // henkilön 1 suoritukset ennallaan
    val haetutSuoritusEntiteetit1 = haeSuoritukset(HENKILONUMERO1)
    Assertions.assertEquals(Map(versio.copy(parserVersio = Some(ParserVersions.KOSKI), parserointiHetki = haetutSuoritusEntiteetit1.keys.head.parserointiHetki) -> Set(opiskeluoikeus1, opiskeluoikeus2)), haetutSuoritusEntiteetit1)

  @Test def testAmmatillinenOpiskeluoikeusEqualityAfterPersisting(): Unit =
    val HENKILONUMERO1 = "1.2.246.562.24.99988877766"
    val versio = this.kantaOperaatiot.tallennaJarjestelmaVersio(HENKILONUMERO1, Lahdejarjestelma.KOSKI, Seq("{\"attr\": \"value\"}"), Seq.empty, Instant.now(), "1.2.3", Some(1)).get
    val oppilaitos = Oppilaitos(Kielistetty(Some("Nimi suomi"), Some("Nimi Ruotsi"), Some("Nimi englanti")), "1.2.246.562.10.95136889433")
    val suoritus = TestDataUtil.getTestAmmatillinenTutkinto(oppilaitos = oppilaitos)
    val tilat = KoskiOpiskeluoikeusTila(List(KoskiOpiskeluoikeusJakso(LocalDate.parse("2024-06-03"), KoskiKoodi("opiskelu", "tilakoodisto", Some(6), Kielistetty(None, None, None), None)), KoskiOpiskeluoikeusJakso(LocalDate.parse("2024-11-09"), KoskiKoodi("joulunvietto", "tilakoodisto", Some(6), Kielistetty(None, None, None), None))))
    val opiskeluoikeus = AmmatillinenOpiskeluoikeus(UUID.randomUUID(), "opiskeluoikeusOid", oppilaitos, Set(suoritus), Some(tilat), List.empty)
    this.kantaOperaatiot.tallennaVersioonLiittyvatEntiteetit(versio, Set(opiskeluoikeus), Seq.empty, ParserVersions.KOSKI)

    val haetutSuoritukset = haeSuoritukset(HENKILONUMERO1)
    Assertions.assertEquals(Map(versio.copy(parserVersio = Some(ParserVersions.KOSKI), parserointiHetki = haetutSuoritukset.keys.head.parserointiHetki) -> Set(opiskeluoikeus)), haetutSuoritukset)

  @Test def testGeneerinenOpiskeluoikeusEqualityAfterPersisting(): Unit =
    val HENKILONUMERO1 = "1.2.246.562.24.99988877766"
    val versio = this.kantaOperaatiot.tallennaJarjestelmaVersio(HENKILONUMERO1, Lahdejarjestelma.KOSKI, Seq("{\"attr\": \"value\"}"), Seq.empty, Instant.now(), "1.2.3", Some(1)).get
    val suoritus = Tuva(UUID.randomUUID(), Kielistetty(Some("Nimi Suomi"), None, None), Koodi("arvo", "koodisto", None), Oppilaitos(Kielistetty(Some("Nimi suomi"), None, None), "1.2.246.562.10.95136889433"), Koodi("lasna", "koskiopiskeluoikeudentila", Some(1)), SuoritusTila.KESKEN, LocalDate.parse("2025-03-20"), Some(LocalDate.parse("2025-03-20")), None, 2025, None,
      List(Lahtokoulu(LocalDate.parse("2025-03-20"), Some(LocalDate.parse("2025-03-20")), "1.2.246.562.10.95136889433", Some(2025), "9A", SuoritusTila.KESKEN, None, TUVA)), List.empty)
    val tilat = KoskiOpiskeluoikeusTila(List(KoskiOpiskeluoikeusJakso(LocalDate.parse("2023-05-03"), KoskiKoodi("opiskelu", "tilakoodisto", Some(2), Kielistetty(None, None, None), None)), KoskiOpiskeluoikeusJakso(LocalDate.parse("2025-10-09"), KoskiKoodi("lasna", "tilakoodisto", Some(6), Kielistetty(None, None, None), None))))
    val opiskeluoikeus = GeneerinenOpiskeluoikeus(UUID.randomUUID(), "opiskeluoikeusOid", Koodi("arvo", "koodisto", None), "oppilaitosOid", Set(suoritus), Some(tilat), List.empty)
    this.kantaOperaatiot.tallennaVersioonLiittyvatEntiteetit(versio, Set(opiskeluoikeus), Seq.empty, ParserVersions.KOSKI)

    val haetutSuoritukset = haeSuoritukset(HENKILONUMERO1)
    Assertions.assertEquals(Map(versio.copy(parserVersio = Some(ParserVersions.KOSKI), parserointiHetki = haetutSuoritukset.keys.head.parserointiHetki) -> Set(opiskeluoikeus)), haetutSuoritukset)

  @Test def testYTRRoundTrip(): Unit =
    val HENKILONUMERO1 = "1.2.246.562.24.99988877766"
    val versio = this.kantaOperaatiot.tallennaJarjestelmaVersio(HENKILONUMERO1, Lahdejarjestelma.YTR, Seq("{}"), Seq.empty, Instant.now(), "YTR", None).get
    val opiskeluoikeus = YOOpiskeluoikeus(UUID.randomUUID(), Some(YOTutkinto(UUID.randomUUID(), Koodi("fi", "kieli", Some(1)), SuoritusTila.KESKEN, None, Set.empty)))
    this.kantaOperaatiot.tallennaVersioonLiittyvatEntiteetit(versio, Set(opiskeluoikeus), Seq.empty, ParserVersions.YTR)

    val haetutSuoritukset = haeSuoritukset(HENKILONUMERO1)
    Assertions.assertEquals(Map(versio.copy(parserVersio = Some(ParserVersions.YTR), parserointiHetki = haetutSuoritukset.keys.head.parserointiHetki) -> Set(opiskeluoikeus)), haetutSuoritukset)

  @Test def testHaeHenkilonVersiot(): Unit =
    val HENKILONUMERO1 = "1.2.246.562.24.00000000123"
    val HENKILONUMERO2 = "1.2.246.562.24.00000000234"
    val HENKILONUMEROJOLLAEIDATAA = "1.2.246.562.24.00000000987"

    val henkilon1Versio = this.kantaOperaatiot.tallennaJarjestelmaVersio(HENKILONUMERO1, Lahdejarjestelma.YTR, Seq("{\"attr\": \"value1\"}"), Seq.empty, Instant.now(), "YTR", None).get
    val henkilon1Versio2 = this.kantaOperaatiot.tallennaJarjestelmaVersio(HENKILONUMERO1, Lahdejarjestelma.YTR, Seq("{\"attr\": \"value2\"}"), Seq.empty, Instant.now(), "YTR", None).get
    val henkilon2Versio = this.kantaOperaatiot.tallennaJarjestelmaVersio(HENKILONUMERO2, Lahdejarjestelma.KOSKI, Seq("{\"attr\": \"value1\"}"), Seq.empty, Instant.now(), "1.2.3", Some(1)).get

    val henkilon1Versiot = this.kantaOperaatiot.haeHenkilonVersiot(HENKILONUMERO1)
    Assertions.assertTrue(henkilon1Versiot.exists(v => v.tunniste == henkilon1Versio.tunniste))
    Assertions.assertTrue(henkilon1Versiot.exists(v => v.tunniste == henkilon1Versio2.tunniste))
    Assertions.assertEquals(henkilon1Versiot.size, 2)

    val henkilon2Versiot = this.kantaOperaatiot.haeHenkilonVersiot(HENKILONUMERO2)
    Assertions.assertTrue(henkilon2Versiot.exists(_.tunniste == henkilon2Versio.tunniste))
    Assertions.assertEquals(henkilon2Versiot.size, 1)

    val henkilonJollaEiDataaVersiot = this.kantaOperaatiot.haeHenkilonVersiot(HENKILONUMEROJOLLAEIDATAA)
    Assertions.assertTrue(henkilonJollaEiDataaVersiot.isEmpty)

  @Test def testTallennaVersio(): Unit =
    val HENKILONUMERO1 = "1.2.246.562.24.99988877766"
    val versio = this.kantaOperaatiot.tallennaJarjestelmaVersio(HENKILONUMERO1, Lahdejarjestelma.YTR, Seq.empty, Seq.empty, Instant.now(), "YTR", None)

    val haettuVersio = this.kantaOperaatiot.haeVersio(versio.get.tunniste)
    Assertions.assertEquals(versio, haettuVersio)

  @Test def testPaataversionVoimassaolo(): Unit =
    val HENKILONUMERO1 = "1.2.246.562.24.99988877766"
    val versio = this.kantaOperaatiot.tallennaJarjestelmaVersio(HENKILONUMERO1, Lahdejarjestelma.YTR, Seq.empty, Seq.empty, Instant.now(), "YTR", None)

    Thread.sleep(100)

    Assertions.assertTrue(this.kantaOperaatiot.paataVersionVoimassaolo(versio.get.tunniste))
    val loppu = this.kantaOperaatiot.haeVersio(versio.get.tunniste).get.loppu
    Assertions.assertTrue(loppu.isDefined)
    Assertions.assertTrue(loppu.get.isBefore(Instant.now()))
    Assertions.assertTrue(loppu.get.isAfter(Instant.now().minusMillis(1000)))

  @Test def testPaataversionVoimassaoloEiVaikutustaJoPaatettyyn(): Unit =
    val HENKILONUMERO = "1.2.246.562.24.99988877766"
    val versio = this.kantaOperaatiot.tallennaJarjestelmaVersio(HENKILONUMERO, Lahdejarjestelma.YTR, Seq.empty, Seq.empty, Instant.now(), "YTR", None)

    Thread.sleep(100)

    Assertions.assertTrue(this.kantaOperaatiot.paataVersionVoimassaolo(versio.get.tunniste))
    val loppu1 = this.kantaOperaatiot.haeVersio(versio.get.tunniste).get.loppu

    Assertions.assertFalse(this.kantaOperaatiot.paataVersionVoimassaolo(versio.get.tunniste))
    val loppu2 = this.kantaOperaatiot.haeVersio(versio.get.tunniste).get.loppu

    Assertions.assertEquals(loppu1, loppu2)

  @Test def testPaataversionVoimassaoloPoistaaLahtokoulut(): Unit =
    val henkiloNumero = "1.2.246.562.24.99988877766"
    val tuvaOppilaitosOid = "1.2.246.562.10.95136889433"
    val syotettyOppilaitosOid = "1.2.246.562.10.95136889434"
    val tuva = Lahtokoulu(LocalDate.parse("2025-08-10"), None, tuvaOppilaitosOid, Some(2026), "TUVA", SuoritusTila.KESKEN, None, LahtokouluTyyppi.TUVA)
    // käsin syötetty keskeneräinen oppimäärä on henkilön uusin lähtökoulu
    val syotetty = Lahtokoulu(LocalDate.parse("2025-10-01"), None, syotettyOppilaitosOid, Some(2026), "9A", SuoritusTila.KESKEN, None, LahtokouluTyyppi.VUOSILUOKKA_9)

    val koskiVersio = this.kantaOperaatiot.tallennaJarjestelmaVersio(henkiloNumero, Lahdejarjestelma.KOSKI, Seq.empty, Seq.empty, Instant.now(), "1.2.3", Some(1))
    this.kantaOperaatiot.tallennaVersioonLiittyvatEntiteetit(koskiVersio.get, Set.empty, Seq(tuva), 1)
    val syotettyVersio = this.kantaOperaatiot.tallennaJarjestelmaVersio(henkiloNumero, Lahdejarjestelma.SYOTETTY_PERUSOPETUS, Seq.empty, Seq.empty, Instant.now(), "SYOTETTY", None)
    this.kantaOperaatiot.tallennaVersioonLiittyvatEntiteetit(syotettyVersio.get, Set.empty, Seq(syotetty), 1)

    // syötetty oppimäärä katkaisee TUVA-koulun näkyvyyden
    val ajanhetki = LocalDate.parse("2025-12-01")
    Assertions.assertEquals(Set.empty, this.kantaOperaatiot.haeLahtokoulunOppilaat(ajanhetki, true, tuvaOppilaitosOid, Some(2026), None, false, false, Set(TUVA)))
    Assertions.assertEquals(Set((henkiloNumero, Some("9A"))), this.kantaOperaatiot.haeLahtokoulunOppilaat(ajanhetki, true, syotettyOppilaitosOid, Some(2026), None, false, false, Set(VUOSILUOKKA_9)))
    Assertions.assertEquals(Set(tuva, syotetty), this.kantaOperaatiot.haeLahtokoulut(Set(henkiloNumero)))

    // kun syötetty suoritus poistetaan, myös sen lähtökoulu poistuu
    Assertions.assertTrue(this.kantaOperaatiot.paataVersionVoimassaolo(syotettyVersio.get.tunniste))

    // TUVA-koulu näkee henkilön jälleen, eikä henkilö näy enää poistetun suorituksen koulun listalla
    Assertions.assertEquals(Set((henkiloNumero, Some("TUVA"))), this.kantaOperaatiot.haeLahtokoulunOppilaat(ajanhetki, true, tuvaOppilaitosOid, Some(2026), None, false, false, Set(TUVA)))
    Assertions.assertEquals(Set.empty, this.kantaOperaatiot.haeLahtokoulunOppilaat(ajanhetki, true, syotettyOppilaitosOid, Some(2026), None, false, false, Set(VUOSILUOKKA_9)))
    // muiden versioiden lähtökoulut säilyvät
    Assertions.assertEquals(Set(tuva), this.kantaOperaatiot.haeLahtokoulut(Set(henkiloNumero)))
    Assertions.assertEquals(Map(henkiloNumero -> Set(tuva)), this.kantaOperaatiot.haeLahtokoulutHenkiloittain(Set(henkiloNumero)))

  @Test def testPaataversionVoimassaoloPoistaaEdellisenVersionLahtokoulut(): Unit =
    val henkiloNumero = "1.2.246.562.24.99988877766"
    val syotetty = Lahtokoulu(LocalDate.parse("2025-10-01"), None, "1.2.246.562.10.95136889433", Some(2026), "9A", SuoritusTila.KESKEN, None, LahtokouluTyyppi.VUOSILUOKKA_9)
    val oppiaine = Lahtokoulu(LocalDate.parse("2025-10-01"), None, "1.2.246.562.10.95136889434", Some(2026), "9B", SuoritusTila.KESKEN, None, LahtokouluTyyppi.VUOSILUOKKA_9)

    val versio1 = this.kantaOperaatiot.tallennaJarjestelmaVersio(henkiloNumero, Lahdejarjestelma.SYOTETTY_PERUSOPETUS, Seq("{}"), Seq.empty, Instant.now(), "SYOTETTY", None)
    this.kantaOperaatiot.tallennaVersioonLiittyvatEntiteetit(versio1.get, Set.empty, Seq(syotetty), 1)
    // saman henkilön toisen lähteen lähtökoulu ei kuulu poistettavaan avaimeen
    val oppiaineVersio = this.kantaOperaatiot.tallennaJarjestelmaVersio(henkiloNumero, Lahdejarjestelma.SYOTETYT_OPPIAINEET, Seq("{}"), Seq.empty, Instant.now(), "SYOTETTY", None)
    this.kantaOperaatiot.tallennaVersioonLiittyvatEntiteetit(oppiaineVersio.get, Set.empty, Seq(oppiaine), 1)

    // suoritusta muokataan, mutta lähtökoulujen tallennus epäonnistuu, joten taulussa on edellisen version lähtökoulut
    // edellisen version tunnisteella
    val versio2 = this.kantaOperaatiot.tallennaJarjestelmaVersio(henkiloNumero, Lahdejarjestelma.SYOTETTY_PERUSOPETUS, Seq("""{"muokattu": true}"""), Seq.empty, Instant.now(), "SYOTETTY", None)
    Assertions.assertTrue(versio2.isDefined)
    Assertions.assertEquals(Set(syotetty, oppiaine), this.kantaOperaatiot.haeLahtokoulut(Set(henkiloNumero)))

    // kun suoritus poistetaan, myös edellisen version lähtökoulut poistuvat koska niillä ei enää ole voimassaolevaa versiota
    Assertions.assertTrue(this.kantaOperaatiot.paataVersionVoimassaolo(versio2.get.tunniste))
    Assertions.assertEquals(Set(oppiaine), this.kantaOperaatiot.haeLahtokoulut(Set(henkiloNumero)))

  @Test def testHaeOhjattavatOppijat(): Unit =
    val henkiloNumero = "1.2.246.562.24.99988877766"
    val oppilaitosOid = "1.2.246.562.10.95136889433"
    val valmistumisVuosi = 2025
    val versio = this.kantaOperaatiot.tallennaJarjestelmaVersio(henkiloNumero, Lahdejarjestelma.KOSKI, Seq.empty, Seq.empty, Instant.now(), "1.2.3", Some(1))

    this.kantaOperaatiot.tallennaVersioonLiittyvatEntiteetit(versio.get, Set.empty, Seq(
      Lahtokoulu(LocalDate.parse(s"${valmistumisVuosi-1}-08-18"), None, oppilaitosOid, Some(valmistumisVuosi), "9A", SuoritusTila.KESKEN, None, LahtokouluTyyppi.VUOSILUOKKA_9)
    ), 1);

    // henkilö näkyy koska suoritus kesken
    Assertions.assertEquals(Set((henkiloNumero, Some("9A"))), this.kantaOperaatiot.haeLahtokoulunOppilaat(NOW, true, oppilaitosOid, Some(valmistumisVuosi), None, false, false, Set(VUOSILUOKKA_9)))

  @Test def testHaeOhjattavatOppijatKeskenValmistuuTanaVuonna(): Unit =
    val henkiloNumero = "1.2.246.562.24.99988877766"
    val oppilaitosOid = "1.2.246.562.10.95136889433"
    val valmistumisVuosi = NOW.getYear
    val versio = this.kantaOperaatiot.tallennaJarjestelmaVersio(henkiloNumero, Lahdejarjestelma.KOSKI, Seq.empty, Seq.empty, Instant.now(), "1.2.3", Some(1))

    this.kantaOperaatiot.tallennaVersioonLiittyvatEntiteetit(versio.get, Set.empty, Seq(
      Lahtokoulu(LocalDate.parse(s"${valmistumisVuosi - 1}-08-18"), None, oppilaitosOid, Some(valmistumisVuosi), "9A", SuoritusTila.KESKEN, None, LahtokouluTyyppi.VUOSILUOKKA_9)
    ), 1);

    // henkilö näkyy koska suoritus kesken
    Assertions.assertEquals(Set((henkiloNumero, Some("9A"))), this.kantaOperaatiot.haeLahtokoulunOppilaat(NOW, true, oppilaitosOid, Some(valmistumisVuosi), None, false, false, Set(VUOSILUOKKA_9)))

    // Henkilön arvioitu valmistuminen on tänä vuonna, joten ei näytetä haettaessa viime tai ensi vuoden valmistumisvuosilla
    Assertions.assertEquals(Set.empty, this.kantaOperaatiot.haeLahtokoulunOppilaat(NOW, false, oppilaitosOid, Some(valmistumisVuosi - 1), None, false, false, Set(VUOSILUOKKA_9)))
    Assertions.assertEquals(Set.empty, this.kantaOperaatiot.haeLahtokoulunOppilaat(NOW, false, oppilaitosOid, Some(valmistumisVuosi + 1), None, false, false, Set(VUOSILUOKKA_9)))


  @Test def testHaeOhjattavatOppijatKeskenValmistuminenMyohassa(): Unit =
    val henkiloNumero = "1.2.246.562.24.99988877766"
    val oppilaitosOid = "1.2.246.562.10.95136889433"
    val valmistumisVuosi = NOW.getYear - 1
    val versio = this.kantaOperaatiot.tallennaJarjestelmaVersio(henkiloNumero, Lahdejarjestelma.KOSKI, Seq.empty, Seq.empty, Instant.now(), "1.2.3", Some(1))

    this.kantaOperaatiot.tallennaVersioonLiittyvatEntiteetit(versio.get, Set.empty, Seq(
      Lahtokoulu(LocalDate.parse(s"${valmistumisVuosi - 1}-08-18"), None, oppilaitosOid, Some(valmistumisVuosi), "9A", SuoritusTila.KESKEN, None, LahtokouluTyyppi.VUOSILUOKKA_9)
    ), 1);


    Assertions.assertEquals(Set.empty, this.kantaOperaatiot.haeLahtokoulunOppilaat(NOW, false, oppilaitosOid, Some(valmistumisVuosi), None, false, false, Set(VUOSILUOKKA_9)))
    Assertions.assertEquals(Set.empty, this.kantaOperaatiot.haeLahtokoulunOppilaat(NOW, false, oppilaitosOid, Some(valmistumisVuosi - 1), None, false, false, Set(VUOSILUOKKA_9)))
    Assertions.assertEquals(Set((henkiloNumero, Some("9A"))), this.kantaOperaatiot.haeLahtokoulunOppilaat(NOW, false, oppilaitosOid, Some(valmistumisVuosi + 1), None, false, false, Set(VUOSILUOKKA_9)))

  @Test def testHaeOhjattavatOppijatKeskenAloittanutKevatlukukaudella(): Unit =
    val henkiloNumero = "1.2.246.562.24.99988877766"
    val oppilaitosOid = "1.2.246.562.10.95136889433"
    val valmistumisVuosi = NOW.getYear + 1
    val versio = this.kantaOperaatiot.tallennaJarjestelmaVersio(henkiloNumero, Lahdejarjestelma.KOSKI, Seq.empty, Seq.empty, Instant.now(), "1.2.3", Some(1))

    this.kantaOperaatiot.tallennaVersioonLiittyvatEntiteetit(versio.get, Set.empty, Seq(
      Lahtokoulu(NOW.minusMonths(1), None, oppilaitosOid, Some(valmistumisVuosi), "9A", SuoritusTila.KESKEN, None, LahtokouluTyyppi.VUOSILUOKKA_9)
    ), 1);


    Assertions.assertEquals(Set.empty, this.kantaOperaatiot.haeLahtokoulunOppilaat(NOW, false, oppilaitosOid, Some(valmistumisVuosi), None, false, false, Set(VUOSILUOKKA_9)))
    Assertions.assertEquals(Set((henkiloNumero, Some("9A"))), this.kantaOperaatiot.haeLahtokoulunOppilaat(NOW, false, oppilaitosOid, Some(valmistumisVuosi - 1), None, false, false, Set(VUOSILUOKKA_9)))
    Assertions.assertEquals(Set.empty, this.kantaOperaatiot.haeLahtokoulunOppilaat(NOW, false, oppilaitosOid, Some(valmistumisVuosi + 1), None, false, false, Set(VUOSILUOKKA_9)))


  @Test def testKeskeneraisenYsinValmistumisvuosiSeuraaLukuvuotta(): Unit = {
    val henkiloOid = "1.2.246.562.24.99988877766"
    val oppilaitosOid = "1.2.246.562.10.95136889433"
    val versio = kantaOperaatiot.tallennaJarjestelmaVersio(henkiloOid, Lahdejarjestelma.KOSKI, Seq.empty, Seq.empty, Instant.now(), "1.2.3", Some(1)).get
    kantaOperaatiot.tallennaVersioonLiittyvatEntiteetit(versio, Set.empty, Seq(
      Lahtokoulu(LocalDate.parse("2026-08-18"), None, oppilaitosOid, Some(2027), "9A", KESKEN, None, VUOSILUOKKA_9)
    ), ParserVersions.KOSKI)

    Seq(
      "2026-09-01" -> 2027,
      "2027-03-01" -> 2027,
      "2027-07-31" -> 2027,
      "2027-08-01" -> 2028,
      "2027-09-01" -> 2028
    ).foreach { case (paiva, valmistumisvuosi) =>
      val nykyhetki = LocalDate.parse(paiva)
      Assertions.assertEquals(valmistumisvuosi, KantaOperaatiot.arvioituValmistumisvuosi(nykyhetki), paiva)
      Assertions.assertEquals(Set(valmistumisvuosi.toString), kantaOperaatiot.haeVuodet(nykyhetki, false, oppilaitosOid, Some(Set(VUOSILUOKKA_9))), paiva)
      (2026 to 2029).foreach { vuosi =>
        val oppijat = kantaOperaatiot.haeLahtokoulunOppilaat(nykyhetki, false, oppilaitosOid, Some(vuosi), None, false, false, Set(VUOSILUOKKA_9))
        val luokat = kantaOperaatiot.haeLuokat(nykyhetki, false, oppilaitosOid, vuosi, Some(Set(VUOSILUOKKA_9)))
        if (vuosi == valmistumisvuosi) {
          Assertions.assertEquals(Set((henkiloOid, Some("9A"))), oppijat, s"$paiva / $vuosi")
          Assertions.assertEquals(Set("9A"), luokat, s"$paiva / $vuosi")
        } else {
          Assertions.assertTrue(oppijat.isEmpty, s"$paiva / $vuosi")
          Assertions.assertTrue(luokat.isEmpty, s"$paiva / $vuosi")
        }
      }
    }
  }

  @Test def testMuidenKeskeneraistenSuoritustenVuodetSailyvat(): Unit = {
    val henkiloOid = "1.2.246.562.24.99988877766"
    val oppilaitosOid = "1.2.246.562.10.95136889433"
    val versio = kantaOperaatiot.tallennaJarjestelmaVersio(henkiloOid, Lahdejarjestelma.KOSKI, Seq.empty, Seq.empty, Instant.now(), "1.2.3", Some(1)).get
    val tyypit = Set(LahtokouluTyyppi.VUOSILUOKKA_7, LahtokouluTyyppi.VUOSILUOKKA_8, TUVA)
    kantaOperaatiot.tallennaVersioonLiittyvatEntiteetit(versio, Set.empty, tyypit.toSeq.map { tyyppi =>
      Lahtokoulu(LocalDate.parse("2026-08-18"), None, oppilaitosOid, Some(2027), tyyppi.toString, KESKEN, None, tyyppi)
    }, ParserVersions.KOSKI)

    Seq(
      "2026-09-01" -> Set("2026", "2027"),
      "2027-03-01" -> Set("2027"),
      "2028-09-01" -> Set("2027", "2028")
    ).foreach { case (paiva, vuodet) =>
      val nykyhetki = LocalDate.parse(paiva)
      tyypit.foreach { tyyppi =>
        Assertions.assertEquals(vuodet, kantaOperaatiot.haeVuodet(nykyhetki, false, oppilaitosOid, Some(Set(tyyppi))), s"$paiva / $tyyppi")
      }
    }
  }

  @Test def testValmiinYsinValmistumisvuosiEiSiirrySyksylla(): Unit = {
    val henkiloOid = "1.2.246.562.24.99988877766"
    val oppilaitosOid = "1.2.246.562.10.95136889433"
    val versio = kantaOperaatiot.tallennaJarjestelmaVersio(henkiloOid, Lahdejarjestelma.KOSKI, Seq.empty, Seq.empty, Instant.now(), "1.2.3", Some(1)).get
    kantaOperaatiot.tallennaVersioonLiittyvatEntiteetit(versio, Set.empty, Seq(
      Lahtokoulu(LocalDate.parse("2026-08-18"), Some(LocalDate.parse("2027-05-31")), oppilaitosOid, Some(2027), "9A", VALMIS, None, VUOSILUOKKA_9)
    ), ParserVersions.KOSKI)
    val nykyhetki = LocalDate.parse("2027-09-01")
    Assertions.assertEquals(Set("2027"), kantaOperaatiot.haeVuodet(nykyhetki, false, oppilaitosOid, Some(Set(VUOSILUOKKA_9))))
    Assertions.assertEquals(Set((henkiloOid, Some("9A"))), kantaOperaatiot.haeLahtokoulunOppilaat(nykyhetki, false, oppilaitosOid, Some(2027), None, false, false, Set(VUOSILUOKKA_9)))
    Assertions.assertTrue(kantaOperaatiot.haeLahtokoulunOppilaat(nykyhetki, false, oppilaitosOid, Some(2028), None, false, false, Set(VUOSILUOKKA_9)).isEmpty)
  }

  @Test def testOhjattavuusrajausOnValinnainenJaKayttaaTarkastelupaivaa(): Unit = {
    val henkiloOid = "1.2.246.562.24.99988877766"
    val oppilaitosOid = "1.2.246.562.10.95136889433"
    val versio = kantaOperaatiot.tallennaJarjestelmaVersio(henkiloOid, Lahdejarjestelma.KOSKI, Seq.empty, Seq.empty, Instant.now(), "1.2.3", Some(1)).get
    kantaOperaatiot.tallennaVersioonLiittyvatEntiteetit(versio, Set.empty, Seq(
      Lahtokoulu(LocalDate.parse("2025-08-18"), Some(LocalDate.parse("2026-05-31")), oppilaitosOid, Some(2026), "9A", VALMIS, None, VUOSILUOKKA_9),
      Lahtokoulu(LocalDate.parse("2026-08-18"), None, oppilaitosOid, Some(2027), "9B", KESKEN, None, VUOSILUOKKA_9)
    ), ParserVersions.KOSKI)

    Seq(
      // 9A näkyy rajattuna vain 9B:n alkamista edeltävään päivään asti
      ("2026-08-17", true, true),
      ("2026-08-18", true, false),
      // 9B:n alkaminen katkaisee jälkitarkastelun jo ennen seuraavan vuoden tammikuun loppua
      ("2027-01-31", true, false),
      ("2027-02-01", true, false),
      // ilman ohjattavuusrajausta 9A näkyy aina
      ("2027-02-01", false, true)
    ).foreach { case (paiva, rajaaOhjattavuudenMukaan, valmisNakyy) =>
      val nykyhetki = LocalDate.parse(paiva)
      val vuodet = if (valmisNakyy) Set("2026", "2027") else Set("2027")
      val luokat = if (valmisNakyy) Set("9A") else Set.empty[String]
      val oppijat = if (valmisNakyy) Set((henkiloOid, Some("9A"))) else Set.empty[(String, Option[String])]
      Assertions.assertEquals(vuodet, kantaOperaatiot.haeVuodet(nykyhetki, rajaaOhjattavuudenMukaan, oppilaitosOid, Some(Set(VUOSILUOKKA_9))))
      Assertions.assertEquals(luokat, kantaOperaatiot.haeLuokat(nykyhetki, rajaaOhjattavuudenMukaan, oppilaitosOid, 2026, Some(Set(VUOSILUOKKA_9))))
      Assertions.assertEquals(oppijat, kantaOperaatiot.haeLahtokoulunOppilaat(nykyhetki, rajaaOhjattavuudenMukaan, oppilaitosOid, Some(2026), None, false, false, Set(VUOSILUOKKA_9)))
      Assertions.assertEquals(luokat.map(luokka => (henkiloOid, luokka)), kantaOperaatiot.haeHenkilotJaLuokat(nykyhetki, rajaaOhjattavuudenMukaan, oppilaitosOid, 2026, Some(Set(VUOSILUOKKA_9))))
    }
  }

  @Test def testHaeOhjattavatOppijatOppilaitosSiirto(): Unit =
    val henkiloNumero = "1.2.246.562.24.99988877766"
    val vanhaOppilaitosOid = "1.2.246.562.10.95136889433"
    val uusiOppilaitosOid = "1.2.246.562.10.95136889434"
    val valmistumisVuosi = 2025

    val versio = this.kantaOperaatiot.tallennaJarjestelmaVersio(henkiloNumero, Lahdejarjestelma.KOSKI, Seq.empty, Seq.empty, Instant.now(), "1.2.3", Some(1))
    this.kantaOperaatiot.tallennaVersioonLiittyvatEntiteetit(versio.get, Set.empty, Seq(
      // ensimmäinen suoritus päättyy koulun vaihtoon
      Lahtokoulu(LocalDate.parse("2024-08-18"), Some(LocalDate.parse("2024-10-01")), vanhaOppilaitosOid, Some(valmistumisVuosi), "9A", SuoritusTila.KESKEYTYNYT, None, LahtokouluTyyppi.VUOSILUOKKA_9),
      // jälkimmäinen suoritus alkaa kun ensimmäinen loppuu
      Lahtokoulu(LocalDate.parse("2024-10-01"), None, uusiOppilaitosOid, Some(valmistumisVuosi), "9B", SuoritusTila.KESKEN, None, LahtokouluTyyppi.VUOSILUOKKA_9)
    ), 1)

    // henkilö näkyy vanhan koulun listalla vielä uuden lähtökoulun alkamista edeltävänä päivänä
    Assertions.assertEquals(Set((henkiloNumero, Some("9A"))), this.kantaOperaatiot.haeLahtokoulunOppilaat(LocalDate.parse("2024-09-30"), true, vanhaOppilaitosOid, Some(valmistumisVuosi), None, false, false, Set(VUOSILUOKKA_9)))
    // mutta ei enää uuden lähtökoulun alkamispäivänä eikä sen jälkeen, vaikka seuraavan vuoden tammikuun loppu ei ole vielä mennyt
    Assertions.assertEquals(Set.empty, this.kantaOperaatiot.haeLahtokoulunOppilaat(LocalDate.parse("2024-10-01"), true, vanhaOppilaitosOid, Some(valmistumisVuosi), None, false, false, Set(VUOSILUOKKA_9)))
    Assertions.assertEquals(Set.empty, this.kantaOperaatiot.haeLahtokoulunOppilaat(LocalDate.parse("2024-12-01"), true, vanhaOppilaitosOid, Some(valmistumisVuosi), None, false, false, Set(VUOSILUOKKA_9)))
    // sama koskee rajaimia
    Assertions.assertEquals(Set(valmistumisVuosi.toString), this.kantaOperaatiot.haeVuodet(LocalDate.parse("2024-09-30"), true, vanhaOppilaitosOid, Some(Set(VUOSILUOKKA_9))))
    Assertions.assertEquals(Set.empty, this.kantaOperaatiot.haeVuodet(LocalDate.parse("2024-12-01"), true, vanhaOppilaitosOid, Some(Set(VUOSILUOKKA_9))))
    Assertions.assertEquals(Set("9A"), this.kantaOperaatiot.haeLuokat(LocalDate.parse("2024-09-30"), true, vanhaOppilaitosOid, valmistumisVuosi, Some(Set(VUOSILUOKKA_9))))
    Assertions.assertEquals(Set.empty, this.kantaOperaatiot.haeLuokat(LocalDate.parse("2024-12-01"), true, vanhaOppilaitosOid, valmistumisVuosi, Some(Set(VUOSILUOKKA_9))))
    // uuden koulun listalla henkilö näkyy
    Assertions.assertEquals(Set((henkiloNumero, Some("9B"))), this.kantaOperaatiot.haeLahtokoulunOppilaat(LocalDate.parse("2024-12-01"), true, uusiOppilaitosOid, Some(valmistumisVuosi), None, false, false, Set(VUOSILUOKKA_9)))

  @Test def testHaeOhjattavatOppijatSamatPaivamaaratOvatRinnakkaisia(): Unit =
    val henkiloNumero = "1.2.246.562.24.99988877766"
    val oppilaitosOid1 = "1.2.246.562.10.95136889433"
    val oppilaitosOid2 = "1.2.246.562.10.95136889434"

    val versio = this.kantaOperaatiot.tallennaJarjestelmaVersio(henkiloNumero, Lahdejarjestelma.KOSKI, Seq.empty, Seq.empty, Instant.now(), "1.2.3", Some(1))
    this.kantaOperaatiot.tallennaVersioonLiittyvatEntiteetit(versio.get, Set.empty, Seq(
      Lahtokoulu(LocalDate.parse("2024-08-18"), None, oppilaitosOid1, Some(2025), "9A", SuoritusTila.KESKEN, None, LahtokouluTyyppi.VUOSILUOKKA_9),
      Lahtokoulu(LocalDate.parse("2024-08-18"), None, oppilaitosOid2, Some(2025), "9B", SuoritusTila.KESKEN, None, LahtokouluTyyppi.VUOSILUOKKA_9)
    ), 1)

    // lähtökoulut joilla on sama alku- ja loppupäivä eivät katkaise toisiaan (vastaa KoskiUtil.luoTarkastusnakymanLahtokouluAuthorizations-päättelyä)
    Assertions.assertEquals(Set((henkiloNumero, Some("9A"))), this.kantaOperaatiot.haeLahtokoulunOppilaat(LocalDate.parse("2024-12-01"), true, oppilaitosOid1, Some(2025), None, false, false, Set(VUOSILUOKKA_9)))
    Assertions.assertEquals(Set((henkiloNumero, Some("9B"))), this.kantaOperaatiot.haeLahtokoulunOppilaat(LocalDate.parse("2024-12-01"), true, oppilaitosOid2, Some(2025), None, false, false, Set(VUOSILUOKKA_9)))

  @Test def testHaeOhjattavatOppijatLoppuEnnenAlkuaEiKatkaise(): Unit =
    val henkiloNumero = "1.2.246.562.24.99988877766"
    val tuvaOppilaitosOid = "1.2.246.562.10.95136889433"
    val syotettyOppilaitosOid = "1.2.246.562.10.95136889434"

    val koskiVersio = this.kantaOperaatiot.tallennaJarjestelmaVersio(henkiloNumero, Lahdejarjestelma.KOSKI, Seq.empty, Seq.empty, Instant.now(), "1.2.3", Some(1))
    this.kantaOperaatiot.tallennaVersioonLiittyvatEntiteetit(koskiVersio.get, Set.empty, Seq(
      Lahtokoulu(LocalDate.parse("2025-08-10"), None, tuvaOppilaitosOid, Some(2026), "TUVA", SuoritusTila.KESKEN, None, LahtokouluTyyppi.TUVA)
    ), 1)
    // käsin syötetty vanha oppimäärä: alkupäivä on syöttöpäivä ja loppupäivä aiempi vahvistuspäivä
    val syotettyVersio = this.kantaOperaatiot.tallennaJarjestelmaVersio(henkiloNumero, Lahdejarjestelma.SYOTETTY_PERUSOPETUS, Seq.empty, Seq.empty, Instant.now(), "SYOTETTY", None)
    this.kantaOperaatiot.tallennaVersioonLiittyvatEntiteetit(syotettyVersio.get, Set.empty, Seq(
      Lahtokoulu(LocalDate.parse("2025-10-01"), Some(LocalDate.parse("2020-06-01")), syotettyOppilaitosOid, Some(2025), "9A", SuoritusTila.VALMIS, None, LahtokouluTyyppi.VUOSILUOKKA_9)
    ), 1)

    // syötetty oppimäärä ei katkaise TUVA-koulun näkyvyyttä vaikka sen alkupäivä on myöhempi (vastaa KoskiUtil.luoTarkastusnakymanLahtokouluAuthorizations-päättelyä)
    Assertions.assertEquals(Set((henkiloNumero, Some("TUVA"))), this.kantaOperaatiot.haeLahtokoulunOppilaat(LocalDate.parse("2025-12-01"), true, tuvaOppilaitosOid, Some(2026), None, false, false, Set(TUVA)))
    Assertions.assertEquals(Set("TUVA"), this.kantaOperaatiot.haeLuokat(LocalDate.parse("2025-12-01"), true, tuvaOppilaitosOid, 2026, Some(Set(TUVA))))
    // eikä henkilö näy syötetyn oppimäärän koulun listalla koska jälkitarkastelu on päättynyt
    Assertions.assertEquals(Set.empty, this.kantaOperaatiot.haeLahtokoulunOppilaat(LocalDate.parse("2025-12-01"), true, syotettyOppilaitosOid, Some(2025), None, false, false, Set(VUOSILUOKKA_9)))

  @Test def testHaeOhjattavatOppijatSeuraavaLahtokouluEriTyyppia(): Unit =
    val henkiloNumero = "1.2.246.562.24.99988877766"
    val vanhaOppilaitosOid = "1.2.246.562.10.95136889433"
    val uusiOppilaitosOid = "1.2.246.562.10.95136889434"

    val versio = this.kantaOperaatiot.tallennaJarjestelmaVersio(henkiloNumero, Lahdejarjestelma.KOSKI, Seq.empty, Seq.empty, Instant.now(), "1.2.3", Some(1))
    this.kantaOperaatiot.tallennaVersioonLiittyvatEntiteetit(versio.get, Set.empty, Seq(
      Lahtokoulu(LocalDate.parse("2023-08-18"), Some(LocalDate.parse("2024-06-01")), vanhaOppilaitosOid, Some(2024), "9A", SuoritusTila.VALMIS, None, LahtokouluTyyppi.VUOSILUOKKA_9),
      Lahtokoulu(LocalDate.parse("2024-08-10"), None, uusiOppilaitosOid, Some(2025), "TUVA", SuoritusTila.KESKEN, None, LahtokouluTyyppi.TUVA)
    ), 1)

    // viimeisin lähtökoulu on ysiluokka kunnes TUVA alkaa, joten jälkitarkastelu on voimassa
    Assertions.assertEquals(Set((henkiloNumero, Some("9A"))), this.kantaOperaatiot.haeLahtokoulunOppilaat(LocalDate.parse("2024-08-09"), true, vanhaOppilaitosOid, Some(2024), None, false, false, Set(VUOSILUOKKA_9)))
    // katkaisu tehdään myös kun seuraava lähtökoulu on eri tyyppiä kuin mitä haetaan
    Assertions.assertEquals(Set.empty, this.kantaOperaatiot.haeLahtokoulunOppilaat(LocalDate.parse("2024-08-10"), true, vanhaOppilaitosOid, Some(2024), None, false, false, Set(VUOSILUOKKA_9)))

  @Test def testHaeOhjattavatOppijatSeuraavaHelmikuu(): Unit =
    val henkiloNumero = "1.2.246.562.24.99988877766"
    val vanhaOppilaitosOid = "1.2.246.562.10.95136889433"
    val uusiOppilaitosOid = "1.2.246.562.10.95136889434"
    val valmistumisVuosi = 2025

    val versio = this.kantaOperaatiot.tallennaJarjestelmaVersio(henkiloNumero, Lahdejarjestelma.KOSKI, Seq.empty, Seq.empty, Instant.now(), "1.2.3", Some(1))
    this.kantaOperaatiot.tallennaVersioonLiittyvatEntiteetit(versio.get, Set.empty, Seq(
      // ensimmäinen suoritus päättyy koulun vaihtoon
      Lahtokoulu(LocalDate.parse("2024-08-18"), Some(LocalDate.parse("2024-10-01")), vanhaOppilaitosOid, Some(valmistumisVuosi), "9A", SuoritusTila.KESKEYTYNYT, None, LahtokouluTyyppi.VUOSILUOKKA_9),
      // jälkimmäinen suoritus alkaa kun ensimmäinen loppuu
      Lahtokoulu(LocalDate.parse("2024-10-01"), None, uusiOppilaitosOid, Some(valmistumisVuosi), "9B", SuoritusTila.KESKEN, None, LahtokouluTyyppi.VUOSILUOKKA_9)
    ), 1)

    // helmikuussa henkilö ei enää näy vanhan koulun listalla
    Assertions.assertEquals(Set.empty, this.kantaOperaatiot.haeLahtokoulunOppilaat(LocalDate.parse("2025-02-01"), true, vanhaOppilaitosOid, Some(valmistumisVuosi), None, false, false, Set(VUOSILUOKKA_9)))
    // mutta uudella listalla näkyy
    Assertions.assertEquals(Set((henkiloNumero, Some("9B"))), this.kantaOperaatiot.haeLahtokoulunOppilaat(LocalDate.parse("2025-02-01"), true, uusiOppilaitosOid, Some(valmistumisVuosi), None, false, false, Set(VUOSILUOKKA_9)))

  @Test def testHaeOhjattavatOppijatEiPvmRajausta(): Unit =
    val henkiloNumero = "1.2.246.562.24.99988877766"
    val vanhaOppilaitosOid = "1.2.246.562.10.95136889433"
    val uusiOppilaitosOid = "1.2.246.562.10.95136889434"
    val valmistumisVuosi = 2025

    val versio = this.kantaOperaatiot.tallennaJarjestelmaVersio(henkiloNumero, Lahdejarjestelma.KOSKI, Seq.empty, Seq.empty, Instant.now(), "1.2.3", Some(1))
    this.kantaOperaatiot.tallennaVersioonLiittyvatEntiteetit(versio.get, Set.empty, Seq(
      // ensimmäinen suoritus päättyy koulun vaihtoon
      Lahtokoulu(LocalDate.parse("2024-08-18"), Some(LocalDate.parse("2024-10-01")), vanhaOppilaitosOid, Some(valmistumisVuosi), "9A", SuoritusTila.KESKEYTYNYT, None, LahtokouluTyyppi.VUOSILUOKKA_9),
      // jälkimmäinen suoritus alkaa kun ensimmäinen loppuu
      Lahtokoulu(LocalDate.parse("2024-10-01"), None, uusiOppilaitosOid, Some(valmistumisVuosi), "9B", SuoritusTila.KESKEN, None, LahtokouluTyyppi.VUOSILUOKKA_9)
    ), 1)

    // henkilö näkyy molemmilla listoilla koska ei tarkastella tiettyä ajanhetkeä, ja henkilö on ollut kummankin koulun tietyn valmistumisvuoden oppilas
    Assertions.assertEquals(Set((henkiloNumero, Some("9A"))), this.kantaOperaatiot.haeLahtokoulunOppilaat(NOW, false, vanhaOppilaitosOid, Some(valmistumisVuosi), None, false, false, Set(VUOSILUOKKA_9)))
    Assertions.assertEquals(Set((henkiloNumero, Some("9B"))), this.kantaOperaatiot.haeLahtokoulunOppilaat(NOW, false, uusiOppilaitosOid, Some(valmistumisVuosi), None, false, false, Set(VUOSILUOKKA_9)))

  @Test def testKeskenVipuPalauttaaVainYseja(): Unit = {
    val henkiloNumero1 = "1.2.246.562.24.99988877766"
    val henkiloNumero2 = "1.2.246.562.24.99988877767"
    val oppilaitosOid = "1.2.246.562.10.95136889433"
    val valmistumisVuosi = NOW.getYear
    val lastYearStart = NOW.minusYears(1).withMonth(8).withDayOfMonth(18)

    val versio1 = this.kantaOperaatiot.tallennaJarjestelmaVersio(henkiloNumero1, Lahdejarjestelma.KOSKI, Seq.empty, Seq.empty, Instant.now(), "1.2.3", Some(1))
    this.kantaOperaatiot.tallennaVersioonLiittyvatEntiteetit(versio1.get, Set.empty, Seq(
      Lahtokoulu(lastYearStart, None, oppilaitosOid, Some(valmistumisVuosi), "9A", SuoritusTila.KESKEN, None, LahtokouluTyyppi.VUOSILUOKKA_9)
    ), ParserVersions.KOSKI)

    val versio2 = this.kantaOperaatiot.tallennaJarjestelmaVersio(henkiloNumero2, Lahdejarjestelma.KOSKI, Seq.empty, Seq.empty, Instant.now(), "1.2.4", Some(1))
    this.kantaOperaatiot.tallennaVersioonLiittyvatEntiteetit(versio2.get, Set.empty, Seq(
      Lahtokoulu(lastYearStart, None, oppilaitosOid, Some(valmistumisVuosi), "TUVA", SuoritusTila.KESKEN, None, LahtokouluTyyppi.TUVA)
    ), ParserVersions.KOSKI)

    // Vipu päällä: vain ysi-kesken palautetaan
    Assertions.assertEquals(Set((henkiloNumero1, Some("9A"))), this.kantaOperaatiot.haeLahtokoulunOppilaat(NOW, true, oppilaitosOid, Some(valmistumisVuosi), None, true, false, Set(VUOSILUOKKA_9, TUVA)))
  }

  @Test def testKeskenVipuEiPalautaValmiitaYseja(): Unit = {
    val henkiloNumero = "1.2.246.562.24.99988877766"
    val oppilaitosOid = "1.2.246.562.10.95136889433"
    val valmistumisVuosi = NOW.getYear
    val lastYearStart = NOW.minusYears(1).withMonth(8).withDayOfMonth(18)

    val versio = this.kantaOperaatiot.tallennaJarjestelmaVersio(henkiloNumero, Lahdejarjestelma.KOSKI, Seq.empty, Seq.empty, Instant.now(), "1.2.3", Some(1))
    this.kantaOperaatiot.tallennaVersioonLiittyvatEntiteetit(versio.get, Set.empty, Seq(
      Lahtokoulu(lastYearStart, Some(NOW.withMonth(5).withDayOfMonth(31)), oppilaitosOid, Some(valmistumisVuosi), "9A", SuoritusTila.VALMIS, None, LahtokouluTyyppi.VUOSILUOKKA_9)
    ), ParserVersions.KOSKI)

    // Vipu päällä: valmista ysiä ei palauteta
    Assertions.assertEquals(Set.empty, this.kantaOperaatiot.haeLahtokoulunOppilaat(NOW, true, oppilaitosOid, Some(valmistumisVuosi), None, true, false, Set(VUOSILUOKKA_9)))
  }

  @Test def testArvosanaPuuttuuVipuPalauttaaVainValmiitaYseja(): Unit = {
    val henkiloNumero1 = "1.2.246.562.24.99988877766"
    val henkiloNumero2 = "1.2.246.562.24.99988877767"
    val henkiloNumero3 = "1.2.246.562.24.99988877768"
    val oppilaitosOid = "1.2.246.562.10.95136889433"
    val valmistumisVuosi = NOW.getYear
    val lastYearStart = NOW.minusYears(1).withMonth(8).withDayOfMonth(18)

    val versio1 = this.kantaOperaatiot.tallennaJarjestelmaVersio(henkiloNumero1, Lahdejarjestelma.KOSKI, Seq.empty, Seq.empty, Instant.now(), "1.2.3", Some(1))
    this.kantaOperaatiot.tallennaVersioonLiittyvatEntiteetit(versio1.get, Set.empty, Seq(
      Lahtokoulu(lastYearStart, None, oppilaitosOid, Some(valmistumisVuosi), "9A", SuoritusTila.VALMIS, Some(true), LahtokouluTyyppi.VUOSILUOKKA_9)
    ), ParserVersions.KOSKI)

    val versio2 = this.kantaOperaatiot.tallennaJarjestelmaVersio(henkiloNumero2, Lahdejarjestelma.KOSKI, Seq.empty, Seq.empty, Instant.now(), "1.2.3", Some(1))
    this.kantaOperaatiot.tallennaVersioonLiittyvatEntiteetit(versio2.get, Set.empty, Seq(
      Lahtokoulu(lastYearStart, None, oppilaitosOid, Some(valmistumisVuosi), "9A", SuoritusTila.KESKEN, Some(true), LahtokouluTyyppi.VUOSILUOKKA_9)
    ), ParserVersions.KOSKI)

    val versio3 = this.kantaOperaatiot.tallennaJarjestelmaVersio(henkiloNumero3, Lahdejarjestelma.KOSKI, Seq.empty, Seq.empty, Instant.now(), "1.2.4", Some(1))
    this.kantaOperaatiot.tallennaVersioonLiittyvatEntiteetit(versio3.get, Set.empty, Seq(
      Lahtokoulu(lastYearStart, None, oppilaitosOid, Some(valmistumisVuosi), "TUVA", SuoritusTila.KESKEN, Some(true), LahtokouluTyyppi.TUVA)
    ), ParserVersions.KOSKI)

    // Vipu päällä: vain valmis ysi jolta arvosana puuttuu palautetaan
    Assertions.assertEquals(Set((henkiloNumero1, Some("9A"))), this.kantaOperaatiot.haeLahtokoulunOppilaat(NOW, true, oppilaitosOid, Some(valmistumisVuosi), None, false, true, Set(VUOSILUOKKA_9, TUVA)))
  }

  @Test def testArvosanaPuuttuuVipuEiPalautaKunArvosanaEiPuutu(): Unit = {
    val henkiloNumero = "1.2.246.562.24.99988877766"
    val oppilaitosOid = "1.2.246.562.10.95136889433"
    val valmistumisVuosi = NOW.getYear
    val lastYearStart = NOW.minusYears(1).withMonth(8).withDayOfMonth(18)

    val versio = this.kantaOperaatiot.tallennaJarjestelmaVersio(henkiloNumero, Lahdejarjestelma.KOSKI, Seq.empty, Seq.empty, Instant.now(), "1.2.3", Some(1))
    this.kantaOperaatiot.tallennaVersioonLiittyvatEntiteetit(versio.get, Set.empty, Seq(
      Lahtokoulu(lastYearStart, None, oppilaitosOid, Some(valmistumisVuosi), "9A", SuoritusTila.KESKEN, None, LahtokouluTyyppi.VUOSILUOKKA_9)
    ), ParserVersions.KOSKI)

    // Vipu päällä: arvosana ei puutu, joten ei palauteta
    Assertions.assertEquals(Set.empty, this.kantaOperaatiot.haeLahtokoulunOppilaat(NOW, true, oppilaitosOid, Some(valmistumisVuosi), None, false, true, Set(VUOSILUOKKA_9)))
  }

  @Test def haeLahtokoulutRoundTrip(): Unit = {
    val henkiloNumero = "1.2.246.562.24.99988877766"
    val oppilaitosOid = "1.2.246.562.10.95136889433"
    val valmistumisVuosi = 2025

    // tallennetaan versiot ja lähtökoulut
    val versio = this.kantaOperaatiot.tallennaJarjestelmaVersio(henkiloNumero, Lahdejarjestelma.KOSKI, Seq.empty, Seq.empty, Instant.now(), "1.2.3", Some(1))
    val lahtokoulu = Lahtokoulu(LocalDate.parse("2024-08-18"), Some(LocalDate.parse("2024-10-01")), "1.2.246.562.10.95136889433", Some(2025), "9A", SuoritusTila.KESKEYTYNYT, None, LahtokouluTyyppi.VUOSILUOKKA_9)
    this.kantaOperaatiot.tallennaVersioonLiittyvatEntiteetit(versio.get, Set.empty, Seq(lahtokoulu), ParserVersions.KOSKI)

    // luettu vastaa tallennettua
    Assertions.assertEquals(Set(lahtokoulu), kantaOperaatiot.haeLahtokoulut(Set(henkiloNumero)))
  }

  @Test def haeLahtokoulutPerHenkilö(): Unit = {
    val henkiloNumero1 = "1.2.246.562.24.99988877766"
    val henkiloNumero2 = "1.2.246.562.24.99988877767"
    val oppilaitosOid1 = "1.2.246.562.10.95136889433"
    val uusiOppilaitosOid = "1.2.246.562.10.95136889434"
    val valmistumisVuosi = 2025

    // tallennetaan versiot ja lähtökoulut
    val versio1 = this.kantaOperaatiot.tallennaJarjestelmaVersio(henkiloNumero1, Lahdejarjestelma.KOSKI, Seq.empty, Seq.empty, Instant.now(), "1.2.3", Some(1))
    val versio2 = this.kantaOperaatiot.tallennaJarjestelmaVersio(henkiloNumero2, Lahdejarjestelma.KOSKI, Seq.empty, Seq.empty, Instant.now(), "1.2.3", Some(1))
    val lahtokoulu1 = Lahtokoulu(LocalDate.parse("2024-08-18"), Some(LocalDate.parse("2024-10-01")), "1.2.246.562.10.95136889433", Some(2025), "9A", SuoritusTila.KESKEYTYNYT, None, LahtokouluTyyppi.VUOSILUOKKA_9)
    val lahtokoulu2 = Lahtokoulu(LocalDate.parse("2024-10-01"), None, "1.2.246.562.10.95136889434", Some(2025), "9B", SuoritusTila.KESKEN, None, LahtokouluTyyppi.VUOSILUOKKA_9)
    this.kantaOperaatiot.tallennaVersioonLiittyvatEntiteetit(versio1.get, Set.empty, Seq(lahtokoulu1), ParserVersions.KOSKI)
    this.kantaOperaatiot.tallennaVersioonLiittyvatEntiteetit(versio2.get, Set.empty, Seq(lahtokoulu2), ParserVersions.KOSKI)

    // luettu vastaa tallennettua
    Assertions.assertEquals(Set(lahtokoulu1), kantaOperaatiot.haeLahtokoulut(Set(henkiloNumero1)))
    Assertions.assertEquals(Set(lahtokoulu2), kantaOperaatiot.haeLahtokoulut(Set(henkiloNumero2)))
    Assertions.assertEquals(Set(lahtokoulu1, lahtokoulu2), kantaOperaatiot.haeLahtokoulut(Set(henkiloNumero1, henkiloNumero2)))
  }

  @Test def haeLahtokoulutVainViimeisimmaltaVersiolta(): Unit = {
    val henkiloNumero = "1.2.246.562.24.99988877766"
    val oppilaitosOid1 = "1.2.246.562.10.95136889433"
    val uusiOppilaitos2 = "1.2.246.562.10.95136889434"
    val valmistumisVuosi = 2025

    // tallennetaan ensimmäinen versio, lähtökoulu täsmää
    val versio1 = this.kantaOperaatiot.tallennaJarjestelmaVersio(henkiloNumero, Lahdejarjestelma.KOSKI, Seq("{\"avain\": \"arvo1\"}"), Seq.empty, Instant.now(), "1.2.3", Some(1))
    val lahtokoulu1 = Lahtokoulu(LocalDate.parse("2024-08-18"), Some(LocalDate.parse("2024-10-01")), "1.2.246.562.10.95136889433", Some(2025), "9A", SuoritusTila.KESKEYTYNYT, None, LahtokouluTyyppi.VUOSILUOKKA_9)
    this.kantaOperaatiot.tallennaVersioonLiittyvatEntiteetit(versio1.get, Set.empty, Seq(lahtokoulu1), ParserVersions.KOSKI)
    Assertions.assertEquals(Set(lahtokoulu1), kantaOperaatiot.haeLahtokoulut(Set(henkiloNumero)))

    // tallennetaan toinen versio, lähtökoulu muuttuu
    val versio2 = this.kantaOperaatiot.tallennaJarjestelmaVersio(henkiloNumero, Lahdejarjestelma.KOSKI, Seq("{\"avain\": \"arvo2\"}"), Seq.empty, Instant.now(), "1.2.3", Some(2))
    val lahtokoulu2 = Lahtokoulu(LocalDate.parse("2024-10-01"), None, "1.2.246.562.10.95136889434", Some(2025), "9B", SuoritusTila.KESKEN, None, LahtokouluTyyppi.VUOSILUOKKA_9)
    this.kantaOperaatiot.tallennaVersioonLiittyvatEntiteetit(versio2.get, Set.empty, Seq(lahtokoulu2), ParserVersions.KOSKI)
    Assertions.assertEquals(Set(lahtokoulu2), kantaOperaatiot.haeLahtokoulut(Set(henkiloNumero)))

    // vanhan version parserointi uudelleen ei muuta lähtökouluja
    this.kantaOperaatiot.tallennaVersioonLiittyvatEntiteetit(versio1.get, Set.empty, Seq(lahtokoulu1), ParserVersions.KOSKI)
    Assertions.assertEquals(Set(lahtokoulu2), kantaOperaatiot.haeLahtokoulut(Set(henkiloNumero)))
  }

  /**
   * Testataan että eri lähteistä (lahdetunniste) tulevat lähtökoulut eivät vaikuta toisiinsa.
   * Kun tallennetaan uusi versio yhdestä lähteestä, toisen lähteen lähtökoulut säilyvät.
   * Käytetään samaa LahdeJarjestelmaa mutta eri lahdetunnistetta.
   */
  @Test def testLahtokoulutEriLahdeTunnisteillaSailyvat(): Unit =
    val henkiloNumero = "1.2.246.562.24.99988877766"
    val oppilaitosOid = "1.2.246.562.10.95136889433"
    val oo1 = "1.2.3"
    val oo2 = "2.3.4"

    // Tallennetaan opiskeluoikeuden 1 lähtökoulut
    val versioA = this.kantaOperaatiot.tallennaJarjestelmaVersio(henkiloNumero, Lahdejarjestelma.KOSKI, Seq("{\"avain\": \"arvo\"}"), Seq.empty, Instant.now(), oo1, Some(1)).get
    val oo1Lahtokoulu = Lahtokoulu(LocalDate.parse("2024-08-18"), Some(LocalDate.parse("2025-06-01")), oppilaitosOid, Some(2025), "9A", SuoritusTila.VALMIS, None, LahtokouluTyyppi.VUOSILUOKKA_9)
    this.kantaOperaatiot.tallennaVersioonLiittyvatEntiteetit(versioA, Set.empty, Seq(oo1Lahtokoulu), ParserVersions.KOSKI)

    // Tallennetaan opiskeluoikeuden 2 lähtökoulut
    val versioB = this.kantaOperaatiot.tallennaJarjestelmaVersio(henkiloNumero, Lahdejarjestelma.KOSKI, Seq("{\"avain\": \"arvo\"}"), Seq.empty, Instant.now(), oo2, Some(1)).get
    val oo2Lahtokoulu = Lahtokoulu(LocalDate.parse("2025-08-01"), None, oppilaitosOid, Some(2026), "9D", SuoritusTila.KESKEN, None, LahtokouluTyyppi.TELMA)
    this.kantaOperaatiot.tallennaVersioonLiittyvatEntiteetit(versioB, Set.empty, Seq(oo2Lahtokoulu), ParserVersions.KOSKI)

    // Molemmat lähtökoulut pitäisi löytyä
    Assertions.assertEquals(Set(oo1Lahtokoulu, oo2Lahtokoulu), kantaOperaatiot.haeLahtokoulut(Set(henkiloNumero)))

    // Päivitetään lähteen A versio uudella lähtökoululla
    val versioA2 = this.kantaOperaatiot.tallennaJarjestelmaVersio(henkiloNumero, Lahdejarjestelma.KOSKI, Seq("{\"avain\": \"uusi arvo\"}"), Seq.empty, Instant.now(), oo1, Some(2)).get
    val oo1Lahtokoulu2 = Lahtokoulu(LocalDate.parse("2024-08-18"), Some(LocalDate.parse("2025-06-01")), oppilaitosOid, Some(2025), "9B", SuoritusTila.VALMIS, None, LahtokouluTyyppi.VUOSILUOKKA_9)
    this.kantaOperaatiot.tallennaVersioonLiittyvatEntiteetit(versioA2, Set.empty, Seq(oo1Lahtokoulu2), ParserVersions.KOSKI)

    // Lähteen B lähtökoulu pitäisi edelleen löytyä, lähteen A lähtökoulu pitäisi olla päivittynyt
    val lahtokoulut = kantaOperaatiot.haeLahtokoulut(Set(henkiloNumero))
    Assertions.assertEquals(Set(oo1Lahtokoulu2, oo2Lahtokoulu), lahtokoulut, "oo2 lähtökoulu hävisi kun oo1 päivitettiin")

  @Test def testYliajoRoundtrip(): Unit = {
    val personOid = "1.2.246.562.24.12345678901"
    val hakuOid = "1.2.246.562.29.98765432109"
    val virkailijaOid = "1.2.246.562.24.11223344556"
    val luotu = Instant.now

    val avainArvoYliajo = AvainArvoYliajo(
      avain = "perusopetuksen_kieli",
      arvo = Some("FI"),
      henkiloOid = personOid,
      hakuOid = hakuOid,
      virkailijaOid = virkailijaOid,
      selite = "Testiyliajon selite"
    )

    //Save and fetch
    this.kantaOperaatiot.tallennaYliajot(Seq(avainArvoYliajo))
    val haetutYliajot = this.kantaOperaatiot.haeHenkilonYliajot(personOid, hakuOid)

    // Verify results
    Assertions.assertEquals(1, haetutYliajot.size)
    Assertions.assertEquals(avainArvoYliajo.avain, haetutYliajot.head.avain)
    Assertions.assertEquals(avainArvoYliajo.arvo, haetutYliajot.head.arvo)
    Assertions.assertEquals(avainArvoYliajo.henkiloOid, haetutYliajot.head.henkiloOid)
    Assertions.assertEquals(avainArvoYliajo.hakuOid, haetutYliajot.head.hakuOid)
    Assertions.assertEquals(avainArvoYliajo.virkailijaOid, haetutYliajot.head.virkailijaOid)
    Assertions.assertEquals(avainArvoYliajo.selite, haetutYliajot.head.selite)
  }

  @Test def testYliajoVersiointi(): Unit = {
    val personOid = "1.2.246.562.24.12345678901"
    val hakuOid = "1.2.246.562.29.98765432109"
    val virkailijaOid = "1.2.246.562.24.11223344556"
    val avain = "peruskoulu_suoritusvuosi"

    //Create first override
    val yliajo1 = AvainArvoYliajo(
      avain = avain,
      arvo = Some("2022"),
      henkiloOid = personOid,
      hakuOid = hakuOid,
      virkailijaOid = virkailijaOid,
      selite = "Ensimmäinen yliajo"
    )

    // Save first override
    this.kantaOperaatiot.tallennaYliajot(Seq(yliajo1))

    // Verify it's saved correctly
    val haetutYliajot1 = this.kantaOperaatiot.haeHenkilonYliajot(personOid, hakuOid)
    Assertions.assertEquals(1, haetutYliajot1.size)
    Assertions.assertEquals(Some("2022"), haetutYliajot1.head.arvo)

    // Create second override for the same key
    val yliajo2 = AvainArvoYliajo(
      avain = avain,
      arvo = Some("2023"),
      henkiloOid = personOid,
      hakuOid = hakuOid,
      virkailijaOid = virkailijaOid,
      selite = "Toinen yliajo"
    )

    // Save second override
    this.kantaOperaatiot.tallennaYliajot(Seq(yliajo2))

    // Verify only the second override is active
    val haetutYliajot2 = this.kantaOperaatiot.haeHenkilonYliajot(personOid, hakuOid)
    Assertions.assertEquals(1, haetutYliajot2.size)
    Assertions.assertEquals(Some("2023"), haetutYliajot2.head.arvo)
    Assertions.assertEquals("Toinen yliajo", haetutYliajot2.head.selite)
  }

  @Test def testMultipleYliajosForDifferentKeys(): Unit = {
    val personOid = "1.2.246.562.24.12345678901"
    val hakuOid = "1.2.246.562.29.98765432109"
    val virkailijaOid = "1.2.246.562.24.11223344556"

    // Create overrides for different keys
    val yliajo1 = AvainArvoYliajo(
      avain = "perusopetuksen_kieli",
      arvo = Some("SV"),
      henkiloOid = personOid,
      hakuOid = hakuOid,
      virkailijaOid = virkailijaOid,
      selite = "Kieliyliajo"
    )

    val yliajo2 = AvainArvoYliajo(
      avain = "perustutkinto_suoritettu",
      arvo = Some("true"),
      henkiloOid = personOid,
      hakuOid = hakuOid,
      virkailijaOid = virkailijaOid,
      selite = "Suoritusyliajo"
    )

    // Save both overrides
    this.kantaOperaatiot.tallennaYliajot(Seq(yliajo1, yliajo2))

    val haetutYliajot = this.kantaOperaatiot.haeHenkilonYliajot(personOid, hakuOid)
    Assertions.assertEquals(2, haetutYliajot.size)

    val yliajoMap = haetutYliajot.map(y => y.avain -> y).toMap

    //Verify avain, arvo and selite for both overrides
    Assertions.assertTrue(yliajoMap.contains("perusopetuksen_kieli"))
    Assertions.assertEquals(Some("SV"), yliajoMap("perusopetuksen_kieli").arvo)
    Assertions.assertEquals("Kieliyliajo", yliajoMap("perusopetuksen_kieli").selite)

    Assertions.assertTrue(yliajoMap.contains("perustutkinto_suoritettu"))
    Assertions.assertEquals(Some("true"), yliajoMap("perustutkinto_suoritettu").arvo)
    Assertions.assertEquals("Suoritusyliajo", yliajoMap("perustutkinto_suoritettu").selite)
  }

  @Test def testYliajotForDifferentPersons(): Unit = {
    val personOid1 = "1.2.246.562.24.12345678901"
    val personOid2 = "1.2.246.562.24.98765432109"
    val hakuOid = "1.2.246.562.29.98765432109"
    val virkailijaOid = "1.2.246.562.24.11223344556"
    val avain = "perusopetuksen_kieli"

    // Create overrides for different persons
    val yliajo1 = AvainArvoYliajo(
      avain = avain,
      arvo = Some("FI"),
      henkiloOid = personOid1,
      hakuOid = hakuOid,
      virkailijaOid = virkailijaOid,
      selite = "Henkilö 1 yliajo"
    )

    val yliajo2 = AvainArvoYliajo(
      avain = avain,
      arvo = Some("SV"),
      henkiloOid = personOid2,
      hakuOid = hakuOid,
      virkailijaOid = virkailijaOid,
      selite = "Henkilö 2 yliajo"
    )

    // Save both overrides
    this.kantaOperaatiot.tallennaYliajot(Seq(yliajo1, yliajo2))

    // Fetch overrides for person 1
    val haetutYliajot1 = this.kantaOperaatiot.haeHenkilonYliajot(personOid1, hakuOid)
    Assertions.assertEquals(1, haetutYliajot1.size)
    Assertions.assertEquals(Some("FI"), haetutYliajot1.head.arvo)
    Assertions.assertEquals("Henkilö 1 yliajo", haetutYliajot1.head.selite)

    // Fetch overrides for person 2
    val haetutYliajot2 = this.kantaOperaatiot.haeHenkilonYliajot(personOid2, hakuOid)
    Assertions.assertEquals(1, haetutYliajot2.size)
    Assertions.assertEquals(Some("SV"), haetutYliajot2.head.arvo)
    Assertions.assertEquals("Henkilö 2 yliajo", haetutYliajot2.head.selite)
  }

  @Test def testYliajotForDifferentHakus(): Unit = {
    val personOid = "1.2.246.562.24.12345678901"
    val hakuOid1 = "1.2.246.562.29.11111111111"
    val hakuOid2 = "1.2.246.562.29.22222222222"
    val virkailijaOid = "1.2.246.562.24.11223344556"
    val avain = "perusopetuksen_kieli"

    val yliajo1 = AvainArvoYliajo(
      avain = avain,
      arvo = Some("FI"),
      henkiloOid = personOid,
      hakuOid = hakuOid1,
      virkailijaOid = virkailijaOid,
      selite = "Haku 1 yliajo"
    )

    val yliajo2 = AvainArvoYliajo(
      avain = avain,
      arvo = Some("SV"),
      henkiloOid = personOid,
      hakuOid = hakuOid2,
      virkailijaOid = virkailijaOid,
      selite = "Haku 2 yliajo"
    )

    // Save both overrides
    this.kantaOperaatiot.tallennaYliajot(Seq(yliajo1, yliajo2))

    // Check haku 1
    val haetutYliajot1 = this.kantaOperaatiot.haeHenkilonYliajot(personOid, hakuOid1)
    Assertions.assertEquals(1, haetutYliajot1.size)
    Assertions.assertEquals(Some("FI"), haetutYliajot1.head.arvo)
    Assertions.assertEquals("Haku 1 yliajo", haetutYliajot1.head.selite)

    // Check haku 2
    val haetutYliajot2 = this.kantaOperaatiot.haeHenkilonYliajot(personOid, hakuOid2)
    Assertions.assertEquals(1, haetutYliajot2.size)
    Assertions.assertEquals(Some("SV"), haetutYliajot2.head.arvo)
    Assertions.assertEquals("Haku 2 yliajo", haetutYliajot2.head.selite)
  }

  @Test def testYliajonPoisto(): Unit = {
    val personOid = "1.2.246.562.24.12345678901"
    val hakuOid1 = "1.2.246.562.29.11111111111"
    val hakuOid2 = "1.2.246.562.29.22222222222"
    val virkailijaOid = "1.2.246.562.24.11223344556"
    val avain = "perusopetuksen_kieli"

    val yliajo1 = AvainArvoYliajo(
      avain = avain,
      arvo = Some("FI"),
      henkiloOid = personOid,
      hakuOid = hakuOid1,
      virkailijaOid = virkailijaOid,
      selite = "Haku 1 yliajo"
    )

    val yliajo2 = AvainArvoYliajo(
      avain = avain,
      arvo = Some("SV"),
      henkiloOid = personOid,
      hakuOid = hakuOid2,
      virkailijaOid = virkailijaOid,
      selite = "Haku 2 yliajo"
    )

    this.kantaOperaatiot.tallennaYliajot(Seq(yliajo1, yliajo2))

    // Tarkistetaan haun 1 yliajo
    val haetutYliajot1 = this.kantaOperaatiot.haeHenkilonYliajot(personOid, hakuOid1)
    Assertions.assertEquals(1, haetutYliajot1.size)
    Assertions.assertEquals(Some("FI"), haetutYliajot1.head.arvo)
    Assertions.assertEquals("Haku 1 yliajo", haetutYliajot1.head.selite)

    // Tarkistetaan haun 2 yliajo
    val haetutYliajot2 = this.kantaOperaatiot.haeHenkilonYliajot(personOid, hakuOid2)
    Assertions.assertEquals(1, haetutYliajot2.size)
    Assertions.assertEquals(Some("SV"), haetutYliajot2.head.arvo)
    Assertions.assertEquals("Haku 2 yliajo", haetutYliajot2.head.selite)

    // Poistetaan yliajo haulta 2
    this.kantaOperaatiot.poistaYliajo(personOid, hakuOid2, avain, virkailijaOid, "ei huvita enää yliajaa")

    // Tarkistetaan että haun 1 yliajo edelleen voimassa
    val haetutYliajot1After = this.kantaOperaatiot.haeHenkilonYliajot(personOid, hakuOid1)
    Assertions.assertEquals(1, haetutYliajot1After.size)
    Assertions.assertEquals(Some("FI"), haetutYliajot1After.head.arvo)
    Assertions.assertEquals("Haku 1 yliajo", haetutYliajot1After.head.selite)

    // Tarkistetaan että haulle 2 ei enää yliajoa
    val haetutYliajot2After = this.kantaOperaatiot.haeHenkilonYliajot(personOid, hakuOid2)
    Assertions.assertEquals(None, haetutYliajot2After.head.arvo)
  }

  @Test def testHaeYliajoMuutokset(): Unit = {
    val personOid = "1.2.246.562.24.12345678901"
    val hakuOid = "1.2.246.562.29.98765432109"
    val virkailijaOid = "1.2.246.562.24.11223344556"
    val avain = "perusopetuksen_kieli"
    val luomisHetki = Instant.ofEpochMilli((Instant.now.minusSeconds(1).toEpochMilli/1000)*1000)
    val poistoHetki = Instant.ofEpochMilli((Instant.now.toEpochMilli/1000)*1000)
    val luomisselite = "haluan yliajaa"
    val poistoselite = "ei huvita enää yliajaa"

    this.kantaOperaatiot.tallennaYliajot(Seq(AvainArvoYliajo(
      avain = avain,
      arvo = Some("FI"),
      henkiloOid = personOid,
      hakuOid = hakuOid,
      virkailijaOid = virkailijaOid,
      selite = luomisselite
    )), luomisHetki)
    this.kantaOperaatiot.poistaYliajo(personOid, hakuOid, avain, virkailijaOid, poistoselite, poistoHetki)

    Assertions.assertEquals(Seq(
      AvainArvoYliajoMuutos(None, poistoHetki, virkailijaOid, poistoselite),
      AvainArvoYliajoMuutos(Some("FI"), luomisHetki, virkailijaOid, luomisselite)
    ), this.kantaOperaatiot.haeYliajoMuutokset(personOid, hakuOid, avain))
  }

  @Test def testHarkinnanvaraisuusYliajoRoundtrip(): Unit = {
    val hakemusOid = "1.2.246.562.11.01000000000000023251"
    val hakukohdeOid = "1.2.246.562.20.00000000000000044758"
    val virkailijaOid = "1.2.246.562.24.11223344556"
    val luotu = Instant.now

    val harkinnanvaraisuusYliajo = HarkinnanvaraisuusYliajo(
      hakemusOid = hakemusOid,
      hakukohdeOid = hakukohdeOid,
      harkinnanvaraisuudenSyy = Some(HarkinnanvaraisuudenSyy.ATARU_OPPIMISVAIKEUDET),
      virkailijaOid = virkailijaOid,
      selite = "yliajettu"
    )

    //Save and fetch
    this.kantaOperaatiot.tallennaHarkinnanvaraisuusYliajot(Seq(harkinnanvaraisuusYliajo))
    val haetutYliajot = this.kantaOperaatiot.haeHakemuksenHarkinnanvaraisuusYliajot(hakemusOid)

    // Verify results
    Assertions.assertEquals(1, haetutYliajot.size)
    Assertions.assertEquals(harkinnanvaraisuusYliajo.hakemusOid, haetutYliajot.head.hakemusOid)
    Assertions.assertEquals(harkinnanvaraisuusYliajo.hakukohdeOid, haetutYliajot.head.hakukohdeOid)
    Assertions.assertEquals(harkinnanvaraisuusYliajo.harkinnanvaraisuudenSyy, haetutYliajot.head.harkinnanvaraisuudenSyy)
    Assertions.assertEquals(harkinnanvaraisuusYliajo.selite, haetutYliajot.head.selite)
    Assertions.assertEquals(harkinnanvaraisuusYliajo.virkailijaOid, haetutYliajot.head.virkailijaOid)
  }

  @Test def testHarkinnanvaraisuusYliajonPoisto(): Unit = {
    val hakemusOid = "1.2.246.562.11.01000000000000023251"
    val hakukohdeOid1 = "1.2.246.562.20.00000000000000044758"
    val hakukohdeOid2 = "1.2.246.562.20.00000000000000044759"
    val virkailijaOid = "1.2.246.562.24.11223344556"

    val yliajo1 = HarkinnanvaraisuusYliajo(
      hakemusOid = hakemusOid,
      hakukohdeOid = hakukohdeOid1,
      harkinnanvaraisuudenSyy = Some(HarkinnanvaraisuudenSyy.ATARU_OPPIMISVAIKEUDET),
      virkailijaOid = virkailijaOid,
      selite = "yliajettu1"
    )

    val yliajo2 = HarkinnanvaraisuusYliajo(
      hakemusOid = hakemusOid,
      hakukohdeOid = hakukohdeOid2,
      harkinnanvaraisuudenSyy = Some(HarkinnanvaraisuudenSyy.SURE_EI_PAATTOTODISTUSTA),
      virkailijaOid = virkailijaOid,
      selite = "yliajettu2"
    )

    this.kantaOperaatiot.tallennaHarkinnanvaraisuusYliajot(Seq(yliajo1, yliajo2))

    val haetutYliajot = this.kantaOperaatiot.haeHakemuksenHarkinnanvaraisuusYliajot(hakemusOid)
    Assertions.assertEquals(2, haetutYliajot.size)

    // Tarkistetaan hakukohteen 1 yliajo
    var hakukohteen1Yliajo = haetutYliajot.find(_.hakukohdeOid == hakukohdeOid1).get
    Assertions.assertEquals(hakemusOid, hakukohteen1Yliajo.hakemusOid)
    Assertions.assertEquals(hakukohdeOid1, hakukohteen1Yliajo.hakukohdeOid)
    Assertions.assertEquals(HarkinnanvaraisuudenSyy.ATARU_OPPIMISVAIKEUDET, hakukohteen1Yliajo.harkinnanvaraisuudenSyy.get)
    Assertions.assertEquals("yliajettu1", hakukohteen1Yliajo.selite)

    // Tarkistetaan hakukohteen 2 yliajo
    var hakukohteen2Yliajo = haetutYliajot.find(_.hakukohdeOid == hakukohdeOid2).get
    Assertions.assertEquals(hakemusOid, hakukohteen2Yliajo.hakemusOid)
    Assertions.assertEquals(hakukohdeOid2, hakukohteen2Yliajo.hakukohdeOid)
    Assertions.assertEquals(HarkinnanvaraisuudenSyy.SURE_EI_PAATTOTODISTUSTA, hakukohteen2Yliajo.harkinnanvaraisuudenSyy.get)
    Assertions.assertEquals("yliajettu2", hakukohteen2Yliajo.selite)

    // Poistetaan yliajo hakukohteelta 2
    this.kantaOperaatiot.poistaHarkinnanvaraisuusYliajo(hakemusOid, hakukohdeOid2, virkailijaOid, "ei huvita enää yliajaa")

    // Tarkistetaan että vain hakukohteen 1 yliajo edelleen voimassa
    val haetutYliajotAfter = this.kantaOperaatiot.haeHakemuksenHarkinnanvaraisuusYliajot(hakemusOid)
    Assertions.assertEquals(1, haetutYliajotAfter.size)
    hakukohteen1Yliajo = haetutYliajotAfter.head
    Assertions.assertEquals(hakemusOid, hakukohteen1Yliajo.hakemusOid)
    Assertions.assertEquals(hakukohdeOid1, hakukohteen1Yliajo.hakukohdeOid)
    Assertions.assertEquals(HarkinnanvaraisuudenSyy.ATARU_OPPIMISVAIKEUDET, hakukohteen1Yliajo.harkinnanvaraisuudenSyy.get)
    Assertions.assertEquals("yliajettu1", hakukohteen1Yliajo.selite)
  }

  @Test def testCasMapping(): Unit = {
    val CAS_SESSION_ID = "cas-session-id"
    val SPRING_SESSION_ID = "tomcat-session-id-000000000000000000"

    // kannan foreign key vaatii että lisätään mock spring-sessio
    Await.result(this.database.run(sqlu"""INSERT INTO spring_session (primary_id, session_id, creation_time, last_access_time, max_inactive_interval, expiry_time, principal_name) VALUES ('primary_id', $SPRING_SESSION_ID, 0, 0, 0, 0, 'principal')"""), 5.seconds)

    // kun lisätään mappaus cas-sessioon niin mappays löytyy
    this.kantaOperaatiot.addMappingForSessionId(CAS_SESSION_ID, SPRING_SESSION_ID);
    Assertions.assertEquals(Some(SPRING_SESSION_ID), this.kantaOperaatiot.getSessionIdByMappingId(CAS_SESSION_ID))

    // ja kun mappaus poistetaan sitä ei enää löydy
    this.kantaOperaatiot.deleteCasMappingBySessionId(SPRING_SESSION_ID)
    Assertions.assertEquals(None, this.kantaOperaatiot.getSessionIdByMappingId(CAS_SESSION_ID))
  }

  @Test def testJobProgress(): Unit = {
    val haettuTaskName = "test-task"
    val haettuTaskId = UUID.randomUUID()
    val muuTaskName = "muu-task"
    val muuTaskId = UUID.randomUUID()
    val lastUpdated = Instant.ofEpochMilli((Instant.now.toEpochMilli/1000)*1000)

    this.kantaOperaatiot.updateJobStatus(haettuTaskId, haettuTaskName, 0.5, lastUpdated)
    this.kantaOperaatiot.updateJobStatus(muuTaskId, muuTaskName, 0.5, lastUpdated)

    // kun haetaan nimellä saadaan vain haettut jobi
    Assertions.assertEquals(List(Job(haettuTaskId, haettuTaskName, 0.5, lastUpdated)), this.kantaOperaatiot.getLastJobStatuses(Some(haettuTaskName), None, 10))

    // kun haetaan tunnisteella saadaan vain haettu jobi
    Assertions.assertEquals(List(Job(haettuTaskId, haettuTaskName, 0.5, lastUpdated)), this.kantaOperaatiot.getLastJobStatuses(None, Some(haettuTaskId), 10))

    // kun haetaan nimellä ja tunnisteella saadaan vain haettu jobi
    Assertions.assertEquals(List(Job(haettuTaskId, haettuTaskName, 0.5, lastUpdated)), this.kantaOperaatiot.getLastJobStatuses(Some(haettuTaskName), Some(haettuTaskId), 10))

    // kun haetaan ilman parametrejä saadaan kaikki jobit
    Assertions.assertEquals(List(Job(haettuTaskId, haettuTaskName, 0.5, lastUpdated), Job(muuTaskId, muuTaskName, 0.5, lastUpdated)), this.kantaOperaatiot.getLastJobStatuses(None, None, 10))

  }

  @Test
  def testHaeSuorituksetAjanhetkella(): Unit = {
    val personOid = "2.3.4"
    val oppilaitosOid = "1.2.246.562.10.12345678900"

    // tallennetaan versio ja suoritukset
    val versio1 = this.kantaOperaatiot.tallennaJarjestelmaVersio(personOid, Lahdejarjestelma.KOSKI, Seq("{\"attr\": \"value111\"}"), Seq.empty, Instant.now(), "1.2.3", Some(1)).get
    val suoritus1 = PerusopetuksenOppimaara(
      UUID.randomUUID(), None,
      Oppilaitos(Kielistetty(None, None, None), oppilaitosOid),
      None, Koodi("arvo", "koodisto", Some(1)),
      SuoritusTila.KESKEN, Koodi("arvo", "koodisto", Some(1)),
      Set.empty, None, None, None, None,
      Seq(PerusopetuksenOppiaine(UUID.randomUUID(), Kielistetty(Some("äidinkieli"), None, None),
        Koodi("AI", "koodisto", None), Koodi("8", "koodisto", None),
        Some(Koodi("FI", "kielivalikoima", None)), true, None, None)),
      List.empty,
      false,
      false,
      None
    )

    val lisatiedot1 = KoskiLisatiedot(Some(List(KoskiErityisenTuenPaatos(opiskeleeToimintaAlueittain = Some(true)))), None, None)
    val opiskeluoikeus1 = PerusopetuksenOpiskeluoikeus(UUID.randomUUID(), Some("opiskeluoikeusOid"), oppilaitosOid, Set(suoritus1), Some(lisatiedot1), VALMIS, List.empty)
    this.kantaOperaatiot.tallennaVersioonLiittyvatEntiteetit(versio1, Set(opiskeluoikeus1), Seq.empty, ParserVersions.KOSKI)

    val ekaVersioTallennettuna = Instant.now

    Thread.sleep(100)

    // tallennetaan toinen versio ja suoritukset
    val versio2 = this.kantaOperaatiot.tallennaJarjestelmaVersio(personOid, Lahdejarjestelma.KOSKI, Seq("{\"attr\": \"value222\"}"), Seq.empty, Instant.now(), "1.2.3", Some(2)).get
    val suoritus2 = PerusopetuksenOppimaara(
      UUID.randomUUID(), None,
      Oppilaitos(Kielistetty(None, None, None), oppilaitosOid),
      None, Koodi("arvo", "koodisto", Some(1)),
      SuoritusTila.KESKEN, Koodi("arvo", "koodisto", Some(1)),
      Set.empty, None, None, None, None,
      Seq(PerusopetuksenOppiaine(UUID.randomUUID(), Kielistetty(Some("äidinkieli"), None, None),
        Koodi("AI", "koodisto", None), Koodi("8", "koodisto", None),
        Some(Koodi("FI", "kielivalikoima", None)), true, None, None),
        PerusopetuksenOppiaine(UUID.randomUUID(), Kielistetty(Some("matematiikka"), None, None),
          Koodi("MA", "koodisto", None), Koodi("7", "koodisto", None),
          None, true, None, None)),
      List.empty,
      false,
      false,
      None
    )
    val lisatiedot2 = KoskiLisatiedot(Some(List(KoskiErityisenTuenPaatos(opiskeleeToimintaAlueittain = Some(true)))), None, None)
    val opiskeluoikeus2 = PerusopetuksenOpiskeluoikeus(UUID.randomUUID(), Some("opiskeluoikeusOid"), oppilaitosOid, Set(suoritus2), Some(lisatiedot2), VALMIS, List.empty)
    this.kantaOperaatiot.tallennaVersioonLiittyvatEntiteetit(versio2, Set(opiskeluoikeus2), Seq.empty, ParserVersions.KOSKI)

    val tokaVersioTallennettuna = Instant.now

    Thread.sleep(100)


    // tallennetaan kolmas versio ja suoritukset
    val versio3 = this.kantaOperaatiot.tallennaJarjestelmaVersio(personOid, Lahdejarjestelma.KOSKI, Seq("{\"attr\": \"value333\"}"), Seq.empty, Instant.now(), "1.2.3", Some(3)).get
    val suoritus3 = PerusopetuksenOppimaara(
      UUID.randomUUID(), None,
      Oppilaitos(Kielistetty(None, None, None), oppilaitosOid),
      None, Koodi("arvo", "koodisto", Some(1)),
      SuoritusTila.VALMIS, Koodi("arvo", "koodisto", Some(1)),
      Set.empty, None, None, None, None,
      Seq(PerusopetuksenOppiaine(UUID.randomUUID(), Kielistetty(Some("äidinkieli"), None, None),
        Koodi("AI", "koodisto", None), Koodi("8", "koodisto", None),
        Some(Koodi("FI", "kielivalikoima", None)), true, None, None),
        PerusopetuksenOppiaine(UUID.randomUUID(), Kielistetty(Some("matematiikka"), None, None),
          Koodi("MA", "koodisto", None), Koodi("7", "koodisto", None),
          None, true, None, None),
        PerusopetuksenOppiaine(UUID.randomUUID(), Kielistetty(Some("englanti"), None, None),
          Koodi("EN", "koodisto", None), Koodi("9", "koodisto", None),
          Some(Koodi("EN", "kielivalikoima", None)), true, None, None)),
      List.empty,
      false,
      false,
      None
    )
    val lisatiedot3 = KoskiLisatiedot(Some(List(KoskiErityisenTuenPaatos(opiskeleeToimintaAlueittain = Some(true)))), None, None)
    val opiskeluoikeus3 = PerusopetuksenOpiskeluoikeus(UUID.randomUUID(), Some("opiskeluoikeusOid"), oppilaitosOid, Set(suoritus3), Some(lisatiedot3), VALMIS, List.empty)
    this.kantaOperaatiot.tallennaVersioonLiittyvatEntiteetit(versio3, Set(opiskeluoikeus3), Seq.empty, ParserVersions.KOSKI)

    val kolmasVersioTallennettuna = Instant.now

    Thread.sleep(100)

    //Haetaan uusin sekä voimassaolleet versiot kolmelta ajanhetkeltä
    val uusin = haeSuoritukset(personOid)
    val eka = haeSuorituksetAjanhetkella(personOid, ekaVersioTallennettuna)
    val toka = haeSuorituksetAjanhetkella(personOid, tokaVersioTallennettuna)
    val kolmas = haeSuorituksetAjanhetkella(personOid, kolmasVersioTallennettuna)

    Assertions.assertNotEquals(eka.head._1.tunniste, toka.head._1.tunniste)
    Assertions.assertNotEquals(toka.head._1.tunniste, kolmas.head._1.tunniste)

    // Tarkistetaan että uusin versio == kolmasVersio
    Assertions.assertEquals(1, uusin.size)
    Assertions.assertTrue(uusin.head._1.tunniste.equals(versio3.tunniste))
    Assertions.assertEquals(Set(opiskeluoikeus3), uusin.head._2)

    // Tarkistetaan että ensimmäisellä ajanhetkellä tallennettuna ollut versio == versio1
    Assertions.assertEquals(1, eka.size)
    println(s"eka: ${eka.head._1}")
    println(s"v1: ${versio1}")
    Assertions.assertTrue(eka.head._1.tunniste.equals(versio1.tunniste))
    Assertions.assertEquals(Set(opiskeluoikeus1), eka.head._2)

    // Tarkistetaan että toisella ajanhetkellä tallennettuna ollut versio == versio2
    Assertions.assertEquals(1, toka.size)
    Assertions.assertTrue(toka.head._1.tunniste.equals(versio2.tunniste))
    Assertions.assertEquals(Set(opiskeluoikeus2), toka.head._2)

    // Tarkistetaan että kolmannella ajanhetkellä tallennettuna ollut versio == versio3
    Assertions.assertEquals(1, kolmas.size)
    Assertions.assertTrue(kolmas.head._1.tunniste.equals(versio3.tunniste))
    Assertions.assertEquals(Set(opiskeluoikeus3), kolmas.head._2)

    // Varmistetaan että oppiaineiden määrät täsmäävät versioittain
    Assertions.assertEquals(1,
      eka.head._2
        .collect { case oo: PerusopetuksenOpiskeluoikeus => oo }
        .flatMap(o => o.suoritukset)
        .collect { case s: PerusopetuksenOppimaara => s }
        .flatMap(_.aineet)
        .size)

    Assertions.assertEquals(2,
      toka.head._2
        .collect { case oo: PerusopetuksenOpiskeluoikeus => oo }
        .flatMap(o => o.suoritukset)
        .collect { case s: PerusopetuksenOppimaara => s }
        .flatMap(_.aineet)
        .size)

    Assertions.assertEquals(3,
      kolmas.head._2
        .collect { case oo: PerusopetuksenOpiskeluoikeus => oo }
        .flatMap(o => o.suoritukset)
        .collect { case s: PerusopetuksenOppimaara => s }
        .flatMap(_.aineet)
        .size)
  }

  @Test def testKoskiSkip(): Unit = {
    val henkiloOid = "1.2.246.562.24.99988844422"
    val opiskeluoikeusOid1 = "1.2.246.562.15.12345678901"
    val opiskeluoikeusOid2 = "1.2.246.562.15.09876543210"
    val oppilaitosOid = "1.2.246.562.10.95136889433"
    val oppilaitosOid2 = "1.2.246.562.10.95136881253"

    val versio1 = this.kantaOperaatiot.tallennaJarjestelmaVersio(henkiloOid, Lahdejarjestelma.KOSKI, Seq("{\"attr\": \"value111\"}"), Seq.empty, Instant.now(), opiskeluoikeusOid1, Some(1)).get
    val suoritus1 = PerusopetuksenOppimaara(
      UUID.randomUUID(), None,
      Oppilaitos(Kielistetty(None, None, None), oppilaitosOid),
      None, Koodi("arvo", "koodisto", Some(1)),
      SuoritusTila.VALMIS,
      Koodi("arvo", "koodisto", Some(1)),
      Set.empty, None, None, None, None,
      Seq(PerusopetuksenOppiaine(UUID.randomUUID(), Kielistetty(Some("äidinkieli"), None, None),
        Koodi("AI", "koodisto", None), Koodi("8", "koodisto", None),
        Some(Koodi("FI", "kielivalikoima", None)), true, None, None)),
      List.empty,
      false,
      false,
      None
    )

    val lisatiedot1 = KoskiLisatiedot(Some(List(KoskiErityisenTuenPaatos(opiskeleeToimintaAlueittain = Some(true)))), None, None)
    val opiskeluoikeus1 = PerusopetuksenOpiskeluoikeus(UUID.randomUUID(), Some("opiskeluoikeusOid"), oppilaitosOid, Set(suoritus1), Some(lisatiedot1), VALMIS, List.empty)
    this.kantaOperaatiot.tallennaVersioonLiittyvatEntiteetit(versio1, Set(opiskeluoikeus1), Seq.empty, ParserVersions.KOSKI)


    val versio2 = this.kantaOperaatiot.tallennaJarjestelmaVersio(henkiloOid, Lahdejarjestelma.KOSKI, Seq("{\"attr\": \"value444\"}"), Seq.empty, Instant.now(), opiskeluoikeusOid2, Some(2)).get
    val suoritus2 = PerusopetuksenOppimaara(
      UUID.randomUUID(), None,
      Oppilaitos(Kielistetty(None, None, None), oppilaitosOid2),
      None, Koodi("arvo", "koodisto", Some(1)),
      SuoritusTila.VALMIS, Koodi("arvo", "koodisto", Some(1)),
      Set.empty, None, None, None, None,
      Seq(PerusopetuksenOppiaine(UUID.randomUUID(), Kielistetty(Some("äidinkieli"), None, None),
        Koodi("AI", "koodisto", None), Koodi("8", "koodisto", None),
        Some(Koodi("FI", "kielivalikoima", None)), true, None, None),
        PerusopetuksenOppiaine(UUID.randomUUID(), Kielistetty(Some("matematiikka"), None, None),
          Koodi("MA", "koodisto", None), Koodi("7", "koodisto", None),
          None, true, None, None)),
      List.empty,
      false,
      false,
      None
    )
    val lisatiedot2 = KoskiLisatiedot(Some(List(KoskiErityisenTuenPaatos(opiskeleeToimintaAlueittain = Some(true)))), None, None)
    val opiskeluoikeus2 = PerusopetuksenOpiskeluoikeus(UUID.randomUUID(), Some("opiskeluoikeusOid"), oppilaitosOid, Set(suoritus2), Some(lisatiedot2), VALMIS, List.empty)
    this.kantaOperaatiot.tallennaVersioonLiittyvatEntiteetit(versio2, Set(opiskeluoikeus2), Seq.empty, ParserVersions.KOSKI)

    this.kantaOperaatiot.lisaaKoskiSkip(henkiloOid, opiskeluoikeusOid1, "Testataan vain!")

    val oppijanSuoritukset = haeSuorituksetAjanhetkella(henkiloOid, Instant.now(), useKoskiSkipTable = false)
    val oppijanSuorituksetWithSkips = haeSuorituksetAjanhetkella(henkiloOid, Instant.now(), useKoskiSkipTable = true)

    Assertions.assertEquals(2, oppijanSuoritukset.size)
    Assertions.assertEquals(1, oppijanSuorituksetWithSkips.size)
  }

  @Test def testHaeLuokat(): Unit = {
    val oppilaitosOid = "1.2.246.562.10.95136889433"
    val henkiloNumero1 = "1.2.246.562.24.99988877766"
    val henkiloNumero2 = "1.2.246.562.24.99988877767"
    val henkiloNumero3 = "1.2.246.562.24.99988877768"
    val henkiloNumero4 = "1.2.246.562.24.99988877769"
    val henkiloNumero5 = "1.2.246.562.24.99988877770"
    val henkiloNumero6 = "1.2.246.562.24.99988877771"
    val henkiloNumero7 = "1.2.246.562.24.99988877772"
    val toinenOppilaitosOid = "1.2.246.562.10.95136889434"

    // Tallennetaan lähtökouluja eri vuosille
    val versio1 = this.kantaOperaatiot.tallennaJarjestelmaVersio(henkiloNumero1, Lahdejarjestelma.KOSKI, Seq.empty, Seq.empty, Instant.now(), "1.2.3", Some(1))
    val versio2 = this.kantaOperaatiot.tallennaJarjestelmaVersio(henkiloNumero2, Lahdejarjestelma.KOSKI, Seq.empty, Seq.empty, Instant.now(), "1.2.4", Some(1))
    val versio3 = this.kantaOperaatiot.tallennaJarjestelmaVersio(henkiloNumero3, Lahdejarjestelma.KOSKI, Seq.empty, Seq.empty, Instant.now(), "1.2.5", Some(1))
    val versio4 = this.kantaOperaatiot.tallennaJarjestelmaVersio(henkiloNumero4, Lahdejarjestelma.KOSKI, Seq.empty, Seq.empty, Instant.now(), "1.2.6", Some(1))
    val versio5 = this.kantaOperaatiot.tallennaJarjestelmaVersio(henkiloNumero5, Lahdejarjestelma.KOSKI, Seq.empty, Seq.empty, Instant.now(), "1.2.7", Some(1))
    val versio6 = this.kantaOperaatiot.tallennaJarjestelmaVersio(henkiloNumero6, Lahdejarjestelma.KOSKI, Seq.empty, Seq.empty, Instant.now(), "1.2.8", Some(1))
    val versio7 = this.kantaOperaatiot.tallennaJarjestelmaVersio(henkiloNumero7, Lahdejarjestelma.KOSKI, Seq.empty, Seq.empty, Instant.now(), "1.2.9", Some(1))

    val lastYearStart = NOW.minusYears(1).withMonth(8).withDayOfMonth(18)

    val lahtokouluBase = Lahtokoulu(lastYearStart, None, oppilaitosOid, Some(NOW.getYear), "", SuoritusTila.KESKEN, None, LahtokouluTyyppi.VUOSILUOKKA_9)

    // Eri oppilaitos, ei palauteta
    this.kantaOperaatiot.tallennaVersioonLiittyvatEntiteetit(versio3.get, Set.empty, Seq(
      lahtokouluBase.copy(
        oppilaitosOid = toinenOppilaitosOid,
        luokka = "9A"
      ),
    ), ParserVersions.KOSKI)

    // Opo-näkyvyys loppunut, ei palauteta
    this.kantaOperaatiot.tallennaVersioonLiittyvatEntiteetit(versio4.get, Set.empty, Seq(
      lahtokouluBase.copy(
        tila = SuoritusTila.VALMIS,
        luokka = "9B",
        suorituksenAlku = lastYearStart.minusYears(1),
        suorituksenLoppu = Some(lastYearStart.withMonth(5).withDayOfMonth(31)),
        valmistumisvuosi = Some(lastYearStart.getYear),
      )
    ), ParserVersions.KOSKI)

    // Väärä suoritustyyppi, ei palauteta
    this.kantaOperaatiot.tallennaVersioonLiittyvatEntiteetit(versio5.get, Set.empty, Seq(
      lahtokouluBase.copy(
        luokka = "9C",
        suoritusTyyppi = LahtokouluTyyppi.VUOSILUOKKA_8
      )
    ), ParserVersions.KOSKI)

    // Kesken, arvioitu valmistuminen tänä vuonna -> palautetaan tämä vuosi
    this.kantaOperaatiot.tallennaVersioonLiittyvatEntiteetit(versio1.get, Set.empty, Seq(
      lahtokouluBase.copy(
        luokka = "9D"
      )
    ), ParserVersions.KOSKI)

    // Keväällä aloittanut keskeneräinen ysi näytetään kuluvan vuoden alla tallennetusta arviosta riippumatta
    this.kantaOperaatiot.tallennaVersioonLiittyvatEntiteetit(versio6.get, Set.empty, Seq(
      lahtokouluBase.copy(
        suorituksenAlku = NOW,
        suorituksenLoppu = None,
        valmistumisvuosi = Some(NOW.getYear + 1),
        luokka = "9E"
      )
    ), ParserVersions.KOSKI)

    // Myöhässä oleva keskeneräinen ysi näytetään vain kuluvan lukuvuoden valmistumisvuodella
    this.kantaOperaatiot.tallennaVersioonLiittyvatEntiteetit(versio7.get, Set.empty, Seq(
      lahtokouluBase.copy(
        suorituksenAlku = lastYearStart.minusYears(1),
        suorituksenLoppu = None,
        valmistumisvuosi = Some(lastYearStart.getYear),
        luokka = "9F"
      )
    ), ParserVersions.KOSKI)

    val luokat = this.kantaOperaatiot.haeLuokat(NOW, true, oppilaitosOid, NOW.getYear, Some(Set(VUOSILUOKKA_9)))
    Assertions.assertEquals(Set("9D", "9E", "9F"), luokat)

    val ensiVuodenLuokat = this.kantaOperaatiot.haeLuokat(NOW, true, oppilaitosOid, NOW.getYear + 1, Some(Set(VUOSILUOKKA_9)))
    Assertions.assertEquals(Set.empty, ensiVuodenLuokat)
  }

  @Test def testHaeVuodetEiPalautaEriOppilaitosta(): Unit = {
    val henkiloNumero = "1.2.246.562.24.99988877766"
    val oppilaitosOid = "1.2.246.562.10.95136889433"
    val toinenOppilaitosOid = "1.2.246.562.10.95136889434"

    val versio = this.kantaOperaatiot.tallennaJarjestelmaVersio(henkiloNumero, Lahdejarjestelma.KOSKI, Seq.empty, Seq.empty, Instant.now(), "1.2.3", Some(1))
    this.kantaOperaatiot.tallennaVersioonLiittyvatEntiteetit(versio.get, Set.empty, Seq(
      Lahtokoulu(NOW.minusYears(1).withMonth(8).withDayOfMonth(18), None, toinenOppilaitosOid, Some(NOW.getYear), "9A", SuoritusTila.KESKEN, None, LahtokouluTyyppi.VUOSILUOKKA_9)
    ), ParserVersions.KOSKI)

    // Haetaan vuodet halutulta oppilaitokselta - ei pitäisi löytyä mitään
    val vuodet = this.kantaOperaatiot.haeVuodet(NOW, true, oppilaitosOid, Some(Set(VUOSILUOKKA_9)))
    Assertions.assertEquals(Set.empty, vuodet)
  }

  @Test def testHaeVuodetEiPalautetaNakyvyysLoppuneita(): Unit = {
    val henkiloNumero = "1.2.246.562.24.99988877766"
    val oppilaitosOid = "1.2.246.562.10.95136889433"
    val lastYearStart = NOW.minusYears(1).withMonth(8).withDayOfMonth(18)

    val versio = this.kantaOperaatiot.tallennaJarjestelmaVersio(henkiloNumero, Lahdejarjestelma.KOSKI, Seq.empty, Seq.empty, Instant.now(), "1.2.3", Some(1))
    this.kantaOperaatiot.tallennaVersioonLiittyvatEntiteetit(versio.get, Set.empty, Seq(
      Lahtokoulu(
        lastYearStart.minusYears(1),
        Some(lastYearStart.withMonth(5).withDayOfMonth(31)), // Loppui viime vuonna toukokuussa
        oppilaitosOid,
        Some(lastYearStart.getYear),
        "9A",
        SuoritusTila.VALMIS,
        None,
        LahtokouluTyyppi.VUOSILUOKKA_9
      )
    ), ParserVersions.KOSKI)

    // Näkyvyys loppunut (valmistumisen jälkeen vain seuraavan vuoden tammikuun loppuun), ei pitäisi palautua
    val vuodet = this.kantaOperaatiot.haeVuodet(NOW, true, oppilaitosOid, Some(Set(VUOSILUOKKA_9)))
    Assertions.assertEquals(Set.empty, vuodet)
  }

  @Test def testHaeVuodetEiPalautaKasiluokkalaisia(): Unit = {
    val henkiloNumero = "1.2.246.562.24.99988877766"
    val oppilaitosOid = "1.2.246.562.10.95136889433"

    val versio = this.kantaOperaatiot.tallennaJarjestelmaVersio(henkiloNumero, Lahdejarjestelma.KOSKI, Seq.empty, Seq.empty, Instant.now(), "1.2.3", Some(1))
    this.kantaOperaatiot.tallennaVersioonLiittyvatEntiteetit(versio.get, Set.empty, Seq(
      Lahtokoulu(NOW.minusYears(1).withMonth(8).withDayOfMonth(18), None, oppilaitosOid, Some(NOW.getYear), "9A", SuoritusTila.KESKEN, None, LahtokouluTyyppi.VUOSILUOKKA_8)
    ), ParserVersions.KOSKI)

    // Haetaan vain vuosiluokka 9, ei pitäisi löytyä vuosiluokka 8
    val vuodet = this.kantaOperaatiot.haeVuodet(NOW, true, oppilaitosOid, Some(Set(VUOSILUOKKA_9)))
    Assertions.assertEquals(Set.empty, vuodet)
  }

  @Test def testHaeVuodetKeskenValmistuminenTanaVuonna(): Unit = {
    val henkiloNumero = "1.2.246.562.24.99988877766"
    val oppilaitosOid = "1.2.246.562.10.95136889433"

    val versio = this.kantaOperaatiot.tallennaJarjestelmaVersio(henkiloNumero, Lahdejarjestelma.KOSKI, Seq.empty, Seq.empty, Instant.now(), "1.2.3", Some(1))
    this.kantaOperaatiot.tallennaVersioonLiittyvatEntiteetit(versio.get, Set.empty, Seq(
      Lahtokoulu(NOW.minusYears(1).withMonth(8).withDayOfMonth(18), None, oppilaitosOid, Some(NOW.getYear), "9A", SuoritusTila.KESKEN, None, LahtokouluTyyppi.VUOSILUOKKA_9)
    ), ParserVersions.KOSKI)

    // Kesken-tilainen, arvioitu valmistuminen tänä vuonna -> pitäisi palautua tämä vuosi
    val vuodet = this.kantaOperaatiot.haeVuodet(NOW, true, oppilaitosOid, Some(Set(VUOSILUOKKA_9)))
    Assertions.assertEquals(Set(NOW.getYear.toString), vuodet)
  }

  @Test def testHaeVuodetKeskenAloittanutKevatlukukaudella(): Unit = {
    val henkiloNumero = "1.2.246.562.24.99988877766"
    val oppilaitosOid = "1.2.246.562.10.95136889433"

    val versio = this.kantaOperaatiot.tallennaJarjestelmaVersio(henkiloNumero, Lahdejarjestelma.KOSKI, Seq.empty, Seq.empty, Instant.now(), "1.2.3", Some(1))
    this.kantaOperaatiot.tallennaVersioonLiittyvatEntiteetit(versio.get, Set.empty, Seq(
      Lahtokoulu(NOW, None, oppilaitosOid, Some(NOW.getYear + 1), "9A", SuoritusTila.KESKEN, None, LahtokouluTyyppi.VUOSILUOKKA_9)
    ), ParserVersions.KOSKI)

    // Keväällä aloittanut keskeneräinen ysi -> palautetaan kuluva vuosi
    val vuodet = this.kantaOperaatiot.haeVuodet(NOW, true, oppilaitosOid, Some(Set(VUOSILUOKKA_9)))
    Assertions.assertEquals(Set(NOW.getYear.toString), vuodet)
  }

  @Test def testHaeVuodetKeskenValmistuminenMyohassa(): Unit = {
    val henkiloNumero = "1.2.246.562.24.99988877766"
    val oppilaitosOid = "1.2.246.562.10.95136889433"

    val versio = this.kantaOperaatiot.tallennaJarjestelmaVersio(henkiloNumero, Lahdejarjestelma.KOSKI, Seq.empty, Seq.empty, Instant.now(), "1.2.3", Some(1))
    this.kantaOperaatiot.tallennaVersioonLiittyvatEntiteetit(versio.get, Set.empty, Seq(
      Lahtokoulu(NOW.minusYears(2).withMonth(8).withDayOfMonth(18), None, oppilaitosOid, Some(NOW.getYear - 1), "9A", SuoritusTila.KESKEN, None, LahtokouluTyyppi.VUOSILUOKKA_9)
    ), ParserVersions.KOSKI)

    // Myöhässä oleva keskeneräinen ysi -> palautetaan vain kuluva valmistumisvuosi
    val vuodet = this.kantaOperaatiot.haeVuodet(NOW, true, oppilaitosOid, Some(Set(VUOSILUOKKA_9)))
    Assertions.assertEquals(Set(NOW.getYear.toString), vuodet)
  }

  // ---- Siirtotiedosto-operaatiot ----

  private val BOOTSTRAP_WINDOW_END = Instant.parse("2026-05-01T00:00:00Z")

  @Test def testAloitaSiirtotiedostoOperaatioLuoOperaation(): Unit = {
    val uuid = UUID.randomUUID().toString
    val before = Instant.now()
    val op = kantaOperaatiot.aloitaSiirtotiedostoOperaatio(uuid)
    val after = Instant.now()

    Assertions.assertTrue(op.id > 0)
    Assertions.assertEquals(uuid, op.uuid)
    // windowStart comes from bootstrap row's window_end
    Assertions.assertEquals(BOOTSTRAP_WINDOW_END, op.windowStart)
    // windowEnd is set to now() at insert time
    Assertions.assertFalse(op.windowEnd.isBefore(before.minusSeconds(1)))
    Assertions.assertFalse(op.windowEnd.isAfter(after.plusSeconds(1)))
    Assertions.assertFalse(op.runStart.isBefore(before.minusSeconds(1)))
    Assertions.assertFalse(op.runStart.isAfter(after.plusSeconds(1)))
    Assertions.assertTrue(op.runEnd.isEmpty)
    Assertions.assertTrue(op.success.isEmpty)
    Assertions.assertTrue(op.errorMessage.isEmpty)
  }

  @Test def testAloitaSiirtotiedostoOperaatioWindowStartEdellisenPaattymisesta(): Unit = {
    val op1 = kantaOperaatiot.aloitaSiirtotiedostoOperaatio(UUID.randomUUID().toString)
    kantaOperaatiot.paataSiirtotiedostoOperaatio(op1.id, success = true, None, Map.empty)

    val op2 = kantaOperaatiot.aloitaSiirtotiedostoOperaatio(UUID.randomUUID().toString)

    // toisen operaation ikkuna alkaa siitä mihin edellinen päättyi
    Assertions.assertEquals(op1.windowEnd.truncatedTo(java.time.temporal.ChronoUnit.SECONDS),
                             op2.windowStart.truncatedTo(java.time.temporal.ChronoUnit.SECONDS))
  }

  @Test def testPaataSiirtotiedostoOperaatioOnnistui(): Unit = {
    val op = kantaOperaatiot.aloitaSiirtotiedostoOperaatio(UUID.randomUUID().toString)
    kantaOperaatiot.paataSiirtotiedostoOperaatio(op.id, success = true, None, Map("opiskeluoikeudet" -> 42))

    // operaatio ei enää näy käynnissäolevana
    Assertions.assertFalse(kantaOperaatiot.onkoKaynnissaOlevaOperaatio())

    // onnistunut operaatio on uuden operaation ikkunan lähtöpiste
    val op2 = kantaOperaatiot.aloitaSiirtotiedostoOperaatio(UUID.randomUUID().toString)
    Assertions.assertEquals(op.windowEnd.truncatedTo(java.time.temporal.ChronoUnit.SECONDS),
                             op2.windowStart.truncatedTo(java.time.temporal.ChronoUnit.SECONDS))
  }

  @Test def testPaataSiirtotiedostoOperaatioEpaonnistui(): Unit = {
    val op = kantaOperaatiot.aloitaSiirtotiedostoOperaatio(UUID.randomUUID().toString)
    kantaOperaatiot.paataSiirtotiedostoOperaatio(op.id, success = false, Some("virhe tapahtui"), Map.empty)

    // epäonnistunut operaatio ei enää ole käynnissä
    Assertions.assertFalse(kantaOperaatiot.onkoKaynnissaOlevaOperaatio())

    // epäonnistunut operaatio ei päivitä ikkunaa — seuraavan windowStart tulee bootstrap-riviltä (tai edellisestä onnistuneesta)
    val op2 = kantaOperaatiot.aloitaSiirtotiedostoOperaatio(UUID.randomUUID().toString)
    Assertions.assertEquals(BOOTSTRAP_WINDOW_END, op2.windowStart)
  }

  @Test def testOnkoKaynnissaOlevaOperaatioFalseIlmanOperaatioita(): Unit = {
    // ainoastaan bootstrap-rivi olemassa (run_end asetettu, run_start kaukana menneisyydessä)
    Assertions.assertFalse(kantaOperaatiot.onkoKaynnissaOlevaOperaatio())
  }

  @Test def testOnkoKaynnissaOlevaOperaatioTrueKunOperaatioKaynnissa(): Unit = {
    kantaOperaatiot.aloitaSiirtotiedostoOperaatio(UUID.randomUUID().toString)

    Assertions.assertTrue(kantaOperaatiot.onkoKaynnissaOlevaOperaatio())
  }

  @Test def testOnkoKaynnissaOlevaOperaatioFalseKunOperaatioPaattynyt(): Unit = {
    val op = kantaOperaatiot.aloitaSiirtotiedostoOperaatio(UUID.randomUUID().toString)
    kantaOperaatiot.paataSiirtotiedostoOperaatio(op.id, success = true, None, Map.empty)

    Assertions.assertFalse(kantaOperaatiot.onkoKaynnissaOlevaOperaatio())
  }

  @Test def testPaivittaisetTrueEnsimmaisellaAjolla(): Unit = {
    val op = kantaOperaatiot.aloitaSiirtotiedostoOperaatio(UUID.randomUUID().toString)

    // bootstrap-rivi ei ole paivittaiset=true & success=true tänään → paivittaiset on true
    Assertions.assertTrue(op.paivittaiset)
  }

  @Test def testPaivittaisetFalseJosOnnistunutPaivittainenJoTanaan(): Unit = {
    val op1 = kantaOperaatiot.aloitaSiirtotiedostoOperaatio(UUID.randomUUID().toString)
    // op1 on paivittaiset=true; päätetään onnistuneesti
    kantaOperaatiot.paataSiirtotiedostoOperaatio(op1.id, success = true, None, Map.empty)

    val op2 = kantaOperaatiot.aloitaSiirtotiedostoOperaatio(UUID.randomUUID().toString)

    // jo on onnistunut paivittainen tänään → paivittaiset on false
    Assertions.assertFalse(op2.paivittaiset)
  }

  @Test def testPaivittaisetFalseJosPaivittainenKaynnissa(): Unit = {
    val op1 = kantaOperaatiot.aloitaSiirtotiedostoOperaatio(UUID.randomUUID().toString)
    // op1 käynnissä (ei päätetty)

    val op2 = kantaOperaatiot.aloitaSiirtotiedostoOperaatio(UUID.randomUUID().toString)

    // käynnissä oleva paivittainen estää uuden paivittaisen aloituksen
    Assertions.assertFalse(op2.paivittaiset)
  }

  private def tallennaVersiotKaikkiinLahdejarjestelmiin(henkiloOid: String): Unit =
    val koski = kantaOperaatiot.tallennaJarjestelmaVersio(
      henkiloOid, Lahdejarjestelma.KOSKI, Seq(s"""{"oid":"$henkiloOid"}"""), Seq.empty, Instant.now(), "1.2.3", Some(1)
    ).get
    kantaOperaatiot.tallennaVersioonLiittyvatEntiteetit(koski, Set.empty, Seq.empty, ParserVersions.KOSKI)
    val virta = kantaOperaatiot.tallennaJarjestelmaVersio(
      henkiloOid, Lahdejarjestelma.VIRTA, Seq.empty, Seq(s"<virta/>"), Instant.now(), "VIRTA", None
    ).get
    kantaOperaatiot.tallennaVersioonLiittyvatEntiteetit(virta, Set.empty, Seq.empty, ParserVersions.KOSKI)
    val ytr = kantaOperaatiot.tallennaJarjestelmaVersio(
      henkiloOid, Lahdejarjestelma.YTR, Seq(s"""{"ytr":"$henkiloOid"}"""), Seq.empty, Instant.now(), "YTR", None
    ).get
    kantaOperaatiot.tallennaVersioonLiittyvatEntiteetit(ytr, Set.empty, Seq.empty, ParserVersions.KOSKI)

  @Test def testHaeMuuttuneetHenkiloOiditTyhjaKunEiVersioita(): Unit = {
    val tulos = kantaOperaatiot.haeMuuttuneetHenkiloOidit(
      Instant.now().minusSeconds(60), Instant.now().plusSeconds(60), 100
    )
    Assertions.assertTrue(tulos.isEmpty)
  }

  @Test def testHaeMuuttuneetHenkiloOiditPalauttaaHenkilotIkkunassa(): Unit = {
    val before = Instant.now()
    tallennaVersiotKaikkiinLahdejarjestelmiin("1.2.246.562.24.00000000001")
    tallennaVersiotKaikkiinLahdejarjestelmiin("1.2.246.562.24.00000000002")
    val after = Instant.now()

    val tulos = kantaOperaatiot.haeMuuttuneetHenkiloOidit(before.minusMillis(1), after.plusMillis(1), 100)

    Assertions.assertEquals(
      Seq("1.2.246.562.24.00000000001", "1.2.246.562.24.00000000002"),
      tulos.map(_._1)
    )
    tulos.foreach { case (_, parserointiHetki) =>
      Assertions.assertTrue(!parserointiHetki.isBefore(before.minusMillis(1)) && !parserointiHetki.isAfter(after.plusMillis(1)),
        s"parserointiHetki $parserointiHetki not within [$before, $after]")
    }
  }

  @Test def testHaeMuuttuneetHenkiloOiditEiPalautaIkkunanUlkopuolelta(): Unit = {
    val before = Instant.now()
    tallennaVersiotKaikkiinLahdejarjestelmiin("1.2.246.562.24.00000000003")
    val after = Instant.now()

    // ikkuna päättyy ennen tallennusta
    val liianVanha = kantaOperaatiot.haeMuuttuneetHenkiloOidit(before.minusSeconds(60), before, 100)
    Assertions.assertTrue(liianVanha.isEmpty)

    // ikkuna alkaa tallennuksen jälkeen
    val liianUusi = kantaOperaatiot.haeMuuttuneetHenkiloOidit(after.plusMillis(1), after.plusSeconds(60), 100)
    Assertions.assertTrue(liianUusi.isEmpty)
  }

  @Test def testHaeMuuttuneetHenkiloOiditSivutus(): Unit = {
    val before = Instant.now()
    tallennaVersiotKaikkiinLahdejarjestelmiin("1.2.246.562.24.00000000004")
    tallennaVersiotKaikkiinLahdejarjestelmiin("1.2.246.562.24.00000000005")
    tallennaVersiotKaikkiinLahdejarjestelmiin("1.2.246.562.24.00000000006")
    val after = Instant.now()

    val window = (before.minusMillis(1), after.plusMillis(1))

    // page size 2 → kaksi ensimmäistä (aakkosjärjestys)
    val sivu1 = kantaOperaatiot.haeMuuttuneetHenkiloOidit(window._1, window._2, 2)
    Assertions.assertEquals(Seq("1.2.246.562.24.00000000004", "1.2.246.562.24.00000000005"), sivu1.map(_._1))

    // afterHenkiloOid skippaa jo haetut → kolmas
    val sivu2 = kantaOperaatiot.haeMuuttuneetHenkiloOidit(window._1, window._2, 2, Some(sivu1.last._1))
    Assertions.assertEquals(Seq("1.2.246.562.24.00000000006"), sivu2.map(_._1))

    // toisen sivun jälkeen tyhjä
    val sivu3 = kantaOperaatiot.haeMuuttuneetHenkiloOidit(window._1, window._2, 2, Some(sivu2.last._1))
    Assertions.assertTrue(sivu3.isEmpty)
  }

  @Test def testHaeMuuttuneetHenkiloOiditSamaOidPalautuuVainKerran(): Unit = {
    // sama henkilö kolmesta lähteestä (KOSKI + VIRTA + YTR) → palautetaan vain kerran
    val before = Instant.now()
    tallennaVersiotKaikkiinLahdejarjestelmiin("1.2.246.562.24.00000000007")
    val after = Instant.now()

    val tulos = kantaOperaatiot.haeMuuttuneetHenkiloOidit(before.minusMillis(1), after.plusMillis(1), 100)

    Assertions.assertEquals(Seq("1.2.246.562.24.00000000007"), tulos.map(_._1))
  }
}
