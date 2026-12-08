package fi.oph.suorituspalvelu.service

import fi.oph.suorituspalvelu.business.LahtokouluTyyppi.SUPAN_KAYTTOLIITTYMASSA_NAYTETTAVAT
import fi.oph.suorituspalvelu.business.{KantaOperaatiot, LahtokoulunOppilas}
import fi.oph.suorituspalvelu.integration.client.{AtaruPermissionRequest, HakemuspalveluClientImpl, RetryConfig, VTSClient, VanhaTarjontaClient, Vastaanotot}
import fi.oph.suorituspalvelu.integration.{OnrIntegration, OnrMasterHenkilo}
import fi.oph.suorituspalvelu.parsing.OpiskeluoikeusParsingService
import fi.oph.suorituspalvelu.parsing.koski.KoskiUtil
import fi.oph.suorituspalvelu.resource.ui.*
import fi.oph.suorituspalvelu.security.{SecurityConstants, SecurityOperaatiot}
import fi.oph.suorituspalvelu.ui.EntityToUIConverter
import fi.oph.suorituspalvelu.util.{HakuProvider, HakukohdeProvider, KoodistoProvider, OrganisaatioProvider}
import fi.oph.suorituspalvelu.validation.Validator
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.stereotype.Component

import java.time.{Instant, LocalDate}
import java.util.Optional
import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, Future}
import scala.jdk.OptionConverters.*
import scala.jdk.CollectionConverters.*

object UIService {
  val EXAMPLE_OPPIJA_OID = "1.2.246.562.24.40483869857"
  val EXAMPLE_HETU = "010296-1230"
  val EXAMPLE_ETUNIMET = "Olli"
  val EXAMPLE_SUKUNIMI = "Oppija"

  val EXAMPLE_OPPILAITOS_OID = "1.2.246.562.10.56753942459"
  val EXAMPLE_OPPILAITOS_NIMI = "Esimerkki oppilaitos"

  val KOODISTO_SUORITUKSENTILAT = "suorituksentila"
  val SYOTETTAVAT_SUORITUSTILAT = List(
    "VALMIS",
    "KESKEN"
  )
  val KOODISTO_SUORITUKSENTYYPIT = "suorituksentyyppi"
  val SYOTETTAVAT_SUORITUSTYYPIT = List(
    "perusopetuksenoppimaara",
    "perusopetuksenoppiaineenoppimaara"
  )

  val KOODISTO_OPPIAINEET = "koskioppiaineetyleissivistava"
  val SYOTETTAVAT_OPPIAINEET = List(
    "AI",
    "A1",
    "A2",
    "B1",
    "B2",
    "MA",
    "BI",
    "GE",
    "FY",
    "KE",
    "TE",
    "KT",
    "HI",
    "YH",
    "MU",
    "KU",
    "KS",
    "LI",
    "KO"
  )

  val NAYTETTAVAT_OPPIAINEET = List(
    "AI",
    "AOM",
    "A1",
    "A2",
    "B1",
    "B2",
    "MA",
    "BI",
    "GE",
    "FY",
    "KE",
    "TE",
    "ET",
    "KT",
    "HI",
    "YH",
    "MU",
    "KU",
    "KS",
    "LI",
    "KO"
  )

  val SYOTETYN_OPPIMAARAN_KIELIAINEKOODIT = List(
    "A",
    "A1",
    "A2",
    "B1",
    "B2",
    "B3"
  )

  val KOODISTO_SUORITUSKIELET = "kieli"
  val SYOTETYN_OPPIMAARAN_SUORITUSKIELET = List(
    "FI",
    "SV",
    "EN",
    "SE",
    "DE"
  )

  val KOODISTO_OPPIAINE_AIDINKIELI_JA_KIRJALLISUUS = "oppiaineaidinkielijakirjallisuus"
  val KOODISTO_KIELIVALIKOIMA = "kielivalikoima"

  val KOODISTO_POHJAKOULUTUS = "2asteenpohjakoulutus2021"
  val SYOTETYN_OPPIMAARAN_YKSILOLLISTAMINEN = List(
    1, // Perusopetuksen oppimäärä
    2, // Perusopetuksen osittain yksilöllistetty oppimäärä
    3, // Perusopetuksen yksilöllistetty oppimäärä, opetus järjestetty toiminta-alueittain
    6, // Perusopetuksen pääosin tai kokonaan yksilöllistetty oppimäärä
    8, // Perusopetuksen osittain rajattu oppimäärä
    9  // Perusopetuksen pääosin tai kokonaan rajattu oppimäärä
  )

  val KOODISTO_YOKOKEET = "koskiyokokeet"

  val YTL_ORGANISAATIO_OID = "1.2.246.562.10.43628088406"
}

@Component
class UIService {

  val LOG = LoggerFactory.getLogger(classOf[UIService])

  @Autowired val kantaOperaatiot: KantaOperaatiot = null

  @Autowired val opiskeluoikeusParsingService: OpiskeluoikeusParsingService = null

  @Autowired val onrIntegration: OnrIntegration = null

  implicit val onrRetryConfig: RetryConfig = RetryConfig(retries = 0)

  @Autowired val hakemuspalveluClient: HakemuspalveluClientImpl = null

  @Autowired val organisaatioProvider: OrganisaatioProvider = null

  @Autowired val koodistoProvider: KoodistoProvider = null

  @Autowired val hakuProvider: HakuProvider = null

  @Autowired val hakukohdeProvider: HakukohdeProvider = null

  @Autowired val tarjontaIntegration: fi.oph.suorituspalvelu.integration.TarjontaIntegration = null

  @Autowired val vtsClient: VTSClient = null

  val ONR_TIMEOUT = 65.seconds
  val VTS_TIMEOUT = 30.seconds

  def haeOppilaitoksetJoihinOikeudet(oppilaitosOids: Set[String]): Set[Oppilaitos] = {
    oppilaitosOids
      .flatMap(oid => organisaatioProvider.haeOrganisaationTiedot(oid)
        .map(organisaatio => Oppilaitos(OppilaitosNimi(
          Optional.ofNullable(organisaatio.nimi.fi), Optional.ofNullable(organisaatio.nimi.sv), Optional.ofNullable(organisaatio.nimi.en)),
          organisaatio.oid)))
  }

  def haeSyotettavienSuoritustenOppilaitokset(): List[Oppilaitos] = {
    organisaatioProvider.haeKaikkiOrganisaatiot(mukaanLukienLakkautetut = true)
      .values
      .filter(organisaatio => organisaatio.tyypit.contains("organisaatiotyyppi_02"))
      .map(organisaatio => Oppilaitos(OppilaitosNimi(
        Optional.ofNullable(organisaatio.nimi.fi), Optional.ofNullable(organisaatio.nimi.sv), Optional.ofNullable(organisaatio.nimi.en)),
        organisaatio.oid))
      .toList
  }

  def haeKaikkiOppilaitoksetJoissaPKSuorituksia(): Set[Oppilaitos] = {
    // haetaan kaikkien suoritustyyppien paitsi 7. ja 8. vuosiluokkien perusteella koska niitä ei haluta näyttää kälissä
    val oppilaitosOids = kantaOperaatiot.haePKOppilaitokset(SUPAN_KAYTTOLIITTYMASSA_NAYTETTAVAT)

    oppilaitosOids
      .flatMap(oppilaitosOid => organisaatioProvider.haeOrganisaationTiedot(oppilaitosOid))
      .map(organisaatio => Oppilaitos(OppilaitosNimi(
        Optional.ofNullable(organisaatio.nimi.fi), Optional.ofNullable(organisaatio.nimi.sv), Optional.ofNullable(organisaatio.nimi.en)),
        organisaatio.oid))
  }

  def haeVuodet(nykyhetki: LocalDate, rajaaOhjattavuudenMukaan: Boolean, oppilaitosOid: String): Set[String] = {
    // haetaan kaikkien suoritustyyppien paitsi 7. ja 8. vuosiluokkien perusteella koska niitä ei haluta näyttää kälissä
    kantaOperaatiot.haeVuodet(nykyhetki, rajaaOhjattavuudenMukaan, oppilaitosOid, Some(SUPAN_KAYTTOLIITTYMASSA_NAYTETTAVAT))
  }

  def haeLuokat(nykyhetki: LocalDate, rajaaOhjattavuudenMukaan: Boolean, oppilaitosOid: String, valmistumisVuosi: Int): Set[String] = {
    kantaOperaatiot.haeLuokat(nykyhetki, rajaaOhjattavuudenMukaan, oppilaitosOid, valmistumisVuosi, Some(SUPAN_KAYTTOLIITTYMASSA_NAYTETTAVAT))
  }

  /**
   * Kantahaku katkaisee lähtökoulun näkyvyyden vain samalle henkilö-oidille tallennetun seuraavan lähtökoulun perusteella
   * (ks. [[KantaOperaatiot.haeLahtokoulunOppilaat]]). Tässä haetaan listan henkilöille aliakset ONR:stä, ja poistetaan
   * listalta ne joiden näkyvyys oppilaitokselle on päättynyt toiselle oidille tallennetun lähtökoulun alkamiseen. Päättely
   * tehdään samalla säännöllä kuin henkilökohtaisessa tarkistuksessa
   * (ks. [[KoskiUtil.luoTarkastusnakymanLahtokouluAuthorizations]]).
   *
   * HUOM: Rajaimet (vuodet, luokat) eivät huomioi aliaksia, joten rajain voi harvinaisessa tapauksessa tarjota vuoden tai
   * luokan jonka listalta henkilö on tässä poistettu.
   */
  private def poistaAliaksenLahtokouluunPaattyneet(ajanhetki: LocalDate, oppilaitos: String, oppilaat: Set[LahtokoulunOppilas]): Set[LahtokoulunOppilas] = {
    // jos aliaksia ei ole, kantahaku on jo tehnyt katkaisun
    val aliaksellistenOidit = if (oppilaat.isEmpty) Map.empty[String, Set[String]] else {
      // Jos aliasten haku epäonnistuu, koko listan haku epäonnistuu. Listaa ei tarkoituksella näytetä suodattamatta,
      // eikä sitä voitaisi muutenkaan näyttää koska myös henkilöiden nimet haetaan ONR:stä.
      val aliakset = Await.result(onrIntegration.getAliasesForPersonOids(oppilaat.map(_.henkiloOid)), 30.seconds).allOidsByQueriedOids
      oppilaat.map(_.henkiloOid)
        .map(oid => oid -> (aliakset.getOrElse(oid, Set.empty) + oid))
        .filter((_, oidit) => oidit.size > 1).toMap
    }

    if (aliaksellistenOidit.isEmpty)
      oppilaat
    else {
      val lahtokoulut = kantaOperaatiot.haeLahtokoulutHenkiloittain(aliaksellistenOidit.values.flatten.toSet)
      oppilaat.filter(oppilas => aliaksellistenOidit.get(oppilas.henkiloOid).forall(oidit => {
        val henkilonLahtokoulut = oidit.flatMap(oid => lahtokoulut.getOrElse(oid, Set.empty))
        // tarkastellaan nimenomaan sitä lähtökoulua jonka perusteella henkilö on listalla, jotta haun rajaukset
        // (vuosi, luokka, tyyppi, kesken, arvosanaPuuttuu) pätevät myös aliasten huomioinnin jälkeen
        KoskiUtil.luoTarkastusnakymanLahtokouluAuthorizations(henkilonLahtokoulut.toSeq).exists(a =>
          a.oppilaitosOid == oppilaitos &&
            a.alkuPaivamaara == oppilas.suorituksenAlku &&
            a.tyyppi == oppilas.suoritusTyyppi.toString &&
            oppilas.luokka.forall(l => l == a.luokka) &&
            a.loppuPaivamaara.toScala.forall(loppu => loppu.isAfter(ajanhetki))) // loppupäivä on ei-inklusiivinen
      }))
    }
  }

  def haeOhjattavat(nykyhetki: LocalDate, rajaaOhjattavuudenMukaan: Boolean, oppilaitos: String, valmistumisVuosi: Int, luokka: Option[String], kesken: Boolean, yhteistenArvosanaPuuttuu: Boolean): Seq[Oppija] = {
    val kannanOppilaat = kantaOperaatiot.haeLahtokoulunOppilaidenLahtokoulut(nykyhetki, rajaaOhjattavuudenMukaan, oppilaitos, Some(valmistumisVuosi), luokka, kesken, yhteistenArvosanaPuuttuu, SUPAN_KAYTTOLIITTYMASSA_NAYTETTAVAT)
    val kannanOppijaOids = kannanOppilaat.map(_.henkiloOid)
    // Perustietojen haku käynnistetään tarkoituksella ennen aliasten perusteella tehtävää suodatusta, jotta ONR-kutsut
    // (perustiedot ja aliakset) tehdään rinnakkain. Suodatuksessa poistetut henkilöt pudotetaan tuloksesta alla.
    val perustiedot = onrIntegration.getPerustiedotByPersonOids(kannanOppijaOids)

    // aliasten perusteella suodatetaan vain kun tulokset rajataan ohjattavuuden mukaan, kuten kantahaun katkaisukin
    val oppijaLuokat = (if (rajaaOhjattavuudenMukaan) poistaAliaksenLahtokouluunPaattyneet(nykyhetki, oppilaitos, kannanOppilaat) else kannanOppilaat)
      .map(oppilas => (oppilas.henkiloOid, oppilas.luokka))
    val poistetutOids = kannanOppijaOids -- oppijaLuokat.map(_._1)
    val luokatMap = oppijaLuokat.toMap

    val r = perustiedot
      .map(perustiedot => perustiedot.filterNot(henkilo => poistetutOids.contains(henkilo.oidHenkilo)).flatMap(henkilo => {
        val luokat = luokatMap.get(henkilo.oidHenkilo).flatMap(l => l.map(l => Set(l))).getOrElse(Set.empty)
        Some(Oppija(henkilo.oidHenkilo, henkilo.hetu.toJava, henkilo.etunimet.toJava, henkilo.sukunimi.toJava, luokat.asJava))
      }))

    Await.result(r, 30.seconds)
  }

  def resolveOppijaNumero(tunniste: String): Option[String] = {
    if (Validator.hetuPattern.matches(tunniste)) {
      Await.result(
        onrIntegration.getPerustiedotByHetus(Set(tunniste)).map(_.headOption.map(_.oidHenkilo)),
        ONR_TIMEOUT
      )
    } else {
      Some(tunniste)
    }
  }

  private def resolveMasterHenkilo(oppijaNumero: String): Option[OnrMasterHenkilo] = {
    Await.result(
      onrIntegration.getMasterHenkilosForPersonOids(Set(oppijaNumero)),
      ONR_TIMEOUT
    ).values.headOption
  }

  def haeOppijanSuoritukset(henkiloOid: String, aikaleima: Instant): Option[OppijanTiedotSuccessResponse] =
    resolveMasterHenkilo(henkiloOid).map(masterHenkilo => {
      def haeAliakset(oppijaOid: String): Set[String] = {
        try
          Set(Set(henkiloOid), Await.result(onrIntegration.getAliasesForPersonOids(Set(masterHenkilo.oidHenkilo)), ONR_TIMEOUT).allOids).flatten
        catch
          case e: Exception =>
            LOG.warn("Aliaksien hakeminen ONR:stä epäonnistui henkilölle: " + henkiloOid, e)
            Set(henkiloOid)
      }

      val aliakset = haeAliakset(henkiloOid)
      val suoritukset = aliakset.flatMap(oid => this.opiskeluoikeusParsingService.haeSuorituksetAjanhetkella(oid, aikaleima, useKoskiSkipTable = false).values.flatten)
      EntityToUIConverter.getOppijanTiedot(masterHenkilo.etunimet, masterHenkilo.sukunimi,
        masterHenkilo.hetu, masterHenkilo.oidHenkilo, henkiloOid, masterHenkilo.syntymaaika, suoritukset, organisaatioProvider, koodistoProvider)
      })

  def haeOppijanVastaanotot(henkiloOid: String): Option[(Seq[VastaanottoUI], Seq[VanhaVastaanottoUI])] =
    resolveMasterHenkilo(henkiloOid).map(masterHenkilo => {
      val vastaanotot: Seq[Vastaanotot] = Await.result(vtsClient.fetchVastaanotot(henkiloOid), VTS_TIMEOUT).toSeq
      val opintopolku = EntityToUIConverter.getVastaanotot(vastaanotot.flatMap(_.opintopolku), hakuProvider, hakukohdeProvider, organisaatioProvider)
      val vanhat = EntityToUIConverter.getVanhatVastaanotot(vastaanotot.flatMap(_.vanhat))
      (opintopolku, vanhat)
    })

  /**
   * Tarkastaa onko käyttäjällä oikeuksia nähdä oppijat tiedot. Tarkastetaan sekä rekisterinpitäjä-status että
   * lähettävän ja vastaanottavan organisaation oikeudet.
   *
   * @param oppijaOid oppijan oid jonka tietoja halutaan katsella
   * @return true jos käyttäjällä oikeudet nähdä oppijan tiedot
   */
  def hasOppijanKatseluOikeus(oppijaOid: String): Boolean = {
    val securityOperaatiot = new SecurityOperaatiot()
    lazy val aliases = onrIntegration.getAliasesForPersonOids(Set(oppijaOid)).map(aliasResult => aliasResult.allOids)

    def hasHakijaKatseluoikeus(): Boolean =
      val hakijaOikeusOrganisaatiot = securityOperaatiot.getAuthorization(Set(SecurityConstants.SECURITY_ROOLI_HAKENEIDEN_KATSELIJA), organisaatioProvider, true).oikeudellisetOrganisaatiot
      hakijaOikeusOrganisaatiot.nonEmpty && Await.result(aliases.flatMap(allOids => {
        hakemuspalveluClient.checkPermission(AtaruPermissionRequest(allOids, hakijaOikeusOrganisaatiot, Set.empty))
          .map(permissionResult => {
            if (permissionResult.errorMessage.isDefined)
              LOG.error(s"Virhe atarussa: ${permissionResult.errorMessage.get}")
            permissionResult.accessAllowed.getOrElse(false)
          })
      }), 30.seconds)

    def hasOrganisaatioKatseluoikeus(): Boolean =
      val lahettajaOikeusOrganisaatiot = securityOperaatiot.getAuthorization(Set(SecurityConstants.SECURITY_ROOLI_OPPIJOIDEN_KATSELIJA), organisaatioProvider).oikeudellisetOrganisaatiot
      lahettajaOikeusOrganisaatiot.nonEmpty && Await.result(aliases.map(allOids => {
        val opiskeluoikeudet = allOids.flatMap(oppijaNumero => this.opiskeluoikeusParsingService.haeSuoritukset(oppijaNumero, useKoskiSkipTable = false).values.toSet.flatten)
        KoskiUtil.onkoVoimassaolevaLahtokouluOikeus(LocalDate.now, lahettajaOikeusOrganisaatiot, opiskeluoikeudet)
      }), 30.seconds)

    securityOperaatiot.onRekisterinpitaja() || hasHakijaKatseluoikeus() || hasOrganisaatioKatseluoikeus()
  }

  /**
   * Hakee oppijan haut hakemuspalvelusta ja niille nimet koutasta
   *
   * @param oppijaOid Oppijan tunniste, jonka haut haetaan
   * @return Lista Haku-objekteja (hakuOid ja nimi)
   */
  def haeOppijanHaut(oppijaOid: String): Seq[Haku] = {
    val hautMap = Await.result(hakemuspalveluClient.getHenkilonHaut(Seq(oppijaOid)), 30.seconds)
    val hakuOids = hautMap.getOrElse(oppijaOid, Seq.empty)
    hakuOids.flatMap(hakuOid => {
      val koutaHaku = tarjontaIntegration.getHaku(hakuOid)
      if (koutaHaku.isEmpty) {
        LOG.debug(s"Hakemuspalvelusta löytyi hakemus haulle $hakuOid, mutta hakua ei löytynyt Koutasta.")
      }

      koutaHaku.map(haku => {
        val nimi = haku.nimi
        Haku(
          haku.oid,
          HakuNimi(
            Optional.ofNullable(nimi.get("fi").orNull),
            Optional.ofNullable(nimi.get("sv").orNull),
            Optional.ofNullable(nimi.get("en").orNull)
          )
        )
      })
    })
  }

  /**
   * Hakee yksittäisen avain-arvoparin yliajon muutoshistorian
   *
   * @param personOid henkilö jonka yliajon muutoshistoriaa tarkastellaan
   * @param hakuOid   haku jonka yliajon muutoshistoriaa tarkastellaan
   * @param avain     yksittäisen yliajon avain jonka muutoshistoriaa tarkastellaan
   *
   * @return          yliajon muutoshistoriaa vastaava lista YliajonMuutosUI-objekteja
   */
  def haeYliajonMuutosHistoria(personOid: String, hakuOid: String, avain: String): Seq[YliajonMuutosUI] = {
    val muutokset = this.kantaOperaatiot.haeYliajoMuutokset(personOid, hakuOid, avain)
    val virkailijaOidit = muutokset.map(_.virkailijaOid).toSet
    val virkailijat = Await.result(onrIntegration.getPerustiedotByPersonOids(virkailijaOidit), 65.seconds).map(h => h.oidHenkilo -> h).toMap
    muutokset.map(muutos => YliajonMuutosUI(muutos.arvo.toJava, muutos.luotu, virkailijat.get(muutos.virkailijaOid).map(v => (v.etunimet.getOrElse("") + " " + v.sukunimi.getOrElse("")).trim).toJava, muutos.selite))
  }
}
