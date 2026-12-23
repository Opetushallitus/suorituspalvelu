package fi.oph.suorituspalvelu.ui

import fi.oph.suorituspalvelu.business.LahtokouluTyyppi.{TELMA, TUVA, VAPAA_SIVISTYSTYO}
import fi.oph.suorituspalvelu.business.SuoritusTila.VALMIS
import fi.oph.suorituspalvelu.business.{DIAArvosana, DIAOppiaine, DIAOppiaineenKoesuoritus, DIATutkinto, AmmatillinenOpiskeluoikeus, AmmatillinenPerustutkinto, AmmatillisenTutkinnonOsa, AmmatillisenTutkinnonOsaAlue, AmmattiTutkinto, Arvosana, ErikoisAmmattiTutkinto, GeneerinenOpiskeluoikeus, IBArvosana, IBLaajuus, IBOppiaineRyhma, IBOppiaineSuoritus, IBTutkinto, KKOpintosuoritus, KKOpiskeluoikeus, KKOpiskeluoikeusTila, KKTutkinto, Koe, Koodi, Laajuus, Lahtokoulu, LukionOppimaara, Opiskeluoikeus, Oppilaitos, PerusopetuksenOpiskeluoikeus, PerusopetuksenOppiaine, PerusopetuksenOppimaara, PerusopetuksenOppimaaranOppiaineidenSuoritus, PerusopetuksenYksilollistaminen, Telma, Tuva, VapaaSivistystyo, YOOpiskeluoikeus, YOTutkinto}
import fi.oph.suorituspalvelu.integration.client
import fi.oph.suorituspalvelu.integration.client.{KoodiMetadata, Koodisto, Organisaatio, OrganisaatioNimi}
import fi.oph.suorituspalvelu.parsing.koski.Kielistetty
import fi.oph.suorituspalvelu.parsing.virta.VirtaToSuoritusConverter
import fi.oph.suorituspalvelu.resource.ui.*
import fi.oph.suorituspalvelu.resource.ui.SuoritusTapaUI.{NAYTTO, OPS}
import fi.oph.suorituspalvelu.service.UIService
import fi.oph.suorituspalvelu.util.{KoodistoProvider, OrganisaatioProvider}
import org.junit.jupiter.api.*

import java.nio.charset.StandardCharsets
import java.time.LocalDate
import java.util.{Optional, UUID}
import scala.jdk.CollectionConverters.*
import scala.jdk.OptionConverters.*

/**
 * Testit sisäinen tietomallin konvertoinnille UI:n käyttämään tietomalliin. Mallinnus on pääosin hyvin yksinkertaista,
 * joten ei ole täysin selvää kannattaako näitä testejä ylläpitää erillisinä.
 */
class EntityToUIConverterTest {

  // Rakentaa odotetun puuttuvan oppiaineen paikkarivin, jollainen EntityToUIConverter lisää
  // VALMIIN perusopetuksen oppimäärän puuttuville pakollisille aineille (arvosana = Optional.empty()).
  private def placeholderOppiaineUI(om: PerusopetuksenOppimaara, koodi: String): PerusopetuksenOppiaineUI =
    PerusopetuksenOppiaineUI(
      tunniste = UUID.nameUUIDFromBytes(s"missing-${om.tunniste}-$koodi".getBytes(StandardCharsets.UTF_8)),
      koodi = koodi,
      nimi = PerusopetuksenOppiaineNimi(Optional.of(koodi), Optional.of(koodi), Optional.of(koodi)),
      kieli = Optional.empty(),
      arvosana = Optional.empty(),
      valinnainen = false
    )
  
  val ARVOSANAPROVIDER = buildDummyKoodistoProvider(Map(
    "Hyväksytty" -> fi.oph.suorituspalvelu.integration.client.Koodi(
      "Hyväksytty",
      fi.oph.suorituspalvelu.integration.client.Koodisto("arviointiasteikkoammatillinen15"),
      List(
        KoodiMetadata("FI", "Hyväksytty")
      ),
      "arviointiasteikkoammatillinen15_hyvaksytty"
    ),
    "1" -> fi.oph.suorituspalvelu.integration.client.Koodi(
      "1",
      fi.oph.suorituspalvelu.integration.client.Koodisto("arviointiasteikkoammatillinen15"),
      List(
        KoodiMetadata("FI", "1")
      ),
      "arviointiasteikkoammatillinen15_1"
    )
  ))

  val DUMMY_ORGANISAATIOPROVIDER: OrganisaatioProvider = () => Map("1.2.3" -> Organisaatio("1.2.3", OrganisaatioNimi("", "", ""), None, Seq.empty, Seq.empty))

  val DUMMY_KOODISTOPROVIDER: KoodistoProvider = new KoodistoProvider {
    override def haeKoodisto(koodisto: String): Map[String, fi.oph.suorituspalvelu.integration.client.Koodi] = Map.empty

    override def haeAlakoodit(koodiUri: String): List[fi.oph.suorituspalvelu.integration.client.Koodi] = List.empty
  }

  @Test def testConvertAmmatillinenTutkinto(): Unit = {
    val tutkinto = AmmatillinenPerustutkinto(
      UUID.randomUUID(),
      Kielistetty(Some("Tutkinnon nimi"), None, None),
      Koodi("351301", "koulutus", Some(12)),
      Oppilaitos(Kielistetty(Some("Stadin ammattiopisto"), Some("Stadin ammattiopisto sv"), Some("Stadin ammattiopisto en")), "1.2.246.562.10.41945921983"),
      Koodi("valmistunut", "", None),
      fi.oph.suorituspalvelu.business.SuoritusTila.VALMIS,
      Some(LocalDate.parse("2020-01-01")),
      Some(LocalDate.parse("2020-01-01")),
      keskeytysPaivamaara = None,
      Some(3.4),
      Koodi("reformi", "ammatillisentutkinnonsuoritustapa", None),
      Koodi("FI", "kieli", Some(1)),
      Seq(
        AmmatillisenTutkinnonOsa(
          UUID.randomUUID(),
          Kielistetty(Some("Ajoneuvokaupan myyntitehtävissä toimiminen"), None, None),
          Koodi("106915", "tutkinnonosat", None),
          false,
          Some(LocalDate.parse("2022-01-01")),
          Some(Arvosana(Koodi("1", "arviointiasteikkoammatillinen15", None), Kielistetty(None, None, None))),
          Some(Laajuus(10, Koodi("6", "opintojenlaajusyksikkö", Some(1)), None, None)),
          Seq(AmmatillisenTutkinnonOsaAlue(
            UUID.randomUUID(),
            Kielistetty(Some("Ajoneuvokaupan myyntitehtävissä toimiminen 1"), None, None),
            Koodi("106915", "ammatillisenoppiaineet", None),
            Some(Koodi("1", "arviointiasteikkoammatillinen15", None)),
            Some(Laajuus(10, Koodi("6", "opintojenlaajusyksikkö", Some(1)), None, None)),
            None
          )),
          None
        ),
        AmmatillisenTutkinnonOsa(
          UUID.randomUUID(),
          Kielistetty(Some("Viestintä- ja vuorovaikutusosaaminen"), None, None),
          Koodi("106727", "tutkinnonosat", None),
          true,
          Some(LocalDate.parse("2022-01-01")),
          Some(Arvosana(Koodi("Hyväksytty", "arviointiasteikkoammatillinen15", None), Kielistetty(Some("Hyväksytty"), None, None))),
          Some(Laajuus(10, Koodi("6", "opintojenlaajusyksikkö", Some(1)), None, None)),
          Seq.empty,
          None
        )
      )
    )

    Assertions.assertEquals(List(fi.oph.suorituspalvelu.resource.ui.Ammatillinentutkinto(
      tutkinto.tunniste,
      AmmatillinentutkintoNimi(
        tutkinto.nimi.fi.toJava,
        tutkinto.nimi.sv.toJava,
        tutkinto.nimi.en.toJava,
      ),
      AmmatillinenOppilaitos(
        AmmatillinenOppilaitosNimi(
          tutkinto.oppilaitos.nimi.fi.toJava,
          tutkinto.oppilaitos.nimi.sv.toJava,
          tutkinto.oppilaitos.nimi.en.toJava
        ),
        tutkinto.oppilaitos.oid
      ),
      SuoritusTilaUI.VALMIS,
      tutkinto.aloitusPaivamaara.toJava,
      tutkinto.vahvistusPaivamaara.toJava,
      tutkinto.keskeytysPaivamaara.toJava,
      tutkinto.suoritusKieli.arvo,
      tutkinto.keskiarvo.toJava,
      tutkinto.osat
        .filter(osa => osa.yto)
        .map(osa => YTO(
          osa.tunniste,
          YTONimi(
            osa.nimi.fi.toJava,
            osa.nimi.sv.toJava,
            osa.nimi.en.toJava
          ),
          osa.laajuus.map(l => l.arvo).toJava,
          osa.arvosana.map(a => AmmatillisenTutkinnonOsaArvosana(Optional.of("Hyväksytty"), Optional.empty, Optional.empty)).toJava,
          osa.osaAlueet.map(oa => fi.oph.suorituspalvelu.resource.ui.YTOOsaAlue(
            YTOOsaAlueNimi(
              oa.nimi.fi.toJava,
              oa.nimi.sv.toJava,
              oa.nimi.en.toJava
            ),
            oa.laajuus.map(l => l.arvo).toJava,
            Optional.of(AmmatillisenTutkinnonOsaAlueArvosana(Optional.of("Hyväksytty"), Optional.empty, Optional.empty)),
            oa.korotettu.map(k => KorotusUI.valueOf(k.toString)).toJava
          )).toList.asJava,
          osa.korotettu.map(k => KorotusUI.valueOf(k.toString)).toJava
        ))
        .toList.asJava,
      tutkinto.osat
        .filter(osa => !osa.yto)
        .map(osa => fi.oph.suorituspalvelu.resource.ui.AmmatillisenTutkinnonOsa(
          osa.tunniste,
          AmmatillisenTutkinnonOsaNimi(
            osa.nimi.fi.toJava,
            osa.nimi.sv.toJava,
            osa.nimi.en.toJava
          ),
          osa.laajuus.map(l => l.arvo).toJava,
          Optional.of(AmmatillisenTutkinnonOsaArvosana(Optional.of("1"), Optional.empty, Optional.empty)),
          osa.osaAlueet.map(oa => fi.oph.suorituspalvelu.resource.ui.AmmatillisenTutkinnonOsaAlue(
            AmmatillisenTutkinnonOsaAlueNimi(
              oa.nimi.fi.toJava,
              oa.nimi.sv.toJava,
              oa.nimi.en.toJava
            ),
            oa.laajuus.map(l => l.arvo).toJava,
            Optional.of(AmmatillisenTutkinnonOsaAlueArvosana(Optional.of("1"), Optional.empty, Optional.empty)),
            oa.korotettu.map(k => KorotusUI.valueOf(k.toString)).toJava
          )).toList.asJava,
          osa.korotettu.map(k => KorotusUI.valueOf(k.toString)).toJava
        ))
        .toList.asJava,
      Optional.of(SuoritusTapaUI.REFORMI)
    )), EntityToUIConverter.getAmmatillisetPerusTutkinnot(Set(AmmatillinenOpiskeluoikeus(UUID.randomUUID(), "1.2.3", Oppilaitos(Kielistetty(None, None, None), ""), Set(tutkinto), None, List.empty)), ARVOSANAPROVIDER))
  }

  @Test def testConvertAmmatillinenTutkintoNaytto(): Unit = {
    // TODO: pitääkö suorituksen olla valmis jotta voidaan päätellä onko kyseessä näyttö vai ei?
    val tutkinto = AmmatillinenPerustutkinto(
      UUID.randomUUID(),
      Kielistetty(Some("Tutkinnon nimi"), None, None),
      Koodi("351301", "koulutus", Some(12)),
      Oppilaitos(Kielistetty(Some("Stadin ammattiopisto"), Some("Stadin ammattiopisto sv"), Some("Stadin ammattiopisto en")), "1.2.246.562.10.41945921983"),
      Koodi("valmistunut", "", None),
      fi.oph.suorituspalvelu.business.SuoritusTila.VALMIS,
      Some(LocalDate.parse("2020-01-01")),
      Some(LocalDate.parse("2020-01-01")),
      keskeytysPaivamaara = None,
      None,
      Koodi("naytto", "ammatillisentutkinnonsuoritustapa", None),
      Koodi("FI", "kieli", Some(1)),
      Seq(
        AmmatillisenTutkinnonOsa(
          UUID.randomUUID(),
          Kielistetty(Some("Viestintä- ja vuorovaikutusosaaminen"), None, None),
          Koodi("", "tutkinnonosat", None),
          false,
          Some(LocalDate.parse("2022-01-01")),
          None,
          Some(Laajuus(10, Koodi("6", "opintojenlaajusyksikkö", Some(1)), None, None)),
          Seq.empty,
          None
        )
      )
    )

    Assertions.assertEquals(java.util.List.of(fi.oph.suorituspalvelu.resource.ui.Ammatillinentutkinto(
      tutkinto.tunniste,
      AmmatillinentutkintoNimi(
        tutkinto.nimi.fi.toJava,
        tutkinto.nimi.sv.toJava,
        tutkinto.nimi.en.toJava,
      ),
      AmmatillinenOppilaitos(
        AmmatillinenOppilaitosNimi(
          tutkinto.oppilaitos.nimi.fi.toJava,
          tutkinto.oppilaitos.nimi.sv.toJava,
          tutkinto.oppilaitos.nimi.en.toJava
        ),
        tutkinto.oppilaitos.oid
      ),
      SuoritusTilaUI.VALMIS,
      tutkinto.aloitusPaivamaara.toJava,
      tutkinto.vahvistusPaivamaara.toJava,
      tutkinto.keskeytysPaivamaara.toJava,
      tutkinto.suoritusKieli.arvo,
      Optional.empty(),
      java.util.List.of(),
      tutkinto.osat
        .filter(osa => !osa.yto)
        .map(osa => fi.oph.suorituspalvelu.resource.ui.AmmatillisenTutkinnonOsa(
          osa.tunniste,
          AmmatillisenTutkinnonOsaNimi(
            osa.nimi.fi.toJava,
            osa.nimi.sv.toJava,
            osa.nimi.en.toJava
          ),
          osa.laajuus.map(l => l.arvo).toJava,
          Optional.empty,
          osa.osaAlueet.map(oa => fi.oph.suorituspalvelu.resource.ui.AmmatillisenTutkinnonOsaAlue(
            AmmatillisenTutkinnonOsaAlueNimi(
              oa.nimi.fi.toJava,
              oa.nimi.sv.toJava,
              oa.nimi.en.toJava
            ),
            oa.laajuus.map(l => l.arvo).toJava,
            Optional.empty,
            oa.korotettu.map(k => KorotusUI.valueOf(k.toString)).toJava
          )).toList.asJava,
          osa.korotettu.map(k => KorotusUI.valueOf(k.toString)).toJava
        ))
        .toList.asJava,
      Optional.of(NAYTTO) // Suorituksen osilla ei arvosanoja => näyttötutkinto
    )), EntityToUIConverter.getOppijanTiedot(None, None, None, "1.2.3", "2.3.4", None, Set(AmmatillinenOpiskeluoikeus(UUID.randomUUID(), "1.2.3", Oppilaitos(Kielistetty(None, None, None), ""), Set(tutkinto), None, List.empty)), DUMMY_ORGANISAATIOPROVIDER, ARVOSANAPROVIDER).ammatillisetPerusTutkinnot)
  }

  @Test def testConvertAmmatillinenTutkintoEnnenReformia(): Unit = {
    val OPPIJANUMERO = "1.2.3"

    val tutkinto = AmmatillinenPerustutkinto(
      UUID.randomUUID(),
      Kielistetty(Some("Tutkinnon nimi"), None, None),
      Koodi("351301", "koulutus", Some(12)),
      Oppilaitos(Kielistetty(Some("Stadin ammattiopisto"), Some("Stadin ammattiopisto sv"), Some("Stadin ammattiopisto en")), "1.2.246.562.10.41945921983"),
      Koodi("valmistunut", "", None),
      fi.oph.suorituspalvelu.business.SuoritusTila.VALMIS,
      Some(LocalDate.parse("2020-01-01")),
      Some(LocalDate.parse("2020-01-01")),
      keskeytysPaivamaara = None,
      Some(3.4),
      Koodi("ops", "ammatillisentutkinnonsuoritustapa", None),
      Koodi("FI", "kieli", Some(1)),
      Seq(
        AmmatillisenTutkinnonOsa(
          UUID.randomUUID(),
          Kielistetty(Some("Ajoneuvokaupan myyntitehtävissä toimiminen"), None, None),
          Koodi("106915", "tutkinnonosat", None),
          false,
          Some(LocalDate.parse("2022-01-01")),
          Some(Arvosana(Koodi("Hyväksytty", "arviointiasteikkoammatillinent1k3", None), Kielistetty(None, None, None))),
          Some(Laajuus(10, Koodi("6", "opintojenlaajusyksikkö", Some(1)), None, None)),
          Seq(AmmatillisenTutkinnonOsaAlue(
            UUID.randomUUID(),
            Kielistetty(Some("Ajoneuvokaupan myyntitehtävissä toimiminen 1"), None, None),
            Koodi("106915", "ammatillisenoppiaineet", None),
            Some(Koodi("1", "arviointiasteikkoammatillinent1k3", None)),
            Some(Laajuus(10, Koodi("6", "opintojenlaajusyksikkö", Some(1)), None, None)),
            None
          )),
          None
        )
      )
    )

    Assertions.assertEquals(java.util.List.of(fi.oph.suorituspalvelu.resource.ui.Ammatillinentutkinto(
      tutkinto.tunniste,
      AmmatillinentutkintoNimi(
        tutkinto.nimi.fi.toJava,
        tutkinto.nimi.sv.toJava,
        tutkinto.nimi.en.toJava,
      ),
      AmmatillinenOppilaitos(
        AmmatillinenOppilaitosNimi(
          tutkinto.oppilaitos.nimi.fi.toJava,
          tutkinto.oppilaitos.nimi.sv.toJava,
          tutkinto.oppilaitos.nimi.en.toJava
        ),
        tutkinto.oppilaitos.oid
      ),
      SuoritusTilaUI.VALMIS,
      tutkinto.aloitusPaivamaara.toJava,
      tutkinto.vahvistusPaivamaara.toJava,
      tutkinto.keskeytysPaivamaara.toJava,
      tutkinto.suoritusKieli.arvo,
      tutkinto.keskiarvo.toJava,
      java.util.List.of(),
      tutkinto.osat
        .filter(osa => !osa.yto)
        .map(osa => fi.oph.suorituspalvelu.resource.ui.AmmatillisenTutkinnonOsa(
          osa.tunniste,
          AmmatillisenTutkinnonOsaNimi(
            osa.nimi.fi.toJava,
            osa.nimi.sv.toJava,
            osa.nimi.en.toJava
          ),
          osa.laajuus.map(l => l.arvo).toJava,
          Optional.of(AmmatillisenTutkinnonOsaArvosana(Optional.of("Hyväksytty"), Optional.empty, Optional.empty)),
          osa.osaAlueet.map(oa => fi.oph.suorituspalvelu.resource.ui.AmmatillisenTutkinnonOsaAlue(
            AmmatillisenTutkinnonOsaAlueNimi(
              oa.nimi.fi.toJava,
              oa.nimi.sv.toJava,
              oa.nimi.en.toJava
            ),
            oa.laajuus.map(l => l.arvo).toJava,
            Optional.of(AmmatillisenTutkinnonOsaAlueArvosana(Optional.of("1"), Optional.empty, Optional.empty)),
            oa.korotettu.map(k => KorotusUI.valueOf(k.toString)).toJava
          )).toList.asJava,
          osa.korotettu.map(k => KorotusUI.valueOf(k.toString)).toJava
        ))
        .toList.asJava,
      Optional.of(OPS)
    )), EntityToUIConverter.getOppijanTiedot(None, None, None, "1.2.3", "2.3.4", None, Set(AmmatillinenOpiskeluoikeus(UUID.randomUUID(), "1.2.3", Oppilaitos(Kielistetty(None, None, None), ""), Set(tutkinto), None, List.empty)), DUMMY_ORGANISAATIOPROVIDER, ARVOSANAPROVIDER).ammatillisetPerusTutkinnot)
  }

  @Test def testConvertAmmattiTutkinto(): Unit = {
    val OPPIJANUMERO = "1.2.3"

    val tutkinto = AmmattiTutkinto(
      UUID.randomUUID(),
      Kielistetty(Some("Hieronnan ammattitutkinto"), None, None),
      Koodi("351301", "koulutus", Some(12)),
      Oppilaitos(Kielistetty(Some("Pirkanmaan urheiluhierojakoulu"), Some("Pirkanmaan urheiluhierojakoulu sv"), Some("Pirkanmaan urheiluhierojakoulu en")), "1.2.246.562.10.41945921983"),
      Koodi("valmistunut", "", None),
      fi.oph.suorituspalvelu.business.SuoritusTila.VALMIS,
      Some(LocalDate.parse("2020-01-01")),
      Some(LocalDate.parse("2020-01-01")),
      keskeytysPaivamaara = None,
      Koodi("reformi", "ammatillisentutkinnonsuoritustapa", None),
      Koodi("FI", "kieli", Some(1))
    )

    Assertions.assertEquals(java.util.List.of(fi.oph.suorituspalvelu.resource.ui.Ammattitutkinto(
      tutkinto.tunniste,
      AmmattitutkintoNimi(
        tutkinto.nimi.fi.toJava,
        tutkinto.nimi.sv.toJava,
        tutkinto.nimi.en.toJava,
      ),
      AmmatillinenOppilaitos(
        AmmatillinenOppilaitosNimi(
          tutkinto.oppilaitos.nimi.fi.toJava,
          tutkinto.oppilaitos.nimi.sv.toJava,
          tutkinto.oppilaitos.nimi.en.toJava
        ),
        tutkinto.oppilaitos.oid
      ),
      SuoritusTilaUI.VALMIS,
      tutkinto.aloitusPaivamaara.toJava,
      tutkinto.vahvistusPaivamaara.toJava,
      tutkinto.keskeytysPaivamaara.toJava,
      tutkinto.suoritusKieli.arvo,
    )), EntityToUIConverter.getOppijanTiedot(None, None, None, "1.2.3", "2.3.4", None, Set(AmmatillinenOpiskeluoikeus(UUID.randomUUID(), "1.2.3", Oppilaitos(Kielistetty(None, None, None), ""), Set(tutkinto), None, List.empty)), DUMMY_ORGANISAATIOPROVIDER, DUMMY_KOODISTOPROVIDER).ammattitutkinnot)
  }

  @Test def testConvertErikoisAmmattiTutkinto(): Unit = {
    val OPPIJANUMERO = "1.2.3"

    val tutkinto = ErikoisAmmattiTutkinto(
      UUID.randomUUID(),
      Kielistetty(Some("Talous- ja henkilöstöhallinnon erikoisammattitutkinto"), None, None),
      Koodi("437109", "koulutus", Some(12)),
      Oppilaitos(Kielistetty(Some("HAUS kehittämiskeskus Oy"), Some("HAUS kehittämiskeskus Oy sv"), Some("HAUS kehittämiskeskus Oy en")), "1.2.246.562.10.54019331674"),
      Koodi("valmistunut", "", None),
      fi.oph.suorituspalvelu.business.SuoritusTila.VALMIS,
      Some(LocalDate.parse("2020-01-01")),
      Some(LocalDate.parse("2020-01-01")),
      keskeytysPaivamaara = None,
      Koodi("FI", "kieli", Some(1))
    )

    Assertions.assertEquals(java.util.List.of(fi.oph.suorituspalvelu.resource.ui.Erikoisammattitutkinto(
      tutkinto.tunniste,
      ErikoisammattitutkintoNimi(
        tutkinto.nimi.fi.toJava,
        tutkinto.nimi.sv.toJava,
        tutkinto.nimi.en.toJava,
      ),
      AmmatillinenOppilaitos(
        AmmatillinenOppilaitosNimi(
          tutkinto.oppilaitos.nimi.fi.toJava,
          tutkinto.oppilaitos.nimi.sv.toJava,
          tutkinto.oppilaitos.nimi.en.toJava
        ),
        tutkinto.oppilaitos.oid
      ),
      SuoritusTilaUI.VALMIS,
      tutkinto.aloitusPaivamaara.toJava,
      tutkinto.vahvistusPaivamaara.toJava,
      tutkinto.keskeytysPaivamaara.toJava,
      tutkinto.suoritusKieli.arvo
    )), EntityToUIConverter.getOppijanTiedot(None, None, None, "1.2.3", "2.3.4", None, Set(AmmatillinenOpiskeluoikeus(UUID.randomUUID(), "1.2.3", Oppilaitos(Kielistetty(None, None, None), ""), Set(tutkinto), None, List.empty)), DUMMY_ORGANISAATIOPROVIDER, DUMMY_KOODISTOPROVIDER).erikoisammattitutkinnot)
  }

  @Test def testConvertTelma(): Unit = {
    val OPPIJANUMERO = "1.2.3"

    val telma = Telma(
      UUID.randomUUID(),
      Kielistetty(Some("Työhön ja itsenäiseen elämään valmentava koulutus (TELMA)"), None, None),
      Koodi("999903", "koulutus", Some(12)),
      Oppilaitos(Kielistetty(Some("Savon ammattiopisto"), Some("Savon ammattiopisto sv"), Some("Savon ammattiopisto en")), "1.2.246.562.10.11168857016"),
      Koodi("valmistunut", "", None),
      fi.oph.suorituspalvelu.business.SuoritusTila.VALMIS,
      LocalDate.parse("2020-01-01"),
      Some(LocalDate.parse("2020-01-01")),
      keskeytysPaivamaara = None,
      2020,
      Koodi("FI", "kieli", Some(1)),
      Some(Laajuus(18, Koodi("8", "opintojenlaajuusyksikko", Some(1)), None, Some(Kielistetty(Some("op"), None, None)))),
      List(Lahtokoulu(LocalDate.parse("2020-01-01"), Some(LocalDate.parse("2020-01-01")), "1.2.246.562.10.11168857016", Some(2020), TELMA.defaultLuokka.get, VALMIS, None, TELMA)),
      List.empty
    )

    Assertions.assertEquals(java.util.List.of(fi.oph.suorituspalvelu.resource.ui.Telma(
      telma.tunniste,
      TelmaNimi(
        telma.nimi.fi.toJava,
        telma.nimi.sv.toJava,
        telma.nimi.en.toJava,
      ),
      AmmatillinenOppilaitos(
        AmmatillinenOppilaitosNimi(
          telma.oppilaitos.nimi.fi.toJava,
          telma.oppilaitos.nimi.sv.toJava,
          telma.oppilaitos.nimi.en.toJava
        ),
        telma.oppilaitos.oid
      ),
      SuoritusTilaUI.VALMIS,
      Optional.of(telma.aloitusPaivamaara),
      telma.vahvistusPaivamaara.toJava,
      telma.keskeytysPaivamaara.toJava,
      telma.suoritusKieli.arvo
    )), EntityToUIConverter.getOppijanTiedot(None, None, None, "1.2.3", "2.3.4", None, Set(AmmatillinenOpiskeluoikeus(UUID.randomUUID(), "1.2.3", Oppilaitos(Kielistetty(None, None, None), ""), Set(telma), None, List.empty)), DUMMY_ORGANISAATIOPROVIDER, DUMMY_KOODISTOPROVIDER).telmat)
  }

  @Test def testConvertTuva(): Unit = {
    val OPPIJANUMERO = "1.2.3"

    val tuva = Tuva(
      UUID.randomUUID(),
      Kielistetty(Some("Tutkintokoulutukseen valmentava koulutus (TUVA)"), None, None),
      Koodi("999907", "koulutus", Some(12)),
      Oppilaitos(Kielistetty(Some("Savon ammattiopisto"), Some("Savon ammattiopisto sv"), Some("Savon ammattiopisto en")), "1.2.246.562.10.11168857016"),
      Koodi("valmistunut", "", None),
      fi.oph.suorituspalvelu.business.SuoritusTila.VALMIS,
      LocalDate.parse("2020-01-01"),
      Some(LocalDate.parse("2020-01-01")),
      keskeytysPaivamaara = None,
      2020,
      Some(Laajuus(11, Koodi("8", "opintojenlaajuusyksikko", Some(1)), None, Some(Kielistetty(Some("vk"), None, None)))),
      List(Lahtokoulu(LocalDate.parse("2020-01-01"), Some(LocalDate.parse("2020-01-01")), "1.2.246.562.10.11168857016", Some(2020), TUVA.defaultLuokka.get, VALMIS, None, TUVA)),
      List.empty
    )

    Assertions.assertEquals(java.util.List.of(fi.oph.suorituspalvelu.resource.ui.TuvaUI(
      tuva.tunniste,
      TuvaNimi(
        tuva.nimi.fi.toJava,
        tuva.nimi.sv.toJava,
        tuva.nimi.en.toJava,
      ),
      AmmatillinenOppilaitos(
        AmmatillinenOppilaitosNimi(
          tuva.oppilaitos.nimi.fi.toJava,
          tuva.oppilaitos.nimi.sv.toJava,
          tuva.oppilaitos.nimi.en.toJava
        ),
        tuva.oppilaitos.oid
      ),
      SuoritusTilaUI.VALMIS,
      Optional.of(tuva.aloitusPaivamaara),
      tuva.vahvistusPaivamaara.toJava,
      tuva.keskeytysPaivamaara.toJava,
      tuva.hyvaksyttyLaajuus.map(l => TuvaLaajuus(l.arvo, TuvaLaajuusYksikko(
        l.lyhytNimi.get.fi.toJava,
        l.lyhytNimi.get.sv.toJava,
        l.lyhytNimi.get.en.toJava
      ))).toJava,
    )), EntityToUIConverter.getOppijanTiedot(None, None, None, "1.2.3", "2.3.4", None, Set(GeneerinenOpiskeluoikeus(UUID.randomUUID(), "1.2.3", Koodi("tuva", "opiskeluoikeudentyyppi", Some(1)), "1.2.3.4.5", Set(tuva), None, List.empty)), DUMMY_ORGANISAATIOPROVIDER, DUMMY_KOODISTOPROVIDER).tuvat)
  }

  @Test def testConvertVapaaSivistystyoKoulutus(): Unit = {
    val OPPIJANUMERO = "1.2.3"

    val vst = VapaaSivistystyo(
      UUID.randomUUID(),
      Kielistetty(Some("Tutkintokoulutukseen valmentava koulutus (TUVA)"), None, None),
      Koodi("999907", "koulutus", Some(12)),
      Oppilaitos(Kielistetty(Some("Savon ammattiopisto"), Some("Savon ammattiopisto sv"), Some("Savon ammattiopisto en")), "1.2.246.562.10.11168857016"),
      Koodi("valmistunut", "", None),
      fi.oph.suorituspalvelu.business.SuoritusTila.VALMIS,
      LocalDate.parse("2020-01-01"),
      Some(LocalDate.parse("2020-01-01")),
      keskeytysPaivamaara = None,
      2020,
      Some(Laajuus(11, Koodi("8", "opintojenlaajuusyksikko", Some(1)), None, Some(Kielistetty(Some("op"), None, None)))),
      Koodi("FI", "kieli", Some(1)),
      List(Lahtokoulu(LocalDate.parse("2020-01-01"), Some(LocalDate.parse("2020-01-01")), "1.2.246.562.10.11168857016", Some(2020), VAPAA_SIVISTYSTYO.defaultLuokka.get, fi.oph.suorituspalvelu.business.SuoritusTila.VALMIS, None, VAPAA_SIVISTYSTYO)),
      List.empty,
      Some(Laajuus(11, Koodi("8", "opintojenlaajuusyksikko", Some(1)), None, Some(Kielistetty(Some("op"), None, None))))
    )

    Assertions.assertEquals(java.util.List.of(fi.oph.suorituspalvelu.resource.ui.VapaaSivistystyoKoulutus(
      vst.tunniste,
      VapaaSivistystyoKoulutusNimi(
        vst.nimi.fi.toJava,
        vst.nimi.sv.toJava,
        vst.nimi.en.toJava,
      ),
      VapaaSivistystyoOppilaitos(
        VapaaSivistystyoOppilaitosNimi(
          vst.oppilaitos.nimi.fi.toJava,
          vst.oppilaitos.nimi.sv.toJava,
          vst.oppilaitos.nimi.en.toJava
        ),
        vst.oppilaitos.oid
      ),
      SuoritusTilaUI.VALMIS,
      Optional.of(vst.aloitusPaivamaara),
      vst.vahvistusPaivamaara.toJava,
      vst.keskeytysPaivamaara.toJava,
      vst.suoritusKieli.arvo,
      vst.hyvaksyttyLaajuus.map(l => VapaaSivistystyoLaajuus(l.arvo, VapaaSivistystyoLaajuusYksikko(
        l.lyhytNimi.get.fi.toJava,
        l.lyhytNimi.get.sv.toJava,
        l.lyhytNimi.get.en.toJava
      ))).toJava,
    )), EntityToUIConverter.getOppijanTiedot(None, None, None, "1.2.3", "2.3.4", None, Set(GeneerinenOpiskeluoikeus(UUID.randomUUID(), "1.2.3", Koodi("", "", None), "", Set(vst), None, List.empty)), DUMMY_ORGANISAATIOPROVIDER, DUMMY_KOODISTOPROVIDER).vapaaSivistystyoKoulutukset)
  }

  @Test def testConvertPerusopetuksenOppimaara(): Unit = {
    val OPPIJANUMERO = "1.2.3"

    val oppimaara = PerusopetuksenOppimaara(
      tunniste = UUID.randomUUID(),
      versioTunniste = Some(UUID.randomUUID()),
      oppilaitos = Oppilaitos(Kielistetty(Some("Pitäjänmäen peruskoulu"), None, None), "1.2.246.562.10.11168857016"),
      luokka = Some("9A"),
      luokkaAste = Some(9),
      koskiTila = Koodi("valmistunut", "", None),
      supaTila = fi.oph.suorituspalvelu.business.SuoritusTila.VALMIS,
      suoritusKieli = Koodi("FI", "kieli", Some(1)),
      koulusivistyskieli = Set(Koodi("FI", "kieli", Some(1))),
      yksilollistaminen = Some(PerusopetuksenYksilollistaminen.EI_YKSILOLLISTETTY),
      aloitusPaivamaara = Some(LocalDate.parse("2020-01-01")),
      vahvistusPaivamaara = Some(LocalDate.parse("2020-01-01")),
      keskeytysPaivamaara = None,
      aineet = Seq(
        PerusopetuksenOppiaine(
          tunniste = UUID.randomUUID(),
          nimi = Kielistetty(Some("A1-kieli"), None, None),
          koodi = Koodi("A1", "koskioppiaineetyleissivistava", Some(1)),
          arvosana = Koodi("9", "arviointiasteikkoyleissivistava", Some(1)),
          kieli = Some(Koodi("DE", "kielivalikoima", Some(1))),
          pakollinen = true,
          yksilollistetty = Some(false),
          rajattu = Some(false)
        ),
        PerusopetuksenOppiaine(
          tunniste = UUID.randomUUID(),
          nimi = Kielistetty(Some("Historia"), None, None),
          koodi = Koodi("HI", "koskioppiaineetyleissivistava", Some(1)),
          arvosana = Koodi("9", "arviointiasteikkoyleissivistava", Some(1)),
          kieli = None,
          pakollinen = true,
          yksilollistetty = Some(false),
          rajattu = Some(false)
        ),
        PerusopetuksenOppiaine(
          tunniste = UUID.randomUUID(),
          nimi = Kielistetty(Some("Äidinkieli"), None, None),
          koodi = Koodi("AI", "koskioppiaineetyleissivistava", Some(1)),
          arvosana = Koodi("9", "arviointiasteikkoyleissivistava", Some(1)),
          kieli = Some(Koodi("AI1", "oppiaineaidinkielijakirjallisuus", Some(1))),
          pakollinen = true,
          yksilollistetty = Some(false),
          rajattu = Some(false)
        ),
      ),
      lahtokoulut = List.empty,
      syotetty = false,
      vuosiluokkiinSitoutumatonOpetus = false
    )

    val koodistoProvider = buildDummyKoodistoProvider(Map(
        "1" -> fi.oph.suorituspalvelu.integration.client.Koodi(
          "1",
          Koodisto("2asteenpohjakoulutus2021"),
          List(
            KoodiMetadata("FI", "Perusopetuksen oppimäärä")
          ),
          "2asteenpohjakoulutus2021_1"
        ),
        "DE" -> fi.oph.suorituspalvelu.integration.client.Koodi(
          "DE",
          Koodisto("kielivalikoima"),
          List(
            KoodiMetadata("FI", "saksa")
          ),
          "2asteenpohjakoulutus2021.DE"
        ),
        "AI1" -> fi.oph.suorituspalvelu.integration.client.Koodi(
          "AI1",
          Koodisto("oppiaineaidinkielijakirjallisuus"),
          List(
            KoodiMetadata("FI", "Suomen kieli ja kirjallisuus")
          ),
          "2asteenpohjakoulutus2021_AI1"
        ),
      )
    )

    Assertions.assertEquals(java.util.List.of(fi.oph.suorituspalvelu.resource.ui.PerusopetuksenOppimaaraUI(
      versioTunniste = oppimaara.versioTunniste.toJava,
      tunniste = oppimaara.tunniste,
      nimi = PerusopetuksenOppimaaraNimi(
        Optional.of("Perusopetuksen oppimäärä"),
        Optional.of("Grundläggande utbildningens lärokurs"),
        Optional.of("Basic education syllabus")
      ),
      oppilaitos = PKOppilaitos(
        nimi = PKOppilaitosNimi(
          oppimaara.oppilaitos.nimi.fi.toJava,
          oppimaara.oppilaitos.nimi.sv.toJava,
          oppimaara.oppilaitos.nimi.en.toJava
        ),
        oid = oppimaara.oppilaitos.oid
      ),
      tila = SuoritusTilaUI.valueOf(oppimaara.supaTila.toString),
      aloituspaiva = oppimaara.aloitusPaivamaara.toJava,
      valmistumispaiva = oppimaara.vahvistusPaivamaara.toJava,
      keskeytyspaiva = oppimaara.keskeytysPaivamaara.toJava,
      suorituskieli = oppimaara.suoritusKieli.arvo,
      luokka = oppimaara.luokka.toJava,
      yksilollistaminen = Optional.of(Yksilollistaminen(
        arvo = PerusopetuksenYksilollistaminen.toIntValue(oppimaara.yksilollistaminen.get),
        nimi = YksilollistamisNimi(
          Optional.of("Perusopetuksen oppimäärä"),
          Optional.empty,
          Optional.empty
        )
      )),
      oppiaineet = {
        def realUI(koodi: String) = {
          val aine = oppimaara.aineet.find(_.koodi.arvo == koodi).get
          fi.oph.suorituspalvelu.resource.ui.PerusopetuksenOppiaineUI(
            tunniste = aine.tunniste,
            koodi = aine.koodi.arvo,
            nimi = PerusopetuksenOppiaineNimi(
              if (aine.koodi.arvo == "A1") Optional.of("A1-kieli, saksa")
              else if (aine.koodi.arvo == "AI") Optional.of("Äidinkieli, Suomen kieli ja kirjallisuus")
              else aine.nimi.fi.toJava,
              aine.nimi.sv.toJava,
              aine.nimi.en.toJava
            ),
            kieli = aine.kieli.map(_.arvo).toJava,
            arvosana = Optional.of(aine.arvosana.arvo),
            valinnainen = !aine.pakollinen
          )
        }
        // Järjestys NAYTETTAVAT_OPPIAINEET-listan mukaan: olemassaolevat AI/A1, sitten puuttuvat paikkarivit,
        // KT katsomusaineen paikkarivinä (ei ET:tä eikä KT:tä om.aineet:ssa), HI olemassa, loput puuttuvat.
        (List(realUI("AI"), realUI("A1")) ++
          List("B1", "MA", "BI", "GE", "FY", "KE", "TE", "KT").map(placeholderOppiaineUI(oppimaara, _)) ++
          List(realUI("HI")) ++
          List("YH", "MU", "KU", "KS", "LI", "KO").map(placeholderOppiaineUI(oppimaara, _))).asJava
      },
      syotetty = oppimaara.syotetty
    )), EntityToUIConverter.getOppijanTiedot(None, None, None, "1.2.3", "2.3.4", None, Set(PerusopetuksenOpiskeluoikeus(UUID.randomUUID(), Some("1.2.3"), "", Set(oppimaara), None, fi.oph.suorituspalvelu.business.SuoritusTila.VALMIS, List.empty)), DUMMY_ORGANISAATIOPROVIDER, koodistoProvider).perusopetuksenOppimaarat)
  }

  @Test def testPerusopetuksenOppimaaraOppiaineeetNotIncludedWhenNotValmis(): Unit = {
    val oppimaara = PerusopetuksenOppimaara(
      tunniste = UUID.randomUUID(),
      versioTunniste = None,
      oppilaitos = Oppilaitos(Kielistetty(Some("Testikoulu"), None, None), "1.2.3.4.5"),
      luokka = Some("9A"),
      luokkaAste = Some(9),
      koskiTila = Koodi("lasna", "", None),
      supaTila = fi.oph.suorituspalvelu.business.SuoritusTila.KESKEN,
      suoritusKieli = Koodi("FI", "kieli", Some(1)),
      koulusivistyskieli = Set.empty,
      yksilollistaminen = None,
      aloitusPaivamaara = Some(LocalDate.parse("2020-01-01")),
      vahvistusPaivamaara = None,
      keskeytysPaivamaara = None,
      aineet = Seq(
        PerusopetuksenOppiaine(
          tunniste = UUID.randomUUID(),
          nimi = Kielistetty(Some("Historia"), None, None),
          koodi = Koodi("HI", "koskioppiaineetyleissivistava", Some(1)),
          arvosana = Koodi("9", "arviointiasteikkoyleissivistava", Some(1)),
          kieli = None,
          pakollinen = true,
          yksilollistetty = None,
          rajattu = None
        )
      ),
      lahtokoulut = List.empty,
      syotetty = false,
      vuosiluokkiinSitoutumatonOpetus = false
    )

    val result = EntityToUIConverter.getOppijanTiedot(
      None, None, None, "1.2.3", "2.3.4", None,
      Set(PerusopetuksenOpiskeluoikeus(UUID.randomUUID(), Some("1.2.3"), "", Set(oppimaara), None, fi.oph.suorituspalvelu.business.SuoritusTila.KESKEN, List.empty)),
      DUMMY_ORGANISAATIOPROVIDER, DUMMY_KOODISTOPROVIDER
    )

    Assertions.assertEquals(1, result.perusopetuksenOppimaarat.size())
    Assertions.assertTrue(result.perusopetuksenOppimaarat.get(0).oppiaineet.isEmpty, "Oppiaineet should be empty when supaTila is not VALMIS")
  }

  // Apuri puuttuvien arvosanojen testeille: rakentaa VALMIIN perusopetuksen oppimäärän, jolla on
  // annettu joukko (koodi -> arvosana) -pareja.
  private def valmisOppimaaraWithAineet(aineet: Seq[(String, String)]): PerusopetuksenOppimaara =
    PerusopetuksenOppimaara(
      tunniste = UUID.randomUUID(),
      versioTunniste = None,
      oppilaitos = Oppilaitos(Kielistetty(Some("Testikoulu"), None, None), "1.2.3.4.5"),
      luokka = Some("9A"),
      luokkaAste = Some(9),
      koskiTila = Koodi("valmistunut", "", None),
      supaTila = fi.oph.suorituspalvelu.business.SuoritusTila.VALMIS,
      suoritusKieli = Koodi("FI", "kieli", Some(1)),
      koulusivistyskieli = Set.empty,
      yksilollistaminen = None,
      aloitusPaivamaara = Some(LocalDate.parse("2020-01-01")),
      vahvistusPaivamaara = Some(LocalDate.parse("2020-01-01")),
      keskeytysPaivamaara = None,
      aineet = aineet.map { case (koodi, arvosana) =>
        PerusopetuksenOppiaine(
          tunniste = UUID.randomUUID(),
          nimi = Kielistetty(Some(koodi), None, None),
          koodi = Koodi(koodi, "koskioppiaineetyleissivistava", Some(1)),
          arvosana = Koodi(arvosana, "arviointiasteikkoyleissivistava", Some(1)),
          kieli = None,
          pakollinen = true,
          yksilollistetty = Some(false),
          rajattu = Some(false)
        )
      },
      lahtokoulut = List.empty,
      syotetty = false,
      vuosiluokkiinSitoutumatonOpetus = false
    )

  private def oppiaineetFromConverter(oppimaara: PerusopetuksenOppimaara): java.util.List[PerusopetuksenOppiaineUI] = {
    val result = EntityToUIConverter.getOppijanTiedot(
      None, None, None, "1.2.3", "2.3.4", None,
      Set(PerusopetuksenOpiskeluoikeus(UUID.randomUUID(), Some("1.2.3"), "", Set(oppimaara), None, fi.oph.suorituspalvelu.business.SuoritusTila.VALMIS, List.empty)),
      DUMMY_ORGANISAATIOPROVIDER, DUMMY_KOODISTOPROVIDER
    )
    result.perusopetuksenOppimaarat.get(0).oppiaineet
  }

  // YHTEISET_AINEET-listan kaikki aineet (paitsi AI/A1, joita käytetään äidinkielen/vieraan kielen testeissä erikseen).
  private val KAIKKI_YHTEISET_PAITSI_AI_A1 =
    List("AI", "A1", "B1", "MA", "BI", "GE", "FY", "KE", "HI", "YH", "LI", "TE", "MU", "KU", "KS", "KO")

  @Test def testPerusopetuksenOppimaaraPuuttuvaYhteinenAineNakyyPaikkarivina(): Unit = {
    // Oppimäärällä on vain HI ja KT: kaikki muut yhteiset aineet pitää näkyä paikkariveinä (arvosana = Optional.empty).
    val oppimaara = valmisOppimaaraWithAineet(Seq("HI" -> "9", "KT" -> "8"))
    val oppiaineet = oppiaineetFromConverter(oppimaara).asScala.toList

    val koodiToArvosana = oppiaineet.map(o => o.koodi -> o.arvosana).toMap
    Assertions.assertEquals(Optional.of("9"), koodiToArvosana("HI"))
    Assertions.assertEquals(Optional.of("8"), koodiToArvosana("KT"))
    // Kaikki muut YHTEISET_AINEET ovat paikkarivejä (arvosana puuttuu).
    val puuttuvat = KAIKKI_YHTEISET_PAITSI_AI_A1.filter(_ != "HI")
    puuttuvat.foreach(koodi =>
      Assertions.assertFalse(koodiToArvosana(koodi).isPresent, s"Expected placeholder for $koodi")
    )
    // ET-paikkariviä ei lisätä koska KT on jo annettu.
    Assertions.assertFalse(koodiToArvosana.contains("ET"), "ET-paikkariviä ei pidä lisätä kun KT on annettu")
  }

  @Test def testPerusopetuksenOppimaaraEtRiittaaKatsomusaineeksi(): Unit = {
    // ET on annettu, joten ei lisätä KT-paikkariviä.
    val kaikkiYhteisetPlusEt = KAIKKI_YHTEISET_PAITSI_AI_A1.map(_ -> "9") :+ ("ET" -> "9")
    val oppimaara = valmisOppimaaraWithAineet(kaikkiYhteisetPlusEt)
    val oppiaineet = oppiaineetFromConverter(oppimaara).asScala.toList
    val koodit = oppiaineet.map(_.koodi).toSet
    Assertions.assertTrue(koodit.contains("ET"), "ET pitää olla mukana")
    Assertions.assertFalse(koodit.contains("KT"), "KT-paikkariviä ei pidä lisätä kun ET on annettu")
    Assertions.assertTrue(oppiaineet.forall(_.arvosana.isPresent), "Kaikki yhteiset aineet on annettu, paikkarivejä ei pidä olla")
  }

  @Test def testPerusopetuksenOppimaaraNeitherEtNorKtAddsKtPlaceholder(): Unit = {
    // Ei ET:tä eikä KT:tä — pitää lisätä yksi KT-paikkarivi (eikä ET:tä).
    val oppimaara = valmisOppimaaraWithAineet(KAIKKI_YHTEISET_PAITSI_AI_A1.map(_ -> "9"))
    val oppiaineet = oppiaineetFromConverter(oppimaara).asScala.toList
    val koodiToArvosana = oppiaineet.map(o => o.koodi -> o.arvosana).toMap
    Assertions.assertFalse(koodiToArvosana("KT").isPresent, "KT pitää olla paikkarivinä (arvosana puuttuu)")
    Assertions.assertFalse(koodiToArvosana.contains("ET"), "ET-paikkariviä ei pidä lisätä; vain yksi katsomusaine riittää")
  }

  @Test def testPerusopetuksenOppimaaraTaysinValmisEiPaikkarivejä(): Unit = {
    // Kaikki yhteiset + KT annettuna => ei lisätä yhtään paikkariviä.
    val kaikki = KAIKKI_YHTEISET_PAITSI_AI_A1.map(_ -> "9") :+ ("KT" -> "9")
    val oppimaara = valmisOppimaaraWithAineet(kaikki)
    val oppiaineet = oppiaineetFromConverter(oppimaara).asScala.toList
    Assertions.assertTrue(oppiaineet.forall(_.arvosana.isPresent), "Täysin valmiilla oppimäärällä jokaisella rivillä pitää olla arvosana")
    // Rivien lukumäärä = annetut aineet (kaikki ovat NAYTETTAVAT_OPPIAINEET:ssa).
    Assertions.assertEquals(kaikki.size, oppiaineet.size)
  }

  @Test def testConvertOpiskeluoikeudet(): Unit = {
    val OPPIJANUMERO = "1.2.3"
    val ORGANISAATION_OID = "2.3.4"

    val virtaOpiskeluoikeus = KKOpiskeluoikeus(
      tunniste = UUID.randomUUID(),
      virtaTunniste = "",
      tyyppiKoodi = "1",
      koulutusKoodi = Some("671103"),
      alkuPvm = LocalDate.parse("2020-01-01"),
      loppuPvm = LocalDate.parse("2021-01-01"),
      virtaTila = Koodi("1", VirtaToSuoritusConverter.VIRTA_OO_TILA_KOODISTO, None), // aktiivinen
      supaTila = KKOpiskeluoikeusTila.VOIMASSA,
      myontaja = ORGANISAATION_OID,
      isTutkintoonJohtava = true,
      kieli = Some("fi"),
      suoritukset = Set.empty,
      rahoitusLahde = None,
      nimi = Some(Kielistetty(Some("Sosekoulutus"), None, None)),
      luokittelu = Some("6"),
      liittyvaOpiskeluoikeusAvain = None
    )

    val virtaEiTutkintoonJohtavaOpiskeluoikeus = virtaOpiskeluoikeus.copy(
      tyyppiKoodi = "5",
      isTutkintoonJohtava = false
    )

    val ORGANISAATION_NIMI_FI = "Lapin ammattikorkeakoulu"
    val ORGANISAATION_NIMI_SV = "Lapin ammattikorkeakoulu"
    val ORGANISAATION_NIMI_EN = "Lapland University of Applied Sciences"
    val organisaatioProvider = new OrganisaatioProvider {
      override def orgLookupTable(): Map[String, Organisaatio] = {
        Map(ORGANISAATION_OID -> Organisaatio(ORGANISAATION_OID, OrganisaatioNimi(ORGANISAATION_NIMI_FI, ORGANISAATION_NIMI_SV, ORGANISAATION_NIMI_EN), None, Seq.empty, Seq.empty, Some("oppilaitostyyppi_42#1")))
      }
    }

    val KOULUTUKSEN_NIMI_FI = "Sosiaali- ja terveysalan ammattikorkeakoulututkinto"
    val KOULUTUKSEN_NIMI_EN = "Bachelor of Health Care"
    val KOULUTUKSEN_TILA_FI = "aktiivinen"
    val KOULUTUKSEN_TILA_EN = "active"
    val koulutusProvider = buildDummyKoodistoProvider(Map(
      "671103" -> fi.oph.suorituspalvelu.integration.client.Koodi(
        "671103",
        Koodisto("koulutus"),
        List(
          KoodiMetadata("FI", KOULUTUKSEN_NIMI_FI),
          KoodiMetadata("EN", KOULUTUKSEN_NIMI_EN),
        ),
        "koulutus_671103"
      ),
      "1" -> fi.oph.suorituspalvelu.integration.client.Koodi(
        "1",
        Koodisto("virtaopintooikeudentila"),
        List(
          KoodiMetadata("FI", KOULUTUKSEN_TILA_FI),
          KoodiMetadata("EN", KOULUTUKSEN_TILA_EN),
        ),
        "virtaopintooikeudentila_1"
      )
    ))

    Assertions.assertEquals(java.util.List.of(fi.oph.suorituspalvelu.resource.ui.OpiskeluoikeusUI(
      virtaOpiskeluoikeus.tunniste,
      OpiskeluoikeusNimiUI(
        Optional.of(KOULUTUKSEN_NIMI_FI),
        Optional.empty(),
        Optional.of(KOULUTUKSEN_NIMI_EN)
      ),
      KKOppilaitosUI(
        KKOppilaitosNimiUI(
          Optional.of(ORGANISAATION_NIMI_FI),
          Optional.of(ORGANISAATION_NIMI_SV),
          Optional.of(ORGANISAATION_NIMI_EN)
        ),
        organisaatioProvider.haeOrganisaationTiedot(ORGANISAATION_OID).get.oid
      ),
      virtaOpiskeluoikeus.alkuPvm,
      virtaOpiskeluoikeus.loppuPvm,
      OpiskeluoikeusTilaUI.VOIMASSA,
      OpiskeluoikeusVirtaTilaUI(
        Optional.of(KOULUTUKSEN_TILA_FI),
        Optional.empty(),
        Optional.of(KOULUTUKSEN_TILA_EN)
      ),
      Optional.of(KKTutkintotasoUI.ALEMPI),
      Optional.of(KKSektoriUI.YO)
    )), EntityToUIConverter.getOppijanTiedot(None, None, None, "1.2.3", "2.3.4", None, Set(virtaOpiskeluoikeus, virtaEiTutkintoonJohtavaOpiskeluoikeus), organisaatioProvider, koulutusProvider).opiskeluoikeudet)
  }

  @Test def testConvertKKTutkinto(): Unit = {
    val OPPIJANUMERO = "1.2.3"

    val nestedOpintojakso = KKOpintosuoritus(
      tunniste = UUID.randomUUID(),
      nimi = Some(Kielistetty(
        fi = Some("Nested opintojakso"),
        sv = Some("Nested opintojakso sv"),
        en = Some("Nested opintojakso en"))),
      supaTila = fi.oph.suorituspalvelu.business.SuoritusTila.VALMIS,
      komoTunniste = "nested123",
      opintoPisteet = 2.5,
      opintoviikot = None,
      suoritusPvm = Some(LocalDate.parse("2020-06-15")),
      hyvaksilukuPvm = None,
      myontaja = "10108",
      jarjestavaRooli = None,
      jarjestavaKoodi = None,
      jarjestavaOsuus = None,
      arvosana = Some("4"),
      arvosanaAsteikko = None,
      kieli = Some("fi"),
      koulutusala = Some(1),
      koulutusalaKoodisto = Some("okmohjauksenala"),
      opinnaytetyo = false,
      opiskeluoikeusAvain = Some("xxx002"),
      suoritukset = Seq.empty,
      avain = "nested-avain"
    )

    val opintojakso = KKOpintosuoritus(
      tunniste = UUID.randomUUID(),
      nimi = Some(Kielistetty(
        fi = Some("Johdatus kasvatustieteisiin"),
        sv = Some("Johdatus kasvatustieteisiin sv"),
        en = Some("Johdatus kasvatustieteisiin en"))),
      supaTila = fi.oph.suorituspalvelu.business.SuoritusTila.VALMIS,
      komoTunniste = "123",
      opintoPisteet = 5.0,
      opintoviikot = None,
      suoritusPvm = Some(LocalDate.parse("2020-05-01")),
      hyvaksilukuPvm = None,
      myontaja = "10108",
      jarjestavaRooli = None,
      jarjestavaKoodi = None,
      jarjestavaOsuus = None,
      arvosana = Some("3"),
      arvosanaAsteikko = None,
      kieli = Some("fi"),
      koulutusala = Some(1),
      koulutusalaKoodisto = Some("okmohjauksenala"),
      opinnaytetyo = false,
      opiskeluoikeusAvain = Some("xxx002"),
      suoritukset = Seq(nestedOpintojakso),
      avain = "opintojakso-avain"
    )

    val virtaTutkinto = KKTutkinto(
      tunniste = UUID.randomUUID(),
      nimi = Some(Kielistetty(
        fi = Some("Sosiaali- ja terveysalan ammattikorkeakoulututkinto"),
        sv = Some("Bachelor of Health Care"),
        en = None)),
      supaTila = fi.oph.suorituspalvelu.business.SuoritusTila.KESKEN,
      komoTunniste = "532",
      opintoPisteet = 30.5,
      aloitusPvm = Some(LocalDate.parse("2020-01-01")),
      suoritusPvm = Some(LocalDate.parse("2021-01-01")),
      keskeytysPvm = None,
      myontaja = "10108",
      kieli = Some("fi"),
      koulutusKoodi = Some("671103"),
      opiskeluoikeusAvain = Some("xxx002"),
      suoritukset = Seq(opintojakso),
      avain = None
    )

    val organisaatioProvider = new OrganisaatioProvider {
      override def orgLookupTable(): Map[String, Organisaatio] =
        Map(virtaTutkinto.myontaja -> Organisaatio("1.2.3", OrganisaatioNimi("fi", "sv", "en"), None, Seq.empty, Seq.empty))
    }

    val opiskeluoikeus = KKOpiskeluoikeus(
      tunniste = null,
      virtaTunniste = null,
      tyyppiKoodi = null,
      koulutusKoodi = None,
      alkuPvm = null,
      loppuPvm = null,
      virtaTila = Koodi("1", "", None),
      supaTila = KKOpiskeluoikeusTila.VOIMASSA,
      myontaja = virtaTutkinto.myontaja,
      isTutkintoonJohtava = false,
      kieli = Some("fi"),
      suoritukset = Set(virtaTutkinto),
      rahoitusLahde = None,
      nimi = Some(Kielistetty(Some("Sosekoulutus"), None, None)),
      luokittelu = Some("6"),
      liittyvaOpiskeluoikeusAvain = None
    )

    Assertions.assertEquals(java.util.List.of(KKSuoritusUI(
      virtaTutkinto.tunniste,
      Optional.empty,
      Optional.of(KKSuoritusNimiUI(
        virtaTutkinto.nimi.flatMap(_.fi).toJava,
        virtaTutkinto.nimi.flatMap(_.sv).toJava,
        virtaTutkinto.nimi.flatMap(_.en).toJava
      )),
      KKOppilaitosUI(
        KKOppilaitosNimiUI(
          Optional.of(organisaatioProvider.haeOrganisaationTiedot(virtaTutkinto.myontaja).get.nimi.fi),
          Optional.of(organisaatioProvider.haeOrganisaationTiedot(virtaTutkinto.myontaja).get.nimi.sv),
          Optional.of(organisaatioProvider.haeOrganisaationTiedot(virtaTutkinto.myontaja).get.nimi.en)
        ),
        "1.2.3"
      ),
      SuoritusTilaUI.KESKEN,
      virtaTutkinto.aloitusPvm.toJava,
      virtaTutkinto.suoritusPvm.toJava,
      virtaTutkinto.keskeytysPvm.toJava,
      Optional.empty,
      java.util.List.of(
        KKOpintojaksoUI(
          opintojakso.tunniste,
          KKOpintojaksoNimiUI(
            opintojakso.nimi.flatMap(_.fi).toJava,
            opintojakso.nimi.flatMap(_.sv).toJava,
            opintojakso.nimi.flatMap(_.en).toJava
          ),
          opintojakso.opintoPisteet,
          opintojakso.arvosana.toJava,
          java.util.List.of(
            KKOpintojaksoUI(
              nestedOpintojakso.tunniste,
              KKOpintojaksoNimiUI(
                nestedOpintojakso.nimi.flatMap(_.fi).toJava,
                nestedOpintojakso.nimi.flatMap(_.sv).toJava,
                nestedOpintojakso.nimi.flatMap(_.en).toJava
              ),
              nestedOpintojakso.opintoPisteet,
              nestedOpintojakso.arvosana.toJava,
              java.util.List.of()
            )
          )
        )
      ),
      opiskeluoikeus.isTutkintoonJohtava,
      Optional.empty,
      Optional.empty,
    )), EntityToUIConverter.getOppijanTiedot(None, None, None, "1.2.3", "2.3.4", None, Set(opiskeluoikeus), organisaatioProvider, DUMMY_KOODISTOPROVIDER).kkTutkinnot)
  }

  @Test def testConvertYlioppilasTutkinto(): Unit = {
    val OPPIJANUMERO = "1.2.3"

    val yoTutkinto = YOTutkinto(
      tunniste = UUID.randomUUID(),
      suoritusKieli = Koodi("FI", "kieli", Some(1)),
      supaTila = fi.oph.suorituspalvelu.business.SuoritusTila.VALMIS,
      valmistumisPaiva = Some(LocalDate.parse("2013-06-01")),
      aineet = Set(Koe(
        tunniste = UUID.randomUUID(),
        koodi = Koodi("EA", "koskiyokokeet", Some(1)),
        tutkintoKerta = LocalDate.parse("2012-06-01"),
        arvosana = Koodi("M", "koskiyoarvosanat", Some(1)),
        pisteet = Some(236)
      ))
    )

    Assertions.assertEquals(java.util.List.of(fi.oph.suorituspalvelu.resource.ui.YOTutkinto(
      tunniste = yoTutkinto.tunniste,
      nimi = YOTutkintoNimi(
        fi = Optional.of("Ylioppilastutkinto"),
        sv = Optional.of("Studentexamen"),
        en = Optional.of("Matriculation Examination")
      ),
      oppilaitos = YOOppilaitos(
        nimi = YOOppilaitosNimi(
          fi = Optional.of("Ylioppilastutkintolautakunta"),
          sv = Optional.of("Studentexamensnämnden"),
          en = Optional.of("The Matriculation Examination Board")
        ),
        oid = UIService.YTL_ORGANISAATIO_OID
      ),
      tila = SuoritusTilaUI.valueOf(yoTutkinto.supaTila.toString),
      valmistumispaiva = yoTutkinto.valmistumisPaiva.toJava,
      suorituskieli = "FI",
      yoKokeet = yoTutkinto.aineet.map(a => YOKoe(
        tunniste = a.tunniste,
        nimi = YOKoeNimi(
          Optional.empty(),
          Optional.empty(),
          Optional.empty()
        ),
        arvosana = a.arvosana.arvo,
        yhteispistemaara = a.pisteet.toJava,
        tutkintokerta = a.tutkintoKerta
      )).toList.asJava
    )), EntityToUIConverter.getOppijanTiedot(None, None, None, "1.2.3", "2.3.4", None, Set(YOOpiskeluoikeus(null, Some(yoTutkinto))), DUMMY_ORGANISAATIOPROVIDER, DUMMY_KOODISTOPROVIDER).yoTutkinnot)
  }

  @Test def testConvertLukionOppimaara(): Unit = {
    val lukionOppimaara = LukionOppimaara(
      tunniste = UUID.randomUUID(),
      oppilaitos = Oppilaitos(Kielistetty(Some("Ressun lukio"), Some("Ressun lukio sv"), Some("Ressun lukio en")), "1.2.246.562.10.12345678901"),
      koskiTila = Koodi("valmistunut", "", None),
      supaTila = fi.oph.suorituspalvelu.business.SuoritusTila.VALMIS,
      aloitusPaivamaara = Some(LocalDate.parse("2021-08-15")),
      vahvistusPaivamaara = Some(LocalDate.parse("2024-06-01")),
      keskeytysPaivamaara = None,
      suoritusKieli = Some(Koodi("FI", "kieli", Some(1))),
      koulusivistyskieli = Set(Koodi("FI", "kieli", Some(1)))
    )

    Assertions.assertEquals(java.util.List.of(LukionOppimaaraUI(
      tunniste = lukionOppimaara.tunniste,
      nimi = LukionOppimaaraNimi(
        fi = Optional.of("Lukion oppimäärä"),
        sv = Optional.of("Gymnasiets lärokurs"),
        en = Optional.of("Upper secondary school syllabus")
      ),
      oppilaitos = YOOppilaitos(
        nimi = YOOppilaitosNimi(
          fi = lukionOppimaara.oppilaitos.nimi.fi.toJava,
          sv = lukionOppimaara.oppilaitos.nimi.sv.toJava,
          en = lukionOppimaara.oppilaitos.nimi.en.toJava
        ),
        oid = lukionOppimaara.oppilaitos.oid
      ),
      tila = SuoritusTilaUI.VALMIS,
      aloituspaiva = lukionOppimaara.aloitusPaivamaara.toJava,
      valmistumispaiva = lukionOppimaara.vahvistusPaivamaara.toJava,
      keskeytyspaiva = lukionOppimaara.keskeytysPaivamaara.toJava,
      suorituskieli = "FI"
    )), EntityToUIConverter.getOppijanTiedot(None, None, None, "1.2.3", "2.3.4", None, Set(GeneerinenOpiskeluoikeus(UUID.randomUUID(), "1.2.3", Koodi("lukiokoulutus", "opiskeluoikeudentyyppi", None), "", Set(lukionOppimaara), None, List.empty)), DUMMY_ORGANISAATIOPROVIDER, DUMMY_KOODISTOPROVIDER).lukionOppimaarat)
  }

  @Test def testConvertIBTutkinto(): Unit = {
    val tunniste = UUID.randomUUID()
    val oppiaineTunniste1 = UUID.randomUUID()
    val oppiaineTunniste2 = UUID.randomUUID()

    val ibTutkinto = IBTutkinto(
      tunniste = tunniste,
      nimi = Kielistetty(Some("IB-tutkinto"), Some("IB-examen"), Some("IB Diploma Programme")),
      koodi = Koodi("301102", "koulutus", Some(12)),
      oppilaitos = Oppilaitos(Kielistetty(Some("International School of Helsinki"), Some("International School of Helsinki sv"), Some("International School of Helsinki en")), "1.2.246.562.10.73383452576"),
      koskiTila = Koodi("valmistunut", "koskiopiskeluoikeudentila", Some(1)),
      supaTila = fi.oph.suorituspalvelu.business.SuoritusTila.VALMIS,
      aloitusPaivamaara = Some(LocalDate.parse("2021-08-18")),
      vahvistusPaivamaara = Some(LocalDate.parse("2024-05-31")),
      keskeytysPaivamaara = None,
      suorituskieli = Some(Koodi("EN", "kieli", Some(1))),
      osasuoritukset = Seq(
        IBOppiaineSuoritus(
          tunniste = oppiaineTunniste1,
          nimi = Kielistetty(Some("Suomi A"), Some("Finska A"), Some("Finnish A")),
          koodi = Koodi("FIN_A", "oppiaineetib", Some(1)),
          ryhma = Some(IBOppiaineRyhma(
            nimi = Kielistetty(Some("Kielet: Ensimmäinen kieli"), Some("Språk: Första språket"), Some("Language: First Language")),
            koodi = Koodi("1", "aineryhmaib", Some(1))
          )),
          predictedArvosana = Some(IBArvosana(Koodi("6", "arviointiasteikkoib", Some(1)), true)),
          laajuus = Some(IBLaajuus(1.0, Koodi("4", "opintojenlaajuusyksikko", Some(1)))),
          suorituskieli = Some(Koodi("FI", "kieli", Some(1))),
          kieli = Some(Koodi("FI", "kieli", Some(1))),
          taso = None
        ),
        IBOppiaineSuoritus(
          tunniste = oppiaineTunniste2,
          nimi = Kielistetty(Some("Matematiikka: pitkä oppimäärä"), Some("Matematik: lång kurs"), Some("Mathematics: Analysis and Approaches HL")),
          koodi = Koodi("MAA", "oppiaineetib", Some(1)),
          ryhma = Some(IBOppiaineRyhma(
            nimi = Kielistetty(Some("Matematiikka"), Some("Matematik"), Some("Mathematics")),
            koodi = Koodi("5", "aineryhmaib", Some(1))
          )),
          predictedArvosana = Some(IBArvosana(Koodi("7", "arviointiasteikkoib", Some(1)), true)),
          laajuus = Some(IBLaajuus(1.0, Koodi("4", "opintojenlaajuusyksikko", Some(1)))),
          suorituskieli = Some(Koodi("EN", "kieli", Some(1))),
          kieli = None,
          taso = None
        )
      )
    )

    val result = EntityToUIConverter.getOppijanTiedot(
      None, None, None, "1.2.3", "2.3.4", None,
      Set(GeneerinenOpiskeluoikeus(UUID.randomUUID(), "1.2.3", Koodi("ibtutkinto", "opiskeluoikeudentyyppi", None), "", Set(ibTutkinto), None, List.empty)),
      DUMMY_ORGANISAATIOPROVIDER, DUMMY_KOODISTOPROVIDER
    ).ibTutkinnot

    Assertions.assertFalse(result.isEmpty)
    val ui = result.get(0)

    Assertions.assertEquals(tunniste, ui.tunniste)
    Assertions.assertEquals(IBTutkintoNimi(
      fi = Optional.of("IB-koulutus"),
      sv = Optional.of("IB-utbildning"),
      en = Optional.of("IB education")
    ), ui.nimi)
    Assertions.assertEquals(YOOppilaitos(
      nimi = YOOppilaitosNimi(
        fi = Optional.of("International School of Helsinki"),
        sv = Optional.of("International School of Helsinki sv"),
        en = Optional.of("International School of Helsinki en")
      ),
      oid = "1.2.246.562.10.73383452576"
    ), ui.oppilaitos)
    Assertions.assertEquals(SuoritusTilaUI.VALMIS, ui.tila)
    Assertions.assertEquals(Optional.of(LocalDate.parse("2021-08-18")), ui.aloituspaiva)
    Assertions.assertEquals(Optional.of(LocalDate.parse("2024-05-31")), ui.valmistumispaiva)
    // DUMMY_KOODISTOPROVIDER palauttaa tyhjän, joten suorituskieli on tyhjä
    Assertions.assertEquals(Optional.empty(), ui.suorituskieli)

    Assertions.assertEquals(2, ui.oppiaineet.size())

    val ryhma1 = ui.oppiaineet.asScala.find(_.nimi.toScala.exists(_.fi.toScala.contains("Kielet: Ensimmäinen kieli"))).get
    Assertions.assertEquals(Optional.of(IBOppiaineNimi(
      fi = Optional.of("Kielet: Ensimmäinen kieli"),
      sv = Optional.of("Språk: Första språket"),
      en = Optional.of("Language: First Language")
    )), ryhma1.nimi)
    Assertions.assertEquals(1, ryhma1.suoritukset.size())
    val suoritus1 = ryhma1.suoritukset.get(0)
    Assertions.assertEquals(oppiaineTunniste1, suoritus1.tunniste)
    Assertions.assertEquals(IBSuoritusNimiUI(
      fi = Optional.of("Suomi A"),
      sv = Optional.of("Finska A"),
      en = Optional.of("Finnish A")
    ), suoritus1.nimi)
    Assertions.assertEquals(Optional.of("6"), suoritus1.predictedGrade)

    val ryhma2 = ui.oppiaineet.asScala.find(_.nimi.toScala.exists(_.fi.toScala.contains("Matematiikka"))).get
    Assertions.assertEquals(Optional.of(IBOppiaineNimi(
      fi = Optional.of("Matematiikka"),
      sv = Optional.of("Matematik"),
      en = Optional.of("Mathematics")
    )), ryhma2.nimi)
    Assertions.assertEquals(1, ryhma2.suoritukset.size())
    val suoritus2 = ryhma2.suoritukset.get(0)
    Assertions.assertEquals(oppiaineTunniste2, suoritus2.tunniste)
    Assertions.assertEquals(IBSuoritusNimiUI(
      fi = Optional.of("Matematiikka: pitkä oppimäärä"),
      sv = Optional.of("Matematik: lång kurs"),
      en = Optional.of("Mathematics: Analysis and Approaches HL")
    ), suoritus2.nimi)
    Assertions.assertEquals(Optional.of("7"), suoritus2.predictedGrade)
  }

  @Test def testConvertIBTutkintoKieliOppiaineenKieli(): Unit = {
    val oppiaineTunnisteFi = UUID.randomUUID()
    val oppiaineTunnisteIlman = UUID.randomUUID()

    val ibTutkinto = IBTutkinto(
      tunniste = UUID.randomUUID(),
      nimi = Kielistetty(Some("IB-tutkinto"), Some("IB-examen"), Some("IB Diploma Programme")),
      koodi = Koodi("301102", "koulutus", Some(12)),
      oppilaitos = Oppilaitos(Kielistetty(Some("International School of Helsinki"), None, None), "1.2.246.562.10.73383452576"),
      koskiTila = Koodi("valmistunut", "koskiopiskeluoikeudentila", Some(1)),
      supaTila = fi.oph.suorituspalvelu.business.SuoritusTila.VALMIS,
      aloitusPaivamaara = Some(LocalDate.parse("2021-08-18")),
      vahvistusPaivamaara = Some(LocalDate.parse("2024-05-31")),
      keskeytysPaivamaara = None,
      suorituskieli = Some(Koodi("EN", "kieli", Some(1))),
      osasuoritukset = Seq(
        IBOppiaineSuoritus(
          tunniste = oppiaineTunnisteFi,
          nimi = Kielistetty(Some("Suomi A"), Some("Finska A"), Some("Finnish A")),
          koodi = Koodi("FIN_A", "oppiaineetib", Some(1)),
          ryhma = Some(IBOppiaineRyhma(
            nimi = Kielistetty(Some("Kielet: Ensimmäinen kieli"), Some("Språk: Första språket"), Some("Language: First Language")),
            koodi = Koodi("1", "aineryhmaib", Some(1))
          )),
          predictedArvosana = Some(IBArvosana(Koodi("6", "arviointiasteikkoib", Some(1)), true)),
          laajuus = Some(IBLaajuus(1.0, Koodi("4", "opintojenlaajuusyksikko", Some(1)))),
          suorituskieli = Some(Koodi("FI", "kieli", Some(1))),
          kieli = Some(Koodi("FI", "kieli", Some(1))),
          taso = Some(Koodi("HL", "oppiaineentasoib", Some(1)))
        ),
        IBOppiaineSuoritus(
          tunniste = oppiaineTunnisteIlman,
          nimi = Kielistetty(Some("Matematiikka: pitkä oppimäärä"), Some("Matematik: lång kurs"), Some("Mathematics")),
          koodi = Koodi("MAA", "oppiaineetib", Some(1)),
          ryhma = Some(IBOppiaineRyhma(
            nimi = Kielistetty(Some("Matematiikka"), Some("Matematik"), Some("Mathematics")),
            koodi = Koodi("5", "aineryhmaib", Some(1))
          )),
          predictedArvosana = Some(IBArvosana(Koodi("7", "arviointiasteikkoib", Some(1)), true)),
          laajuus = Some(IBLaajuus(1.0, Koodi("4", "opintojenlaajuusyksikko", Some(1)))),
          suorituskieli = None,
          kieli = None,
          taso = None
        )
      )
    )

    val koodistoProvider = new KoodistoProvider {
      override def haeKoodisto(koodisto: String): Map[String, fi.oph.suorituspalvelu.integration.client.Koodi] =
        if (koodisto == UIService.KOODISTO_KIELIVALIKOIMA)
          Map("FI" -> fi.oph.suorituspalvelu.integration.client.Koodi("FI", Koodisto(UIService.KOODISTO_KIELIVALIKOIMA), List(
            KoodiMetadata("FI", "suomi"),
            KoodiMetadata("SV", "finska"),
            KoodiMetadata("EN", "Finnish"),
          ), "kielivalikoima_FI"))
        else Map.empty

      override def haeAlakoodit(koodiUri: String): List[client.Koodi] = List.empty
    }

    val result = EntityToUIConverter.getOppijanTiedot(
      None, None, None, "1.2.3", "2.3.4", None,
      Set(GeneerinenOpiskeluoikeus(UUID.randomUUID(), "1.2.3", Koodi("ibtutkinto", "opiskeluoikeudentyyppi", None), "", Set(ibTutkinto), None, List.empty)),
      DUMMY_ORGANISAATIOPROVIDER, koodistoProvider
    ).ibTutkinnot

    Assertions.assertFalse(result.isEmpty)
    val suoritukset = result.get(0).oppiaineet.asScala.flatMap(_.suoritukset.asScala)

    // Kun oppiaineella on sekä taso että kieli, taso (koodiarvo) ja kielen nimi liitetään oppiaineen nimeen tässä järjestyksessä (vrt. perusopetuksen oppimäärä).
    val suoritusFi = suoritukset.find(_.tunniste == oppiaineTunnisteFi).get
    Assertions.assertEquals(IBSuoritusNimiUI(
      fi = Optional.of("Suomi A (HL), Finnish"),
      sv = Optional.of("Finska A (HL), Finnish"),
      en = Optional.of("Finnish A (HL), Finnish")
    ), suoritusFi.nimi)

    // Ilman tasoa ja kieltä oppiaineen nimeen ei liitetä mitään.
    val suoritusIlman = suoritukset.find(_.tunniste == oppiaineTunnisteIlman).get
    Assertions.assertEquals(IBSuoritusNimiUI(
      fi = Optional.of("Matematiikka: pitkä oppimäärä"),
      sv = Optional.of("Matematik: lång kurs"),
      en = Optional.of("Mathematics")
    ), suoritusIlman.nimi)
  }

  private def diaKoe(koodiarvo: String, arvosana: String): DIAOppiaineenKoesuoritus =
    DIAOppiaineenKoesuoritus(
      nimi = Kielistetty(Some(koodiarvo), None, None),
      koodi = Koodi(koodiarvo, "diapaattokoe", Some(1)),
      arvosana = DIAArvosana(Koodi(arvosana, "arviointiasteikkodiatutkinto", Some(1)), true),
      laajuus = None
    )

  private def diaOppiaine(koodi: String, suullinen: Option[String], naytto: Option[String]): DIAOppiaine =
    DIAOppiaine(
      tunniste = UUID.randomUUID(),
      nimi = Kielistetty(Some(koodi), None, None),
      koodi = Koodi(koodi, "oppiaineetdia", Some(1)),
      laajuus = None,
      osaAlue = Some(Koodi("2", "diaosaalue", Some(1))),
      kieli = None,
      vastaavuustodistuksenTiedot = None,
      kirjallinenKoe = None,
      suullinenKoe = suullinen.map(diaKoe("suullinenkoe", _)),
      naytto = naytto.map(diaKoe("nayttotutkinto", _))
    )

  @Test def testDiaNayttoNaytetaanSuullisenaArvosanana(): Unit = {
    val tutkinto = DIATutkinto(
      tunniste = UUID.randomUUID(),
      nimi = Kielistetty(Some("DIA"), None, None),
      koodi = Koodi("301103", "koulutus", Some(12)),
      oppilaitos = Oppilaitos(Kielistetty(Some("Koulu"), None, None), "1.2.3"),
      suorituskieli = Koodi("FI", "kieli", Some(1)),
      koskiTila = Koodi("valmistunut", "koskiopiskeluoikeudentila", None),
      supaTila = VALMIS,
      aloitusPaivamaara = Some(LocalDate.parse("2012-09-01")),
      vahvistusPaivamaara = Some(LocalDate.parse("2016-06-04")),
      keskeytysPaivamaara = None,
      osasuoritukset = Seq(
        diaOppiaine("NAYTTO", suullinen = None, naytto = Some("4")),
        diaOppiaine("MOLEMMAT", suullinen = Some("6"), naytto = Some("4")),
        diaOppiaine("EI_MITAAN", suullinen = None, naytto = None)
      )
    )

    val result = EntityToUIConverter.getDiaTutkinnot(
      Set(GeneerinenOpiskeluoikeus(UUID.randomUUID(), "1.2.3", Koodi("diatutkinto", "opiskeluoikeudentyyppi", None), "", Set(tutkinto), None, List.empty)),
      buildDummyKoodistoProvider()
    )

    Assertions.assertEquals(1, result.size)
    val oppiaineet = result.head.matematiikkaLuonnontieteet.asScala
    def suullinen(koodi: String) = oppiaineet.find(_.nimi.fi == Optional.of(koodi)).get.suullinen

    // Pelkkä näyttö näytetään suullisen kokeen sarakkeessa
    Assertions.assertEquals(Optional.of("4"), suullinen("NAYTTO"))
    // Suullinen koe ohittaa näytön, kun molemmat ovat olemassa
    Assertions.assertEquals(Optional.of("6"), suullinen("MOLEMMAT"))
    // Ilman kumpaakaan arvosanaa ei näytetä mitään
    Assertions.assertEquals(Optional.empty(), suullinen("EI_MITAAN"))
  }

  private def oppiaineenOppimaaraOpiskeluoikeus(aineet: Set[PerusopetuksenOppiaine]): PerusopetuksenOpiskeluoikeus =
    PerusopetuksenOpiskeluoikeus(
      tunniste = UUID.randomUUID(),
      oid = Some("1.2.3"),
      oppilaitosOid = "1.2.246.562.10.11168857016",
      suoritukset = Set(PerusopetuksenOppimaaranOppiaineidenSuoritus(
        tunniste = UUID.randomUUID(),
        versioTunniste = None,
        oppilaitos = Oppilaitos(Kielistetty(Some("Keltinmäen koulu"), None, None), "1.2.246.562.10.11168857016"),
        koskiTila = Koodi("valmistunut", "", None),
        supaTila = fi.oph.suorituspalvelu.business.SuoritusTila.VALMIS,
        suoritusKieli = Koodi("FI", "kieli", Some(1)),
        aloitusPaivamaara = Some(LocalDate.parse("2015-01-01")),
        vahvistusPaivamaara = Some(LocalDate.parse("2016-06-01")),
        keskeytysPaivamaara = None,
        aineet = aineet,
        syotetty = false
      )),
      lisatiedot = None,
      tila = fi.oph.suorituspalvelu.business.SuoritusTila.VALMIS,
      jaksot = List.empty
    )

  @Test def testConvertPerusopetuksenOppiaineenOppimaaraVieraskieliOppiaine(): Unit = {
    val a1Tunniste = UUID.randomUUID()
    val aineet = Set(PerusopetuksenOppiaine(
      tunniste = a1Tunniste,
      nimi = Kielistetty(Some("A1-kieli"), Some("A1-språk"), Some("A1 language")),
      koodi = Koodi("A1", "koskioppiaineetyleissivistava", Some(1)),
      arvosana = Koodi("9", "arviointiasteikkoyleissivistava", Some(1)),
      kieli = Some(Koodi("EN", "kielivalikoima", Some(1))),
      pakollinen = true,
      yksilollistetty = Some(false),
      rajattu = Some(false)
    ))

    val koodistoProvider = new KoodistoProvider {
      override def haeKoodisto(koodisto: String): Map[String, fi.oph.suorituspalvelu.integration.client.Koodi] =
        if (koodisto == UIService.KOODISTO_KIELIVALIKOIMA)
          Map("EN" -> fi.oph.suorituspalvelu.integration.client.Koodi("EN", Koodisto(UIService.KOODISTO_KIELIVALIKOIMA), List(
            KoodiMetadata("FI", "englanti"),
            KoodiMetadata("SV", "engelska"),
            KoodiMetadata("EN", "English"),
          ),
          ""))
        else Map.empty

      override def haeAlakoodit(koodiUri: String): List[client.Koodi] = List.empty  
    }

    val result = EntityToUIConverter.getOppijanTiedot(
      None, None, None, "1.2.3", "2.3.4", None,
      Set(oppiaineenOppimaaraOpiskeluoikeus(aineet)),
      DUMMY_ORGANISAATIOPROVIDER, koodistoProvider
    ).perusopetuksenOppiaineenOppimaarat

    Assertions.assertEquals(1, result.size())
    val oppiaineet = result.get(0).oppiaineet.asScala
    val a1 = oppiaineet.find(_.tunniste == a1Tunniste).get
    Assertions.assertEquals(Optional.of("A1-kieli, englanti"), a1.nimi.fi)
    Assertions.assertEquals(Optional.of("A1-språk, engelska"), a1.nimi.sv)
    Assertions.assertEquals(Optional.of("A1 language, English"), a1.nimi.en)
    Assertions.assertEquals(Optional.of("EN"), a1.kieli)
  }

  @Test def testConvertPerusopetuksenOppiaineenOppimaaraAidinkieli(): Unit = {
    val aiTunniste = UUID.randomUUID()
    val aineet = Set(PerusopetuksenOppiaine(
      tunniste = aiTunniste,
      nimi = Kielistetty(Some("Äidinkieli ja kirjallisuus"), Some("Modersmål och litteratur"), Some("Native language and literature")),
      koodi = Koodi("AI", "koskioppiaineetyleissivistava", Some(1)),
      arvosana = Koodi("9", "arviointiasteikkoyleissivistava", Some(1)),
      kieli = Some(Koodi("AI1", "oppiaineaidinkielijakirjallisuus", Some(1))),
      pakollinen = true,
      yksilollistetty = Some(false),
      rajattu = Some(false)
    ))

    val koodistoProvider = new KoodistoProvider {
      override def haeKoodisto(koodisto: String): Map[String, fi.oph.suorituspalvelu.integration.client.Koodi] =
        if (koodisto == UIService.KOODISTO_OPPIAINE_AIDINKIELI_JA_KIRJALLISUUS)
          Map("AI1" -> fi.oph.suorituspalvelu.integration.client.Koodi("AI1", Koodisto(UIService.KOODISTO_OPPIAINE_AIDINKIELI_JA_KIRJALLISUUS), List(
            KoodiMetadata("FI", "Suomen kieli ja kirjallisuus"),
            KoodiMetadata("SV", "Finska språket och litteratur"),
            KoodiMetadata("EN", "Finnish language and literature"),
          ), ""))
        else Map.empty
      
      override def haeAlakoodit(koodiUri: String): List[client.Koodi] = List.empty
    }

    val result = EntityToUIConverter.getOppijanTiedot(
      None, None, None, "1.2.3", "2.3.4", None,
      Set(oppiaineenOppimaaraOpiskeluoikeus(aineet)),
      DUMMY_ORGANISAATIOPROVIDER, koodistoProvider
    ).perusopetuksenOppiaineenOppimaarat

    Assertions.assertEquals(1, result.size())
    val oppiaineet = result.get(0).oppiaineet.asScala
    val ai = oppiaineet.find(_.tunniste == aiTunniste).get
    Assertions.assertEquals(Optional.of("Äidinkieli ja kirjallisuus, Suomen kieli ja kirjallisuus"), ai.nimi.fi)
    Assertions.assertEquals(Optional.of("Modersmål och litteratur, Finska språket och litteratur"), ai.nimi.sv)
    Assertions.assertEquals(Optional.of("Native language and literature, Finnish language and literature"), ai.nimi.en)
    Assertions.assertEquals(Optional.of("AI1"), ai.kieli)
  }

  @Test def testConvertPerusopetuksenOppiaineenOppimaaraIlmanKielta(): Unit = {
    val maTunniste = UUID.randomUUID()
    val aineet = Set(PerusopetuksenOppiaine(
      tunniste = maTunniste,
      nimi = Kielistetty(Some("Matematiikka"), Some("Matematik"), Some("Mathematics")),
      koodi = Koodi("MA", "koskioppiaineetyleissivistava", Some(1)),
      arvosana = Koodi("8", "arviointiasteikkoyleissivistava", Some(1)),
      kieli = None,
      pakollinen = true,
      yksilollistetty = Some(false),
      rajattu = Some(false)
    ))

    val result = EntityToUIConverter.getOppijanTiedot(
      None, None, None, "1.2.3", "2.3.4", None,
      Set(oppiaineenOppimaaraOpiskeluoikeus(aineet)),
      DUMMY_ORGANISAATIOPROVIDER, DUMMY_KOODISTOPROVIDER
    ).perusopetuksenOppiaineenOppimaarat

    Assertions.assertEquals(1, result.size())
    val oppiaineet = result.get(0).oppiaineet.asScala
    val ma = oppiaineet.find(_.tunniste == maTunniste).get
    Assertions.assertEquals(Optional.of("Matematiikka"), ma.nimi.fi)
    Assertions.assertEquals(Optional.of("Matematik"), ma.nimi.sv)
    Assertions.assertEquals(Optional.of("Mathematics"), ma.nimi.en)
    Assertions.assertEquals(Optional.empty(), ma.kieli)
  }

  @Test def testConvertIBTutkintoIlmanRyhmaa(): Unit = {
    val tunniste = UUID.randomUUID()
    val grouped = UUID.randomUUID()
    val ungrouped = UUID.randomUUID()

    val ibTutkinto = IBTutkinto(
      tunniste = tunniste,
      nimi = Kielistetty(Some("IB-tutkinto"), Some("IB-examen"), Some("IB Diploma Programme")),
      koodi = Koodi("301102", "koulutus", Some(12)),
      oppilaitos = Oppilaitos(Kielistetty(Some("ISH"), Some("ISH"), Some("ISH")), "1.2.246.562.10.73383452576"),
      koskiTila = Koodi("valmistunut", "koskiopiskeluoikeudentila", Some(1)),
      supaTila = fi.oph.suorituspalvelu.business.SuoritusTila.VALMIS,
      aloitusPaivamaara = Some(LocalDate.parse("2021-08-18")),
      vahvistusPaivamaara = Some(LocalDate.parse("2024-05-31")),
      keskeytysPaivamaara = None,
      suorituskieli = Some(Koodi("EN", "kieli", Some(1))),
      osasuoritukset = Seq(
        IBOppiaineSuoritus(
          tunniste = grouped,
          nimi = Kielistetty(Some("Matematiikka: pitkä oppimäärä"), Some("Matematik: lång kurs"), Some("Mathematics: Analysis and Approaches HL")),
          koodi = Koodi("MAA", "oppiaineetib", Some(1)),
          ryhma = Some(IBOppiaineRyhma(
            nimi = Kielistetty(Some("Matematiikka"), Some("Matematik"), Some("Mathematics")),
            koodi = Koodi("5", "aineryhmaib", Some(1))
          )),
          predictedArvosana = Some(IBArvosana(Koodi("7", "arviointiasteikkoib", Some(1)), true)),
          laajuus = Some(IBLaajuus(1.0, Koodi("4", "opintojenlaajuusyksikko", Some(1)))),
          suorituskieli = Some(Koodi("EN", "kieli", Some(1))),
          kieli = None,
          taso = None
        ),
        IBOppiaineSuoritus(
          tunniste = ungrouped,
          nimi = Kielistetty(Some("Suomi A"), Some("Finska A"), Some("Finnish A")),
          koodi = Koodi("FIN_A", "oppiaineetib", Some(1)),
          ryhma = None,
          predictedArvosana = Some(IBArvosana(Koodi("6", "arviointiasteikkoib", Some(1)), true)),
          laajuus = Some(IBLaajuus(1.0, Koodi("4", "opintojenlaajuusyksikko", Some(1)))),
          suorituskieli = Some(Koodi("FI", "kieli", Some(1))),
          kieli = Some(Koodi("FI", "kieli", Some(1))),
          taso = None
        )
      )
    )

    val result = EntityToUIConverter.getOppijanTiedot(
      None, None, None, "1.2.3", "2.3.4", None,
      Set(GeneerinenOpiskeluoikeus(UUID.randomUUID(), "1.2.3", Koodi("ibtutkinto", "opiskeluoikeudentyyppi", None), "", Set(ibTutkinto), None, List.empty)),
      DUMMY_ORGANISAATIOPROVIDER, DUMMY_KOODISTOPROVIDER
    ).ibTutkinnot

    Assertions.assertFalse(result.isEmpty)
    val ui = result.get(0)

    Assertions.assertEquals(2, ui.oppiaineet.size())

    // Named group comes first, fallback group last
    Assertions.assertEquals(Optional.of(IBOppiaineNimi(
      fi = Optional.of("Matematiikka"),
      sv = Optional.of("Matematik"),
      en = Optional.of("Mathematics")
    )), ui.oppiaineet.get(0).nimi)
    Assertions.assertEquals(grouped, ui.oppiaineet.get(0).suoritukset.get(0).tunniste)

    val fallback = ui.oppiaineet.get(1)
    Assertions.assertEquals(Optional.empty(), fallback.nimi)
    Assertions.assertEquals(1, fallback.suoritukset.size())
    Assertions.assertEquals(ungrouped, fallback.suoritukset.get(0).tunniste)
  }

  private def buildDummyKoodistoProvider(koodistoMap: Map[String, fi.oph.suorituspalvelu.integration.client.Koodi] = Map.empty): KoodistoProvider =
    new KoodistoProvider {
      override def haeKoodisto(koodisto: String): Map[String, fi.oph.suorituspalvelu.integration.client.Koodi] = koodistoMap

      override def haeAlakoodit(koodiUri: String): List[fi.oph.suorituspalvelu.integration.client.Koodi] = List.empty
    }
}
