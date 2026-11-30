package fi.oph.suorituspalvelu.mankeli

import fi.oph.suorituspalvelu.business.*
import fi.oph.suorituspalvelu.integration.{OnrIntegration, TarjontaIntegration}
import fi.oph.suorituspalvelu.integration.client.{AtaruValintalaskentaHakemus, Ensikertalaisuus, HakemuspalveluClient, KoutaHaku, VTSClient}
import fi.oph.suorituspalvelu.yos.YosConstants
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.stereotype.Component

import java.time.{Instant, LocalDate, LocalDateTime, ZoneId}
import java.time.format.DateTimeFormatter
import java.util.concurrent.Executors
import scala.concurrent.{Await, ExecutionContext}
import scala.concurrent.duration.DurationInt

object EnsikertalaisuusConstants {
  val seliteSuoritettuKkTutkinto = "Henkilöllä on VIRTA-järjestelmässä ennen leikkuripäivämäärää suoritettu korkeakoulututkinto"
  val seliteOpiskeluoikeusAlkanut = "Henkilöllä on VIRTA-järjestelmässä ennen leikkuripäivämäärää alkanut korkeakoulutuksen opiskeluoikeus"
  val seliteKkVastaanotto = "Henkilöllä on ennen leikkuripäivämäärää vastaanotettu korkeakoulun opiskelupaikka"
  val seliteSuoritettuKkTutkintoHakemukselta = "Hakemuksella on suoritettu korkeakoulututkinto"
  val seliteSuoritettuKkTutkintoSynteettisesta = "Henkilöllä on VIRTA-järjestelmässä synteettisessä opiskeluoikeudessa ennen leikkuripäivämäärää suoritettu korkeakoulututkinto"

  // Korkeakoulut, joiden opiskeluoikeudet ja niissä suoritetut tutkinnot eivät päätä ensikertalaisuutta (Högskolan på Åland).
  // VIRTA-datassa myöntäjä on oppilaitosnumero.
  // Ratkaiseva tekijä on tietoisesti opiskeluoikeuden myöntäjä, ei tutkinnon: poikkeuskorkeakoulun opiskeluoikeus
  // ohitetaan kokonaan tutkintoineen, ja muun korkeakoulun opiskeluoikeudessa oleva tutkinto huomioidaan aina,
  // vaikka tutkinnon myöntäjäksi olisi merkitty poikkeuskorkeakoulu.
  // Näiden korkeakoulujen paikan vastaanotot ohitetaan valinta-tulos-servicen ensikertalaisuus-rajapinnassa,
  // mutta vain Koutan hakukohteiden osalta: vanhan tarjonnan hakukohteiden vastaanotot päättävät ensikertalaisuuden.
  // Hakemuksella ilmoitetusta tutkinnosta ei tiedetä korkeakoulua, joten se päättää ensikertalaisuuden aina.
  val poikkeusMyontajat: Set[String] = Set(YosConstants.AHVENANMAAN_KK_OPPILAITOSNRO)
}

case class MenettamisenPeruste(peruste: String,
                               paivamaara: LocalDate)

case class EnsikertalaisuusTulos(henkiloOid: String,
                                 hakemusOid: Option[String],
                                 hakuOid: String,
                                 isEnsikertalainen: Boolean,
                                 menettamisenPeruste: Option[MenettamisenPeruste]) {
  def toAvainArvo: AvainArvoContainer = {
    AvainArvoContainer(AvainArvoConstants.ensikertalainenKey, isEnsikertalainen.toString, menettamisenPeruste.map(p => Seq(p.peruste)).getOrElse(Seq.empty))
  }
}

@Component
class EnsikertalaisuusService {

  private val LOG = LoggerFactory.getLogger(classOf[EnsikertalaisuusService])

  @Autowired val kantaOperaatiot: KantaOperaatiot = null
  @Autowired val onrIntegration: OnrIntegration = null
  @Autowired val tarjontaIntegration: TarjontaIntegration = null
  @Autowired val vtsClient: VTSClient = null
  @Autowired val hakemuspalveluClient: HakemuspalveluClient = null

  private val formatter = DateTimeFormatter.ISO_LOCAL_DATE_TIME
  private val helsinkiZone = ZoneId.of("Europe/Helsinki")

  private val OPISKELUOIKEUS_ALKU_RAJA = LocalDate.of(2014, 8, 1)

  implicit val executionContext: ExecutionContext = ExecutionContext.fromExecutor(Executors.newFixedThreadPool(6))

  /**
   * Päättelee ensikertalaisuuden ja palauttaa tuloksen AvainArvoContainerina.
   * Tätä kutsutaan ValintaDataServicestä valintadatan koostamisessa.
   *
   * Opiskeluoikeudet ja hakemus annetaan parametreina, jotta niitä ei haeta uudelleen.
   * VTS-data haetaan tässä metodissa.
   */

  def haeEnsikertalaisuusTulos(
                                henkiloOid: String,
                                haku: KoutaHaku,
                                allOidsForPerson: Set[String],
                                opiskeluoikeudet: Seq[Opiskeluoikeus],
                                hakemus: Option[AtaruValintalaskentaHakemus]
                              ): EnsikertalaisuusTulos = {
    val leikkuriLocalDate = resolveLeikkuriPvm(haku).atZone(helsinkiZone).toLocalDate

    val kkOpiskeluoikeudet = opiskeluoikeudet.collect {
      case o: KKOpiskeluoikeus => o
    }

    // Synteettisten opiskeluoikeuksien tutkintoonjohtavuudesta voidaan sanoa mitään vain siinä tapauksessa että se
    // sisältää valmiin tutkinnon
    val synteettisetJossaTutkinto = opiskeluoikeudet.collect {
      case s: KKSynteettinenOpiskeluoikeus if s.containsKKTutkinto => s
    }

    val vtsEnsikertalaisuudet = Await.result(vtsClient.fetchEnsikertalaisuudet(allOidsForPerson.toSeq), 30.seconds)
    val henkilonVtsData = vtsEnsikertalaisuudet.filter(e => allOidsForPerson.contains(e.personOid))

    val hakemusKkTutkintoVuosi = hakemus.flatMap(h => h.korkeakoulututkintoVuosi)
    val menettamisenPeruste: Option[MenettamisenPeruste] = paatteleMenettamisenPeruste(henkiloOid, leikkuriLocalDate, kkOpiskeluoikeudet, synteettisetJossaTutkinto, henkilonVtsData, hakemusKkTutkintoVuosi)

    EnsikertalaisuusTulos(
      henkiloOid = henkiloOid,
      hakemusOid = hakemus.map(_.hakemusOid),
      hakuOid = haku.oid,
      isEnsikertalainen = menettamisenPeruste.isEmpty,
      menettamisenPeruste = menettamisenPeruste
    )
  }

  /**
   * Puhdas päättelymetodi joka palauttaa AvainArvoContainerin.
   * Kaikki tarvittava data annetaan parametreina.
   */
  def paatteleMenettamisenPeruste(
                                         henkiloOid: String,
                                         leikkuriLocalDate: LocalDate,
                                         kkOpiskeluoikeudet: Seq[KKOpiskeluoikeus],
                                         synteettisetOpiskeluoikeudet: Seq[KKSynteettinenOpiskeluoikeus],
                                         vtsEnsikertalaisuudet: Seq[Ensikertalaisuus],
                                         hakemusKkTutkintoVuosi: Option[Int]
                                       ): Option[MenettamisenPeruste] = {

    // Poikkeuskorkeakoulujen (Högskolan på Åland) opiskeluoikeudet eivät päätä ensikertalaisuutta. Rajaus tehdään tietoisesti
    // opiskeluoikeuden myöntäjän perusteella myös tutkintojen osalta (tarkistukset 1 ja 2), tutkinnon omaa myöntäjää ei katsota.
    val huomioitavatKkOpiskeluoikeudet = kkOpiskeluoikeudet.filterNot(o => EnsikertalaisuusConstants.poikkeusMyontajat.contains(o.myontaja))
    val huomioitavatSynteettisetOpiskeluoikeudet = synteettisetOpiskeluoikeudet.filterNot(o => EnsikertalaisuusConstants.poikkeusMyontajat.contains(o.myontaja))

    // Tarkistus 1: SuoritettuKkTutkinto
    val suoritettuKkTutkinto = tarkistaSuoritettuKkTutkinto(huomioitavatKkOpiskeluoikeudet, leikkuriLocalDate)
    if (suoritettuKkTutkinto.isDefined) {
      return Some(MenettamisenPeruste(EnsikertalaisuusConstants.seliteSuoritettuKkTutkinto, suoritettuKkTutkinto.get))
    }

    // Tarkistus 2: Synteettisessä opiskeluoikeudessa suoritettu KK-tutkinto
    val synteettinenTutkinto = tarkistaSuoritettuKkTutkintoSynteettisista(huomioitavatSynteettisetOpiskeluoikeudet, leikkuriLocalDate)
    if (synteettinenTutkinto.isDefined) {
      return Some(MenettamisenPeruste(EnsikertalaisuusConstants.seliteSuoritettuKkTutkintoSynteettisesta, synteettinenTutkinto.get))
    }

    // Tarkistus 3: OpiskeluoikeusAlkanut
    val opiskeluoikeusAlkanut = tarkistaOpiskeluoikeusAlkanut(huomioitavatKkOpiskeluoikeudet, leikkuriLocalDate)
    if (opiskeluoikeusAlkanut.isDefined) {
      return Some(MenettamisenPeruste(EnsikertalaisuusConstants.seliteOpiskeluoikeusAlkanut, opiskeluoikeusAlkanut.get))
    }

    // Tarkistus 4: KkVastaanotto (VTS)
    val kkVastaanotto = tarkistaKkVastaanotto(vtsEnsikertalaisuudet, leikkuriLocalDate)
    if (kkVastaanotto.isDefined) {
      return Some(MenettamisenPeruste(EnsikertalaisuusConstants.seliteKkVastaanotto, kkVastaanotto.get))
    }

    // Tarkistus 5: SuoritettuKkTutkintoHakemukselta
    if (hakemusKkTutkintoVuosi.isDefined) {
      return Some(MenettamisenPeruste(EnsikertalaisuusConstants.seliteSuoritettuKkTutkintoHakemukselta, LocalDate.of(hakemusKkTutkintoVuosi.get, 1, 1)))
    }
    None
  }

  def resolveLeikkuriPvm(haku: KoutaHaku): Instant = {
    val hakuajat = haku.hakuajat.flatMap(_.paattyy)
    if (hakuajat.isEmpty) {
      throw new RuntimeException(s"Haulla ${haku.oid} ei ole päättymispäivämäärää hakuajoissa!")
    }
    hakuajat
      .map(paattyy => LocalDateTime.parse(paattyy, formatter).atZone(helsinkiZone).toInstant)
      .max
  }

  /**
   * Tarkistus 1: Onko henkilöllä suoritettu KK-tutkinto ennen leikkuripäivämäärää?
   * Palauttaa aikaisimman valmistumispäivän jos löytyy.
   */
  private def tarkistaSuoritettuKkTutkinto(kkOpiskeluoikeudet: Seq[KKOpiskeluoikeus], leikkuriLocalDate: LocalDate): Option[LocalDate] = {
    val suoritusPvmt = kkOpiskeluoikeudet.flatMap {
      _.suoritukset.collect {
        case t: KKTutkinto if t.supaTila == SuoritusTila.VALMIS => t.suoritusPvm
      }.flatten
    }

    val aikaisinPvm = suoritusPvmt.sorted.headOption
    aikaisinPvm.filter(pvm => pvm.isBefore(leikkuriLocalDate))
  }

  /**
   * Tarkistus 2: Onko henkilöllä synteettisessä opiskeluoikeudessa suoritettu KK-tutkinto ennen leikkuripäivämäärää?
   */
  private def tarkistaSuoritettuKkTutkintoSynteettisista(
    synteettisetOpiskeluoikeudet: Seq[KKSynteettinenOpiskeluoikeus],
    leikkuriLocalDate: LocalDate
  ): Option[LocalDate] = {
    val suoritusPvmt = synteettisetOpiskeluoikeudet.flatMap {
      _.suoritukset.collect {
        case t: KKTutkinto if t.supaTila == SuoritusTila.VALMIS => t.suoritusPvm
      }.flatten
    }

    val aikaisinPvm = suoritusPvmt.sorted.headOption
    aikaisinPvm.filter(pvm => pvm.isBefore(leikkuriLocalDate))
  }

  /**
   * Tarkistus 3: Onko henkilöllä tutkintoon johtava KK-opiskeluoikeus joka on alkanut 1.8.2014 jälkeen
   * ja ennen leikkuripäivämäärää? Se missä tilassa opiskeluoikeus on tällä hetkellä ei ole merkityksellistä.
   */
  private def tarkistaOpiskeluoikeusAlkanut(kkOpiskeluoikeudet: Seq[Opiskeluoikeus], leikkuriLocalDate: LocalDate): Option[LocalDate] = {
    val alkuPvmt = kkOpiskeluoikeudet.collect {
      case o: KKOpiskeluoikeus if o.isTutkintoonJohtava =>
        o.alkuPvm
    }.filter(pvm => !pvm.isBefore(OPISKELUOIKEUS_ALKU_RAJA))

    val aikaisinPvm = alkuPvmt.sorted.headOption
    aikaisinPvm.filter(pvm => pvm.isBefore(leikkuriLocalDate))
  }

  /**
   * Tarkistus 4: Onko henkilöllä ensikertalaisuus päättynyt VTS:n mukaan ennen leikkuripäivämäärää?
   */
  private def tarkistaKkVastaanotto(henkilonVtsData: Seq[Ensikertalaisuus], leikkuriLocalDate: LocalDate): Option[LocalDate] = {
    val paattymisPvmt = henkilonVtsData.flatMap(_.paattyi).map(Instant.parse(_).atZone(ZoneId.of("Europe/Helsinki")).toLocalDate)
    val aikaisin = paattymisPvmt.sorted.headOption
    aikaisin.filter(pvm => pvm.isBefore(leikkuriLocalDate))
  }
}
