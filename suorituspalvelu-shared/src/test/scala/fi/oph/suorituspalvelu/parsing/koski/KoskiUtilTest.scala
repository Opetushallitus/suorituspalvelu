package fi.oph.suorituspalvelu.parsing.koski

import fi.oph.suorituspalvelu.business.LahtokouluTyyppi.VUOSILUOKKA_9
import fi.oph.suorituspalvelu.business.SuoritusTila.{KESKEN, VALMIS}
import fi.oph.suorituspalvelu.business.{AmmatillinenOpiskeluoikeus, AmmatillinenPerustutkinto, AmmattiTutkinto, Arvosana, ErikoisAmmattiTutkinto, GeneerinenOpiskeluoikeus, Koodi, Laajuus, Lahtokoulu, LahtokouluTyyppi, Opiskeluoikeus, Oppilaitos, PerusopetuksenOpiskeluoikeus, PerusopetuksenOppiaine, PerusopetuksenOppimaara, PerusopetuksenOppimaaranOppiaineidenSuoritus, Suoritus, SuoritusTila, Telma, Tuva, VapaaSivistystyo}
import fi.oph.suorituspalvelu.integration.KoskiIntegration
import fi.oph.suorituspalvelu.integration.client.Koodisto
import fi.oph.suorituspalvelu.parsing.koski.{Kielistetty, KoskiArviointi, KoskiErityisenTuenPaatos, KoskiKoodi, KoskiKotiopetusjakso, KoskiKoulutusModuuli, KoskiLaajuus, KoskiLisatiedot, KoskiOpiskeluoikeusJakso, KoskiOpiskeluoikeusTila, KoskiOsaSuoritus, KoskiParser, KoskiToSuoritusConverter, KoskiUtil}
import fi.oph.suorituspalvelu.resource.api.LahtokouluAuthorization
import fi.oph.suorituspalvelu.util.KoodistoProvider
import org.junit.jupiter.api.TestInstance.Lifecycle
import org.junit.jupiter.api.{Assertions, BeforeAll, Test, TestInstance}

import java.io.ByteArrayInputStream
import java.time.LocalDate
import java.util.{Optional, UUID}
import scala.jdk.OptionConverters.*

@Test
@TestInstance(Lifecycle.PER_CLASS)
class KoskiUtilTest {

  @Test def testIsYsiluokkalainenEiSuoritusta(): Unit =
    Assertions.assertFalse(KoskiUtil.onkoJokinLahtokoulu(LocalDate.now, None, Some(Set(LahtokouluTyyppi.VUOSILUOKKA_9)), Set.empty))

  @Test def testIsYsiluokkalainenTrue(): Unit =
    val opiskeluoikeus = PerusopetuksenOpiskeluoikeus(
      tunniste = UUID.randomUUID(),
      oid = None,
      oppilaitosOid = "1.2.3",
      suoritukset = Set(
        PerusopetuksenOppimaara(
          tunniste = UUID.randomUUID(),
          versioTunniste = None,
          oppilaitos = Oppilaitos(Kielistetty(None, None, None), "1.2.3"),
          luokka = None,
          luokkaAste = None,
          koskiTila = null,
          supaTila = SuoritusTila.KESKEN,
          suoritusKieli = null,
          koulusivistyskieli = Set.empty,
          yksilollistaminen = None,
          aloitusPaivamaara = None,
          vahvistusPaivamaara = Some(LocalDate.now()),
          keskeytysPaivamaara = None,
          aineet = Seq.empty,
          lahtokoulut = List(Lahtokoulu(LocalDate.now().minusDays(1), Some(LocalDate.now()), "1.2.3", Some(LocalDate.now.getYear), "9A", SuoritusTila.KESKEN, None, VUOSILUOKKA_9)),
          syotetty = false,
          vuosiluokkiinSitoutumatonOpetus = false
        )
      ),
      lisatiedot = None,
      tila = KESKEN,
      jaksot = List.empty
    )
    Assertions.assertTrue(KoskiUtil.onkoJokinLahtokoulu(LocalDate.now, None, Some(Set(VUOSILUOKKA_9)), Set(opiskeluoikeus)))

  @Test def testIsYsiluokkalainenValmisPerusopetus(): Unit =
    val vahvistusPaivamaara = LocalDate.parse("2025-06-01")
    val opiskeluoikeus = PerusopetuksenOpiskeluoikeus(
      tunniste = UUID.randomUUID(),
      oid = None,
      oppilaitosOid = "1.2.3",
      suoritukset = Set(
        PerusopetuksenOppimaara(
          tunniste = UUID.randomUUID(),
          versioTunniste = None,
          oppilaitos = Oppilaitos(Kielistetty(None, None, None), "1.2.3"),
          luokka = None,
          luokkaAste = None,
          koskiTila = null,
          supaTila = SuoritusTila.VALMIS,
          suoritusKieli = null,
          koulusivistyskieli = Set.empty,
          yksilollistaminen = None,
          aloitusPaivamaara = Some(LocalDate.now()),
          vahvistusPaivamaara = Some(LocalDate.now()),
          keskeytysPaivamaara = None,
          aineet = Seq.empty,
          lahtokoulut = List(Lahtokoulu(LocalDate.now(), Some(LocalDate.now()), "1.2.3", Some(LocalDate.now.getYear), "9A", SuoritusTila.VALMIS, None, VUOSILUOKKA_9)),
          syotetty = false,
          vuosiluokkiinSitoutumatonOpetus = false
        ),
      ),
      lisatiedot = None,
      tila = SuoritusTila.VALMIS,
      jaksot = List.empty
    )
    Assertions.assertTrue(KoskiUtil.onkoJokinLahtokoulu(LocalDate.now, None, Some(Set(VUOSILUOKKA_9)), Set(opiskeluoikeus)))

  @Test def testLuoLahtokouluAuthorizations(): Unit =
    val lahtokoulu1 = Lahtokoulu(LocalDate.parse("2024-08-18"), Some(LocalDate.parse("2025-03-31")), "ensimmäinen", Some(LocalDate.now.getYear), "9A", SuoritusTila.KESKEYTYNYT, None, VUOSILUOKKA_9)
    val lahtokoulu2 = Lahtokoulu(LocalDate.parse("2025-01-01"), Some(LocalDate.parse("2025-05-31")), "toinen", Some(LocalDate.now.getYear), "9A", SuoritusTila.KESKEN, None, VUOSILUOKKA_9)

    Assertions.assertEquals(Seq(
      // ensimmäisen autorisaation loppu on toisen alku koska menevät limittäin
      LahtokouluAuthorization(lahtokoulu1.oppilaitosOid, lahtokoulu1.suorituksenAlku, Optional.of(lahtokoulu2.suorituksenAlku), "9A", lahtokoulu1.suoritusTyyppi.toString),
      // toisen autorisaation loppu on seuraavan vuoden tammikuun loppu (ei-inklusiivinen)
      LahtokouluAuthorization(lahtokoulu2.oppilaitosOid, lahtokoulu2.suorituksenAlku, Optional.of(LocalDate.parse("2026-02-01")), "9A", lahtokoulu2.suoritusTyyppi.toString)
    ), KoskiUtil.luoLahtokouluAuthorizations(Seq(
      // varmistetaan ettei lähdedatan järjestys merkitse
      lahtokoulu2,
      lahtokoulu1
    )))

  @Test def testTarkastusnakymanLahtokouluAuthorizationsTammikuunLoppuRajaa(): Unit =
    val lahtokoulu1 = Lahtokoulu(LocalDate.parse("2022-08-18"), Some(LocalDate.parse("2023-06-03")), "ensimmäinen", Some(2023), "9A", SuoritusTila.VALMIS, None, VUOSILUOKKA_9)
    val lahtokoulu2 = Lahtokoulu(LocalDate.parse("2024-08-10"), None, "toinen", Some(2025), "TUVA", SuoritusTila.KESKEN, None, LahtokouluTyyppi.TUVA)

    Assertions.assertEquals(Seq(
      // ensimmäinen autorisaatio päättyy seuraavan vuoden tammikuun loppuun vaikka seuraava lähtökoulu alkaa vasta myöhemmin
      LahtokouluAuthorization(lahtokoulu1.oppilaitosOid, lahtokoulu1.suorituksenAlku, Optional.of(LocalDate.parse("2024-02-01")), "9A", lahtokoulu1.suoritusTyyppi.toString),
      // keskeneräisellä viimeisellä autorisaatiolla ei ole loppua
      LahtokouluAuthorization(lahtokoulu2.oppilaitosOid, lahtokoulu2.suorituksenAlku, Optional.empty, "TUVA", lahtokoulu2.suoritusTyyppi.toString)
    ), KoskiUtil.luoTarkastusnakymanLahtokouluAuthorizations(Seq(lahtokoulu1, lahtokoulu2)))

    // hakemuspalvelulle palautettavassa jatkumossa ei ole aukkoja, eli ensimmäinen autorisaatio jatkuu seuraavan alkuun
    Assertions.assertEquals(Seq(
      LahtokouluAuthorization(lahtokoulu1.oppilaitosOid, lahtokoulu1.suorituksenAlku, Optional.of(lahtokoulu2.suorituksenAlku), "9A", lahtokoulu1.suoritusTyyppi.toString),
      LahtokouluAuthorization(lahtokoulu2.oppilaitosOid, lahtokoulu2.suorituksenAlku, Optional.empty, "TUVA", lahtokoulu2.suoritusTyyppi.toString)
    ), KoskiUtil.luoLahtokouluAuthorizations(Seq(lahtokoulu1, lahtokoulu2)))

  @Test def testTarkastusnakymanLahtokouluAuthorizationsSamatPaivamaaratOvatRinnakkaisia(): Unit =
    val lahtokoulu1 = Lahtokoulu(LocalDate.parse("2024-08-18"), None, "ensimmäinen", Some(2025), "9A", SuoritusTila.KESKEN, None, VUOSILUOKKA_9)
    val lahtokoulu2 = Lahtokoulu(LocalDate.parse("2024-08-18"), None, "toinen", Some(2025), "TUVA", SuoritusTila.KESKEN, None, LahtokouluTyyppi.TUVA)

    // lähtökoulut joilla on sama alku- ja loppupäivä eivät katkaise toisiaan, eikä lähdedatan järjestys vaikuta lopputulokseen
    val odotettu = Set(
      LahtokouluAuthorization(lahtokoulu1.oppilaitosOid, lahtokoulu1.suorituksenAlku, Optional.empty, "9A", lahtokoulu1.suoritusTyyppi.toString),
      LahtokouluAuthorization(lahtokoulu2.oppilaitosOid, lahtokoulu2.suorituksenAlku, Optional.empty, "TUVA", lahtokoulu2.suoritusTyyppi.toString)
    )
    Assertions.assertEquals(odotettu, KoskiUtil.luoTarkastusnakymanLahtokouluAuthorizations(Seq(lahtokoulu1, lahtokoulu2)).toSet)
    Assertions.assertEquals(odotettu, KoskiUtil.luoTarkastusnakymanLahtokouluAuthorizations(Seq(lahtokoulu2, lahtokoulu1)).toSet)

  @Test def testTarkastusnakymanLahtokouluAuthorizationsLoppuEiEnnenAlkua(): Unit =
    // esim. käsin syötetty suoritus jonka alkupäivä on syöttöpäivä ja loppupäivä aiempi valmistumispäivä
    val lahtokoulu = Lahtokoulu(LocalDate.parse("2026-03-01"), Some(LocalDate.parse("2020-06-01")), "oppilaitos", Some(2026), "9A", SuoritusTila.VALMIS, None, VUOSILUOKKA_9)

    Assertions.assertEquals(Seq(
      LahtokouluAuthorization(lahtokoulu.oppilaitosOid, lahtokoulu.suorituksenAlku, Optional.of(lahtokoulu.suorituksenAlku), "9A", lahtokoulu.suoritusTyyppi.toString)
    ), KoskiUtil.luoTarkastusnakymanLahtokouluAuthorizations(Seq(lahtokoulu)))

  @Test def testTarkastusnakymanLahtokouluAuthorizationsLoppuEnnenAlkuaEiKatkaise(): Unit =
    val tuva = Lahtokoulu(LocalDate.parse("2025-08-10"), None, "tuva", Some(2026), "TUVA", SuoritusTila.KESKEN, None, LahtokouluTyyppi.TUVA)
    // käsin syötetty vanha oppimäärä: alkupäivä on syöttöpäivä ja loppupäivä aiempi vahvistuspäivä
    val syotetty = Lahtokoulu(LocalDate.parse("2025-10-01"), Some(LocalDate.parse("2020-06-01")), "syotetty", Some(2025), "9A", SuoritusTila.VALMIS, None, VUOSILUOKKA_9)

    val odotettu = Seq(
      // syötetty oppimäärä ei katkaise TUVA-koulun oikeutta vaikka sen alkupäivä on myöhempi
      LahtokouluAuthorization(tuva.oppilaitosOid, tuva.suorituksenAlku, Optional.empty, "TUVA", tuva.suoritusTyyppi.toString),
      // eikä siitä synny omaa oikeutta koska jälkitarkastelu on päättynyt ennen syöttöpäivää
      LahtokouluAuthorization(syotetty.oppilaitosOid, syotetty.suorituksenAlku, Optional.of(syotetty.suorituksenAlku), "9A", syotetty.suoritusTyyppi.toString)
    )
    Assertions.assertEquals(odotettu, KoskiUtil.luoTarkastusnakymanLahtokouluAuthorizations(Seq(tuva, syotetty)))
    Assertions.assertEquals(odotettu, KoskiUtil.luoTarkastusnakymanLahtokouluAuthorizations(Seq(syotetty, tuva)))

  @Test def testTarkastusnakymanLahtokouluAuthorizationsLoppuAlkupaivanaKatkaisee(): Unit =
    val vanha = Lahtokoulu(LocalDate.parse("2024-08-18"), None, "vanha", Some(2025), "9A", SuoritusTila.KESKEN, None, VUOSILUOKKA_9)
    // käsin syötetty oppimäärä joka on vahvistettu syöttöpäivänä (loppu ei ole ennen alkua)
    val syotetty = Lahtokoulu(LocalDate.parse("2025-06-01"), Some(LocalDate.parse("2025-06-01")), "syotetty", Some(2025), "9B", SuoritusTila.VALMIS, None, VUOSILUOKKA_9)

    Assertions.assertEquals(Seq(
      LahtokouluAuthorization(vanha.oppilaitosOid, vanha.suorituksenAlku, Optional.of(syotetty.suorituksenAlku), "9A", vanha.suoritusTyyppi.toString),
      LahtokouluAuthorization(syotetty.oppilaitosOid, syotetty.suorituksenAlku, Optional.of(LocalDate.parse("2026-02-01")), "9B", syotetty.suoritusTyyppi.toString)
    ), KoskiUtil.luoTarkastusnakymanLahtokouluAuthorizations(Seq(vanha, syotetty)))

  private def perusopetuksenOpiskeluoikeus(lahtokoulu: Lahtokoulu): Opiskeluoikeus =
    PerusopetuksenOpiskeluoikeus(
      tunniste = UUID.randomUUID(),
      oid = None,
      oppilaitosOid = lahtokoulu.oppilaitosOid,
      suoritukset = Set(
        PerusopetuksenOppimaara(
          tunniste = UUID.randomUUID(),
          versioTunniste = None,
          oppilaitos = Oppilaitos(Kielistetty(None, None, None), lahtokoulu.oppilaitosOid),
          luokka = None,
          luokkaAste = None,
          koskiTila = null,
          supaTila = lahtokoulu.tila,
          suoritusKieli = null,
          koulusivistyskieli = Set.empty,
          yksilollistaminen = None,
          aloitusPaivamaara = Some(lahtokoulu.suorituksenAlku),
          vahvistusPaivamaara = None,
          keskeytysPaivamaara = None,
          aineet = Seq.empty,
          lahtokoulut = List(lahtokoulu),
          syotetty = false,
          vuosiluokkiinSitoutumatonOpetus = false
        )
      ),
      lisatiedot = None,
      tila = lahtokoulu.tila,
      jaksot = List.empty
    )

  @Test def testOnkoVoimassaolevaLahtokouluOikeusKoulunVaihto(): Unit =
    val vanha = "1.2.246.562.10.95136889433"
    val uusi = "1.2.246.562.10.95136889434"
    val opiskeluoikeudet = Set(
      perusopetuksenOpiskeluoikeus(Lahtokoulu(LocalDate.parse("2024-08-18"), Some(LocalDate.parse("2024-10-01")), vanha, Some(2025), "9A", SuoritusTila.KESKEYTYNYT, None, VUOSILUOKKA_9)),
      perusopetuksenOpiskeluoikeus(Lahtokoulu(LocalDate.parse("2024-10-01"), Some(LocalDate.parse("2025-05-31")), uusi, Some(2025), "9B", SuoritusTila.VALMIS, None, VUOSILUOKKA_9))
    )

    // vanhan koulun oikeus on voimassa uuden lähtökoulun alkamista edeltävään päivään
    Assertions.assertTrue(KoskiUtil.onkoVoimassaolevaLahtokouluOikeus(LocalDate.parse("2024-09-30"), Set(vanha), opiskeluoikeudet))
    // ja päättyy uuden lähtökoulun alkamispäivänä vaikka seuraavan vuoden tammikuun loppu ei ole vielä mennyt
    Assertions.assertFalse(KoskiUtil.onkoVoimassaolevaLahtokouluOikeus(LocalDate.parse("2024-10-01"), Set(vanha), opiskeluoikeudet))
    Assertions.assertFalse(KoskiUtil.onkoVoimassaolevaLahtokouluOikeus(LocalDate.parse("2024-12-01"), Set(vanha), opiskeluoikeudet))

    // viimeisimmän lähtökoulun oikeus on voimassa päättymisvuotta seuraavan vuoden tammikuun loppuun
    Assertions.assertTrue(KoskiUtil.onkoVoimassaolevaLahtokouluOikeus(LocalDate.parse("2024-12-01"), Set(uusi), opiskeluoikeudet))
    Assertions.assertTrue(KoskiUtil.onkoVoimassaolevaLahtokouluOikeus(LocalDate.parse("2026-01-31"), Set(uusi), opiskeluoikeudet))
    Assertions.assertFalse(KoskiUtil.onkoVoimassaolevaLahtokouluOikeus(LocalDate.parse("2026-02-01"), Set(uusi), opiskeluoikeudet))

    // muilla oppilaitoksilla ei ole oikeutta
    Assertions.assertFalse(KoskiUtil.onkoVoimassaolevaLahtokouluOikeus(LocalDate.parse("2024-12-01"), Set("1.2.246.562.10.00000000001"), opiskeluoikeudet))

  private val tunnetutOppiaineet: Set[String] = Set("AI", "MA", "HI", "LI", "A1", "A2", "B1", "B2")

  private val oppiaineKoodistoProvider: KoodistoProvider = new KoodistoProvider {

    override def haeKoodisto(koodisto: String): Map[String, fi.oph.suorituspalvelu.integration.client.Koodi] =
      if (koodisto == KoskiUtil.KOODISTO_OPPIAINEET)
        tunnetutOppiaineet.map(k => k -> fi.oph.suorituspalvelu.integration.client.Koodi(k, Koodisto(KoskiUtil.KOODISTO_OPPIAINEET), List.empty, "")).toMap
      else Map.empty

    override def haeAlakoodit(koodiUri: String): List[fi.oph.suorituspalvelu.integration.client.Koodi] = List.empty

  }

  private def mkOsa(koodi: String, pakollinen: Boolean, laajuus: Option[BigDecimal], hasArviointi: Boolean, koodistoUri: String = "koskioppiaineetyleissivistava"): KoskiOsaSuoritus =
    KoskiOsaSuoritus(
      tyyppi = null,
      koulutusmoduuli = Some(KoskiKoulutusModuuli(
        tunniste = Some(KoskiKoodi(koodi, koodistoUri, None, Kielistetty(None, None, None), None)),
        koulutustyyppi = None,
        laajuus = laajuus.map(arvo => KoskiLaajuus(arvo, None)),
        kieli = None,
        pakollinen = Some(pakollinen),
        osaAlue = None,
        `ryhmä` = None,
        taso = None)),
      arviointi = if (hasArviointi) Some(Set(KoskiArviointi(KoskiKoodi("8", "arviointiasteikkoyleissivistava", None, Kielistetty(None, None, None), None), None, true))) else None,
      predictedArviointi = None,
      `yksilöllistettyOppimäärä` = None,
      `rajattuOppimäärä` = None,
      suorituskieli = None,
      vastaavuustodistuksenTiedot = None,
      osasuoritukset = None,
      korotettu = None
    )

  @Test def testIncludePerusopetuksenOppiaineEiArviointia(): Unit =
    Assertions.assertFalse(KoskiUtil.includePerusopetuksenOppiaine(
      mkOsa("AI", pakollinen = true, laajuus = Some(BigDecimal(4)), hasArviointi = false),
      Set("AI"),
      oppiaineKoodistoProvider))

  @Test def testIncludePerusopetuksenOppiaineKoulukohtainen(): Unit =
    // koodi ei kuulu standardikoodistoon -> ei mukaan
    Assertions.assertFalse(KoskiUtil.includePerusopetuksenOppiaine(
      mkOsa("KOULUKOHTAINEN_X", pakollinen = true, laajuus = Some(BigDecimal(3)), hasArviointi = true),
      Set("KOULUKOHTAINEN_X"),
      oppiaineKoodistoProvider))

  @Test def testIncludePerusopetuksenOppiainePaikallinenValinnainen(): Unit =
    // paikallinen valinnainen: koodiarvo löytyy koodistosta mutta koodistoUri on paikallinen -> ei mukaan
    Assertions.assertFalse(KoskiUtil.includePerusopetuksenOppiaine(
      mkOsa("MA", pakollinen = false, laajuus = Some(BigDecimal(3)), hasArviointi = true, koodistoUri = "painotus"),
      Set("MA"),
      oppiaineKoodistoProvider))

  @Test def testIncludePerusopetuksenOppiaineXXEiTiedossa(): Unit =
    Assertions.assertFalse(KoskiUtil.includePerusopetuksenOppiaine(
      mkOsa("XX", pakollinen = true, laajuus = Some(BigDecimal(3)), hasArviointi = true),
      Set("XX"),
      // "XX" sisällytetään tilapäisesti koodistoon jotta isKoulukohtainen-tarkistus ei mätsää
      new KoodistoProvider {

        override def haeKoodisto(koodisto: String): Map[String, fi.oph.suorituspalvelu.integration.client.Koodi] =
          if (koodisto == KoskiUtil.KOODISTO_OPPIAINEET)
            (tunnetutOppiaineet + "XX").map(k => k -> fi.oph.suorituspalvelu.integration.client.Koodi(k, Koodisto(KoskiUtil.KOODISTO_OPPIAINEET), List.empty, "")).toMap
          else Map.empty

        override def haeAlakoodit(koodiUri: String): List[fi.oph.suorituspalvelu.integration.client.Koodi] = List.empty

      }))

  @Test def testIncludePerusopetuksenOppiainePakollinenAinaMukaan(): Unit =
    // Pakollinen mukaan vaikka laajuutta ei ole määritelty
    Assertions.assertTrue(KoskiUtil.includePerusopetuksenOppiaine(
      mkOsa("AI", pakollinen = true, laajuus = None, hasArviointi = true),
      Set("AI"),
      oppiaineKoodistoProvider))

  @Test def testIncludePerusopetuksenOppiaineValinnainenA2MukaanIlmanVastinetta(): Unit =
    // A2-kieli sisällytetään vaikka olisi valinnainen ja ilman pakollista vastinetta
    Assertions.assertTrue(KoskiUtil.includePerusopetuksenOppiaine(
      mkOsa("A2", pakollinen = false, laajuus = None, hasArviointi = true),
      Set.empty,
      oppiaineKoodistoProvider))

  @Test def testIncludePerusopetuksenOppiaineValinnainenB2MukaanIlmanVastinetta(): Unit =
    Assertions.assertTrue(KoskiUtil.includePerusopetuksenOppiaine(
      mkOsa("B2", pakollinen = false, laajuus = None, hasArviointi = true),
      Set.empty,
      oppiaineKoodistoProvider))

  @Test def testIncludePerusopetuksenOppiaineValinnainenVastineLaajuusTasanKaksi(): Unit =
    // Raja-arvo: laajuus tasan 2 vvk -> mukaan kun pakollinen vastine löytyy
    Assertions.assertTrue(KoskiUtil.includePerusopetuksenOppiaine(
      mkOsa("MA", pakollinen = false, laajuus = Some(BigDecimal(2)), hasArviointi = true),
      Set("MA"),
      oppiaineKoodistoProvider))

  @Test def testIncludePerusopetuksenOppiaineValinnainenVastineLaajuusAlle2(): Unit =
    // laajuus < 2 -> ei mukaan vaikka pakollinen vastine löytyy
    Assertions.assertFalse(KoskiUtil.includePerusopetuksenOppiaine(
      mkOsa("MA", pakollinen = false, laajuus = Some(BigDecimal("1.5")), hasArviointi = true),
      Set("MA"),
      oppiaineKoodistoProvider))

  @Test def testIncludePerusopetuksenOppiaineValinnainenEiVastinettaLaajuusRiittava(): Unit =
    // Laajuus riittävä mutta pakollinen vastine puuttuu -> ei mukaan (regressio commitista 3f71a8f7)
    Assertions.assertFalse(KoskiUtil.includePerusopetuksenOppiaine(
      mkOsa("LI", pakollinen = false, laajuus = Some(BigDecimal(3)), hasArviointi = true),
      Set("AI", "MA"),
      oppiaineKoodistoProvider))

  @Test def testIncludePerusopetuksenOppiaineValinnainenEiVastinettaEiLaajuutta(): Unit =
    Assertions.assertFalse(KoskiUtil.includePerusopetuksenOppiaine(
      mkOsa("HI", pakollinen = false, laajuus = None, hasArviointi = true),
      Set.empty,
      oppiaineKoodistoProvider))

  private val KAIKKI_YHTEISET = List("AI", "A1", "B1", "MA", "BI", "GE", "FY", "KE", "HI", "YH", "LI", "TE", "MU", "KU", "KS", "KO")

  private def aine(koodi: String, kieli: Option[String] = None): PerusopetuksenOppiaine =
    PerusopetuksenOppiaine(
      UUID.randomUUID(),
      Kielistetty(None, None, None),
      Koodi(koodi, "koskioppiaineetyleissivistava", Some(1)),
      Koodi("9", "arviointiasteikkoyleissivistava", Some(1)),
      kieli.map(k => Koodi(k, "kielivalikoima", Some(1))),
      pakollinen = true,
      yksilollistetty = None,
      rajattu = None
    )

  private def aineet(koodit: String*): Seq[PerusopetuksenOppiaine] =
    koodit.map(aine(_)).toSeq

  @Test def testVaaditutYhteisetAineetTyhjaAineistoPalauttaaKaikkiYhteiset(): Unit =
    Assertions.assertEquals(KAIKKI_YHTEISET, KoskiUtil.vaaditutYhteisetAineet(Seq.empty))

  @Test def testVaaditutYhteisetAineetB1PoistuuKunSuomiJaRuotsiLoytyvat(): Unit =
    val ilmanB1 = KAIKKI_YHTEISET.filterNot(_ == "B1")

    val suomenTavat = Seq(
      aine("AI", Some("AI1")),
      aine("AI", Some("AI7")),
      aine("AOM", Some("FI")),
      aine("A1", Some("FI")),
      aine("A2", Some("FI"))
    )
    val ruotsinTavat = Seq(
      aine("AI", Some("AI2")),
      aine("AI", Some("AI8")),
      aine("AOM", Some("SV")),
      aine("A1", Some("SV")),
      aine("A2", Some("SV"))
    )
    for (suomi <- suomenTavat; ruotsi <- ruotsinTavat)
      Assertions.assertEquals(
        ilmanB1, 
        KoskiUtil.vaaditutYhteisetAineet(Seq(suomi, ruotsi)),
        s"suomi=${suomi.koodi.arvo}/${suomi.kieli.map(_.arvo)}, " +
        s"ruotsi=${ruotsi.koodi.arvo}/${ruotsi.kieli.map(_.arvo)}"
    )
  @Test def testVaaditutYhteisetAineetB1SailyyJosSuomiTaiRuotsiPuuttuu(): Unit =
    val tapaukset = Seq(
      Seq(aine("AI", Some("AI1")), aine("AI", Some("AI7"))),
      Seq(aine("AI", Some("AI2")), aine("AI", Some("AI8"))),
      Seq(aine("AOM", Some("FI"))),
      Seq(aine("AOM", Some("SV"))),
      Seq(aine("A1", Some("FI")), aine("A2", Some("EN"))),
      Seq(aine("A1", Some("EN")), aine("A2", Some("SV"))),
      Seq(aine("A1", Some("FI")), aine("A2", Some("FI"))),
      Seq(aine("A1", Some("SV")), aine("A2", Some("SV"))),
      Seq(aine("AOM", Some("EN"))),
      Seq(aine("AOM")),
      Seq(aine("AI", Some("AI1")), aine("B1", Some("SV")))
      )
    tapaukset.foreach { tapaus =>
      Assertions.assertEquals(
        KAIKKI_YHTEISET,
        KoskiUtil.vaaditutYhteisetAineet(tapaus),
        tapaus.toString
        )
  }

  @Test def testYhteisenAineenArvosanaPuuttuuKaikkiAineetJaET(): Unit =
    Assertions.assertFalse(KoskiUtil.yhteisenAineenArvosanaPuuttuu(aineet(KAIKKI_YHTEISET :+ "ET" *)))

  @Test def testYhteisenAineenArvosanaPuuttuuB1EiPakollinenKunMolemmatKotimaisetSuoritettu(): Unit =
    val muutAineet = KAIKKI_YHTEISET.filterNot(koodi => Set("AI", "A1", "B1").contains(koodi)) :+ "ET"
    val suoritetut = Seq(aine("AI", Some("AI1")), aine("A1", Some("SV"))) ++ aineet(muutAineet *)

    Assertions.assertFalse(KoskiUtil.yhteisenAineenArvosanaPuuttuu(suoritetut))

  @Test def testYhteisenAineenArvosanaPuuttuuKaikkiAineetJaKT(): Unit =
    Assertions.assertFalse(KoskiUtil.yhteisenAineenArvosanaPuuttuu(aineet(KAIKKI_YHTEISET :+ "KT" *)))

  @Test def testYhteisenAineenArvosanaPuuttuuKaikkiAineetJaMolemmatKatsomusaineet(): Unit =
    Assertions.assertFalse(KoskiUtil.yhteisenAineenArvosanaPuuttuu(aineet(KAIKKI_YHTEISET ++ List("ET", "KT") *)))

  @Test def testYhteisenAineenArvosanaPuuttuuYksiYhteinenPuuttuu(): Unit =
    val ilmanMatikkaa = KAIKKI_YHTEISET.filterNot(_ == "MA")
    Assertions.assertTrue(KoskiUtil.yhteisenAineenArvosanaPuuttuu(aineet(ilmanMatikkaa :+ "ET" *)))

  @Test def testYhteisenAineenArvosanaPuuttuuKatsomusainePuuttuu(): Unit =
    Assertions.assertTrue(KoskiUtil.yhteisenAineenArvosanaPuuttuu(aineet(KAIKKI_YHTEISET *)))

  @Test def testYhteisenAineenArvosanaPuuttuuTyhja(): Unit =
    Assertions.assertTrue(KoskiUtil.yhteisenAineenArvosanaPuuttuu(Seq.empty))

  @Test def testYhteisenAineenArvosanaPuuttuuVainKatsomusaine(): Unit =
    Assertions.assertTrue(KoskiUtil.yhteisenAineenArvosanaPuuttuu(aineet("ET")))

  @Test def testYhteisenAineenArvosanaPuuttuuYlimaaraisetEivatHaittaa(): Unit =
    Assertions.assertFalse(KoskiUtil.yhteisenAineenArvosanaPuuttuu(aineet(KAIKKI_YHTEISET ++ List("ET", "A2", "FI") *)))
}
