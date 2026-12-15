package fi.oph.suorituspalvelu.parsing.koski

import fi.oph.suorituspalvelu.business.{AmmatillinenOpiskeluoikeus, GeneerinenOpiskeluoikeus, Lahtokoulu, LahtokouluTyyppi, Opiskeluoikeus, PerusopetukseenValmistavaOpetus, PerusopetuksenOpiskeluoikeus, PerusopetuksenOppiaine, PerusopetuksenOppimaara, SuoritusTila, Telma, Tuva, VapaaSivistystyo}
import fi.oph.suorituspalvelu.resource.api.LahtokouluAuthorization
import fi.oph.suorituspalvelu.util.KoodistoProvider

import java.time.LocalDate
import scala.jdk.OptionConverters.*

val NOT_DEFINED_PLACEHOLDER = "_"

object KoskiUtil {

  val KOODISTO_OPPIAINEET = "koskioppiaineetyleissivistava"

  val sisallytettavatEiPakollisetKielet = Set("A2", "B2")

  val YHTEISET_AINEET = List(
    "AI",
    "A1",
    "B1",
    "MA",
    "BI",
    "GE",
    "FY",
    "KE",
    "HI",
    "YH",
    "LI",
    "TE",
    "MU",
    "KU",
    "KS",
    "KO"
  )

  val KATSOMUSAINEET = List(
    "ET",
    "KT"
  )

  // Muista kuin katsomuaineista pitää olla kaikki, ja katsomusaineista jompi kumpi. Tässä ei voi käyttää oppiaineen
  // pakollisuusvipua, koska tarkoitus on tunnistaa tilanne jossa arvosana (ja sitä kautta koko aine) puuttuu
  def yhteisenAineenArvosanaPuuttuu(aineet: Seq[PerusopetuksenOppiaine]): Boolean =
    !vaaditutYhteisetAineet(aineet).forall(yhteinenAine => aineet.exists(oppimaaranAine => oppimaaranAine.koodi.arvo == yhteinenAine)) ||
      !KATSOMUSAINEET.exists(yhteinenAine => aineet.exists(oppimaaranAine => oppimaaranAine.koodi.arvo == yhteinenAine))

  def vaaditutYhteisetAineet(aineet: Seq[PerusopetuksenOppiaine]): List[String] = 
    if (b1KieliEiOlePakollinen(aineet))
      YHTEISET_AINEET.filterNot(_ == "B1")
    else
      YHTEISET_AINEET

  private def b1KieliEiOlePakollinen(aineet: Seq[PerusopetuksenOppiaine]): Boolean = {
      def loytyyKieli(kieli: String, aiOppimaarat: Set[String]): Boolean =
        aineet.exists { aine =>
          val aineKoodi = aine.koodi.arvo
          val kieliKoodi = aine.kieli.map(_.arvo)
          
          (aineKoodi == "AI" && kieliKoodi.exists(aiOppimaarat.contains)) || (Set("AOM", "A1", "A2").contains(aineKoodi) && kieliKoodi.contains(kieli))
        }
      val suomiSuoritettu = loytyyKieli("FI", Set("AI1", "AI7"))
      val ruotsiSuoritettu = loytyyKieli("SV", Set("AI2", "AI8"))

      suomiSuoritettu && ruotsiSuoritettu
}

  def includePerusopetuksenOppiaine(osaSuoritus: KoskiOsaSuoritus, pakollistenKoodit: Set[String], koodistoProvider: KoodistoProvider): Boolean = {
    val oppiaineKoodi = osaSuoritus.koulutusmoduuli.get.tunniste.get.koodiarvo
    val oppiaineKoodistoUri = osaSuoritus.koulutusmoduuli.get.tunniste.get.koodistoUri

    val hasArviointi = osaSuoritus.arviointi.isDefined
    val isKoulukohtainen = !koodistoProvider.haeKoodisto(KOODISTO_OPPIAINEET).contains(oppiaineKoodi) || oppiaineKoodistoUri != KOODISTO_OPPIAINEET
    val aineTiedossa = !"XX".equals(oppiaineKoodi)
    val pakollinen = osaSuoritus.koulutusmoduuli.exists(km => km.pakollinen.exists(p => p))
    val sisallytettavaEiPakollinenKieli = sisallytettavatEiPakollisetKielet.contains(oppiaineKoodi)
    val laajuusVahintaan2vvk = osaSuoritus.koulutusmoduuli.exists(km => km.laajuus.exists(l => l.arvo >= 2))
    val onValinnainenJollaPakollinenVastine = !pakollinen && pakollistenKoodit.contains(oppiaineKoodi)

    hasArviointi && !isKoulukohtainen && aineTiedossa && (pakollinen || sisallytettavaEiPakollinenKieli || (laajuusVahintaan2vvk && onValinnainenJollaPakollinenVastine))
  }

  def getLahtokouluMetadata(opiskeluoikeudet: Set[Opiskeluoikeus]): Seq[Lahtokoulu] =
    opiskeluoikeudet.collect {
      case oo: PerusopetuksenOpiskeluoikeus => oo.suoritukset.collect {
        // jos vuosiluokan suoritus on kesken ja tiedot tuotu SUPAan tiedetään että henkilö on 7-9. -luokkalainen. Jos valmis (tai ehkä keskeytynyt?) voi olla esim. kk-hakija
        // ylimääräiset lähtökoulut eivät kuitenkaan haittaa koska opoille näytetään vain kuluva ja seuraava vuosi
        case s: PerusopetuksenOppimaara => s.lahtokoulut
      }.flatten
      case oo: AmmatillinenOpiskeluoikeus => oo.suoritukset.collect {
        case s: Telma => s.lahtokoulut
      }.flatten
      case oo: GeneerinenOpiskeluoikeus => oo.suoritukset.collect {
        case s: Tuva => s.lahtokoulut
        case s: VapaaSivistystyo => s.lahtokoulut
        case s: PerusopetukseenValmistavaOpetus => s.lahtokoulut
      }.flatten
    }.flatten.toSeq.sortBy(ov => ov.suorituksenAlku)

  /**
   * Luo lähtökoulutietojen perusteella ajallisen jatkumon oppilaitoksista joiden (tietyillä) rooleilla on oikeus
   * tarkastella henkilön tietoja niin että oikeus on yhdellä oppilaitoksella kerrallaan. Listaa luodaan seuraavasti:
   * - oikeus alkaa relevantin suorituksen alkupäivästä
   * - oikeus päättyy siihen päivään (ei-inklusiivinen) kun ajallisesti seuraava oikeus alkaa
   * - jos ajallisesti seuraavaa oikeutta ei ole, oikeus päättyy seuraavan vuoden tammikuun loppuun
   * - jos suoritus on kesken päättymispäivää ei ole määritelty
   *
   * HUOM: Tämä on hakemuspalvelulle palautettava jatkumo, jossa peräkkäisten oikeuksien väliin ei jää aukkoja: oikeus
   * jatkuu seuraavan alkuun vaikka suorituksen päättymisvuotta seuraavan vuoden tammikuun loppu olisi jo mennyt.
   * Tarkastusnäkymän oikeudet luodaan erikseen, ks. [[luoTarkastusnakymanLahtokouluAuthorizations]].
   *
   * @param lahtokoulut lähtökoulutiedot joiden perusteella oikeudet luodaan
   * @return
   */
  def luoLahtokouluAuthorizations(lahtokoulut: Seq[Lahtokoulu]): Seq[LahtokouluAuthorization] =
    if(lahtokoulut.isEmpty)
      Seq.empty
    else {
      val aikajarjestetyt = lahtokoulut.sortBy(l => (l.suorituksenAlku, l.suorituksenLoppu.getOrElse(LocalDate.MAX)))
      aikajarjestetyt.zip(aikajarjestetyt.tail.map(e => Some(e)) :+ None).map((curr, next) => {
        val loppuPaivamaara =
          (curr.suorituksenLoppu, next.map(n => n.suorituksenAlku)) match
            case (None, None) => None
            case (Some(currLoppu), None) => Some(LocalDate.parse(s"${currLoppu.getYear + 1}-02-01")) // loppupäivä ei-inklusiivinen
            case (_, Some(nextAlku)) => Some(nextAlku)
        LahtokouluAuthorization(curr.oppilaitosOid, curr.suorituksenAlku, loppuPaivamaara.toJava, curr.luokka, curr.suoritusTyyppi.toString)
      })
    }

  /**
   * Luo lähtökoulutietojen perusteella oikeudet joiden perusteella lähettävän katselija näkee henkilön tarkastusnäkymässä.
   * Sääntö on muuten sama kuin hakemuspalvelulle palautettavassa jatkumossa (ks. [[luoLahtokouluAuthorizations]]), mutta:
   * - oikeus päättyy viimeistään suorituksen päättymisvuotta seuraavan vuoden tammikuun loppuun, vaikka ajallisesti
   *   seuraava lähtökoulu alkaisi vasta tämän jälkeen (oikeuksien väliin voi siis jäädä aukko)
   * - ajallisesti seuraava on ensimmäinen lähtökoulu jonka (alkupäivä, loppupäivä) on aidosti myöhempi. Lähtökoulut joilla
   *   on sama alku- ja loppupäivä ovat siis rinnakkaisia eivätkä katkaise toisiaan (lopputulos ei riipu lähdedatan
   *   järjestyksestä)
   * - lähtökoulu jonka loppupäivä on ennen alkupäivää ei katkaise muiden lähtökoulujen oikeuksia. Tällainen syntyy kun
   *   virkailija syöttää käsin jo vahvistetun oppimäärän: alkupäivä on syöttöpäivä ja loppupäivä aiempi vahvistuspäivä
   *   (ks. VirkailijaToSuoritusConverter). Lähtökoulu ei siis kuvaa ajanjaksoa jolloin henkilö olisi siirtynyt uuteen
   *   kouluun, eikä siitä synny omaakaan oikeutta jos jälkitarkastelu on jo päättynyt. Ilman tätä rajausta vanhan
   *   oppimäärän syöttäminen poistaisi henkilön nykyisen koulun (esim. TUVA) näkyvistä.
   * - loppupäivä ei koskaan ole ennen alkupäivää
   *
   * HUOM: Sama sääntö on toteutettu myös kantakyselynä, ks. KantaOperaatiot.haeLahtokoulunOppilaat. Jos sääntöä muutetaan,
   * molemmat pitää muuttaa.
   *
   * @param lahtokoulut lähtökoulutiedot joiden perusteella oikeudet luodaan
   */
  def luoTarkastusnakymanLahtokouluAuthorizations(lahtokoulut: Seq[Lahtokoulu]): Seq[LahtokouluAuthorization] = {
    def loppu(l: Lahtokoulu): LocalDate = l.suorituksenLoppu.getOrElse(LocalDate.MAX)
    def onMyohempi(a: Lahtokoulu, b: Lahtokoulu): Boolean =
      a.suorituksenAlku.isAfter(b.suorituksenAlku) || (a.suorituksenAlku.isEqual(b.suorituksenAlku) && loppu(a).isAfter(loppu(b)))

    // lähtökoulu jonka loppu on ennen alkua (käsin syötetty, jo vahvistettu oppimäärä) ei katkaise muita
    def voiKatkaista(l: Lahtokoulu): Boolean = !loppu(l).isBefore(l.suorituksenAlku)

    val aikajarjestetyt = lahtokoulut.sortBy(l => (l.suorituksenAlku, loppu(l)))
    aikajarjestetyt.map(curr => {
      // jälkitarkastelu päättyy suorituksen päättymisvuotta seuraavan vuoden tammikuun loppuun (loppupäivä ei-inklusiivinen)
      val jalkitarkastelunLoppu = curr.suorituksenLoppu.map(currLoppu => LocalDate.of(currLoppu.getYear + 1, 2, 1))
      val seuraavanAlku = aikajarjestetyt.find(l => onMyohempi(l, curr) && voiKatkaista(l)).map(n => n.suorituksenAlku)
      val loppuPaivamaara = (jalkitarkastelunLoppu ++ seuraavanAlku).minOption
        .map(l => if (l.isBefore(curr.suorituksenAlku)) curr.suorituksenAlku else l)
      LahtokouluAuthorization(curr.oppilaitosOid, curr.suorituksenAlku, loppuPaivamaara.toJava, curr.luokka, curr.suoritusTyyppi.toString)
    })
  }

  /**
   * Kertoo onko jollakin annetuista oppilaitoksista ajanhetkellä voimassa oleva lähtökouluun perustuva oikeus tarkastella
   * henkilön tietoja tarkastusnäkymässä. Päättely tehdään tarkastusnäkymän säännöllä
   * (ks. [[luoTarkastusnakymanLahtokouluAuthorizations]]), eli oikeus päättyy heti kun henkilön ajallisesti seuraava
   * lähtökoulu alkaa, ja viimeistään suorituksen päättymisvuotta seuraavan vuoden tammikuun loppuun.
   *
   * @param ajanhetki         Ajanhetki jolloin tarkastelu suoritetaan
   * @param oppilaitosOids    Oppilaitokset joiden oikeuksia tarkastellaan
   * @param opiskeluoikeudet  Suoritustiedot joista lähtökoulut haetaan (kaikkien henkilön aliasten suoritukset)
   */
  def onkoVoimassaolevaLahtokouluOikeus(ajanhetki: LocalDate, oppilaitosOids: Set[String], opiskeluoikeudet: Set[Opiskeluoikeus]): Boolean =
    luoTarkastusnakymanLahtokouluAuthorizations(getLahtokouluMetadata(opiskeluoikeudet)).exists(a =>
      oppilaitosOids.contains(a.oppilaitosOid) &&
        // loppupäivä on ei-inklusiivinen
        a.loppuPaivamaara.toScala.forall(loppu => loppu.isAfter(ajanhetki)))

  /**
   * Kertoo löytyykö suorituksista kriteerit täyttäviä lähtökouluja. Tätä tietoa käytetään ratkaisemaan pitääkö
   * muuttuneet KOSKI-tiedot päivittää SUPAan (lähtökohta on että jos henkilön tiedot näkyvät tarkastusnäkymässä niin
   * pitää päivittää).
   *
   * HUOM: Lähettävän katselijan katseluoikeus ratkaistaan erikseen (ks. [[onkoVoimassaolevaLahtokouluOikeus]]), ja se
   * päättyy heti kun henkilön seuraava lähtökoulu alkaa. Tämä päättely on siis tarkoituksella väljempi: tiedot
   * päivittyvät aina kun ne näkyvät jollekin, mutta päivittyminen ei katkea lähtökoulun vaihtuessa.
   *
   * @param ajanhetki         Ajanhetki jolloin tarkastelu suoritetaan, ts. onko tällä ajanhetkellä kriteerit (oppilaitos, tyyppi)
   *                          täyttäviä lähtökouluja (eri asia kuin suoritustietojen ajanhetki). Periaatteena on että
   *                          lähtökoulu on voimassa vielä suorituksen valmistumis- tai keskeytymispäivästä seuraavan vuoden
   *                          tammikuun loppuun.
   * @param oppilaitosOids    Jos tämä määritelty, haetaan vain määriteltyjä oppilaitoksia
   * @param lahtokouluTyypit  Jos tämä määritelty, haetaan vain tietyn tyyppisiä lähtökouluja
   * @param opiskeluoikeudet  Suoritustiedot joista lähtökouluja haetaan
   *
   * @return Löytyykö annetuista suoritustiedoista jokin kriteerit täyttävä lähtökoulu annetulla ajanhetkellä
   */
  def onkoJokinLahtokoulu(ajanhetki: LocalDate, oppilaitosOids: Option[Set[String]], lahtokouluTyypit: Option[Set[LahtokouluTyyppi]], opiskeluoikeudet: Set[Opiskeluoikeus]): Boolean =
    val ohjausvastuut = getLahtokouluMetadata(opiskeluoikeudet)

    ohjausvastuut.exists(o =>
      (oppilaitosOids.isEmpty || oppilaitosOids.exists(_.contains(o.oppilaitosOid))) &&
        (lahtokouluTyypit.isEmpty || lahtokouluTyypit.exists(_.contains(o.suoritusTyyppi))) &&
        // katseluoikeus on suorituksen päättymisvuotta seuraavan vuoden tammikuun loppuun
        (o.suorituksenLoppu.isEmpty || o.suorituksenLoppu.exists(l => !LocalDate.parse(s"${l.getYear + 1}-01-31").isBefore(ajanhetki))))

}
