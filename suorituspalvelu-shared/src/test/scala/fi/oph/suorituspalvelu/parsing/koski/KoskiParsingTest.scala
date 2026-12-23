package fi.oph.suorituspalvelu.parsing.koski

import fi.oph.suorituspalvelu.business.LahtokouluTyyppi.{PERUSOPETUKSEEN_VALMISTAVA_OPETUS, TELMA, TUVA, VAPAA_SIVISTYSTYO, VUOSILUOKKA_8, VUOSILUOKKA_9}
import fi.oph.suorituspalvelu.business.SuoritusTila.VALMIS
import fi.oph.suorituspalvelu.business.*
import fi.oph.suorituspalvelu.business.testsupport.TestUtil
import fi.oph.suorituspalvelu.business.testsupport.TestUtil.buildDummyKoodistoProvider
import fi.oph.suorituspalvelu.integration.KoskiIntegration
import fi.oph.suorituspalvelu.integration.client.Koodisto
import fi.oph.suorituspalvelu.parsing.koski.*
import fi.oph.suorituspalvelu.util.KoodistoProvider
import org.junit.jupiter.api.TestInstance.Lifecycle
import org.junit.jupiter.api.{Assertions, Test, TestInstance}

import java.io.ByteArrayInputStream
import java.time.LocalDate

@Test
@TestInstance(Lifecycle.PER_CLASS)
class KoskiParsingTest {

  val DUMMY_KOODISTOPROVIDER: KoodistoProvider = buildDummyKoodistoProvider(Map("AI" -> fi.oph.suorituspalvelu.integration.client.Koodi("", Koodisto(""), List.empty, "AI")))

  @Test def testKoskiParsingAndConversion(): Unit =
    Seq(
      "/1_2_246_562_24_40483869857.json",
      "/1_2_246_562_24_30563266636.json"
    ).foreach(fileName => {
      val splitData = KoskiIntegration.splitKoskiDataByHenkilo(this.getClass.getResourceAsStream(fileName))
      splitData.foreach(henkilo => {
        henkilo.opiskeluoikeudet.foreach {
          case Right(opiskeluoikeus) => val koskiOpiskeluoikeudet = KoskiToSuoritusConverter.parseOpiskeluoikeudet(Seq(KoskiParser.parseKoskiData(opiskeluoikeus.data)), DUMMY_KOODISTOPROVIDER)
          case Left(exception) => Assertions.fail(exception)
        }
      })
    })

  @Test def testIsYTO(): Unit =
    Assertions.assertTrue(KoskiToSuoritusConverter.isYTO("106727"))
    Assertions.assertTrue(KoskiToSuoritusConverter.isYTO("106728"))
    Assertions.assertTrue(KoskiToSuoritusConverter.isYTO("106729"))

    Assertions.assertFalse(KoskiToSuoritusConverter.isYTO("123456"))
    Assertions.assertFalse(KoskiToSuoritusConverter.isYTO("234567"))

  private def getFirstOpiskeluoikeusFromJson(data: String): Option[Opiskeluoikeus] =
    val splitData = KoskiIntegration.splitKoskiDataByHenkilo(new ByteArrayInputStream(data.getBytes))
    splitData.flatMap(henkilo => {
      henkilo.opiskeluoikeudet.map {
        case Right(opiskeluoikeus) =>
          val koskiOpiskeluoikeus = KoskiParser.parseKoskiData(opiskeluoikeus.data)
          KoskiToSuoritusConverter.parseOpiskeluoikeudet(Seq(koskiOpiskeluoikeus), DUMMY_KOODISTOPROVIDER)
        case Left(exception) => Assertions.fail(exception)
      }
    }).next().headOption

  private def getFirstSuoritusFromJson(data: String, koodistoProvider: KoodistoProvider = DUMMY_KOODISTOPROVIDER): Option[Suoritus] =
    val splitData = KoskiIntegration.splitKoskiDataByHenkilo(new ByteArrayInputStream(data.getBytes))
    splitData.flatMap(henkilo => {
      henkilo.opiskeluoikeudet.map {
        case Right(opiskeluoikeus) =>
          val koskiOpiskeluoikeus = KoskiParser.parseKoskiData(opiskeluoikeus.data)
          KoskiToSuoritusConverter.toSuoritukset(Seq(koskiOpiskeluoikeus), koodistoProvider, true)
        case Left(exception) => Assertions.fail(exception)
      }
    }).next().headOption

  @Test def testAmmatillisetOpiskeluoikeudet(): Unit =
    val opiskeluoikeus = getFirstOpiskeluoikeusFromJson(
      """
        |[
        |  {
        |    "oppijaOid": "1.2.246.562.24.30563266636",
        |    "opiskeluoikeudet": [
        |      {
        |        "oppijaOid": "1.2.246.562.24.30563266636",
        |        "tyyppi": {
        |          "koodiarvo": "ammatillinenkoulutus",
        |          "koodistoUri": "opiskeluoikeudentyyppi",
        |          "koodistoVersio": 1
        |        },
        |        "versionumero": 127,
        |        "aikaleima": "2024-09-12T15:12:40.365225",
        |        "oid": "1.2.246.562.15.24186343661",
        |        "oppilaitos": {
        |          "oid": "1.2.246.562.10.41945921983",
        |          "nimi": {
        |            "fi": "Stadin ammattiopisto",
        |            "sv": "Stadin ammattiopisto",
        |            "en": "Stadin ammattiopisto"
        |          }
        |        },
        |        "tila": {
        |          "opiskeluoikeusjaksot": [
        |            {
        |              "alku": "2022-06-06",
        |              "tila": {
        |                "koodiarvo": "lasna",
        |                "koodistoUri": "koskiopiskeluoikeudentila",
        |                "koodistoVersio": 1,
        |                "nimi": {}
        |              }
        |            }
        |          ]
        |        },
        |        "suoritukset": [
        |        ]
        |      }
        |    ]
        |  }
        |]
        |""".stripMargin).get.asInstanceOf[AmmatillinenOpiskeluoikeus]

    Assertions.assertEquals("1.2.246.562.15.24186343661", opiskeluoikeus.oid)
    Assertions.assertEquals("1.2.246.562.10.41945921983", opiskeluoikeus.oppilaitos.oid)
    Assertions.assertEquals(Some(KoskiOpiskeluoikeusTila(List(KoskiOpiskeluoikeusJakso(
      LocalDate.parse("2022-06-06"), KoskiKoodi("lasna", "koskiopiskeluoikeudentila", Some(1), Kielistetty(None, None, None), None))))), opiskeluoikeus.tila)

  @Test def testPoistettuOpiskeluoikeus(): Unit =
    val opiskeluoikeus = getFirstOpiskeluoikeusFromJson(
      """
        |[
        |  {
        |    "oppijaOid": "1.2.246.562.24.30563266636",
        |    "opiskeluoikeudet": [
        |      {
        |        "oppijaOid": "1.2.246.562.24.21583363224",
        |        "oid": "1.2.246.562.15.24186343661",
        |        "versionumero": 5,
        |        "aikaleima": "2024-09-12T15:12:40.365225",
        |        "poistettu": true
        |      }
        |    ]
        |  }
        |]
        |""".stripMargin).get.asInstanceOf[PoistettuOpiskeluoikeus]

    Assertions.assertEquals("1.2.246.562.15.24186343661", opiskeluoikeus.oid)

  @Test def testAmmatillisenTutkinnonTila(): Unit =
    // ammatillisen tutkinnon tila on ajallisesti viimeisen opiskeluoikeusjakson tila (vaikka alku olisi tulevaisuudessa)
    val tutkinto = getFirstSuoritusFromJson(
      """
        |[
        |  {
        |    "oppijaOid": "1.2.246.562.24.40483869857",
        |    "opiskeluoikeudet": [
        |      {
        |        "oppijaOid": "1.2.246.562.24.40483869857",
        |        "versionumero": 127,
        |        "aikaleima": "2024-09-12T15:12:40.365225",
        |        "oid": "1.2.246.562.15.50478693398",
        |        "tila": {
        |          "opiskeluoikeusjaksot": [
        |            {
        |              "alku": "2023-07-18",
        |              "tila": {
        |                "koodiarvo": "valmistunut",
        |                "koodistoUri": "koskiopiskeluoikeudentila",
        |                "koodistoVersio": 1
        |
        |              }
        |            },
        |            {
        |              "alku": "2023-07-13",
        |              "tila": {
        |                "koodiarvo": "lasna"
        |              }
        |            }
        |          ]
        |        },
        |        "suoritukset": [
        |          {
        |            "tyyppi": {
        |              "koodiarvo": "ammatillinentutkinto"
        |            },
        |            "koulutusmoduuli": {
        |              "koulutustyyppi": {
        |                "koodiarvo": "1"
        |              }
        |            }
        |          }
        |        ]
        |      }
        |    ]
        |  }
        |]
        |""".stripMargin).get.asInstanceOf[AmmatillinenPerustutkinto]
    Assertions.assertEquals(Koodi("valmistunut", "koskiopiskeluoikeudentila", Some(1)), tutkinto.koskiTila)

  @Test def testAmmatillisenTutkinnonKentat(): Unit =
    val tutkinto = getFirstSuoritusFromJson(
      """
        |[
        |  {
        |    "oppijaOid": "1.2.246.562.24.40483869857",
        |    "opiskeluoikeudet": [
        |      {
        |        "oppijaOid": "1.2.246.562.24.40483869857",
        |        "versionumero": 127,
        |        "aikaleima": "2024-09-12T15:12:40.365225",
        |        "oid": "1.2.246.562.15.50478693398",
        |        "oppilaitos": {
        |          "oid": "1.2.246.562.10.41945921983",
        |          "nimi": {
        |            "fi": "Stadin ammattiopisto",
        |            "sv": "Stadin ammattiopisto sv",
        |            "en": "Stadin ammattiopisto en"
        |          }
        |        },
        |        "tila": {
        |          "opiskeluoikeusjaksot": [
        |            {
        |              "alku": "2022-06-06",
        |              "tila": {
        |                "koodiarvo": "lasna"
        |              }
        |            },
        |            {
        |              "alku": "2023-03-16",
        |              "tila": {
        |                "koodiarvo": "katsotaaneronneeksi"
        |              }
        |            }
        |          ]
        |        },
        |        "suoritukset": [
        |          {
        |            "tyyppi": {
        |              "koodiarvo": "ammatillinentutkinto"
        |            },
        |            "koulutusmoduuli": {
        |              "tunniste": {
        |                "koodiarvo": "351301",
        |                "nimi": {
        |                  "fi": "Ajoneuvoalan perustutkinto"
        |                },
        |                "koodistoUri": "koulutus",
        |                "koodistoVersio": 12
        |              },
        |              "koulutustyyppi": {
        |                "koodiarvo": "1",
        |                "koodistoUri": "koulutustyyppi",
        |                "koodistoVersio": 2
        |              }
        |            },
        |            "keskiarvo": 1.0,
        |            "suoritustapa": {
        |              "koodiarvo": "reformi",
        |              "koodistoUri": "ammatillisentutkinnonsuoritustapa",
        |              "koodistoVersio": 1
        |            },
        |            "suorituskieli": {
        |              "koodiarvo": "FI",
        |              "koodistoUri": "kieli",
        |              "koodistoVersio": 1
        |            }
        |          }
        |        ]
        |      }
        |    ]
        |  }
        |]
        |""".stripMargin).get.asInstanceOf[AmmatillinenPerustutkinto]

    Assertions.assertNotNull(tutkinto.tunniste)
    Assertions.assertEquals(Koodi("351301", "koulutus", Some(12)), tutkinto.koodi)
    Assertions.assertEquals(Kielistetty(Some("Ajoneuvoalan perustutkinto"), None, None), tutkinto.nimi)
    Assertions.assertEquals(Some(BigDecimal.valueOf(1.0)), tutkinto.keskiarvo)
    Assertions.assertEquals(SuoritusTila.KESKEYTYNYT, tutkinto.supaTila)
    Assertions.assertEquals(Some(LocalDate.parse("2022-06-06")), tutkinto.aloitusPaivamaara)
    Assertions.assertEquals(None, tutkinto.vahvistusPaivamaara)
    Assertions.assertEquals(Some(LocalDate.parse("2023-03-16")), tutkinto.keskeytysPaivamaara)
    Assertions.assertEquals(Koodi("reformi", "ammatillisentutkinnonsuoritustapa", Some(1)), tutkinto.suoritustapa)
    Assertions.assertEquals(Koodi("FI", "kieli", Some(1)), tutkinto.suoritusKieli)
    Assertions.assertEquals(Oppilaitos(Kielistetty(Some("Stadin ammattiopisto"), Some("Stadin ammattiopisto sv"), Some("Stadin ammattiopisto en")), "1.2.246.562.10.41945921983"), tutkinto.oppilaitos)

  @Test def testAmmatillisenTutkinnonOsasuoritukset(): Unit =
    val tutkinto = getFirstSuoritusFromJson(
      """
        |[
        |  {
        |    "oppijaOid": "1.2.246.562.24.40483869857",
        |    "opiskeluoikeudet": [
        |      {
        |        "oppijaOid": "1.2.246.562.24.40483869857",
        |        "versionumero": 127,
        |        "aikaleima": "2024-09-12T15:12:40.365225",
        |        "oid": "1.2.246.562.15.50478693398",
        |        "suoritukset": [
        |          {
        |            "tyyppi": {
        |              "koodiarvo": "ammatillinentutkinto"
        |            },
        |            "koulutusmoduuli": {
        |              "koulutustyyppi": {
        |                "koodiarvo": "1"
        |              }
        |            },
        |            "osasuoritukset": [
        |              {
        |                "koulutusmoduuli": {
        |                  "tunniste": {
        |                    "koodiarvo": "106727",
        |                    "nimi": {
        |                      "fi": "Viestintä- ja vuorovaikutusosaaminen"
        |                    },
        |                    "koodistoUri": "tutkinnonosat",
        |                    "koodistoVersio": 2
        |                  },
        |                  "laajuus": {
        |                    "arvo": 20.0,
        |                    "yksikkö": {
        |                      "koodiarvo": "6",
        |                      "koodistoUri": "opintojenlaajuusyksikko",
        |                      "koodistoVersio": 1
        |                    }
        |
        |                  }
        |                },
        |                "arviointi": [
        |                  {
        |                    "arvosana": {
        |                      "koodiarvo": "Hyväksytty",
        |                      "nimi": {
        |                        "fi": "Hyväksytty"
        |                      },
        |                      "koodistoUri": "arviointiasteikkoammatillinen15",
        |                      "koodistoVersio": 1
        |                    },
        |                    "päivä": "2023-03-15"
        |                  }
        |                ]
        |              }
        |            ]
        |          }
        |        ]
        |      }
        |    ]
        |  }
        |]
        |""".stripMargin).get.asInstanceOf[AmmatillinenPerustutkinto]

    val osaSuoritus = tutkinto.osat.head
    Assertions.assertNotNull(osaSuoritus.tunniste)
    Assertions.assertEquals(Koodi("106727", "tutkinnonosat", Some(2)), osaSuoritus.koodi)
    Assertions.assertEquals(Kielistetty(Some("Viestintä- ja vuorovaikutusosaaminen"), None, None), osaSuoritus.nimi)
    Assertions.assertEquals(true, osaSuoritus.yto) // koodi 106727 kuuluu yleisiin tutkinnon osiin
    Assertions.assertEquals(Some(Arvosana(Koodi("Hyväksytty", "arviointiasteikkoammatillinen15", Some(1)), Kielistetty(Some("Hyväksytty"), None, None))), osaSuoritus.arvosana)
    Assertions.assertEquals(Some(Laajuus(20, Koodi("6", "opintojenlaajuusyksikko", Some(1)), None, None)), osaSuoritus.laajuus)

  @Test def testAmmatillisenTutkinnonOsaAlueet(): Unit =
    val tutkinto = getFirstSuoritusFromJson(
      """
        |[
        |  {
        |    "oppijaOid": "1.2.246.562.24.40483869857",
        |    "opiskeluoikeudet": [
        |      {
        |        "oppijaOid": "1.2.246.562.24.40483869857",
        |        "versionumero": 127,
        |        "aikaleima": "2024-09-12T15:12:40.365225",
        |        "oid": "1.2.246.562.15.50478693398",
        |        "suoritukset": [
        |          {
        |            "tyyppi": {
        |              "koodiarvo": "ammatillinentutkinto"
        |            },
        |            "koulutusmoduuli": {
        |              "koulutustyyppi": {
        |                "koodiarvo": "1"
        |              }
        |            },
        |            "osasuoritukset": [
        |              {
        |                "osasuoritukset": [
        |                  {
        |                    "koulutusmoduuli": {
        |                      "tunniste": {
        |                        "koodiarvo": "VVAI22",
        |                        "nimi": {
        |                          "fi": "Viestintä ja vuorovaikutus äidinkielellä"
        |                        },
        |                        "koodistoUri": "ammatillisenoppiaineet",
        |                        "koodistoVersio": 1
        |                      },
        |                      "laajuus": {
        |                        "arvo": 4.0,
        |                        "yksikkö": {
        |                          "koodiarvo": "6",
        |                          "koodistoUri": "opintojenlaajuusyksikko",
        |                          "koodistoVersio": 1
        |                        }
        |                      }
        |                    },
        |                    "arviointi": [
        |                      {
        |                        "arvosana": {
        |                          "koodiarvo": "1",
        |                          "nimi": {
        |                            "fi": "1"
        |                          },
        |                          "koodistoUri": "arviointiasteikkoammatillinen15",
        |                          "koodistoVersio": 1
        |                        }
        |                      },
        |                      {
        |                        "arvosana": {
        |                          "koodiarvo": "3",
        |                          "nimi": {
        |                            "fi": "1"
        |                          },
        |                          "koodistoUri": "arviointiasteikkoammatillinen15",
        |                          "koodistoVersio": 1
        |                        }
        |                      }
        |                    ]
        |                  }
        |                ]
        |              }
        |            ]
        |          }
        |        ]
        |      }
        |    ]
        |  }
        |]
        |""".stripMargin).get.asInstanceOf[AmmatillinenPerustutkinto]

    val osaAlue = tutkinto.osat.head.osaAlueet.head
    Assertions.assertNotNull(osaAlue.tunniste)
    Assertions.assertEquals(Koodi("VVAI22", "ammatillisenoppiaineet", Some(1)), osaAlue.koodi)
    Assertions.assertEquals(Kielistetty(Some("Viestintä ja vuorovaikutus äidinkielellä"), None, None), osaAlue.nimi)
    Assertions.assertEquals(Some(Koodi("3", "arviointiasteikkoammatillinen15", Some(1))), osaAlue.arvosana)
    Assertions.assertEquals(Some(Laajuus(4, Koodi("6", "opintojenlaajuusyksikko", Some(1)), None, None)), osaAlue.laajuus)

  @Test def testAmmattiTutkinto(): Unit =
    val tutkinto = getFirstSuoritusFromJson(
      """
        |[
        |  {
        |    "oppijaOid": "1.2.246.562.24.35986177022",
        |    "opiskeluoikeudet": [
        |      {
        |        "oppijaOid": "1.2.246.562.24.35986177022",
        |        "versionumero": 127,
        |        "aikaleima": "2024-09-12T15:12:40.365225",
        |        "oid": "1.2.246.562.15.50478693398",
        |        "oppilaitos": {
        |          "oid": "1.2.246.562.10.41945921983",
        |          "nimi": {
        |            "fi": "Pirkanmaan urheiluhierojakoulu"
        |          }
        |        },
        |        "tila": {
        |          "opiskeluoikeusjaksot": [
        |            {
        |              "alku": "2022-06-06",
        |              "tila": {
        |                "koodiarvo": "lasna"
        |              }
        |            }
        |          ]
        |        },
        |        "suoritukset": [
        |          {
        |            "tyyppi": {
        |              "koodiarvo": "ammatillinentutkinto"
        |            },
        |            "koulutusmoduuli": {
        |              "tunniste": {
        |                "koodiarvo": "437109",
        |                "nimi": {
        |                  "fi": "Hieronnan ammattitutkinto"
        |                },
        |                "koodistoUri": "koulutus",
        |                "koodistoVersio": 12
        |              },
        |              "koulutustyyppi": {
        |                "koodiarvo": "11",
        |                "koodistoUri": "koulutustyyppi",
        |                "koodistoVersio": 2
        |              }
        |            },
        |            "vahvistus": {
        |               "päivä": "2023-03-15"
        |            },
        |            "suorituskieli": {
        |              "koodiarvo": "FI",
        |              "koodistoUri": "kieli",
        |              "koodistoVersio": 1
        |            }
        |          }
        |        ]
        |      }
        |    ]
        |  }
        |]
        |""".stripMargin).get.asInstanceOf[AmmattiTutkinto]

    Assertions.assertNotNull(tutkinto.tunniste)
    Assertions.assertEquals(Koodi("437109", "koulutus", Some(12)), tutkinto.koodi)
    Assertions.assertEquals(Kielistetty(Some("Hieronnan ammattitutkinto"), None, None), tutkinto.nimi)
    Assertions.assertEquals(Oppilaitos(Kielistetty(Some("Pirkanmaan urheiluhierojakoulu"), None, None), "1.2.246.562.10.41945921983"), tutkinto.oppilaitos)
    Assertions.assertEquals(Some(LocalDate.parse("2022-06-06")), tutkinto.aloitusPaivamaara)
    Assertions.assertEquals(Some(LocalDate.parse("2023-03-15")), tutkinto.vahvistusPaivamaara)
    Assertions.assertEquals(Koodi("FI", "kieli", Some(1)), tutkinto.suoritusKieli)

  @Test def testErikoisAmmattiTutkinto(): Unit =
    val tutkinto = getFirstSuoritusFromJson(
      """
        |[
        |  {
        |    "oppijaOid": "1.2.246.562.24.35986177022",
        |    "opiskeluoikeudet": [
        |      {
        |        "oppijaOid": "1.2.246.562.24.35986177022",
        |        "versionumero": 127,
        |        "aikaleima": "2024-09-12T15:12:40.365225",
        |        "oid": "1.2.246.562.15.50478693398",
        |        "oppilaitos": {
        |          "oid": "1.2.246.562.10.54019331674",
        |          "nimi": {
        |            "fi": "HAUS kehittämiskeskus Oy"
        |          }
        |        },
        |        "tila": {
        |          "opiskeluoikeusjaksot": [
        |            {
        |              "alku": "2022-06-06",
        |              "tila": {
        |                "koodiarvo": "paattynyt"
        |              }
        |            }
        |          ]
        |        },
        |        "suoritukset": [
        |          {
        |            "tyyppi": {
        |              "koodiarvo": "ammatillinentutkinto"
        |            },
        |            "koulutusmoduuli": {
        |              "tunniste": {
        |                "koodiarvo": "437109",
        |                "nimi": {
        |                  "fi": "Talous- ja henkilöstöhallinnon erikoisammattitutkinto"
        |                },
        |                "koodistoUri": "koulutus",
        |                "koodistoVersio": 12
        |              },
        |              "koulutustyyppi": {
        |                "koodiarvo": "12",
        |                "koodistoUri": "koulutustyyppi",
        |                "koodistoVersio": 2
        |              }
        |            },
        |            "vahvistus": {
        |               "päivä": "2023-03-15"
        |            },
        |            "suorituskieli": {
        |              "koodiarvo": "FI",
        |              "koodistoUri": "kieli",
        |              "koodistoVersio": 1
        |            }
        |          }
        |        ]
        |      }
        |    ]
        |  }
        |]
        |""".stripMargin).get.asInstanceOf[ErikoisAmmattiTutkinto]

    Assertions.assertNotNull(tutkinto.tunniste)
    Assertions.assertEquals(Koodi("437109", "koulutus", Some(12)), tutkinto.koodi)
    Assertions.assertEquals(Kielistetty(Some("Talous- ja henkilöstöhallinnon erikoisammattitutkinto"), None, None), tutkinto.nimi)
    Assertions.assertEquals(Oppilaitos(Kielistetty(Some("HAUS kehittämiskeskus Oy"), None, None), "1.2.246.562.10.54019331674"), tutkinto.oppilaitos)
    Assertions.assertEquals(SuoritusTila.VALMIS, tutkinto.supaTila)
    Assertions.assertEquals(Some(LocalDate.parse("2022-06-06")), tutkinto.aloitusPaivamaara)
    Assertions.assertEquals(Some(LocalDate.parse("2023-03-15")), tutkinto.vahvistusPaivamaara)
    Assertions.assertEquals(None, tutkinto.keskeytysPaivamaara)
    Assertions.assertEquals(Koodi("FI", "kieli", Some(1)), tutkinto.suoritusKieli)

  @Test def testAmmatillisenTutkinnonOsittaisenKentat(): Unit =
    val tutkinto = getFirstSuoritusFromJson(
      """
        |[
        |  {
        |    "oppijaOid": "1.2.246.562.24.40483869857",
        |    "opiskeluoikeudet": [
        |      {
        |        "oppijaOid": "1.2.246.562.24.40483869857",
        |        "versionumero": 127,
        |        "aikaleima": "2024-09-12T15:12:40.365225",
        |        "oid": "1.2.246.562.15.50478693398",
        |        "oppilaitos": {
        |          "oid": "1.2.246.562.10.41945921983",
        |          "nimi": {
        |            "fi": "Stadin ammattiopisto",
        |            "sv": "Stadin ammattiopisto sv",
        |            "en": "Stadin ammattiopisto en"
        |          }
        |        },
        |        "tila": {
        |          "opiskeluoikeusjaksot": [
        |            {
        |              "alku": "2022-06-06",
        |              "tila": {
        |                "koodiarvo": "lasna"
        |              }
        |            }
        |          ]
        |        },
        |        "suoritukset": [
        |          {
        |            "tyyppi": {
        |              "koodiarvo": "ammatillinentutkintoosittainen"
        |            },
        |            "koulutusmoduuli": {
        |              "tunniste": {
        |                "koodiarvo": "351301",
        |                "nimi": {
        |                  "fi": "Ajoneuvoalan perustutkinto"
        |                },
        |                "koodistoUri": "koulutus",
        |                "koodistoVersio": 12
        |              },
        |              "koulutustyyppi": {
        |                "koodiarvo": "1",
        |                "koodistoUri": "koulutustyyppi",
        |                "koodistoVersio": 2
        |              }
        |            },
        |            "keskiarvo": 1.0,
        |            "vahvistus": {
        |               "päivä": "2023-03-15"
        |            },
        |            "suoritustapa": {
        |              "koodiarvo": "reformi",
        |              "koodistoUri": "ammatillisentutkinnonsuoritustapa",
        |              "koodistoVersio": 1
        |            },
        |            "suorituskieli": {
        |              "koodiarvo": "FI",
        |              "koodistoUri": "kieli",
        |              "koodistoVersio": 1
        |            }
        |          }
        |        ]
        |      }
        |    ]
        |  }
        |]
        |""".stripMargin).get.asInstanceOf[AmmatillinenTutkintoOsittainen]

    Assertions.assertNotNull(tutkinto.tunniste)
    Assertions.assertEquals(Koodi("351301", "koulutus", Some(12)), tutkinto.koodi)
    Assertions.assertEquals(Kielistetty(Some("Ajoneuvoalan perustutkinto"), None, None), tutkinto.nimi)
    Assertions.assertEquals(Some(LocalDate.parse("2022-06-06")), tutkinto.aloitusPaivamaara)
    Assertions.assertEquals(Some(LocalDate.parse("2023-03-15")), tutkinto.vahvistusPaivamaara)
    Assertions.assertEquals(Koodi("reformi", "ammatillisentutkinnonsuoritustapa", Some(1)), tutkinto.suoritustapa)
    Assertions.assertEquals(Koodi("FI", "kieli", Some(1)), tutkinto.suoritusKieli)
    Assertions.assertEquals(Oppilaitos(Kielistetty(Some("Stadin ammattiopisto"), Some("Stadin ammattiopisto sv"), Some("Stadin ammattiopisto en")), "1.2.246.562.10.41945921983"), tutkinto.oppilaitos)

  @Test def testAmmatillisenTutkinnonOsittaisenOsasuoritukset(): Unit =
    val tutkinto = getFirstSuoritusFromJson(
      """
        |[
        |  {
        |    "oppijaOid": "1.2.246.562.24.40483869857",
        |    "opiskeluoikeudet": [
        |      {
        |        "oppijaOid": "1.2.246.562.24.40483869857",
        |        "versionumero": 127,
        |        "aikaleima": "2024-09-12T15:12:40.365225",
        |        "oid": "1.2.246.562.15.50478693398",
        |        "suoritukset": [
        |          {
        |            "tyyppi": {
        |              "koodiarvo": "ammatillinentutkintoosittainen"
        |            },
        |            "koulutusmoduuli": {
        |              "koulutustyyppi": {
        |                "koodiarvo": "1"
        |              }
        |            },
        |            "osasuoritukset": [
        |              {
        |                "koulutusmoduuli": {
        |                  "tunniste": {
        |                    "koodiarvo": "106727",
        |                    "nimi": {
        |                      "fi": "Viestintä- ja vuorovaikutusosaaminen"
        |                    },
        |                    "koodistoUri": "tutkinnonosat",
        |                    "koodistoVersio": 2
        |                  },
        |                  "laajuus": {
        |                    "arvo": 20.0,
        |                    "yksikkö": {
        |                      "koodiarvo": "6",
        |                      "koodistoUri": "opintojenlaajuusyksikko",
        |                      "koodistoVersio": 1
        |                    }
        |
        |                  }
        |                },
        |                "arviointi": [
        |                  {
        |                    "arvosana": {
        |                      "koodiarvo": "Hyväksytty",
        |                      "nimi": {
        |                        "fi": "Hyväksytty"
        |                      },
        |                      "koodistoUri": "arviointiasteikkoammatillinen15",
        |                      "koodistoVersio": 1
        |                    },
        |                    "päivä": "2023-03-15"
        |                  }
        |                ]
        |              }
        |            ]
        |          }
        |        ]
        |      }
        |    ]
        |  }
        |]
        |""".stripMargin).get.asInstanceOf[AmmatillinenTutkintoOsittainen]

    val osaSuoritus = tutkinto.osat.head
    Assertions.assertNotNull(osaSuoritus.tunniste)
    Assertions.assertEquals(Koodi("106727", "tutkinnonosat", Some(2)), osaSuoritus.koodi)
    Assertions.assertEquals(Kielistetty(Some("Viestintä- ja vuorovaikutusosaaminen"), None, None), osaSuoritus.nimi)
    Assertions.assertEquals(true, osaSuoritus.yto) // koodi 106727 kuuluu yleisiin tutkinnon osiin
    Assertions.assertEquals(Some(Arvosana(Koodi("Hyväksytty", "arviointiasteikkoammatillinen15", Some(1)), Kielistetty(Some("Hyväksytty"), None, None))), osaSuoritus.arvosana)
    Assertions.assertEquals(Some(Laajuus(20, Koodi("6", "opintojenlaajuusyksikko", Some(1)), None, None)), osaSuoritus.laajuus)

  @Test def testAmmatillisenTutkinnonOsittaisenOsaAlueet(): Unit =
    val tutkinto = getFirstSuoritusFromJson(
      """
        |[
        |  {
        |    "oppijaOid": "1.2.246.562.24.40483869857",
        |    "opiskeluoikeudet": [
        |      {
        |        "oppijaOid": "1.2.246.562.24.40483869857",
        |        "versionumero": 127,
        |        "aikaleima": "2024-09-12T15:12:40.365225",
        |        "oid": "1.2.246.562.15.50478693398",
        |        "suoritukset": [
        |          {
        |            "tyyppi": {
        |              "koodiarvo": "ammatillinentutkintoosittainen"
        |            },
        |            "koulutusmoduuli": {
        |              "koulutustyyppi": {
        |                "koodiarvo": "1"
        |              }
        |            },
        |            "osasuoritukset": [
        |              {
        |                "osasuoritukset": [
        |                  {
        |                    "koulutusmoduuli": {
        |                      "tunniste": {
        |                        "koodiarvo": "VVAI22",
        |                        "nimi": {
        |                          "fi": "Viestintä ja vuorovaikutus äidinkielellä"
        |                        },
        |                        "koodistoUri": "ammatillisenoppiaineet",
        |                        "koodistoVersio": 1
        |                      },
        |                      "laajuus": {
        |                        "arvo": 4.0,
        |                        "yksikkö": {
        |                          "koodiarvo": "6",
        |                          "koodistoUri": "opintojenlaajuusyksikko",
        |                          "koodistoVersio": 1
        |                        }
        |                      }
        |                    },
        |                    "arviointi": [
        |                      {
        |                        "arvosana": {
        |                          "koodiarvo": "1",
        |                          "nimi": {
        |                            "fi": "1"
        |                          },
        |                          "koodistoUri": "arviointiasteikkoammatillinen15",
        |                          "koodistoVersio": 1
        |                        }
        |                      },
        |                      {
        |                        "arvosana": {
        |                          "koodiarvo": "3",
        |                          "nimi": {
        |                            "fi": "1"
        |                          },
        |                          "koodistoUri": "arviointiasteikkoammatillinen15",
        |                          "koodistoVersio": 1
        |                        }
        |                      }
        |                    ]
        |                  }
        |                ]
        |              }
        |            ]
        |          }
        |        ]
        |      }
        |    ]
        |  }
        |]
        |""".stripMargin).get.asInstanceOf[AmmatillinenTutkintoOsittainen]

    val osaAlue = tutkinto.osat.head.osaAlueet.head
    Assertions.assertNotNull(osaAlue.tunniste)
    Assertions.assertEquals(Koodi("VVAI22", "ammatillisenoppiaineet", Some(1)), osaAlue.koodi)
    Assertions.assertEquals(Kielistetty(Some("Viestintä ja vuorovaikutus äidinkielellä"), None, None), osaAlue.nimi)
    Assertions.assertEquals(Some(Koodi("3", "arviointiasteikkoammatillinen15", Some(1))), osaAlue.arvosana)
    Assertions.assertEquals(Some(Laajuus(4, Koodi("6", "opintojenlaajuusyksikko", Some(1)), None, None)), osaAlue.laajuus)

  @Test def testTelma(): Unit = {
    val telma = getFirstSuoritusFromJson(
      """
        |[
        |  {
        |    "oppijaOid": "1.2.246.562.24.21583363224",
        |    "opiskeluoikeudet": [
        |      {
        |        "oppijaOid": "1.2.246.562.24.21583363224",
        |        "versionumero": 127,
        |        "aikaleima": "2024-09-12T15:12:40.365225",
        |        "oid": "1.2.246.562.15.50478693398",
        |        "oppilaitos": {
        |          "oid": "1.2.246.562.10.54019331674",
        |          "nimi": {
        |            "fi": "HAUS kehittämiskeskus Oy"
        |          }
        |        },
        |        "tila": {
        |          "opiskeluoikeusjaksot": [
        |            {
        |              "alku": "2022-06-06",
        |              "tila": {
        |                "koodiarvo": "lasna"
        |              }
        |            }
        |          ]
        |        },
        |        "suoritukset": [
        |          {
        |            "tyyppi": {
        |              "koodiarvo": "telma",
        |              "koodistoUri": "suorituksentyyppi",
        |              "koodistoVersio": 1
        |            },
        |            "koulutusmoduuli": {
        |              "tunniste": {
        |                "koodiarvo": "999903",
        |                "nimi": {
        |                  "fi": "Työhön ja itsenäiseen elämään valmentava koulutus (TELMA)"
        |                },
        |                "koodistoUri": "koulutus",
        |                "koodistoVersio": 12
        |              }
        |            },
        |            "vahvistus": {
        |               "päivä": "2023-03-15"
        |            },
        |            "suorituskieli": {
        |              "koodiarvo": "FI",
        |              "koodistoUri": "kieli",
        |              "koodistoVersio": 1
        |            },
        |            "osasuoritukset": []
        |          }
        |        ]
        |      }
        |    ]
        |  }
        |]
        |""".stripMargin).get.asInstanceOf[Telma]

    Assertions.assertNotNull(telma.tunniste)
    Assertions.assertEquals(Koodi("999903", "koulutus", Some(12)), telma.koodi)
    Assertions.assertEquals(Kielistetty(Some("Työhön ja itsenäiseen elämään valmentava koulutus (TELMA)"), None, None), telma.nimi)
    Assertions.assertEquals(LocalDate.parse("2022-06-06"), telma.aloitusPaivamaara)
    Assertions.assertEquals(Some(LocalDate.parse("2023-03-15")), telma.vahvistusPaivamaara)
    Assertions.assertEquals(2023, telma.suoritusVuosi)
    Assertions.assertEquals(Koodi("FI", "kieli", Some(1)), telma.suoritusKieli)
    Assertions.assertEquals(List(Lahtokoulu(LocalDate.parse("2022-06-06"), Some(LocalDate.parse("2023-03-15")), "1.2.246.562.10.54019331674", Some(2023), TELMA.defaultLuokka.get, VALMIS, None, TELMA)), telma.lahtokoulut)
  }

  @Test def testArvioinnitonVapaaSivistystyo(): Unit = {
    // Aineisto on ajalta ennen kuin KOSKI toimitti VST-osasuorituksille arviointeja. Osaamiskokonaisuuksilla on
    // alaosasuorituksia, eikä millään ole arviointia. Lisäpisteitä varten (ks. AvainArvoConverter.convertLisapistekoulutukset)
    // laajuus kertyy alaosasuorituksista suorituksen vahvistuspäivänä, ja vanhaa sääntöä varten säilytetään kaikkien
    // osasuoritusten laajuus. Hyväksyttyyn laajuuteen arvioimattomat osasuoritukset eivät kuulu.
    val splitData = KoskiIntegration.splitKoskiDataByHenkilo(this.getClass.getResourceAsStream("/1_2_246_562_24_75291104630.json")).toList
    val vst = splitData.flatMap(henkilo => henkilo.opiskeluoikeudet.flatMap {
      case Right(opiskeluoikeus) =>
        KoskiToSuoritusConverter.parseOpiskeluoikeudet(Seq(KoskiParser.parseKoskiData(opiskeluoikeus.data)), DUMMY_KOODISTOPROVIDER)
      case Left(exception) => Assertions.fail(exception)
    }).collect { case o: GeneerinenOpiskeluoikeus => o.suoritukset.collect { case s: VapaaSivistystyo => s } }.flatten.head

    Assertions.assertEquals(2024, vst.suoritusVuosi)
    Assertions.assertEquals(Some(BigDecimal(0)), vst.hyvaksyttyLaajuus.map(_.arvo))
    Assertions.assertEquals(List(4.5, 4.5, 4, 4, 4, 4, 10, 8, 5, 5).map(BigDecimal(_)).sorted, vst.kerryttavatOsasuoritukset.map(_.laajuus).sorted)
    Assertions.assertTrue(vst.kerryttavatOsasuoritukset.forall(_.kertymisPaivamaara == Some(LocalDate.parse("2024-05-25"))))
    Assertions.assertEquals(Some(BigDecimal(53)), vst.kaikkienOsasuoritustenLaajuus.map(_.arvo))
  }

  @Test def testTelmaOsasuoritukset(): Unit = {
    val fileName = "/telmaosasuoritukset.json"
    val splitData = KoskiIntegration.splitKoskiDataByHenkilo(this.getClass.getResourceAsStream(fileName)).toList
    val oikeudet: Seq[AmmatillinenOpiskeluoikeus] = splitData.flatMap(henkilo => {
      henkilo.opiskeluoikeudet.flatMap {
        case Right(opiskeluoikeus) =>
          val koskiOpiskeluoikeus = KoskiParser.parseKoskiData(opiskeluoikeus.data)
          KoskiToSuoritusConverter.parseOpiskeluoikeudet(Seq(koskiOpiskeluoikeus), DUMMY_KOODISTOPROVIDER)
            .filter(o => o.isInstanceOf[AmmatillinenOpiskeluoikeus])
            .map(o => o.asInstanceOf[AmmatillinenOpiskeluoikeus])
        case Left(exception) => Assertions.fail(exception)
      }
    })

    val telmaSuoritus = oikeudet.head.suoritukset.head.asInstanceOf[Telma]
    val telmaLaajuus = telmaSuoritus.hyvaksyttyLaajuus.map(_.arvo)

    Assertions.assertEquals(oikeudet.size, 1)
    Assertions.assertEquals(oikeudet.head.suoritukset.size, 1)
    Assertions.assertEquals(telmaLaajuus.get, 60)
    Assertions.assertEquals(BigDecimal(60), telmaSuoritus.kerryttavatOsasuoritukset.map(_.laajuus).sum)
    Assertions.assertTrue(telmaSuoritus.kerryttavatOsasuoritukset.forall(_.kertymisPaivamaara.isDefined))
  }

  @Test def testPerusopetuksenOpiskeluoikeudet(): Unit =
    val opiskeluoikeus = getFirstOpiskeluoikeusFromJson(
      """
        |[
        |  {
        |    "oppijaOid": "1.2.246.562.24.30563266636",
        |    "opiskeluoikeudet": [
        |      {
        |        "oppijaOid": "1.2.246.562.24.30563266636",
        |        "tyyppi": {
        |          "koodiarvo": "perusopetus",
        |          "koodistoUri": "opiskeluoikeudentyyppi",
        |          "koodistoVersio": 1
        |        },
        |        "versionumero": 127,
        |        "aikaleima": "2024-09-12T15:12:40.365225",
        |        "oid": "1.2.246.562.15.77661702355",
        |        "oppilaitos": {
        |          "oid": "1.2.246.562.10.19666365424"
        |        },
        |        "tila": {
        |          "opiskeluoikeusjaksot": [
        |            {
        |              "alku": "2022-05-01",
        |              "tila": {
        |                "koodiarvo": "lasna",
        |                "koodistoUri": "koskiopiskeluoikeudentila",
        |                "koodistoVersio": 1,
        |                "nimi": {}
        |              }
        |            }
        |          ]
        |        },
        |        "suoritukset": [
        |        ],
        |        "lisätiedot": {
        |          "erityisenTuenPäätökset": [
        |            {
        |              "opiskeleeToimintaAlueittain": true
        |            }
        |          ],
        |          "kotiopetusjaksot": [
        |            {
        |              "alku": "2021-08-24",
        |              "loppu": "2022-01-23"
        |            }
        |          ],
        |          "vuosiluokkiinSitoutumatonOpetus": false
        |        }
        |      }
        |    ]
        |  }
        |]
        |""".stripMargin).get.asInstanceOf[PerusopetuksenOpiskeluoikeus]

    Assertions.assertEquals(Some("1.2.246.562.15.77661702355"), opiskeluoikeus.oid)
    Assertions.assertEquals("1.2.246.562.10.19666365424", opiskeluoikeus.oppilaitosOid)
    Assertions.assertEquals(SuoritusTila.KESKEN, opiskeluoikeus.tila)
    Assertions.assertEquals(Some(KoskiLisatiedot(Some(List(KoskiErityisenTuenPaatos(Some(true)))), Some(false),
      Some(List(KoskiKotiopetusjakso("2021-08-24", Some("2022-01-23")))))), opiskeluoikeus.lisatiedot)

  @Test def testPerusopetuksenOppimaarat(): Unit =
    val oppimaara = getFirstSuoritusFromJson(
      """
        |[
        |  {
        |    "oppijaOid": "1.2.246.562.24.30563266636",
        |    "opiskeluoikeudet": [
        |      {
        |        "oppijaOid": "1.2.246.562.24.30563266636",
        |        "versionumero": 127,
        |        "aikaleima": "2024-09-12T15:12:40.365225",
        |        "oid": "1.2.246.562.15.50478693398",
        |        "oppilaitos": {
        |          "oid": "1.2.246.562.10.32727448402",
        |          "nimi": {
        |            "fi": "Hatsalan klassillinen koulu"
        |          }
        |        },
        |        "tila": {
        |          "opiskeluoikeusjaksot": [
        |            {
        |              "alku": "2024-06-01",
        |              "tila": {
        |                "koodiarvo": "valmistunut",
        |                "koodistoUri": "koskiopiskeluoikeudentila",
        |                "koodistoVersio": 1
        |              }
        |            }
        |          ]
        |        },
        |        "suoritukset": [
        |          {
        |            "tyyppi": {
        |              "koodiarvo": "perusopetuksenoppimaara",
        |              "koodistoUri": "suorituksentyyppi",
        |              "koodistoVersio": 1
        |            },
        |            "vahvistus": {
        |              "päivä": "2024-06-01"
        |            },
        |            "suorituskieli": {
        |              "koodiarvo": "FI",
        |              "koodistoUri": "kieli",
        |              "koodistoVersio": 1
        |            },
        |            "koulusivistyskieli": [
        |              {
        |                "koodiarvo": "FI",
        |                "nimi": {
        |                  "fi": "suomi"
        |                },
        |                "koodistoUri": "kieli"
        |              }
        |            ]
        |          },
        |          {
        |            "koulutusmoduuli": {
        |              "tunniste": {
        |                "koodiarvo": "9",
        |                "nimi": {
        |                  "fi": "9. vuosiluokka"
        |                },
        |                "koodistoUri": "perusopetuksenluokkaaste",
        |                "koodistoVersio": 1
        |              }
        |            },
        |            "luokka": "9A",
        |            "alkamispäivä": "2023-08-15",
        |            "vahvistus": {
        |              "päivä": "2024-06-01"
        |            },
        |            "tyyppi": {
        |              "koodiarvo": "perusopetuksenvuosiluokka",
        |              "koodistoUri": "suorituksentyyppi",
        |              "koodistoVersio": 1
        |            },
        |            "osasuoritukset": []
        |          }
        |        ]
        |      }
        |    ]
        |  }
        |]
        |""".stripMargin).get.asInstanceOf[PerusopetuksenOppimaara]

    Assertions.assertNotNull(oppimaara.tunniste)
    Assertions.assertTrue(oppimaara.versioTunniste.isEmpty)
    Assertions.assertEquals(Oppilaitos(Kielistetty(Some("Hatsalan klassillinen koulu"), None, None), "1.2.246.562.10.32727448402"), oppimaara.oppilaitos)
    Assertions.assertTrue(oppimaara.yksilollistaminen.isEmpty)
    Assertions.assertEquals(Koodi("valmistunut", "koskiopiskeluoikeudentila", Some(1)), oppimaara.koskiTila)
    Assertions.assertEquals(Some(LocalDate.parse("2024-06-01")), oppimaara.aloitusPaivamaara)
    Assertions.assertEquals(Some(LocalDate.parse("2024-06-01")), oppimaara.vahvistusPaivamaara)
    Assertions.assertEquals(Koodi("FI", "kieli", Some(1)), oppimaara.suoritusKieli)
    Assertions.assertEquals(Set(Koodi("FI", "kieli", None)), oppimaara.koulusivistyskieli)

  @Test def testPerusopetuksenOppimaaranOppiaineet(): Unit = {
    val oppimaara = getFirstSuoritusFromJson(
      """
        |[
        |  {
        |    "oppijaOid": "1.2.246.562.24.30563266636",
        |    "opiskeluoikeudet": [
        |      {
        |        "oppijaOid": "1.2.246.562.24.30563266636",
        |        "versionumero": 127,
        |        "aikaleima": "2024-09-12T15:12:40.365225",
        |        "oid": "1.2.246.562.15.50478693398",
        |        "oppilaitos": {
        |          "oid": "1.2.246.562.10.32727448402",
        |          "nimi": {
        |            "fi": "Hatsalan klassillinen koulu"
        |          }
        |        },
        |        "suoritukset": [
        |          {
        |            "tyyppi": {
        |              "koodiarvo": "perusopetuksenoppimaara",
        |              "koodistoUri": "suorituksentyyppi",
        |              "koodistoVersio": 1
        |            },
        |            "osasuoritukset": [
        |              {
        |                "koulutusmoduuli": {
        |                  "tunniste": {
        |                    "koodiarvo": "AI",
        |                    "nimi": {
        |                      "fi": "Äidinkieli ja kirjallisuus"
        |                    },
        |                    "lyhytNimi": {
        |                      "fi": "Äidinkieli ja kirjallisuus",
        |                      "sv": "Modersmålet och litteratur"
        |                    },
        |                    "koodistoUri": "koskioppiaineetyleissivistava",
        |                    "koodistoVersio": 1
        |                  },
        |                  "pakollinen": true
        |                },
        |                "arviointi": [
        |                  {
        |                    "arvosana": {
        |                      "koodiarvo": "10",
        |                      "koodistoUri": "arviointiasteikkoyleissivistava",
        |                      "koodistoVersio": 1
        |                    }
        |                  }
        |                ],
        |                "yksilöllistettyOppimäärä": true,
        |                "rajattuOppimäärä": true
        |              }
        |            ]
        |          },
        |          {
        |            "koulutusmoduuli": {
        |              "tunniste": {
        |                "koodiarvo": "9",
        |                "nimi": {
        |                  "fi": "9. vuosiluokka"
        |                },
        |                "koodistoUri": "perusopetuksenluokkaaste",
        |                "koodistoVersio": 1
        |              }
        |            },
        |            "luokka": "9A",
        |            "alkamispäivä": "2023-08-15",
        |            "tyyppi": {
        |              "koodiarvo": "perusopetuksenvuosiluokka",
        |              "koodistoUri": "suorituksentyyppi",
        |              "koodistoVersio": 1
        |            },
        |            "osasuoritukset": []
        |          }
        |        ]
        |      }
        |    ]
        |  }
        |]
        |""".stripMargin).get.asInstanceOf[PerusopetuksenOppimaara]

    val oppiaine = oppimaara.aineet.head
    Assertions.assertNotNull(oppiaine.tunniste)
    Assertions.assertEquals(Kielistetty(Some("Äidinkieli ja kirjallisuus"), None, None), oppiaine.nimi)
    Assertions.assertEquals(Koodi("AI", "koskioppiaineetyleissivistava", Some(1)), oppiaine.koodi)
    Assertions.assertEquals(Koodi("10", "arviointiasteikkoyleissivistava", Some(1)), oppiaine.arvosana)
    Assertions.assertEquals(true, oppiaine.pakollinen)
    Assertions.assertEquals(Some(true), oppiaine.yksilollistetty)
    Assertions.assertEquals(Some(true), oppiaine.rajattu)
    Assertions.assertEquals(Some(PerusopetuksenYksilollistaminen.PAAOSIN_TAI_KOKONAAN_RAJATTU), oppimaara.yksilollistaminen)
  }

  @Test def testPerusopetuksenOppimaaranValinnaisenPakollinenVastineLuetaanSisaruksista(): Unit = {
    // Yksikkötestit (KoskiUtilTest) kattavat itse inkluusiosäännöt suoraan kutsumalla includePerusopetuksenOppiaine-
    // funktiota tietyllä pakollistenKoodit-joukolla. Tämä testi varmistaa korkeammalla tasolla  että toPerusopetuksenOppiaineet
    // kerää listan pakollisista aineista ja vain ne valinnaiset, joille löytyy samalla koodilla pakollinen vastine, otetaan huomioon.
    //  - AI pakollinen   -> mukaan (ankkuri, todistaa että wiring toimii)
    //  - MU pakollinen   -> mukaan, ja tuo MU:n pakollistenKoodit-joukkoon
    //  - MU valinnainen  -> mukaan (sisaruksissa pakollinen MA)
    //  - LI valinnainen  -> EI mukaan (sisaruksissa ei pakollista LI:tä, vaikka laajuus riittäisi)
    val koodistoProvider: KoodistoProvider = new KoodistoProvider {

      override def haeKoodisto(koodisto: String): Map[String, fi.oph.suorituspalvelu.integration.client.Koodi] =
        if (koodisto == KoskiUtil.KOODISTO_OPPIAINEET)
          Set("AI", "MU", "LI").map(k =>
            k -> fi.oph.suorituspalvelu.integration.client.Koodi(k, Koodisto(koodisto), List.empty, s"${koodisto}_$k")).toMap
        else Map.empty

      override def haeAlakoodit(koodiUri: String): List[fi.oph.suorituspalvelu.integration.client.Koodi] = List.empty

    }

    val data =
      """
        |[
        |  {
        |    "oppijaOid": "1.2.246.562.24.30563266636",
        |    "opiskeluoikeudet": [
        |      {
        |        "oppijaOid": "1.2.246.562.24.30563266636",
        |        "versionumero": 1,
        |        "aikaleima": "2024-09-12T15:12:40.365225",
        |        "oid": "1.2.246.562.15.50478693398",
        |        "oppilaitos": {"oid": "1.2.246.562.10.32727448402", "nimi": {"fi": "Testikoulu"}},
        |        "suoritukset": [
        |          {
        |            "tyyppi": {"koodiarvo": "perusopetuksenoppimaara", "koodistoUri": "suorituksentyyppi", "koodistoVersio": 1},
        |            "osasuoritukset": [
        |              {
        |                "koulutusmoduuli": {
        |                  "tunniste": {"koodiarvo": "AI", "koodistoUri": "koskioppiaineetyleissivistava", "koodistoVersio": 1},
        |                  "pakollinen": true,
        |                  "laajuus": {"arvo": 4, "yksikkö": {"koodiarvo": "4", "koodistoUri": "opintojenlaajuusyksikko"}}
        |                },
        |                "arviointi": [{"arvosana": {"koodiarvo": "9", "koodistoUri": "arviointiasteikkoyleissivistava", "koodistoVersio": 1}}]
        |              },
        |              {
        |                "koulutusmoduuli": {
        |                  "tunniste": {"koodiarvo": "MU", "koodistoUri": "koskioppiaineetyleissivistava", "koodistoVersio": 1},
        |                  "pakollinen": true,
        |                  "laajuus": {"arvo": 3, "yksikkö": {"koodiarvo": "4", "koodistoUri": "opintojenlaajuusyksikko"}}
        |                },
        |                "arviointi": [{"arvosana": {"koodiarvo": "8", "koodistoUri": "arviointiasteikkoyleissivistava", "koodistoVersio": 1}}]
        |              },
        |              {
        |                "koulutusmoduuli": {
        |                  "tunniste": {"koodiarvo": "MU", "koodistoUri": "koskioppiaineetyleissivistava", "koodistoVersio": 1},
        |                  "pakollinen": false,
        |                  "laajuus": {"arvo": 2, "yksikkö": {"koodiarvo": "4", "koodistoUri": "opintojenlaajuusyksikko"}}
        |                },
        |                "arviointi": [{"arvosana": {"koodiarvo": "10", "koodistoUri": "arviointiasteikkoyleissivistava", "koodistoVersio": 1}}]
        |              },
        |              {
        |                "koulutusmoduuli": {
        |                  "tunniste": {"koodiarvo": "LI", "koodistoUri": "koskioppiaineetyleissivistava", "koodistoVersio": 1},
        |                  "pakollinen": false,
        |                  "laajuus": {"arvo": 3, "yksikkö": {"koodiarvo": "4", "koodistoUri": "opintojenlaajuusyksikko"}}
        |                },
        |                "arviointi": [{"arvosana": {"koodiarvo": "9", "koodistoUri": "arviointiasteikkoyleissivistava", "koodistoVersio": 1}}]
        |              }
        |            ]
        |          },
        |          {
        |            "koulutusmoduuli": {
        |              "tunniste": {"koodiarvo": "9", "koodistoUri": "perusopetuksenluokkaaste", "koodistoVersio": 1}
        |            },
        |            "luokka": "9A",
        |            "alkamispäivä": "2023-08-15",
        |            "tyyppi": {"koodiarvo": "perusopetuksenvuosiluokka", "koodistoUri": "suorituksentyyppi", "koodistoVersio": 1},
        |            "osasuoritukset": []
        |          }
        |        ]
        |      }
        |    ]
        |  }
        |]
        |""".stripMargin

    val oppimaara = KoskiIntegration.splitKoskiDataByHenkilo(new ByteArrayInputStream(data.getBytes))
      .flatMap(henkilo => henkilo.opiskeluoikeudet.map {
        case Right(oo) => KoskiToSuoritusConverter.toSuoritukset(Seq(KoskiParser.parseKoskiData(oo.data)), koodistoProvider, true)
        case Left(exception) => Assertions.fail(exception)
      }).next().headOption.get.asInstanceOf[PerusopetuksenOppimaara]

    Assertions.assertEquals(
      Seq(("AI", true), ("MU", true), ("MU", false)),
      oppimaara.aineet.map(a => (a.koodi.arvo, a.pakollinen)))
  }

  // OY-5655: Koski-JSONin osasuoritus-taulukko deserialisoitiin aiemmin Setiksi, jolloin Jackson
  // siivosi pois rakenteellisesti identtiset duplikaatit. Nyt kun rakenne on Lista, kaksi identtistä
  // valinnaista MU-osasuoritusta säilyvät molemmat aineet-listalla.
  @Test def testPerusopetuksenOppimaaranIdenttisetOsasuorituksetEivatHavia(): Unit = {
    val koodistoProvider: KoodistoProvider = new KoodistoProvider {

      override def haeKoodisto(koodisto: String): Map[String, fi.oph.suorituspalvelu.integration.client.Koodi] =
        if (koodisto == KoskiUtil.KOODISTO_OPPIAINEET)
          Set("AI", "MU").map(k =>
            k -> fi.oph.suorituspalvelu.integration.client.Koodi(k, Koodisto(koodisto), List.empty, s"${koodisto}_$k")).toMap
        else Map.empty

      override def haeAlakoodit(koodiUri: String): List[fi.oph.suorituspalvelu.integration.client.Koodi] = List.empty

    }

    val data =
      """
        |[
        |  {
        |    "oppijaOid": "1.2.246.562.24.30563266636",
        |    "opiskeluoikeudet": [
        |      {
        |        "oppijaOid": "1.2.246.562.24.30563266636",
        |        "versionumero": 1,
        |        "aikaleima": "2024-09-12T15:12:40.365225",
        |        "oid": "1.2.246.562.15.50478693398",
        |        "oppilaitos": {"oid": "1.2.246.562.10.32727448402", "nimi": {"fi": "Testikoulu"}},
        |        "suoritukset": [
        |          {
        |            "tyyppi": {"koodiarvo": "perusopetuksenoppimaara", "koodistoUri": "suorituksentyyppi", "koodistoVersio": 1},
        |            "osasuoritukset": [
        |              {
        |                "koulutusmoduuli": {
        |                  "tunniste": {"koodiarvo": "AI", "koodistoUri": "koskioppiaineetyleissivistava", "koodistoVersio": 1},
        |                  "pakollinen": true,
        |                  "laajuus": {"arvo": 4, "yksikkö": {"koodiarvo": "4", "koodistoUri": "opintojenlaajuusyksikko"}}
        |                },
        |                "arviointi": [{"arvosana": {"koodiarvo": "9", "koodistoUri": "arviointiasteikkoyleissivistava", "koodistoVersio": 1}}]
        |              },
        |              {
        |                "koulutusmoduuli": {
        |                  "tunniste": {"koodiarvo": "MU", "koodistoUri": "koskioppiaineetyleissivistava", "koodistoVersio": 1},
        |                  "pakollinen": true,
        |                  "laajuus": {"arvo": 3, "yksikkö": {"koodiarvo": "4", "koodistoUri": "opintojenlaajuusyksikko"}}
        |                },
        |                "arviointi": [{"arvosana": {"koodiarvo": "8", "koodistoUri": "arviointiasteikkoyleissivistava", "koodistoVersio": 1}}]
        |              },
        |              {
        |                "koulutusmoduuli": {
        |                  "tunniste": {"koodiarvo": "MU", "koodistoUri": "koskioppiaineetyleissivistava", "koodistoVersio": 1},
        |                  "pakollinen": false,
        |                  "laajuus": {"arvo": 2, "yksikkö": {"koodiarvo": "4", "koodistoUri": "opintojenlaajuusyksikko"}}
        |                },
        |                "arviointi": [{"arvosana": {"koodiarvo": "10", "koodistoUri": "arviointiasteikkoyleissivistava", "koodistoVersio": 1}}]
        |              },
        |              {
        |                "koulutusmoduuli": {
        |                  "tunniste": {"koodiarvo": "MU", "koodistoUri": "koskioppiaineetyleissivistava", "koodistoVersio": 1},
        |                  "pakollinen": false,
        |                  "laajuus": {"arvo": 2, "yksikkö": {"koodiarvo": "4", "koodistoUri": "opintojenlaajuusyksikko"}}
        |                },
        |                "arviointi": [{"arvosana": {"koodiarvo": "10", "koodistoUri": "arviointiasteikkoyleissivistava", "koodistoVersio": 1}}]
        |              }
        |            ]
        |          },
        |          {
        |            "koulutusmoduuli": {
        |              "tunniste": {"koodiarvo": "9", "koodistoUri": "perusopetuksenluokkaaste", "koodistoVersio": 1}
        |            },
        |            "luokka": "9A",
        |            "alkamispäivä": "2023-08-15",
        |            "tyyppi": {"koodiarvo": "perusopetuksenvuosiluokka", "koodistoUri": "suorituksentyyppi", "koodistoVersio": 1},
        |            "osasuoritukset": []
        |          }
        |        ]
        |      }
        |    ]
        |  }
        |]
        |""".stripMargin

    val oppimaara = KoskiIntegration.splitKoskiDataByHenkilo(new ByteArrayInputStream(data.getBytes))
      .flatMap(henkilo => henkilo.opiskeluoikeudet.map {
        case Right(oo) => KoskiToSuoritusConverter.toSuoritukset(Seq(KoskiParser.parseKoskiData(oo.data)), koodistoProvider, true)
        case Left(exception) => Assertions.fail(exception)
      }).next().headOption.get.asInstanceOf[PerusopetuksenOppimaara]

    Assertions.assertEquals(
      Seq(("AI", true), ("MU", true), ("MU", false), ("MU", false)),
      oppimaara.aineet.map(a => (a.koodi.arvo, a.pakollinen)))
  }

  @Test def testPerusopetuksenOppimaaranLahtokoulutJaLuokka(): Unit =
    val oppimaara = getFirstSuoritusFromJson("""
        |[
        |  {
        |    "oppijaOid": "1.2.246.562.24.30563266636",
        |    "opiskeluoikeudet": [
        |      {
        |        "oppijaOid": "1.2.246.562.24.30563266636",
        |        "versionumero": 127,
        |        "aikaleima": "2024-09-12T15:12:40.365225",
        |        "oid": "1.2.246.562.15.50478693398",
        |        "oppilaitos": {
        |          "oid": "1.2.246.562.10.32727448402",
        |          "nimi": {
        |            "fi": "Hatsalan klassillinen koulu"
        |          }
        |        },
        |        "tila": {
        |          "opiskeluoikeusjaksot": [
        |            {
        |              "alku": "2019-08-10",
        |              "tila": {
        |                "koodiarvo": "lasna",
        |                "koodistoUri": "koskiopiskeluoikeudentila",
        |                "koodistoVersio": 1
        |              }
        |            },
        |            {
        |              "alku": "2021-06-02",
        |              "tila": {
        |                "koodiarvo": "valmistunut",
        |                "koodistoUri": "koskiopiskeluoikeudentila",
        |                "koodistoVersio": 1
        |              }
        |            }
        |          ]
        |        },
        |        "suoritukset": [
        |          {
        |            "tyyppi": {
        |              "koodiarvo": "perusopetuksenoppimaara",
        |              "koodistoUri": "suorituksentyyppi",
        |              "koodistoVersio": 1
        |            },
        |            "osasuoritukset": [
        |              {
        |                "koulutusmoduuli": {
        |                  "tunniste": {
        |                    "koodiarvo": "AI",
        |                    "nimi": {
        |                      "fi": "Äidinkieli ja kirjallisuus"
        |                    },
        |                    "lyhytNimi": {
        |                      "fi": "Äidinkieli ja kirjallisuus",
        |                      "sv": "Modersmålet och litteratur"
        |                    },
        |                    "koodistoUri": "koskioppiaineetyleissivistava",
        |                    "koodistoVersio": 1
        |                  },
        |                  "pakollinen": true
        |                },
        |                "yksilöllistettyOppimäärä": true,
        |                "rajattuOppimäärä": true
        |              }
        |            ]
        |          },
        |          {
        |            "koulutusmoduuli": {
        |              "tunniste": {
        |                "koodiarvo": "9",
        |                "nimi": {
        |                  "fi": "9. vuosiluokka"
        |                },
        |                "koodistoUri": "perusopetuksenluokkaaste",
        |                "koodistoVersio": 1
        |              }
        |            },
        |            "luokka": "9G",
        |            "alkamispäivä": "2020-08-15",
        |            "vahvistus": {
        |              "päivä": "2021-06-01"
        |            },
        |            "tyyppi": {
        |              "koodiarvo": "perusopetuksenvuosiluokka",
        |              "koodistoUri": "suorituksentyyppi",
        |              "koodistoVersio": 1
        |            },
        |            "osasuoritukset": []
        |          },
        |          {
        |            "koulutusmoduuli": {
        |              "tunniste": {
        |                "koodiarvo": "8",
        |                "nimi": {
        |                  "fi": "8. vuosiluokka"
        |                },
        |                "koodistoUri": "perusopetuksenluokkaaste",
        |                "koodistoVersio": 1
        |              }
        |            },
        |            "luokka": "8G",
        |            "alkamispäivä": "2019-08-15",
        |            "vahvistus": {
        |              "päivä": "2020-06-01"
        |            },
        |            "tyyppi": {
        |              "koodiarvo": "perusopetuksenvuosiluokka",
        |              "koodistoUri": "suorituksentyyppi",
        |              "koodistoVersio": 1
        |            },
        |            "osasuoritukset": []
        |          }
        |        ]
        |      }
        |    ]
        |  }
        |]
        |""".stripMargin).get.asInstanceOf[PerusopetuksenOppimaara]

    Assertions.assertEquals("9G", oppimaara.luokka.get)
    Assertions.assertEquals(
      List(
        Lahtokoulu(LocalDate.parse("2020-08-15"), Some(LocalDate.parse("2021-06-01")), "1.2.246.562.10.32727448402", Some(2021), "9G", VALMIS, Some(true), VUOSILUOKKA_9),
        Lahtokoulu(LocalDate.parse("2019-08-15"), Some(LocalDate.parse("2020-06-01")), "1.2.246.562.10.32727448402", Some(2020), "8G", VALMIS, None, VUOSILUOKKA_8)
      ), oppimaara.lahtokoulut
    )

  @Test def testPerusopetuksenOppimaaranLahtokoulutKaikkiYhteisetAineetMukana(): Unit =
    val koodistoProvider: KoodistoProvider = buildDummyKoodistoProvider(
      (KoskiUtil.YHTEISET_AINEET ++ KoskiUtil.KATSOMUSAINEET)
        .map(k => k -> fi.oph.suorituspalvelu.integration.client.Koodi("", Koodisto(""), List.empty, ""))
        .toMap)

    val osasuoritukset = (KoskiUtil.YHTEISET_AINEET :+ "KT").map(koodi =>
      s"""
         |{
         |  "koulutusmoduuli": {
         |    "tunniste": {
         |      "koodiarvo": "$koodi",
         |      "nimi": { "fi": "$koodi" },
         |      "koodistoUri": "koskioppiaineetyleissivistava",
         |      "koodistoVersio": 1
         |    },
         |    "pakollinen": true
         |  },
         |  "arviointi": [
         |    {
         |      "arvosana": {
         |        "koodiarvo": "9",
         |        "koodistoUri": "arviointiasteikkoyleissivistava",
         |        "koodistoVersio": 1
         |      }
         |    }
         |  ]
         |}""".stripMargin).mkString(",")

    val oppimaara = getFirstSuoritusFromJson(s"""
        |[
        |  {
        |    "oppijaOid": "1.2.246.562.24.30563266636",
        |    "opiskeluoikeudet": [
        |      {
        |        "oppijaOid": "1.2.246.562.24.30563266636",
        |        "versionumero": 127,
        |        "aikaleima": "2024-09-12T15:12:40.365225",
        |        "oid": "1.2.246.562.15.50478693398",
        |        "oppilaitos": {
        |          "oid": "1.2.246.562.10.32727448402",
        |          "nimi": { "fi": "Hatsalan klassillinen koulu" }
        |        },
        |        "tila": {
        |          "opiskeluoikeusjaksot": [
        |            {
        |              "alku": "2020-08-15",
        |              "tila": {
        |                "koodiarvo": "lasna",
        |                "koodistoUri": "koskiopiskeluoikeudentila",
        |                "koodistoVersio": 1
        |              }
        |            },
        |            {
        |              "alku": "2021-06-01",
        |              "tila": {
        |                "koodiarvo": "valmistunut",
        |                "koodistoUri": "koskiopiskeluoikeudentila",
        |                "koodistoVersio": 1
        |              }
        |            }
        |          ]
        |        },
        |        "suoritukset": [
        |          {
        |            "tyyppi": {
        |              "koodiarvo": "perusopetuksenoppimaara",
        |              "koodistoUri": "suorituksentyyppi",
        |              "koodistoVersio": 1
        |            },
        |            "osasuoritukset": [$osasuoritukset]
        |          },
        |          {
        |            "koulutusmoduuli": {
        |              "tunniste": {
        |                "koodiarvo": "9",
        |                "nimi": { "fi": "9. vuosiluokka" },
        |                "koodistoUri": "perusopetuksenluokkaaste",
        |                "koodistoVersio": 1
        |              }
        |            },
        |            "luokka": "9G",
        |            "alkamispäivä": "2020-08-15",
        |            "vahvistus": { "päivä": "2021-06-01" },
        |            "tyyppi": {
        |              "koodiarvo": "perusopetuksenvuosiluokka",
        |              "koodistoUri": "suorituksentyyppi",
        |              "koodistoVersio": 1
        |            },
        |            "osasuoritukset": []
        |          }
        |        ]
        |      }
        |    ]
        |  }
        |]
        |""".stripMargin, koodistoProvider).get.asInstanceOf[PerusopetuksenOppimaara]

    val ysiluokka = oppimaara.lahtokoulut.find(_.suoritusTyyppi == VUOSILUOKKA_9).get
    Assertions.assertEquals(Some(false), ysiluokka.arvosanaPuuttuu)

  @Test def testPerusopetuksenOppimaaranLahtokoulutEiAlkamispaivaa(): Unit =
    val oppimaara = getFirstSuoritusFromJson("""
        |[
        |  {
        |    "oppijaOid": "1.2.246.562.24.30563266636",
        |    "opiskeluoikeudet": [
        |      {
        |        "oppijaOid": "1.2.246.562.24.30563266636",
        |        "versionumero": 127,
        |        "aikaleima": "2024-09-12T15:12:40.365225",
        |        "oid": "1.2.246.562.15.50478693398",
        |        "oppilaitos": {
        |          "oid": "1.2.246.562.10.32727448402",
        |          "nimi": {
        |            "fi": "Hatsalan klassillinen koulu"
        |          }
        |        },
        |        "tila": {
        |          "opiskeluoikeusjaksot": [
        |            {
        |              "alku": "2021-06-02",
        |              "tila": {
        |                "koodiarvo": "valmistunut",
        |                "koodistoUri": "koskiopiskeluoikeudentila",
        |                "koodistoVersio": 1
        |              }
        |            }
        |          ]
        |        },
        |        "suoritukset": [
        |          {
        |            "tyyppi": {
        |              "koodiarvo": "perusopetuksenoppimaara",
        |              "koodistoUri": "suorituksentyyppi",
        |              "koodistoVersio": 1
        |            },
        |            "osasuoritukset": []
        |          },
        |          {
        |            "koulutusmoduuli": {
        |              "tunniste": {
        |                "koodiarvo": "9",
        |                "nimi": {
        |                  "fi": "9. vuosiluokka"
        |                },
        |                "koodistoUri": "perusopetuksenluokkaaste",
        |                "koodistoVersio": 1
        |              }
        |            },
        |            "luokka": "9D",
        |            "vahvistus": {
        |              "päivä": "2021-06-01"
        |            },
        |            "tyyppi": {
        |              "koodiarvo": "perusopetuksenvuosiluokka",
        |              "koodistoUri": "suorituksentyyppi",
        |              "koodistoVersio": 1
        |            },
        |            "osasuoritukset": []
        |          }
        |        ]
        |      }
        |    ]
        |  }
        |]
        |""".stripMargin).get.asInstanceOf[PerusopetuksenOppimaara]

    Assertions.assertEquals(List.empty, oppimaara.lahtokoulut)

  @Test def testPerusopetuksenOppimaaraEiYlaastetta(): Unit = {
    val result = getFirstSuoritusFromJson(
      """
        |[
        |  {
        |    "oppijaOid": "1.2.246.562.24.30563266636",
        |    "opiskeluoikeudet": [
        |      {
        |        "oppijaOid": "1.2.246.562.24.30563266636",
        |        "versionumero": 127,
        |        "aikaleima": "2024-09-12T15:12:40.365225",
        |        "oid": "1.2.246.562.15.50478693398",
        |        "oppilaitos": {
        |          "oid": "1.2.246.562.10.32727448402",
        |          "nimi": {
        |            "fi": "Hatsalan klassillinen koulu"
        |          }
        |        },
        |        "tila": {
        |          "opiskeluoikeusjaksot": [
        |            {
        |              "alku": "2021-06-02",
        |              "tila": {
        |                "koodiarvo": "valmistunut",
        |                "koodistoUri": "koskiopiskeluoikeudentila",
        |                "koodistoVersio": 1
        |              }
        |            }
        |          ]
        |        },
        |        "suoritukset": [
        |          {
        |            "tyyppi": {
        |              "koodiarvo": "perusopetuksenoppimaara",
        |              "koodistoUri": "suorituksentyyppi",
        |              "koodistoVersio": 1
        |            },
        |            "osasuoritukset": []
        |          },
        |          {
        |            "koulutusmoduuli": {
        |              "tunniste": {
        |                "koodiarvo": "6",
        |                "nimi": {
        |                  "fi": "6. vuosiluokka"
        |                },
        |                "koodistoUri": "perusopetuksenluokkaaste",
        |                "koodistoVersio": 1
        |              }
        |            },
        |            "luokka": "6A",
        |            "alkamispäivä": "2019-08-15",
        |            "tyyppi": {
        |              "koodiarvo": "perusopetuksenvuosiluokka",
        |              "koodistoUri": "suorituksentyyppi",
        |              "koodistoVersio": 1
        |            },
        |            "osasuoritukset": []
        |          }
        |        ]
        |      }
        |    ]
        |  }
        |]
        |""".stripMargin)
    Assertions.assertTrue(result.isEmpty, "Ilman yläastetta ei pitäisi syntyä PerusopetuksenOppimaara-suoritusta")
  }

  @Test def testPerusopetuksenOppimaaraKotiopetusJaksollaEiLoppua(): Unit = {
    val result = getFirstSuoritusFromJson(
      """
        |[
        |  {
        |    "oppijaOid": "1.2.246.562.24.30563266636",
        |    "opiskeluoikeudet": [
        |      {
        |        "oppijaOid": "1.2.246.562.24.30563266636",
        |        "versionumero": 127,
        |        "aikaleima": "2024-09-12T15:12:40.365225",
        |        "oid": "1.2.246.562.15.50478693398",
        |        "oppilaitos": {
        |          "oid": "1.2.246.562.10.32727448402",
        |          "nimi": {
        |            "fi": "Hatsalan klassillinen koulu"
        |          }
        |        },
        |        "tila": {
        |          "opiskeluoikeusjaksot": [
        |            {
        |              "alku": "2021-06-02",
        |              "tila": {
        |                "koodiarvo": "valmistunut",
        |                "koodistoUri": "koskiopiskeluoikeudentila",
        |                "koodistoVersio": 1
        |              }
        |            }
        |          ]
        |        },
        |        "suoritukset": [
        |          {
        |            "tyyppi": {
        |              "koodiarvo": "perusopetuksenoppimaara",
        |              "koodistoUri": "suorituksentyyppi",
        |              "koodistoVersio": 1
        |            },
        |            "osasuoritukset": []
        |          },
        |          {
        |            "koulutusmoduuli": {
        |              "tunniste": {
        |                "koodiarvo": "9",
        |                "nimi": {
        |                  "fi": "9. vuosiluokka"
        |                },
        |                "koodistoUri": "perusopetuksenluokkaaste",
        |                "koodistoVersio": 1
        |              }
        |            },
        |            "luokka": "9A",
        |            "alkamispäivä": "2022-08-02",
        |            "tyyppi": {
        |              "koodiarvo": "perusopetuksenvuosiluokka",
        |              "koodistoUri": "suorituksentyyppi",
        |              "koodistoVersio": 1
        |            },
        |            "osasuoritukset": []
        |          }
        |        ],
        |        "lisätiedot": {
        |          "erityisenTuenPäätökset": [
        |            {
        |              "opiskeleeToimintaAlueittain": true
        |            }
        |          ],
        |          "kotiopetusjaksot": [
        |            {
        |              "alku": "2021-08-24"
        |            }
        |          ],
        |          "vuosiluokkiinSitoutumatonOpetus": false
        |        }
        |      }
        |    ]
        |  }
        |]
        |""".stripMargin)
    Assertions.assertTrue(result.isEmpty, "Kotiopetuslaiselle ei pitäisi syntyä PerusopetuksenOppimaara-suoritusta")
  }

  @Test def testPerusopetuksenOppimaaraKotiopetusEiYsiluokkaa(): Unit = {
    val result = getFirstSuoritusFromJson(
      """
        |[
        |  {
        |    "oppijaOid": "1.2.246.562.24.30563266636",
        |    "opiskeluoikeudet": [
        |      {
        |        "oppijaOid": "1.2.246.562.24.30563266636",
        |        "versionumero": 127,
        |        "aikaleima": "2024-09-12T15:12:40.365225",
        |        "oid": "1.2.246.562.15.50478693398",
        |        "oppilaitos": {
        |          "oid": "1.2.246.562.10.32727448402",
        |          "nimi": {
        |            "fi": "Hatsalan klassillinen koulu"
        |          }
        |        },
        |        "tila": {
        |          "opiskeluoikeusjaksot": [
        |            {
        |              "alku": "2021-06-02",
        |              "tila": {
        |                "koodiarvo": "valmistunut",
        |                "koodistoUri": "koskiopiskeluoikeudentila",
        |                "koodistoVersio": 1
        |              }
        |            }
        |          ]
        |        },
        |        "suoritukset": [
        |          {
        |            "tyyppi": {
        |              "koodiarvo": "perusopetuksenoppimaara",
        |              "koodistoUri": "suorituksentyyppi",
        |              "koodistoVersio": 1
        |            },
        |            "osasuoritukset": []
        |          },
        |          {
        |            "koulutusmoduuli": {
        |              "tunniste": {
        |                "koodiarvo": "7",
        |                "nimi": {
        |                  "fi": "7. vuosiluokka"
        |                },
        |                "koodistoUri": "perusopetuksenluokkaaste",
        |                "koodistoVersio": 1
        |              }
        |            },
        |            "luokka": "7A",
        |            "alkamispäivä": "2021-08-02",
        |            "tyyppi": {
        |              "koodiarvo": "perusopetuksenvuosiluokka",
        |              "koodistoUri": "suorituksentyyppi",
        |              "koodistoVersio": 1
        |            },
        |            "osasuoritukset": []
        |          }
        |        ],
        |        "lisätiedot": {
        |          "erityisenTuenPäätökset": [
        |            {
        |              "opiskeleeToimintaAlueittain": true
        |            }
        |          ],
        |          "kotiopetusjaksot": [
        |            {
        |              "alku": "2021-08-24"
        |            }
        |          ],
        |          "vuosiluokkiinSitoutumatonOpetus": false
        |        }
        |      }
        |    ]
        |  }
        |]
        |""".stripMargin)
    Assertions.assertTrue(result.isEmpty, "Kotiopetuslaiselle ei pitäisi syntyä PerusopetuksenOppimaara-suoritusta")
  }

  @Test def testPerusopetuksenOppimaaraKotiopetusValmisErityinenTutkinto(): Unit = {
    val oppimaara = getFirstSuoritusFromJson(
      """
        |[
        |  {
        |    "oppijaOid": "1.2.246.562.24.30563266636",
        |    "opiskeluoikeudet": [
        |      {
        |        "oppijaOid": "1.2.246.562.24.30563266636",
        |        "versionumero": 127,
        |        "aikaleima": "2024-09-12T15:12:40.365225",
        |        "oid": "1.2.246.562.15.50478693398",
        |        "oppilaitos": {
        |          "oid": "1.2.246.562.10.32727448402",
        |          "nimi": {
        |            "fi": "Hatsalan klassillinen koulu"
        |          }
        |        },
        |        "tila": {
        |          "opiskeluoikeusjaksot": [
        |            {
        |              "alku": "2023-06-02",
        |              "tila": {
        |                "koodiarvo": "valmistunut",
        |                "koodistoUri": "koskiopiskeluoikeudentila",
        |                "koodistoVersio": 1
        |              }
        |            }
        |          ]
        |        },
        |        "suoritukset": [
        |          {
        |            "tyyppi": {
        |              "koodiarvo": "perusopetuksenoppimaara",
        |              "koodistoUri": "suorituksentyyppi",
        |              "koodistoVersio": 1
        |            },
        |            "suoritustapa": {
        |              "koodiarvo": "erityinentutkinto",
        |              "koodistoUri": "perusopetuksensuoritustapa",
        |              "koodistoVersio": 1
        |            },
        |            "vahvistus": {
        |              "päivä": "2023-06-01"
        |            },
        |            "osasuoritukset": []
        |          }
        |        ],
        |        "lisätiedot": {
        |          "kotiopetusjaksot": [
        |            {
        |              "alku": "2021-08-24"
        |            }
        |          ]
        |        }
        |      }
        |    ]
        |  }
        |]
        |""".stripMargin).map(_.asInstanceOf[PerusopetuksenOppimaara])

    Assertions.assertTrue(oppimaara.isDefined, "Kotiopetuslaiselle erityisen tutkinnon suorittaneelle pitäisi syntyä PerusopetuksenOppimaara-suoritus")
    Assertions.assertEquals(SuoritusTila.VALMIS, oppimaara.get.supaTila)
  }

  @Test def testPerusopetuksenOppimaaraKotiopetusKeskenErityinenTutkintoHylataan(): Unit = {
    val result = getFirstSuoritusFromJson(
      """
        |[
        |  {
        |    "oppijaOid": "1.2.246.562.24.30563266636",
        |    "opiskeluoikeudet": [
        |      {
        |        "oppijaOid": "1.2.246.562.24.30563266636",
        |        "versionumero": 127,
        |        "aikaleima": "2024-09-12T15:12:40.365225",
        |        "oid": "1.2.246.562.15.50478693398",
        |        "oppilaitos": {
        |          "oid": "1.2.246.562.10.32727448402",
        |          "nimi": {
        |            "fi": "Hatsalan klassillinen koulu"
        |          }
        |        },
        |        "tila": {
        |          "opiskeluoikeusjaksot": [
        |            {
        |              "alku": "2022-08-02",
        |              "tila": {
        |                "koodiarvo": "lasna",
        |                "koodistoUri": "koskiopiskeluoikeudentila",
        |                "koodistoVersio": 1
        |              }
        |            }
        |          ]
        |        },
        |        "suoritukset": [
        |          {
        |            "tyyppi": {
        |              "koodiarvo": "perusopetuksenoppimaara",
        |              "koodistoUri": "suorituksentyyppi",
        |              "koodistoVersio": 1
        |            },
        |            "suoritustapa": {
        |              "koodiarvo": "erityinentutkinto",
        |              "koodistoUri": "perusopetuksensuoritustapa",
        |              "koodistoVersio": 1
        |            },
        |            "osasuoritukset": []
        |          }
        |        ],
        |        "lisätiedot": {
        |          "kotiopetusjaksot": [
        |            {
        |              "alku": "2021-08-24"
        |            }
        |          ]
        |        }
        |      }
        |    ]
        |  }
        |]
        |""".stripMargin)
    Assertions.assertTrue(result.isEmpty, "Kesken olevaa erityistä tutkintoa kotiopetuslaiselle ei pitäisi tuoda SUPAan")
  }

  @Test def testPerusopetuksenOppimaaraYsiluokkaIlmanVahvistusta(): Unit = {
    val oppimaara = getFirstSuoritusFromJson(
      """
        |[
        |  {
        |    "oppijaOid": "1.2.246.562.24.30563266636",
        |    "opiskeluoikeudet": [
        |      {
        |        "oppijaOid": "1.2.246.562.24.30563266636",
        |        "versionumero": 127,
        |        "aikaleima": "2024-09-12T15:12:40.365225",
        |        "oid": "1.2.246.562.15.50478693398",
        |        "oppilaitos": {
        |          "oid": "1.2.246.562.10.32727448402",
        |          "nimi": {
        |            "fi": "Hatsalan klassillinen koulu"
        |          }
        |        },
        |        "tila": {
        |          "opiskeluoikeusjaksot": [
        |            {
        |              "alku": "2023-06-02",
        |              "tila": {
        |                "koodiarvo": "valmistunut",
        |                "koodistoUri": "koskiopiskeluoikeudentila",
        |                "koodistoVersio": 1
        |              }
        |            }
        |          ]
        |        },
        |        "suoritukset": [
        |          {
        |            "tyyppi": {
        |              "koodiarvo": "perusopetuksenoppimaara",
        |              "koodistoUri": "suorituksentyyppi",
        |              "koodistoVersio": 1
        |            },
        |            "osasuoritukset": []
        |          },
        |          {
        |            "koulutusmoduuli": {
        |              "tunniste": {
        |                "koodiarvo": "9",
        |                "nimi": {
        |                  "fi": "9. vuosiluokka"
        |                },
        |                "koodistoUri": "perusopetuksenluokkaaste",
        |                "koodistoVersio": 1
        |              }
        |            },
        |            "luokka": "9A",
        |            "alkamispäivä": "2022-08-02",
        |            "tyyppi": {
        |              "koodiarvo": "perusopetuksenvuosiluokka",
        |              "koodistoUri": "suorituksentyyppi",
        |              "koodistoVersio": 1
        |            },
        |            "osasuoritukset": []
        |          }
        |        ]
        |      }
        |    ]
        |  }
        |]
        |""".stripMargin).map(_.asInstanceOf[PerusopetuksenOppimaara])

    Assertions.assertTrue(oppimaara.isDefined)
    Assertions.assertEquals(SuoritusTila.KESKEN, oppimaara.get.supaTila, "Ilman yhdeksännen luokan vahvistusta supaTila pitää olla KESKEN vaikka oppimäärän opiskeluoikeus olisi valmistunut")
  }

  @Test def testPerusopetuksenOppimaaraYsiluokkaVahvistettu(): Unit = {
    val oppimaara = getFirstSuoritusFromJson(
      """
        |[
        |  {
        |    "oppijaOid": "1.2.246.562.24.30563266636",
        |    "opiskeluoikeudet": [
        |      {
        |        "oppijaOid": "1.2.246.562.24.30563266636",
        |        "versionumero": 127,
        |        "aikaleima": "2024-09-12T15:12:40.365225",
        |        "oid": "1.2.246.562.15.50478693398",
        |        "oppilaitos": {
        |          "oid": "1.2.246.562.10.32727448402",
        |          "nimi": {
        |            "fi": "Hatsalan klassillinen koulu"
        |          }
        |        },
        |        "tila": {
        |          "opiskeluoikeusjaksot": [
        |            {
        |              "alku": "2023-06-02",
        |              "tila": {
        |                "koodiarvo": "valmistunut",
        |                "koodistoUri": "koskiopiskeluoikeudentila",
        |                "koodistoVersio": 1
        |              }
        |            }
        |          ]
        |        },
        |        "suoritukset": [
        |          {
        |            "tyyppi": {
        |              "koodiarvo": "perusopetuksenoppimaara",
        |              "koodistoUri": "suorituksentyyppi",
        |              "koodistoVersio": 1
        |            },
        |            "osasuoritukset": []
        |          },
        |          {
        |            "koulutusmoduuli": {
        |              "tunniste": {
        |                "koodiarvo": "9",
        |                "nimi": {
        |                  "fi": "9. vuosiluokka"
        |                },
        |                "koodistoUri": "perusopetuksenluokkaaste",
        |                "koodistoVersio": 1
        |              }
        |            },
        |            "luokka": "9A",
        |            "alkamispäivä": "2022-08-02",
        |            "vahvistus": {
        |              "päivä": "2023-06-01"
        |            },
        |            "tyyppi": {
        |              "koodiarvo": "perusopetuksenvuosiluokka",
        |              "koodistoUri": "suorituksentyyppi",
        |              "koodistoVersio": 1
        |            },
        |            "osasuoritukset": []
        |          }
        |        ]
        |      }
        |    ]
        |  }
        |]
        |""".stripMargin).map(_.asInstanceOf[PerusopetuksenOppimaara])

    Assertions.assertTrue(oppimaara.isDefined)
    Assertions.assertEquals(SuoritusTila.VALMIS, oppimaara.get.supaTila)
  }

  @Test def testPerusopetuksenOppimaaraEiKotiopetustaSeiskaluokka(): Unit = {
    val oppimaara = getFirstSuoritusFromJson(
      """
        |[
        |  {
        |    "oppijaOid": "1.2.246.562.24.30563266636",
        |    "opiskeluoikeudet": [
        |      {
        |        "oppijaOid": "1.2.246.562.24.30563266636",
        |        "versionumero": 127,
        |        "aikaleima": "2024-09-12T15:12:40.365225",
        |        "oid": "1.2.246.562.15.50478693398",
        |        "oppilaitos": {
        |          "oid": "1.2.246.562.10.32727448402",
        |          "nimi": {
        |            "fi": "Hatsalan klassillinen koulu"
        |          }
        |        },
        |        "tila": {
        |          "opiskeluoikeusjaksot": [
        |            {
        |              "alku": "2021-06-02",
        |              "tila": {
        |                "koodiarvo": "valmistunut",
        |                "koodistoUri": "koskiopiskeluoikeudentila",
        |                "koodistoVersio": 1
        |              }
        |            }
        |          ]
        |        },
        |        "suoritukset": [
        |          {
        |            "tyyppi": {
        |              "koodiarvo": "perusopetuksenoppimaara",
        |              "koodistoUri": "suorituksentyyppi",
        |              "koodistoVersio": 1
        |            },
        |            "osasuoritukset": []
        |          },
        |          {
        |            "koulutusmoduuli": {
        |              "tunniste": {
        |                "koodiarvo": "7",
        |                "nimi": {
        |                  "fi": "7. vuosiluokka"
        |                },
        |                "koodistoUri": "perusopetuksenluokkaaste",
        |                "koodistoVersio": 1
        |              }
        |            },
        |            "luokka": "7A",
        |            "alkamispäivä": "2021-08-02",
        |            "tyyppi": {
        |              "koodiarvo": "perusopetuksenvuosiluokka",
        |              "koodistoUri": "suorituksentyyppi",
        |              "koodistoVersio": 1
        |            },
        |            "osasuoritukset": []
        |          }
        |        ]
        |      }
        |    ]
        |  }
        |]
        |""".stripMargin).map(_.asInstanceOf[PerusopetuksenOppimaara])

    Assertions.assertTrue(oppimaara.isDefined)
    Assertions.assertEquals(Oppilaitos(Kielistetty(Some("Hatsalan klassillinen koulu"), None, None), "1.2.246.562.10.32727448402"), oppimaara.map(_.oppilaitos).get)
    Assertions.assertEquals(Some(LocalDate.parse("2021-06-02")), oppimaara.map(_.aloitusPaivamaara).get)
  }

  @Test def testNuortenPerusopetuksenOppiaineenOppimaara(): Unit =
    val oppimaara = getFirstSuoritusFromJson(
      """
        |[
        |  {
        |    "oppijaOid": "1.2.246.562.24.21583363224",
        |    "opiskeluoikeudet": [
        |      {
        |        "oppijaOid": "1.2.246.562.24.21583363224",
        |        "versionumero": 127,
        |        "aikaleima": "2024-09-12T15:12:40.365225",
        |        "oid": "1.2.246.562.15.50478693398",
        |        "tila": {
        |          "opiskeluoikeusjaksot": [
        |            {
        |              "alku": "2022-05-01",
        |              "tila": {
        |                "koodiarvo": "lasna"
        |              }
        |            }
        |          ]
        |        },
        |        "oppilaitos": {
        |          "oid": "1.2.246.562.10.42923230215",
        |          "nimi": {
        |            "fi": "oppilaitos"
        |          }
        |        },
        |        "suoritukset": [
        |          {
        |            "koulutusmoduuli": {
        |              "tunniste": {
        |                "koodiarvo": "MA",
        |                "nimi": {
        |                  "fi": "Matematiikka"
        |                },
        |                "koodistoUri": "koskioppiaineetyleissivistava",
        |                "koodistoVersio": 1
        |              }
        |            },
        |            "arviointi": [
        |              {
        |                "arvosana": {
        |                  "koodiarvo": "8",
        |                  "koodistoUri": "arviointiasteikkoyleissivistava",
        |                  "koodistoVersio": 1
        |                }
        |              }
        |            ],
        |            "vahvistus": {
        |              "päivä": "2022-05-18"
        |            },
        |            "suorituskieli": {
        |              "koodiarvo": "FI",
        |              "koodistoUri": "kieli",
        |              "koodistoVersio": 1
        |            },
        |            "tyyppi": {
        |              "koodiarvo": "nuortenperusopetuksenoppiaineenoppimaara",
        |              "koodistoUri": "suorituksentyyppi",
        |              "koodistoVersio": 1
        |            }
        |          }
        |        ]
        |      }
        |    ]
        |  }
        |]
        |""".stripMargin).get.asInstanceOf[PerusopetuksenOppimaaranOppiaineidenSuoritus]

    Assertions.assertNotNull(oppimaara.tunniste)
    Assertions.assertTrue(oppimaara.versioTunniste.isEmpty)
    Assertions.assertEquals(Oppilaitos(Kielistetty(Some("oppilaitos"), None, None), "1.2.246.562.10.42923230215"), oppimaara.oppilaitos)
    Assertions.assertEquals(Kielistetty(Some("Matematiikka"), None, None), oppimaara.aineet.head.nimi)
    Assertions.assertEquals(Koodi("MA", "koskioppiaineetyleissivistava", Some(1)), oppimaara.aineet.head.koodi)
    Assertions.assertEquals(Koodi("8", "arviointiasteikkoyleissivistava", Some(1)), oppimaara.aineet.head.arvosana)
    Assertions.assertEquals(Some(LocalDate.parse("2022-05-01")), oppimaara.aloitusPaivamaara)
    Assertions.assertEquals(Some(LocalDate.parse("2022-05-18")), oppimaara.vahvistusPaivamaara)
    Assertions.assertEquals(Koodi("FI", "kieli", Some(1)), oppimaara.suoritusKieli)

  @Test def testAikuistenPerusopetuksenOpiskeluoikeudet(): Unit =
    val opiskeluoikeus = getFirstOpiskeluoikeusFromJson("""
        |[
        |  {
        |    "oppijaOid": "1.2.246.562.24.30563266636",
        |    "opiskeluoikeudet": [
        |      {
        |        "oppijaOid": "1.2.246.562.24.30563266636",
        |        "tyyppi": {
        |          "koodiarvo": "aikuistenperusopetus",
        |          "koodistoUri": "opiskeluoikeudentyyppi",
        |          "koodistoVersio": 1
        |        },
        |        "versionumero": 127,
        |        "aikaleima": "2024-09-12T15:12:40.365225",
        |        "oid": "1.2.246.562.15.50478693398",
        |        "oppilaitos": {
        |          "oid": "1.2.246.562.10.42923230215"
        |        },
        |        "tila": {
        |          "opiskeluoikeusjaksot": [
        |            {
        |              "alku": "2021-04-16",
        |              "tila": {
        |                "koodiarvo": "lasna",
        |                "koodistoUri": "koskiopiskeluoikeudentila",
        |                "koodistoVersio": 1,
        |                "nimi": {}
        |              }
        |            },
        |            {
        |              "alku": "2022-04-16",
        |              "tila": {
        |                "koodiarvo": "valmistunut",
        |                "koodistoUri": "koskiopiskeluoikeudentila",
        |                "koodistoVersio": 1,
        |                "nimi": {}
        |              }
        |            }
        |          ]
        |        },
        |        "suoritukset": [
        |        ]
        |      }
        |    ]
        |  }
        |]
        |""".stripMargin).get.asInstanceOf[PerusopetuksenOpiskeluoikeus]

    Assertions.assertNotNull(opiskeluoikeus.tunniste)
    Assertions.assertEquals(Some("1.2.246.562.15.50478693398"), opiskeluoikeus.oid)
    Assertions.assertEquals("1.2.246.562.10.42923230215", opiskeluoikeus.oppilaitosOid)
    Assertions.assertEquals(SuoritusTila.VALMIS, opiskeluoikeus.tila)
    Assertions.assertEquals(None, opiskeluoikeus.lisatiedot)

  @Test def testAikuistenPerusopetuksenOppimaarat(): Unit =
    val oppimaara = getFirstSuoritusFromJson("""
        |[
        |  {
        |    "oppijaOid": "1.2.246.562.24.30563266636",
        |    "opiskeluoikeudet": [
        |      {
        |        "oppijaOid": "1.2.246.562.24.30563266636",
        |        "versionumero": 127,
        |        "aikaleima": "2024-09-12T15:12:40.365225",
        |        "oid": "1.2.246.562.15.50478693398",
        |        "oppilaitos": {
        |          "oid": "1.2.246.562.10.32727448402",
        |          "nimi": {
        |            "fi": "Hatsalan klassillinen koulu"
        |          }
        |        },
        |        "tila": {
        |          "opiskeluoikeusjaksot": [
        |            {
        |              "alku": "2024-06-01",
        |              "tila": {
        |                "koodiarvo": "valmistunut",
        |                "koodistoUri": "koskiopiskeluoikeudentila",
        |                "koodistoVersio": 1
        |              }
        |            }
        |          ]
        |        },
        |        "suoritukset": [
        |          {
        |            "tyyppi": {
        |              "koodiarvo": "aikuistenperusopetuksenoppimaara",
        |              "koodistoUri": "suorituksentyyppi",
        |              "koodistoVersio": 1
        |            },
        |            "vahvistus": {
        |              "päivä": "2022-04-16"
        |            },
        |            "suorituskieli": {
        |              "koodiarvo": "FI",
        |              "koodistoUri": "kieli",
        |              "koodistoVersio": 1
        |            }
        |          }
        |        ]
        |      }
        |    ]
        |  }
        |]
        |""".stripMargin).get.asInstanceOf[PerusopetuksenOppimaara]

    Assertions.assertEquals(Oppilaitos(Kielistetty(Some("Hatsalan klassillinen koulu"), None, None), "1.2.246.562.10.32727448402"), oppimaara.oppilaitos)
    Assertions.assertEquals(Koodi("valmistunut", "koskiopiskeluoikeudentila", Some(1)), oppimaara.koskiTila)
    Assertions.assertEquals(Some(LocalDate.parse("2024-06-01")), oppimaara.aloitusPaivamaara)
    Assertions.assertEquals(Some(LocalDate.parse("2022-04-16")), oppimaara.vahvistusPaivamaara)
    Assertions.assertEquals(Koodi("FI", "kieli", Some(1)), oppimaara.suoritusKieli)

  @Test def testAikuistenPerusopetuksenLahtokoulullaEiArvosanaPuuttuuVipua(): Unit =
    val oppimaara = getFirstSuoritusFromJson("""
        |[
        |  {
        |    "oppijaOid": "1.2.246.562.24.30563266636",
        |    "opiskeluoikeudet": [
        |      {
        |        "oppijaOid": "1.2.246.562.24.30563266636",
        |        "versionumero": 127,
        |        "aikaleima": "2024-09-12T15:12:40.365225",
        |        "oid": "1.2.246.562.15.50478693398",
        |        "oppilaitos": {
        |          "oid": "1.2.246.562.10.32727448402",
        |          "nimi": { "fi": "Hatsalan klassillinen koulu" }
        |        },
        |        "tila": {
        |          "opiskeluoikeusjaksot": [
        |            {
        |              "alku": "2023-08-15",
        |              "tila": {
        |                "koodiarvo": "lasna",
        |                "koodistoUri": "koskiopiskeluoikeudentila",
        |                "koodistoVersio": 1
        |              }
        |            },
        |            {
        |              "alku": "2024-06-01",
        |              "tila": {
        |                "koodiarvo": "valmistunut",
        |                "koodistoUri": "koskiopiskeluoikeudentila",
        |                "koodistoVersio": 1
        |              }
        |            }
        |          ]
        |        },
        |        "suoritukset": [
        |          {
        |            "tyyppi": {
        |              "koodiarvo": "aikuistenperusopetuksenoppimaara",
        |              "koodistoUri": "suorituksentyyppi",
        |              "koodistoVersio": 1
        |            },
        |            "vahvistus": { "päivä": "2024-06-01" },
        |            "suorituskieli": {
        |              "koodiarvo": "FI",
        |              "koodistoUri": "kieli",
        |              "koodistoVersio": 1
        |            }
        |          }
        |        ]
        |      }
        |    ]
        |  }
        |]
        |""".stripMargin).get.asInstanceOf[PerusopetuksenOppimaara]

    // arvosanaPuuttuu-vipu on tehty opojen ohjausnäkymää varten ja koskee vain ysejä,
    // joten aikuisten oppimäärän lähtökoulun arvon on aina oltava None.
    Assertions.assertTrue(oppimaara.lahtokoulut.nonEmpty, "Testi edellyttää että aikuisten oppimäärälle muodostuu lähtökoulu")
    Assertions.assertTrue(oppimaara.lahtokoulut.forall(_.arvosanaPuuttuu.isEmpty))

  @Test def testPerusopetukseenvalmistavaopetus(): Unit =
    val opetus = getFirstSuoritusFromJson("""
        |[
        |  {
        |    "oppijaOid": "1.2.246.562.24.30563266636",
        |    "opiskeluoikeudet": [
        |      {
        |        "oppijaOid": "1.2.246.562.24.30563266636",
        |        "versionumero": 127,
        |        "aikaleima": "2024-09-12T15:12:40.365225",
        |        "oid": "1.2.246.562.15.50478693398",
        |        "oppilaitos": {
        |          "oid": "1.2.246.562.10.32727448402",
        |          "nimi": {
        |            "fi": "Hatsalan klassillinen koulu"
        |          }
        |        },
        |        "tila": {
        |          "opiskeluoikeusjaksot": [
        |            {
        |              "alku": "2023-06-01",
        |              "tila": {
        |                "koodiarvo": "lasna",
        |                "koodistoUri": "koskiopiskeluoikeudentila",
        |                "koodistoVersio": 1
        |              }
        |            }
        |          ]
        |        },
        |        "suoritukset": [
        |          {
        |            "tyyppi": {
        |              "koodiarvo": "perusopetukseenvalmistavaopetus",
        |              "koodistoUri": "suorituksentyyppi",
        |              "koodistoVersio": 1
        |            },
        |            "vahvistus": {
        |              "päivä": "2024-04-16"
        |            }
        |          }
        |        ]
        |      }
        |    ]
        |  }
        |]
        |""".stripMargin).get.asInstanceOf[PerusopetukseenValmistavaOpetus]

    Assertions.assertEquals(List(Lahtokoulu(LocalDate.parse("2023-06-01"), Some(LocalDate.parse("2024-04-16")), "1.2.246.562.10.32727448402", Some(2024), PERUSOPETUKSEEN_VALMISTAVA_OPETUS.defaultLuokka.get, SuoritusTila.VALMIS, None, PERUSOPETUKSEEN_VALMISTAVA_OPETUS)), opetus.lahtokoulut)

  @Test def testTuvaOpiskeluoikeus(): Unit =
    val opiskeluoikeus = getFirstOpiskeluoikeusFromJson(
      """
        |[
        |  {
        |    "oppijaOid": "1.2.246.562.24.21583363224",
        |    "opiskeluoikeudet": [
        |      {
        |        "oppijaOid": "1.2.246.562.24.21583363224",
        |        "tyyppi": {
        |          "koodiarvo": "tuva",
        |          "koodistoUri": "opiskeluoikeudentyyppi",
        |          "koodistoVersio": 1
        |        },
        |        "versionumero": 127,
        |        "aikaleima": "2024-09-12T15:12:40.365225",
        |        "oid": "1.2.246.562.15.30994048939",
        |        "oppilaitos": {
        |          "oid": "1.2.246.562.10.41945921983"
        |        },
        |        "tila": {
        |          "opiskeluoikeusjaksot": [
        |            {
        |              "alku": "2025-04-16",
        |              "tila": {
        |                "koodiarvo": "valmistunut",
        |                "koodistoUri": "koskiopiskeluoikeudentila",
        |                "koodistoVersio": 1,
        |                "nimi": {}
        |              }
        |            }
        |          ]
        |        },
        |        "suoritukset": []
        |      }
        |    ]
        |  }
        |]
        |""".stripMargin).get.asInstanceOf[GeneerinenOpiskeluoikeus]

    Assertions.assertNotNull(opiskeluoikeus.tunniste)
    Assertions.assertEquals(Koodi("tuva", "opiskeluoikeudentyyppi", Some(1)), opiskeluoikeus.tyyppi)
    Assertions.assertEquals("1.2.246.562.15.30994048939", opiskeluoikeus.oid)
    Assertions.assertEquals(Some(KoskiOpiskeluoikeusTila(List(KoskiOpiskeluoikeusJakso(LocalDate.parse("2025-04-16"), KoskiKoodi("valmistunut", "koskiopiskeluoikeudentila", Some(1), Kielistetty(None, None, None), None))))), opiskeluoikeus.tila)
    Assertions.assertEquals("1.2.246.562.10.41945921983", opiskeluoikeus.oppilaitosOid)

  @Test def testTuvaSuoritus(): Unit =
    val tuva = getFirstSuoritusFromJson(
      """
        |[
        |  {
        |    "oppijaOid": "1.2.246.562.24.21583363224",
        |    "opiskeluoikeudet": [
        |      {
        |        "oppijaOid": "1.2.246.562.24.21583363224",
        |        "versionumero": 127,
        |        "aikaleima": "2024-09-12T15:12:40.365225",
        |        "oid": "1.2.246.562.15.50478693398",
        |        "oppilaitos": {
        |          "oid": "1.2.246.562.10.41945921983",
        |          "nimi": {
        |            "fi": "Stadin ammattiopisto"
        |          }
        |        },
        |        "tila": {
        |          "opiskeluoikeusjaksot": [
        |            {
        |              "alku": "2022-08-01",
        |              "tila": {
        |                "koodiarvo": "lasna",
        |                "koodistoUri": "koskiopiskeluoikeudentila",
        |                "koodistoVersio": 1
        |              }
        |            }
        |          ]
        |        },
        |        "suoritukset": [
        |          {
        |            "tyyppi": {
        |              "koodiarvo": "tuvakoulutuksensuoritus",
        |              "koodistoUri": "suorituksentyyppi",
        |              "koodistoVersio": 1
        |            },
        |            "vahvistus": {
        |              "päivä": "2023-04-16"
        |            },
        |            "koulutusmoduuli": {
        |              "tunniste": {
        |                "koodiarvo": "999908",
        |                "nimi": {
        |                  "fi": "Tutkintokoulutukseen valmentava koulutuksen suoritus"
        |                },
        |                "koodistoUri": "koulutus",
        |                "koodistoVersio": 12
        |              },
        |              "laajuus": {
        |                "arvo": 30.0,
        |                "yksikkö": {
        |                  "koodiarvo": "8",
        |                  "nimi": {
        |                    "fi": "viikkoa"
        |                  },
        |                  "koodistoUri": "opintojenlaajuusyksikko",
        |                  "koodistoVersio": 1
        |                }
        |              }
        |            }
        |          }
        |        ]
        |      }
        |    ]
        |  }
        |]
        |""".stripMargin).get.asInstanceOf[Tuva]

    Assertions.assertNotNull(tuva.tunniste)
    Assertions.assertEquals(Some("Tutkintokoulutukseen valmentava koulutuksen suoritus"), tuva.nimi.fi)
    Assertions.assertEquals(Some("Stadin ammattiopisto"), tuva.oppilaitos.nimi.fi)
    Assertions.assertEquals(Koodi("999908", "koulutus", Some(12)), tuva.koodi)
    Assertions.assertEquals(Koodi("valmistunut", "koskiopiskeluoikeudentila", Some(1)), tuva.koskiTila)
    Assertions.assertEquals(LocalDate.parse("2022-08-01"), tuva.aloitusPaivamaara)
    Assertions.assertEquals(Some(LocalDate.parse("2023-04-16")), tuva.vahvistusPaivamaara)
    Assertions.assertEquals(None, tuva.hyvaksyttyLaajuus)
    Assertions.assertEquals(List(Lahtokoulu(LocalDate.parse("2022-08-01"), Some(LocalDate.parse("2023-04-16")), "1.2.246.562.10.41945921983", Some(2023), TUVA.defaultLuokka.get, VALMIS, None, TUVA)), tuva.lahtokoulut)

  @Test def testVapaaSivistysTyoOpiskeluoikeus(): Unit =
    val opiskeluoikeus = getFirstOpiskeluoikeusFromJson(
      """
        |[
        |  {
        |    "oppijaOid": "1.2.246.562.24.75291104630",
        |    "opiskeluoikeudet": [
        |      {
        |        "oppijaOid": "1.2.246.562.24.75291104630",
        |        "tyyppi": {
        |          "koodiarvo": "vapaansivistystyonkoulutus",
        |          "koodistoUri": "opiskeluoikeudentyyppi",
        |          "koodistoVersio": 1
        |        },
        |        "versionumero": 127,
        |        "aikaleima": "2024-09-12T15:12:40.365225",
        |        "oid": "1.2.246.562.15.87456579967",
        |        "oppilaitos": {
        |          "oid": "1.2.246.562.10.63029756333"
        |        },
        |        "tila": {
        |          "opiskeluoikeusjaksot": [
        |            {
        |              "alku": "2024-05-25",
        |              "tila": {
        |                "koodiarvo": "valmistunut",
        |                "koodistoUri": "koskiopiskeluoikeudentila",
        |                "koodistoVersio": 1,
        |                "nimi": {}
        |              }
        |            }
        |          ]
        |        },
        |        "suoritukset": []
        |      }
        |    ]
        |  }
        |]
        |""".stripMargin).get.asInstanceOf[GeneerinenOpiskeluoikeus]

    Assertions.assertNotNull(opiskeluoikeus.tunniste)
    Assertions.assertEquals(Koodi("vapaansivistystyonkoulutus", "opiskeluoikeudentyyppi", Some(1)), opiskeluoikeus.tyyppi)
    Assertions.assertEquals("1.2.246.562.15.87456579967", opiskeluoikeus.oid)
    Assertions.assertEquals(Some(KoskiOpiskeluoikeusTila(List(KoskiOpiskeluoikeusJakso(LocalDate.parse("2024-05-25"), KoskiKoodi("valmistunut", "koskiopiskeluoikeudentila", Some(1), Kielistetty(None, None, None), None))))), opiskeluoikeus.tila)
    Assertions.assertEquals("1.2.246.562.10.63029756333", opiskeluoikeus.oppilaitosOid)

  @Test def testVapaaSivistysTyoSuoritus(): Unit =
    val vst = getFirstSuoritusFromJson(
      """
        |[
        |  {
        |    "oppijaOid": "1.2.246.562.24.75291104630",
        |    "opiskeluoikeudet": [
        |      {
        |        "oppijaOid": "1.2.246.562.24.75291104630",
        |        "versionumero": 127,
        |        "aikaleima": "2024-09-12T15:12:40.365225",
        |        "oid": "1.2.246.562.15.50478693398",
        |        "oppilaitos": {
        |          "oid": "1.2.246.562.10.63029756333",
        |          "nimi": {
        |            "fi": "Lahden kansanopisto"
        |          }
        |        },
        |        "tila": {
        |          "opiskeluoikeusjaksot": [
        |            {
        |              "alku": "2024-05-01",
        |              "tila": {
        |                "koodiarvo": "lasna",
        |                "koodistoUri": "koskiopiskeluoikeudentila",
        |                "koodistoVersio": 1
        |              }
        |            },
        |            {
        |              "alku": "2025-05-25",
        |              "tila": {
        |                "koodiarvo": "valmistunut",
        |                "koodistoUri": "koskiopiskeluoikeudentila",
        |                "koodistoVersio": 1
        |              }
        |            }
        |          ]
        |        },
        |        "suoritukset": [
        |          {
        |            "tyyppi": {
        |              "koodiarvo": "vstoppivelvollisillesuunnattukoulutus",
        |              "koodistoUri": "suorituksentyyppi",
        |              "koodistoVersio": 1
        |            },
        |            "vahvistus": {
        |              "päivä": "2025-04-16"
        |            },
        |            "koulutusmoduuli": {
        |              "tunniste": {
        |                "koodiarvo": "999909",
        |                "nimi": {
        |                  "fi": "Kansanopistojen vapaan sivistystyön koulutus oppivelvollisille"
        |                },
        |                "koodistoUri": "koulutus",
        |                "koodistoVersio": 12
        |              }
        |            },
        |            "suorituskieli": {
        |              "koodiarvo": "FI",
        |              "koodistoUri": "kieli",
        |              "koodistoVersio": 1
        |            },
        |            "osasuoritukset": [
        |              {
        |                "tyyppi": {
        |                  "koodiarvo": "vstosaamiskokonaisuus",
        |                  "nimi": {
        |                    "fi": "Oppivelvollisille suunnattu vapaan sivistystyön osaamiskokonaisuus",
        |                    "sv": "Kompetenshelhet inom fritt bildningsarbete som riktar sig till läropliktiga",
        |                    "en": "Oppivelvollisille suunnattu vapaan sivistystyön osaamiskokonaisuus"
        |                  },
        |                  "koodistoUri": "suorituksentyyppi",
        |                  "koodistoVersio": 1
        |                },
        |                "arviointi": [
        |                  {
        |                    "arvosana": {
        |                      "koodiarvo": "Hylätty",
        |                      "nimi": {
        |                        "fi": "Hylätty"
        |                      },
        |                      "koodistoUri": "arviointiasteikkovstoppivelvollisille",
        |                      "koodistoVersio": 1
        |                    },
        |                    "päivä": "2024-11-20",
        |                    "hyväksytty": false
        |                  },
        |                  {
        |                    "arvosana": {
        |                      "koodiarvo": "Hyväksytty",
        |                      "nimi": {
        |                        "fi": "Hyväksytty"
        |                      },
        |                      "koodistoUri": "arviointiasteikkovstoppivelvollisille",
        |                      "koodistoVersio": 1
        |                    },
        |                    "päivä": "2024-12-10",
        |                    "hyväksytty": true
        |                  }
        |                ],
        |                "koulutusmoduuli": {
        |                  "laajuus": {
        |                    "arvo": 4.5,
        |                    "yksikkö": {
        |                      "koodiarvo": "2",
        |                      "nimi": {
        |                        "fi": "opintopistettä"
        |                      },
        |                      "lyhytNimi": {
        |                        "fi": "op"
        |                      },
        |                      "koodistoUri": "opintojenlaajuusyksikko",
        |                      "koodistoVersio": 1
        |                    }
        |                  }
        |                }
        |              }
        |            ]
        |          }
        |        ]
        |      }
        |    ]
        |  }
        |]
        |""".stripMargin).get.asInstanceOf[VapaaSivistystyo]

    Assertions.assertNotNull(vst.tunniste)
    Assertions.assertEquals(Some("Kansanopistojen vapaan sivistystyön koulutus oppivelvollisille"), vst.nimi.fi)
    Assertions.assertEquals(Some("Lahden kansanopisto"), vst.oppilaitos.nimi.fi)
    Assertions.assertEquals(Koodi("999909", "koulutus", Some(12)), vst.koodi)
    Assertions.assertEquals(Koodi("valmistunut", "koskiopiskeluoikeudentila", Some(1)), vst.koskiTila)
    Assertions.assertEquals(LocalDate.parse("2024-05-01"), vst.aloitusPaivamaara)
    Assertions.assertEquals(Some(LocalDate.parse("2025-04-16")), vst.vahvistusPaivamaara)
    Assertions.assertEquals(
      Some(Laajuus(4.5, Koodi("2", "opintojenlaajuusyksikko", Some(1)),
      Some(Kielistetty(Some("opintopistettä"), None, None)), Some(Kielistetty(Some("op"), None, None)))), vst.hyvaksyttyLaajuus)
    // Laajuus kertyy hyväksytyn arvioinnin päivänä, ei suorituksen vahvistuspäivänä eikä hylätyn arvioinnin päivänä
    Assertions.assertEquals(List(LisapistekoulutuksenOsasuoritus(4.5, Some(LocalDate.parse("2024-12-10")))), vst.kerryttavatOsasuoritukset)
    Assertions.assertEquals(Some(BigDecimal(4.5)), vst.kaikkienOsasuoritustenLaajuus.map(_.arvo))
    Assertions.assertEquals(Koodi("FI", "kieli", Some(1)), vst.suoritusKieli)
    Assertions.assertEquals(List(Lahtokoulu(LocalDate.parse("2024-05-01"), Some(LocalDate.parse("2025-04-16")), "1.2.246.562.10.63029756333", Some(2025), VAPAA_SIVISTYSTYO.defaultLuokka.get, VALMIS, None, VAPAA_SIVISTYSTYO)), vst.lahtokoulut)

  @Test def testMitatoituOpiskeluoikeusPalautetaanPoistettunaOpiskeluoikeutena(): Unit =
    val opiskeluoikeus = getFirstOpiskeluoikeusFromJson(
      """
        |[
        |  {
        |    "oppijaOid": "1.2.246.562.24.75291104630",
        |    "opiskeluoikeudet": [
        |      {
        |        "oppijaOid": "1.2.246.562.24.75291104630",
        |        "tyyppi": {
        |          "koodiarvo": "vapaansivistystyonkoulutus",
        |          "koodistoUri": "opiskeluoikeudentyyppi",
        |          "koodistoVersio": 1
        |        },
        |        "versionumero": 127,
        |        "aikaleima": "2024-09-12T15:12:40.365225",
        |        "oid": "1.2.246.562.15.87456579967",
        |        "oppilaitos": {
        |          "oid": "1.2.246.562.10.63029756333"
        |        },
        |        "tila": {
        |          "opiskeluoikeusjaksot": [
        |            {
        |              "alku": "2024-05-25",
        |              "tila": {
        |                "koodiarvo": "mitatoity",
        |                "koodistoUri": "koskiopiskeluoikeudentila",
        |                "koodistoVersio": 1,
        |                "nimi": {}
        |              }
        |            }
        |          ]
        |        },
        |        "suoritukset": []
        |      }
        |    ]
        |  }
        |]
        |""".stripMargin).get.asInstanceOf[PoistettuOpiskeluoikeus]

    Assertions.assertEquals("1.2.246.562.15.87456579967", opiskeluoikeus.oid)

  @Test def testParasArviointiAmmatillinen15(): Unit = {
    val arvioinnit = Some(Set(
      KoskiArviointi(KoskiKoodi("4", "arviointiasteikkoammatillinen15", None, Kielistetty(None, None, None), None), None, true),
      KoskiArviointi(KoskiKoodi("2", "arviointiasteikkoammatillinen15", None, Kielistetty(None, None, None), None), None, true),
      KoskiArviointi(KoskiKoodi("Hyväksytty", "arviointiasteikkoammatillinen15", None, Kielistetty(None, None, None), None), None, true)
    ))
     Assertions.assertEquals(
       Some(KoskiArviointi(KoskiKoodi("4", "arviointiasteikkoammatillinen15", None, Kielistetty(None, None, None), None), None, true)),
       KoskiToSuoritusConverter.valitseParasAmmatillinenArviointi(arvioinnit)
     )
  }

  @Test def testParasArviointiAmmatillinen15Sanallinen(): Unit = {
    val arvioinnit = Some(Set(
      KoskiArviointi(KoskiKoodi("Hylätty", "arviointiasteikkoammatillinen15", None, Kielistetty(None, None, None), None), None, false),
      KoskiArviointi(KoskiKoodi("Hyväksytty", "arviointiasteikkoammatillinen15", None, Kielistetty(None, None, None), None), None, true)
    ))
    Assertions.assertEquals(
      Some(KoskiArviointi(KoskiKoodi("Hyväksytty", "arviointiasteikkoammatillinen15", None, Kielistetty(None, None, None), None), None, true)),
      KoskiToSuoritusConverter.valitseParasAmmatillinenArviointi(arvioinnit)
    )
  }

  @Test def testParasArviointiAmmatillinen1k3(): Unit = {
    val arvioinnit = Some(Set(
      KoskiArviointi(KoskiKoodi("3", "arviointiasteikkoammatillinent1k3", None, Kielistetty(None, None, None), None), None, true),
      KoskiArviointi(KoskiKoodi("2", "arviointiasteikkoammatillinent1k3", None, Kielistetty(None, None, None), None), None, true),
      KoskiArviointi(KoskiKoodi("Hyväksytty", "arviointiasteikkoammatillinent1k3", None, Kielistetty(None, None, None), None), None, true)
    ))
    Assertions.assertEquals(
      Some(KoskiArviointi(KoskiKoodi("3", "arviointiasteikkoammatillinent1k3", None, Kielistetty(None, None, None), None), None, true)),
      KoskiToSuoritusConverter.valitseParasAmmatillinenArviointi(arvioinnit)
    )
  }

  @Test def testParasArviointiAmmatillinenHyvaksyttyHylatty(): Unit = {
    val arvioinnit = Some(Set(
      KoskiArviointi(KoskiKoodi("Hylätty", "arviointiasteikkoammatillinenhyvaksyttyhylatty", None, Kielistetty(None, None, None), None), None, true),
      KoskiArviointi(KoskiKoodi("Hyväksytty", "arviointiasteikkoammatillinenhyvaksyttyhylatty", None, Kielistetty(None, None, None), None), None, true)
    ))
    Assertions.assertEquals(
      Some(KoskiArviointi(KoskiKoodi("Hyväksytty", "arviointiasteikkoammatillinenhyvaksyttyhylatty", None, Kielistetty(None, None, None), None), None, true)),
      KoskiToSuoritusConverter.valitseParasAmmatillinenArviointi(arvioinnit)
    )
  }

  @Test def testParasArviointiAmmatillinenMontaArviointiasteikkoaSanallinen(): Unit = {
    val arvioinnit = Some(Set(
      KoskiArviointi(KoskiKoodi("0", "arviointiasteikkoammatillinent1k3", None, Kielistetty(None, None, None), None), None, true),
      KoskiArviointi(KoskiKoodi("Hyväksytty", "arviointiasteikkoammatillinenhyvaksyttyhylatty", None, Kielistetty(None, None, None), None), None, true)
    ))
    Assertions.assertEquals(
      Some(KoskiArviointi(KoskiKoodi("Hyväksytty", "arviointiasteikkoammatillinenhyvaksyttyhylatty", None, Kielistetty(None, None, None), None), None, true)),
      KoskiToSuoritusConverter.valitseParasAmmatillinenArviointi(arvioinnit)
    )
  }

  @Test def testParasArviointiAmmatillinenMontaArviointiasteikkoaHyvaksyttyJaNumeerinen(): Unit = {
    val arvioinnit = Some(Set(
      KoskiArviointi(KoskiKoodi("1", "arviointiasteikkoammatillinent1k3", None, Kielistetty(None, None, None), None), None, true),
      KoskiArviointi(KoskiKoodi("Hyväksytty", "arviointiasteikkoammatillinenhyvaksyttyhylatty", None, Kielistetty(None, None, None), None), None, true)
    ))
    Assertions.assertEquals(
      Some(KoskiArviointi(KoskiKoodi("1", "arviointiasteikkoammatillinent1k3", None, Kielistetty(None, None, None), None), None, true)),
      KoskiToSuoritusConverter.valitseParasAmmatillinenArviointi(arvioinnit)
    )
  }

  @Test def testParasArviointiAmmatillinenTyhja(): Unit = {
    val arvioinnit = Some(Set.empty[KoskiArviointi])
    Assertions.assertEquals(
      None,
      KoskiToSuoritusConverter.valitseParasAmmatillinenArviointi(arvioinnit)
    )
  }

  @Test def testParasArviointiAmmatillinenMontaNumeeristaAsteikkoa(): Unit = {
    val arvioinnit = Some(Set(
      KoskiArviointi(KoskiKoodi("1", "arviointiasteikkoammatillinent1k3", None, Kielistetty(None, None, None), None), None, true),
      KoskiArviointi(KoskiKoodi("1", "arviointiasteikkoammatillinen15", None, Kielistetty(None, None, None), None), None, true)
    ))

    val exception = Assertions.assertThrows(classOf[RuntimeException],
      () => KoskiToSuoritusConverter.valitseParasAmmatillinenArviointi(arvioinnit)
    )
    Assertions.assertTrue(exception.getMessage.contains("Ammatillisella osasuorituksella on arviointeja useilla numeerisilla asteikoilla: arviointiasteikkoammatillinent1k3, arviointiasteikkoammatillinen15"))
  }

  @Test def testParasArviointiPerusopetus(): Unit = {
    val arvioinnit = Set(
      KoskiArviointi(KoskiKoodi("8", "arviointiasteikkoyleissivistava", None, Kielistetty(None, None, None), None), None, true),
      KoskiArviointi(KoskiKoodi("7", "arviointiasteikkoyleissivistava", None, Kielistetty(None, None, None), None), None, true),
      KoskiArviointi(KoskiKoodi("S", "arviointiasteikkoyleissivistava", None, Kielistetty(None, None, None), None), None, true)
    )
    Assertions.assertEquals(
      Some(KoskiArviointi(KoskiKoodi("8", "arviointiasteikkoyleissivistava", None, Kielistetty(None, None, None), None), None, true)),
      KoskiToSuoritusConverter.valitseParasArviointi(arvioinnit)
    )
  }

  @Test def testParasArviointiPerusopetusSanalliset(): Unit = {
    val arvioinnit = Set(
      KoskiArviointi(KoskiKoodi("O", "arviointiasteikkoyleissivistava", None, Kielistetty(None, None, None), None), None, true),
      KoskiArviointi(KoskiKoodi("S", "arviointiasteikkoyleissivistava", None, Kielistetty(None, None, None), None), None, true)
    )
    Assertions.assertEquals(
      Some(KoskiArviointi(KoskiKoodi("S", "arviointiasteikkoyleissivistava", None, Kielistetty(None, None, None), None), None, true)),
      KoskiToSuoritusConverter.valitseParasArviointi(arvioinnit)
    )
  }

  @Test def testEBTutkinto(): Unit = {
    val tutkinto = getFirstSuoritusFromJson(
      """
        |[
        |  {
        |    "oppijaOid": "1.2.246.562.24.35986177022",
        |    "opiskeluoikeudet": [
        |      {
        |        "oppijaOid": "1.2.246.562.24.35986177022",
        |        "versionumero": 127,
        |        "aikaleima": "2024-09-12T15:12:40.365225",
        |        "oid": "1.2.246.562.15.50478693398",
        |        "oppilaitos": {
        |          "oid": "1.2.246.562.10.73383452575",
        |          "nimi": {
        |            "fi": "European School of Helsinki",
        |            "sv": "Europaskolan i Helsingfors",
        |            "en": "European School of Helsinki"
        |          }
        |        },
        |        "tila": {
        |          "opiskeluoikeusjaksot": [
        |            {
        |              "alku": "2022-08-15",
        |              "tila": {
        |                "koodiarvo": "lasna",
        |                "koodistoUri": "koskiopiskeluoikeudentila",
        |                "koodistoVersio": 1
        |              }
        |            }
        |          ]
        |        },
        |        "suoritukset": [
        |          {
        |            "tyyppi": {
        |              "koodiarvo": "ebtutkinto",
        |              "koodistoUri": "suorituksentyyppi",
        |              "koodistoVersio": 1
        |            },
        |            "koulutusmoduuli": {
        |              "tunniste": {
        |                "koodiarvo": "301103",
        |                "nimi": {
        |                  "fi": "Eurooppalainen ylioppilastutkinto (EB)",
        |                  "sv": "Europeisk studentexamen (EB)",
        |                  "en": "European Baccalaureate (EB)"
        |                },
        |                "koodistoUri": "koulutus",
        |                "koodistoVersio": 12
        |              }
        |            },
        |            "vahvistus": {
        |               "päivä": "2023-06-30"
        |            },
        |            "osasuoritukset": [
        |              {
        |                "koulutusmoduuli": {
        |                  "tunniste": {
        |                    "koodiarvo": "L1",
        |                    "nimi": {
        |                      "fi": "Ensimmäinen kieli (L1)",
        |                      "sv": "Första språket (L1)",
        |                      "en": "First Language (L1)"
        |                    },
        |                    "koodistoUri": "eboppiaineet",
        |                    "koodistoVersio": 1
        |                  },
        |                  "laajuus": {
        |                    "arvo": 4.0,
        |                    "yksikkö": {
        |                      "koodiarvo": "4",
        |                      "nimi": {
        |                        "fi": "periodia"
        |                      },
        |                      "koodistoUri": "opintojenlaajuusyksikko",
        |                      "koodistoVersio": 1
        |                    }
        |                  }
        |                },
        |                "suorituskieli": {
        |                  "koodiarvo": "FI",
        |                  "koodistoUri": "kieli",
        |                  "koodistoVersio": 1
        |                },
        |                "osasuoritukset": [
        |                  {
        |                    "koulutusmoduuli": {
        |                      "tunniste": {
        |                        "koodiarvo": "Written",
        |                        "nimi": {
        |                          "fi": "Kirjallinen koe",
        |                          "sv": "Skriftligt förhör",
        |                          "en": "Written examination"
        |                        },
        |                        "koodistoUri": "ebtutkinnonoppiaineenkomponentti",
        |                        "koodistoVersio": 1
        |                      }
        |                    },
        |                    "arviointi": [
        |                      {
        |                        "arvosana": {
        |                          "koodiarvo": "9.0",
        |                          "nimi": {
        |                            "fi": "9,0"
        |                          },
        |                          "koodistoUri": "arviointiasteikkoeuropeanschoolofhelsinkifinalmark",
        |                          "koodistoVersio": 1
        |                        },
        |                        "hyväksytty": true
        |                      }
        |                    ]
        |                  },
        |                  {
        |                    "koulutusmoduuli": {
        |                      "tunniste": {
        |                        "koodiarvo": "Oral",
        |                        "nimi": {
        |                          "fi": "Suullinen koe",
        |                          "sv": "Muntligt förhör",
        |                          "en": "Oral examination"
        |                        },
        |                        "koodistoUri": "ebtutkinnonoppiaineenkomponentti",
        |                        "koodistoVersio": 1
        |                      }
        |                    },
        |                    "arviointi": [
        |                      {
        |                        "arvosana": {
        |                          "koodiarvo": "8.5",
        |                          "nimi": {
        |                            "fi": "8,5"
        |                          },
        |                          "koodistoUri": "arviointiasteikkoeuropeanschoolofhelsinkifinalmark",
        |                          "koodistoVersio": 1
        |                        },
        |                        "hyväksytty": true
        |                      }
        |                    ]
        |                  },
        |                  {
        |                    "koulutusmoduuli": {
        |                      "tunniste": {
        |                        "koodiarvo": "Final",
        |                        "nimi": {
        |                          "fi": "Lopullinen arvosana",
        |                          "sv": "Slutligt vitsord",
        |                          "en": "Final mark"
        |                        },
        |                        "koodistoUri": "ebtutkinnonoppiaineenkomponentti",
        |                        "koodistoVersio": 1
        |                      }
        |                    },
        |                    "arviointi": [
        |                      {
        |                        "arvosana": {
        |                          "koodiarvo": "9.0",
        |                          "nimi": {
        |                            "fi": "9,0"
        |                          },
        |                          "koodistoUri": "arviointiasteikkoeuropeanschoolofhelsinkifinalmark",
        |                          "koodistoVersio": 1
        |                        },
        |                        "hyväksytty": true
        |                      }
        |                    ]
        |                  }
        |                ]
        |              },
        |              {
        |                "koulutusmoduuli": {
        |                  "tunniste": {
        |                    "koodiarvo": "L2",
        |                    "nimi": {
        |                      "fi": "Toinen kieli (L2)",
        |                      "sv": "Andra språket (L2)",
        |                      "en": "Second Language (L2)"
        |                    },
        |                    "koodistoUri": "eboppiaineet",
        |                    "koodistoVersio": 1
        |                  },
        |                  "laajuus": {
        |                    "arvo": 3.0,
        |                    "yksikkö": {
        |                      "koodiarvo": "4",
        |                      "nimi": {
        |                        "fi": "periodia"
        |                      },
        |                      "koodistoUri": "opintojenlaajuusyksikko",
        |                      "koodistoVersio": 1
        |                    }
        |                  }
        |                },
        |                "suorituskieli": {
        |                  "koodiarvo": "EN",
        |                  "koodistoUri": "kieli",
        |                  "koodistoVersio": 1
        |                },
        |                "osasuoritukset": [
        |                  {
        |                    "koulutusmoduuli": {
        |                      "tunniste": {
        |                        "koodiarvo": "Final",
        |                        "nimi": {
        |                          "fi": "Lopullinen arvosana",
        |                          "sv": "Slutligt vitsord",
        |                          "en": "Final mark"
        |                        },
        |                        "koodistoUri": "ebtutkinnonoppiaineenkomponentti",
        |                        "koodistoVersio": 1
        |                      }
        |                    },
        |                    "arviointi": [
        |                      {
        |                        "arvosana": {
        |                          "koodiarvo": "8.0",
        |                          "nimi": {
        |                            "fi": "8,0"
        |                          },
        |                          "koodistoUri": "arviointiasteikkoeuropeanschoolofhelsinkifinalmark",
        |                          "koodistoVersio": 1
        |                        },
        |                        "hyväksytty": true
        |                      }
        |                    ]
        |                  }
        |                ]
        |              }
        |            ]
        |          }
        |        ]
        |      }
        |    ]
        |  }
        |]
        |""".stripMargin).get.asInstanceOf[EBTutkinto]

    // Test basic tutkinto properties
    Assertions.assertNotNull(tutkinto.tunniste)
    Assertions.assertEquals(Koodi("301103", "koulutus", Some(12)), tutkinto.koodi)
    Assertions.assertEquals(Kielistetty(Some("Eurooppalainen ylioppilastutkinto (EB)"), Some("Europeisk studentexamen (EB)"), Some("European Baccalaureate (EB)")), tutkinto.nimi)
    Assertions.assertEquals(Oppilaitos(Kielistetty(Some("European School of Helsinki"), Some("Europaskolan i Helsingfors"), Some("European School of Helsinki")), "1.2.246.562.10.73383452575"), tutkinto.oppilaitos)
    Assertions.assertEquals(Some(LocalDate.parse("2022-08-15")), tutkinto.aloitusPaivamaara)
    Assertions.assertEquals(Some(LocalDate.parse("2023-06-30")), tutkinto.vahvistusPaivamaara)

    Assertions.assertEquals(2, tutkinto.osasuoritukset.size)

    // Test L1 oppiaine
    val l1 = tutkinto.osasuoritukset.find(_.koodi.arvo == "L1").get
    Assertions.assertEquals(Koodi("L1", "eboppiaineet", Some(1)), l1.koodi)
    Assertions.assertEquals(Kielistetty(Some("Ensimmäinen kieli (L1)"), Some("Första språket (L1)"), Some("First Language (L1)")), l1.nimi)
    Assertions.assertEquals(Some(EBLaajuus(4.0, Koodi("4", "opintojenlaajuusyksikko", Some(1)))), l1.laajuus)
    Assertions.assertEquals(Some(Koodi("FI", "kieli", Some(1))), l1.suorituskieli)

    // Test L1 osasuoritukset
    Assertions.assertEquals(3, l1.osasuoritukset.size)

    // Test Written osasuoritus
    val writtenKoe = l1.osasuoritukset.find(_.koodi.arvo == "Written").get
    Assertions.assertEquals(Koodi("Written", "ebtutkinnonoppiaineenkomponentti", Some(1)), writtenKoe.koodi)
    Assertions.assertEquals(Kielistetty(Some("Kirjallinen koe"), Some("Skriftligt förhör"), Some("Written examination")), writtenKoe.nimi)
    Assertions.assertEquals(EBArvosana(Koodi("9.0", "arviointiasteikkoeuropeanschoolofhelsinkifinalmark", Some(1)), true), writtenKoe.arvosana)

    // Test Oral osasuoritus
    val oralKoe = l1.osasuoritukset.find(_.koodi.arvo == "Oral").get
    Assertions.assertEquals(Koodi("Oral", "ebtutkinnonoppiaineenkomponentti", Some(1)), oralKoe.koodi)
    Assertions.assertEquals(Kielistetty(Some("Suullinen koe"), Some("Muntligt förhör"), Some("Oral examination")), oralKoe.nimi)
    Assertions.assertEquals(EBArvosana(Koodi("8.5", "arviointiasteikkoeuropeanschoolofhelsinkifinalmark", Some(1)), true), oralKoe.arvosana)

    // Test Final osasuoritus
    val finalKoeL1 = l1.osasuoritukset.find(_.koodi.arvo == "Final").get
    Assertions.assertEquals(Koodi("Final", "ebtutkinnonoppiaineenkomponentti", Some(1)), finalKoeL1.koodi)
    Assertions.assertEquals(Kielistetty(Some("Lopullinen arvosana"), Some("Slutligt vitsord"), Some("Final mark")), finalKoeL1.nimi)
    Assertions.assertEquals(EBArvosana(Koodi("9.0", "arviointiasteikkoeuropeanschoolofhelsinkifinalmark", Some(1)), true), finalKoeL1.arvosana)

    // Test L2 oppiaine
    val l2 = tutkinto.osasuoritukset.find(_.koodi.arvo == "L2").get
    Assertions.assertEquals(Koodi("L2", "eboppiaineet", Some(1)), l2.koodi)
    Assertions.assertEquals(Kielistetty(Some("Toinen kieli (L2)"), Some("Andra språket (L2)"), Some("Second Language (L2)")), l2.nimi)
    Assertions.assertEquals(Some(EBLaajuus(3.0, Koodi("4", "opintojenlaajuusyksikko", Some(1)))), l2.laajuus)
    Assertions.assertEquals(Some(Koodi("EN", "kieli", Some(1))), l2.suorituskieli)

    // Test L2 osasuoritukset
    Assertions.assertEquals(1, l2.osasuoritukset.size)

    // Test Final osasuoritus for L2
    val finalKoeL2 = l2.osasuoritukset.head
    Assertions.assertEquals(Koodi("Final", "ebtutkinnonoppiaineenkomponentti", Some(1)), finalKoeL2.koodi)
    Assertions.assertEquals(Kielistetty(Some("Lopullinen arvosana"), Some("Slutligt vitsord"), Some("Final mark")), finalKoeL2.nimi)
    Assertions.assertEquals(EBArvosana(Koodi("8.0", "arviointiasteikkoeuropeanschoolofhelsinkifinalmark", Some(1)), true), finalKoeL2.arvosana)

  }

  @Test def testIBTutkinto(): Unit = {
    val tutkinto = getFirstSuoritusFromJson(
      """
        |[
        |  {
        |    "oppijaOid": "1.2.246.562.24.35986177022",
        |    "opiskeluoikeudet": [
        |      {
        |        "oppijaOid": "1.2.246.562.24.35986177022",
        |        "versionumero": 10,
        |        "aikaleima": "2024-09-12T15:12:40.365225",
        |        "oid": "1.2.246.562.15.50478693399",
        |        "oppilaitos": {
        |          "oid": "1.2.246.562.10.73383452576",
        |          "nimi": {
        |            "fi": "International School of Helsinki",
        |            "sv": "International School of Helsinki",
        |            "en": "International School of Helsinki"
        |          }
        |        },
        |        "tila": {
        |          "opiskeluoikeusjaksot": [
        |            {
        |              "alku": "2021-08-18",
        |              "tila": {
        |                "koodiarvo": "lasna",
        |                "koodistoUri": "koskiopiskeluoikeudentila",
        |                "koodistoVersio": 1
        |              }
        |            }
        |          ]
        |        },
        |        "suoritukset": [
        |          {
        |            "tyyppi": {
        |              "koodiarvo": "ibtutkinto",
        |              "koodistoUri": "suorituksentyyppi",
        |              "koodistoVersio": 1
        |            },
        |            "koulutusmoduuli": {
        |              "tunniste": {
        |                "koodiarvo": "301102",
        |                "nimi": {
        |                  "fi": "IB-tutkinto",
        |                  "sv": "IB-examen",
        |                  "en": "IB Diploma Programme"
        |                },
        |                "koodistoUri": "koulutus",
        |                "koodistoVersio": 12
        |              }
        |            },
        |            "suorituskieli": {
        |              "koodiarvo": "EN",
        |              "koodistoUri": "kieli",
        |              "koodistoVersio": 1
        |            },
        |            "vahvistus": {
        |              "päivä": "2024-05-31"
        |            },
        |            "osasuoritukset": [
        |              {
        |                "tyyppi": {
        |                  "koodiarvo": "iboppiaine",
        |                  "koodistoUri": "suorituksentyyppi",
        |                  "koodistoVersio": 1
        |                },
        |                "koulutusmoduuli": {
        |                  "tunniste": {
        |                    "koodiarvo": "FIN_A",
        |                    "nimi": {
        |                      "fi": "Suomi A",
        |                      "sv": "Finska A",
        |                      "en": "Finnish A"
        |                    },
        |                    "koodistoUri": "oppiaineetib",
        |                    "koodistoVersio": 1
        |                  },
        |                  "ryhmä": {
        |                    "koodiarvo": "1",
        |                    "nimi": {
        |                      "fi": "Kielet: Ensimmäinen kieli",
        |                      "sv": "Språk: Första språket",
        |                      "en": "Language: First Language"
        |                    },
        |                    "koodistoUri": "aineryhmaib",
        |                    "koodistoVersio": 1
        |                  },
        |                  "kieli": {
        |                    "koodiarvo": "FI",
        |                    "nimi": {
        |                      "fi": "suomi",
        |                      "sv": "finska",
        |                      "en": "Finnish"
        |                    },
        |                    "koodistoUri": "kieli",
        |                    "koodistoVersio": 1
        |                  },
        |                  "laajuus": {
        |                    "arvo": 1.0,
        |                    "yksikkö": {
        |                      "koodiarvo": "4",
        |                      "nimi": {
        |                        "fi": "periodia"
        |                      },
        |                      "koodistoUri": "opintojenlaajuusyksikko",
        |                      "koodistoVersio": 1
        |                    }
        |                  }
        |                },
        |                "suorituskieli": {
        |                  "koodiarvo": "FI",
        |                  "koodistoUri": "kieli",
        |                  "koodistoVersio": 1
        |                },
        |                "predictedArviointi": [
        |                  {
        |                    "arvosana": {
        |                      "koodiarvo": "6",
        |                      "nimi": {
        |                        "fi": "6"
        |                      },
        |                      "koodistoUri": "arviointiasteikkoib",
        |                      "koodistoVersio": 1
        |                    },
        |                    "hyväksytty": true
        |                  }
        |                ]
        |              },
        |              {
        |                "tyyppi": {
        |                  "koodiarvo": "iboppiaine",
        |                  "koodistoUri": "suorituksentyyppi",
        |                  "koodistoVersio": 1
        |                },
        |                "koulutusmoduuli": {
        |                  "tunniste": {
        |                    "koodiarvo": "MAA",
        |                    "nimi": {
        |                      "fi": "Matematiikka: pitkä oppimäärä",
        |                      "sv": "Matematik: lång kurs",
        |                      "en": "Mathematics: Analysis and Approaches HL"
        |                    },
        |                    "koodistoUri": "oppiaineetib",
        |                    "koodistoVersio": 1
        |                  },
        |                  "ryhmä": {
        |                    "koodiarvo": "5",
        |                    "nimi": {
        |                      "fi": "Matematiikka",
        |                      "sv": "Matematik",
        |                      "en": "Mathematics"
        |                    },
        |                    "koodistoUri": "aineryhmaib",
        |                    "koodistoVersio": 1
        |                  },
        |                  "taso": {
        |                    "koodiarvo": "HL",
        |                    "nimi": {
        |                      "fi": "Higher Level",
        |                      "sv": "Higher Level",
        |                      "en": "Higher Level"
        |                    },
        |                    "koodistoUri": "oppiaineentasoib",
        |                    "koodistoVersio": 1
        |                  },
        |                  "laajuus": {
        |                    "arvo": 1.0,
        |                    "yksikkö": {
        |                      "koodiarvo": "4",
        |                      "nimi": {
        |                        "fi": "periodia"
        |                      },
        |                      "koodistoUri": "opintojenlaajuusyksikko",
        |                      "koodistoVersio": 1
        |                    }
        |                  }
        |                },
        |                "suorituskieli": {
        |                  "koodiarvo": "EN",
        |                  "koodistoUri": "kieli",
        |                  "koodistoVersio": 1
        |                },
        |                "predictedArviointi": [
        |                  {
        |                    "arvosana": {
        |                      "koodiarvo": "7",
        |                      "nimi": {
        |                        "fi": "7"
        |                      },
        |                      "koodistoUri": "arviointiasteikkoib",
        |                      "koodistoVersio": 1
        |                    },
        |                    "hyväksytty": true
        |                  }
        |                ]
        |              }
        |            ]
        |          }
        |        ]
        |      }
        |    ]
        |  }
        |]
        |""".stripMargin).get.asInstanceOf[IBTutkinto]

    // Test basic tutkinto properties
    Assertions.assertNotNull(tutkinto.tunniste)
    Assertions.assertEquals(Koodi("301102", "koulutus", Some(12)), tutkinto.koodi)
    Assertions.assertEquals(Kielistetty(Some("IB-tutkinto"), Some("IB-examen"), Some("IB Diploma Programme")), tutkinto.nimi)
    Assertions.assertEquals(Oppilaitos(Kielistetty(Some("International School of Helsinki"), Some("International School of Helsinki"), Some("International School of Helsinki")), "1.2.246.562.10.73383452576"), tutkinto.oppilaitos)
    Assertions.assertEquals(Koodi("valmistunut", "koskiopiskeluoikeudentila", Some(1)), tutkinto.koskiTila)
    Assertions.assertEquals(SuoritusTila.KESKEN, tutkinto.supaTila) // ei voida merkitä valmiiksi koska toistaiseksi saadaan vain predicted gradet
    Assertions.assertEquals(Some(LocalDate.parse("2021-08-18")), tutkinto.aloitusPaivamaara)
    Assertions.assertEquals(Some(LocalDate.parse("2024-05-31")), tutkinto.vahvistusPaivamaara)
    Assertions.assertEquals(Some(Koodi("EN", "kieli", Some(1))), tutkinto.suorituskieli)

    Assertions.assertEquals(2, tutkinto.osasuoritukset.size)

    // Test Finnish A oppiaine
    val finA = tutkinto.osasuoritukset.find(_.koodi.arvo == "FIN_A").get
    Assertions.assertEquals(Koodi("FIN_A", "oppiaineetib", Some(1)), finA.koodi)
    Assertions.assertEquals(Kielistetty(Some("Suomi A"), Some("Finska A"), Some("Finnish A")), finA.nimi)
    Assertions.assertEquals(Some(IBOppiaineRyhma(Kielistetty(Some("Kielet: Ensimmäinen kieli"), Some("Språk: Första språket"), Some("Language: First Language")), Koodi("1", "aineryhmaib", Some(1)))), finA.ryhma)
    Assertions.assertEquals(Some(IBLaajuus(1.0, Koodi("4", "opintojenlaajuusyksikko", Some(1)))), finA.laajuus)
    Assertions.assertEquals(Some(Koodi("FI", "kieli", Some(1))), finA.suorituskieli)
    Assertions.assertEquals(Some(IBArvosana(Koodi("6", "arviointiasteikkoib", Some(1)), true)), finA.predictedArvosana)
    Assertions.assertEquals(Some(Koodi("FI", "kieli", Some(1))), finA.kieli) // kielioppiaineen kieli ekstraktoidaan koulutusmoduulin kieli-kentästä
    Assertions.assertEquals(None, finA.taso)

    // Test Mathematics oppiaine
    val maa = tutkinto.osasuoritukset.find(_.koodi.arvo == "MAA").get
    Assertions.assertEquals(Koodi("MAA", "oppiaineetib", Some(1)), maa.koodi)
    Assertions.assertEquals(Kielistetty(Some("Matematiikka: pitkä oppimäärä"), Some("Matematik: lång kurs"), Some("Mathematics: Analysis and Approaches HL")), maa.nimi)
    Assertions.assertEquals(Some(IBOppiaineRyhma(Kielistetty(Some("Matematiikka"), Some("Matematik"), Some("Mathematics")), Koodi("5", "aineryhmaib", Some(1)))), maa.ryhma)
    Assertions.assertEquals(Some(IBLaajuus(1.0, Koodi("4", "opintojenlaajuusyksikko", Some(1)))), maa.laajuus)
    Assertions.assertEquals(Some(Koodi("EN", "kieli", Some(1))), maa.suorituskieli)
    Assertions.assertEquals(Some(IBArvosana(Koodi("7", "arviointiasteikkoib", Some(1)), true)), maa.predictedArvosana)
    Assertions.assertEquals(None, maa.kieli) // ei-kielioppiaineella ei ole kieli-kenttää
    Assertions.assertEquals(Some(Koodi("HL", "oppiaineentasoib", Some(1))), maa.taso)
  }

  @Test def testIBTutkintoIlmanRyhmaa(): Unit = {
    val tutkinto = getFirstSuoritusFromJson(
      """
        |[
        |  {
        |    "oppijaOid": "1.2.246.562.24.35986177022",
        |    "opiskeluoikeudet": [
        |      {
        |        "oppijaOid": "1.2.246.562.24.35986177022",
        |        "versionumero": 10,
        |        "aikaleima": "2024-09-12T15:12:40.365225",
        |        "oid": "1.2.246.562.15.50478693399",
        |        "oppilaitos": {
        |          "oid": "1.2.246.562.10.73383452576",
        |          "nimi": {
        |            "fi": "International School of Helsinki",
        |            "sv": "International School of Helsinki",
        |            "en": "International School of Helsinki"
        |          }
        |        },
        |        "tila": {
        |          "opiskeluoikeusjaksot": [
        |            {
        |              "alku": "2021-08-18",
        |              "tila": {
        |                "koodiarvo": "lasna",
        |                "koodistoUri": "koskiopiskeluoikeudentila",
        |                "koodistoVersio": 1
        |              }
        |            }
        |          ]
        |        },
        |        "suoritukset": [
        |          {
        |            "tyyppi": {
        |              "koodiarvo": "ibtutkinto",
        |              "koodistoUri": "suorituksentyyppi",
        |              "koodistoVersio": 1
        |            },
        |            "koulutusmoduuli": {
        |              "tunniste": {
        |                "koodiarvo": "301102",
        |                "nimi": {
        |                  "fi": "IB-tutkinto",
        |                  "sv": "IB-examen",
        |                  "en": "IB Diploma Programme"
        |                },
        |                "koodistoUri": "koulutus",
        |                "koodistoVersio": 12
        |              }
        |            },
        |            "suorituskieli": {
        |              "koodiarvo": "EN",
        |              "koodistoUri": "kieli",
        |              "koodistoVersio": 1
        |            },
        |            "vahvistus": {
        |              "päivä": "2024-05-31"
        |            },
        |            "osasuoritukset": [
        |              {
        |                "tyyppi": {
        |                  "koodiarvo": "iboppiaine",
        |                  "koodistoUri": "suorituksentyyppi",
        |                  "koodistoVersio": 1
        |                },
        |                "koulutusmoduuli": {
        |                  "tunniste": {
        |                    "koodiarvo": "FIN_A",
        |                    "nimi": {
        |                      "fi": "Suomi A",
        |                      "sv": "Finska A",
        |                      "en": "Finnish A"
        |                    },
        |                    "koodistoUri": "oppiaineetib",
        |                    "koodistoVersio": 1
        |                  },
        |                  "laajuus": {
        |                    "arvo": 1.0,
        |                    "yksikkö": {
        |                      "koodiarvo": "4",
        |                      "nimi": {
        |                        "fi": "periodia"
        |                      },
        |                      "koodistoUri": "opintojenlaajuusyksikko",
        |                      "koodistoVersio": 1
        |                    }
        |                  }
        |                },
        |                "suorituskieli": {
        |                  "koodiarvo": "FI",
        |                  "koodistoUri": "kieli",
        |                  "koodistoVersio": 1
        |                },
        |                "predictedArviointi": [
        |                  {
        |                    "arvosana": {
        |                      "koodiarvo": "6",
        |                      "nimi": {
        |                        "fi": "6"
        |                      },
        |                      "koodistoUri": "arviointiasteikkoib",
        |                      "koodistoVersio": 1
        |                    },
        |                    "hyväksytty": true
        |                  }
        |                ]
        |              }
        |            ]
        |          }
        |        ]
        |      }
        |    ]
        |  }
        |]
        |""".stripMargin).get.asInstanceOf[IBTutkinto]

    Assertions.assertEquals(1, tutkinto.osasuoritukset.size)
    val finA = tutkinto.osasuoritukset.head
    Assertions.assertEquals(Koodi("FIN_A", "oppiaineetib", Some(1)), finA.koodi)
    Assertions.assertEquals(None, finA.ryhma)
    Assertions.assertEquals(Some(IBArvosana(Koodi("6", "arviointiasteikkoib", Some(1)), true)), finA.predictedArvosana)
  }

  @Test def testLukionOppimaara(): Unit =
    val lukionOppimaara = getFirstSuoritusFromJson(
      """
        |[
        |  {
        |    "oppijaOid": "1.2.246.562.24.24698338212",
        |    "opiskeluoikeudet": [
        |      {
        |        "oppijaOid": "1.2.246.562.24.24698338212",
        |        "versionumero": 299,
        |        "aikaleima": "2025-11-25T08:57:51.633360",
        |        "oid": "1.2.246.562.15.99636591200",
        |        "tyyppi": {
        |          "koodiarvo": "lukiokoulutus",
        |          "koodistoUri": "opiskeluoikeudentyyppi",
        |          "koodistoVersio": 1
        |        },
        |        "oppilaitos": {
        |          "oid": "1.2.246.562.10.57118763579",
        |          "nimi": {
        |            "fi": "Testin lukio",
        |            "sv": "Test gymnasium",
        |            "en": "Test high school"
        |          }
        |        },
        |        "tila": {
        |          "opiskeluoikeusjaksot": [
        |            {
        |              "alku": "2022-08-01",
        |              "tila": {
        |                "koodiarvo": "lasna",
        |                "koodistoUri": "koskiopiskeluoikeudentila",
        |                "koodistoVersio": 1
        |              }
        |            },
        |            {
        |              "alku": "2025-05-31",
        |              "tila": {
        |                "koodiarvo": "valmistunut",
        |                "koodistoUri": "koskiopiskeluoikeudentila",
        |                "koodistoVersio": 1
        |              }
        |            }
        |          ]
        |        },
        |        "suoritukset": [
        |          {
        |            "tyyppi": {
        |              "koodiarvo": "lukionoppimaara",
        |              "koodistoUri": "suorituksentyyppi",
        |              "koodistoVersio": 1
        |            },
        |            "vahvistus": {
        |              "päivä": "2025-05-31"
        |            },
        |            "koulusivistyskieli": [
        |              {
        |                "koodiarvo": "FI",
        |                "koodistoUri": "kieli"
        |              }
        |            ]
        |          }
        |        ]
        |      }
        |    ]
        |  }
        |]
        |""".stripMargin).get.asInstanceOf[LukionOppimaara]

    Assertions.assertEquals("1.2.246.562.10.57118763579", lukionOppimaara.oppilaitos.oid)
    Assertions.assertEquals(Kielistetty(Some("Testin lukio"), Some("Test gymnasium"), Some("Test high school")), lukionOppimaara.oppilaitos.nimi)
    Assertions.assertEquals(Koodi("valmistunut", "koskiopiskeluoikeudentila", Some(1)), lukionOppimaara.koskiTila)
    Assertions.assertEquals(SuoritusTila.VALMIS, lukionOppimaara.supaTila)
    Assertions.assertEquals(Some(LocalDate.parse("2022-08-01")), lukionOppimaara.aloitusPaivamaara)
    Assertions.assertEquals(Some(LocalDate.parse("2025-05-31")), lukionOppimaara.vahvistusPaivamaara)
    Assertions.assertEquals(None, lukionOppimaara.suoritusKieli)
    Assertions.assertEquals(Set(Koodi("FI", "kieli", None)), lukionOppimaara.koulusivistyskieli)

  @Test def testLukionOppimaaraAineopintoina(): Unit =
    val lukionOppimaara = getFirstSuoritusFromJson(
      """
        |[
        |  {
        |    "oppijaOid": "1.2.246.562.24.24698338212",
        |    "opiskeluoikeudet": [
        |      {
        |        "oppijaOid": "1.2.246.562.24.24698338212",
        |        "versionumero": 3,
        |        "aikaleima": "2025-06-02T10:00:00.000000",
        |        "oid": "1.2.246.562.15.00000000001",
        |        "tyyppi": {
        |          "koodiarvo": "lukiokoulutus",
        |          "koodistoUri": "opiskeluoikeudentyyppi",
        |          "koodistoVersio": 1
        |        },
        |        "oppilaitos": {
        |          "oid": "1.2.246.562.10.57118763579",
        |          "nimi": {
        |            "fi": "Testilän aikuislukio",
        |            "sv": "Testilä vuxengymnasium",
        |            "en": "Testilä adult upper secondary school"
        |          }
        |        },
        |        "tila": {
        |          "opiskeluoikeusjaksot": [
        |            {
        |              "alku": "2023-08-01",
        |              "tila": {
        |                "koodiarvo": "lasna",
        |                "koodistoUri": "koskiopiskeluoikeudentila",
        |                "koodistoVersio": 1
        |              }
        |            },
        |            {
        |              "alku": "2025-06-01",
        |              "tila": {
        |                "koodiarvo": "valmistunut",
        |                "koodistoUri": "koskiopiskeluoikeudentila",
        |                "koodistoVersio": 1
        |              }
        |            }
        |          ]
        |        },
        |        "oppimääräSuoritettu": true,
        |        "suoritukset": [
        |          {
        |            "tyyppi": {
        |              "koodiarvo": "lukionaineopinnot",
        |              "koodistoUri": "suorituksentyyppi",
        |              "koodistoVersio": 1
        |            }
        |          }
        |        ]
        |      }
        |    ]
        |  }
        |]
        |""".stripMargin).get.asInstanceOf[LukionOppimaara]

    Assertions.assertEquals("1.2.246.562.10.57118763579", lukionOppimaara.oppilaitos.oid)
    Assertions.assertEquals(Koodi("valmistunut", "koskiopiskeluoikeudentila", Some(1)), lukionOppimaara.koskiTila)
    Assertions.assertEquals(SuoritusTila.VALMIS, lukionOppimaara.supaTila)
    Assertions.assertEquals(Some(LocalDate.parse("2023-08-01")), lukionOppimaara.aloitusPaivamaara)
    Assertions.assertEquals(Some(LocalDate.parse("2025-06-01")), lukionOppimaara.vahvistusPaivamaara)

  @Test def testValmistuneetLukionAineopinnotIlmanOppimaaraSuoritettuaEivatOleLukionOppimaara(): Unit =
    val suoritus = getFirstSuoritusFromJson(
      """
        |[
        |  {
        |    "oppijaOid": "1.2.246.562.24.24698338212",
        |    "opiskeluoikeudet": [
        |      {
        |        "oppijaOid": "1.2.246.562.24.24698338212",
        |        "versionumero": 3,
        |        "aikaleima": "2025-06-02T10:00:00.000000",
        |        "oid": "1.2.246.562.15.00000000001",
        |        "tyyppi": {
        |          "koodiarvo": "lukiokoulutus",
        |          "koodistoUri": "opiskeluoikeudentyyppi",
        |          "koodistoVersio": 1
        |        },
        |        "oppilaitos": {
        |          "oid": "1.2.246.562.10.57118763579",
        |          "nimi": {
        |            "fi": "Testilän aikuislukio",
        |            "sv": "Testilä vuxengymnasium",
        |            "en": "Testilä adult upper secondary school"
        |          }
        |        },
        |        "tila": {
        |          "opiskeluoikeusjaksot": [
        |            {
        |              "alku": "2023-08-01",
        |              "tila": {
        |                "koodiarvo": "lasna",
        |                "koodistoUri": "koskiopiskeluoikeudentila",
        |                "koodistoVersio": 1
        |              }
        |            },
        |            {
        |              "alku": "2025-06-01",
        |              "tila": {
        |                "koodiarvo": "valmistunut",
        |                "koodistoUri": "koskiopiskeluoikeudentila",
        |                "koodistoVersio": 1
        |              }
        |            }
        |          ]
        |        },
        |        "suoritukset": [
        |          {
        |            "tyyppi": {
        |              "koodiarvo": "lukionaineopinnot",
        |              "koodistoUri": "suorituksentyyppi",
        |              "koodistoVersio": 1
        |            }
        |          }
        |        ]
        |      }
        |    ]
        |  }
        |]
        |""".stripMargin)

    Assertions.assertEquals(None, suoritus)

  @Test def testKeskeneraisetLukionAineopinnotEivatOleLukionOppimaara(): Unit =
    val suoritus = getFirstSuoritusFromJson(
      """
        |[
        |  {
        |    "oppijaOid": "1.2.246.562.24.24698338212",
        |    "opiskeluoikeudet": [
        |      {
        |        "oppijaOid": "1.2.246.562.24.24698338212",
        |        "versionumero": 3,
        |        "aikaleima": "2025-06-02T10:00:00.000000",
        |        "oid": "1.2.246.562.15.00000000001",
        |        "tyyppi": {
        |          "koodiarvo": "lukiokoulutus",
        |          "koodistoUri": "opiskeluoikeudentyyppi",
        |          "koodistoVersio": 1
        |        },
        |        "oppilaitos": {
        |          "oid": "1.2.246.562.10.57118763579",
        |          "nimi": {
        |            "fi": "Testilän aikuislukio",
        |            "sv": "Testilä vuxengymnasium",
        |            "en": "Testilä adult upper secondary school"
        |          }
        |        },
        |        "tila": {
        |          "opiskeluoikeusjaksot": [
        |            {
        |              "alku": "2023-08-01",
        |              "tila": {
        |                "koodiarvo": "lasna",
        |                "koodistoUri": "koskiopiskeluoikeudentila",
        |                "koodistoVersio": 1
        |              }
        |            },
        |            {
        |              "alku": "2025-06-01",
        |              "tila": {
        |                "koodiarvo": "lasna",
        |                "koodistoUri": "koskiopiskeluoikeudentila",
        |                "koodistoVersio": 1
        |              }
        |            }
        |          ]
        |        },
        |        "suoritukset": [
        |          {
        |            "tyyppi": {
        |              "koodiarvo": "lukionaineopinnot",
        |              "koodistoUri": "suorituksentyyppi",
        |              "koodistoVersio": 1
        |            }
        |          }
        |        ]
        |      }
        |    ]
        |  }
        |]
        |""".stripMargin)

    Assertions.assertEquals(None, suoritus)

  @Test def testVersionsSavedUnderCorrectOpiskeluoikeudenOppija(): Unit = {
    val masterOid = "1.2.246.562.24.98765432987"
    val opiskeluoikeusOppijaOid1 = "1.2.246.562.24.98765432123"
    val opiskeluoikeusOppijaOid2 = "1.2.246.562.24.98765432234"

    val minimalJsonData =
      s"""[
      {
        "oppijaOid": "$masterOid",
        "aikaleima": "2025-02-23T10:00:00.000000",
        "opiskeluoikeudet": [
          {
            "oid": "1.2.246.562.15.12345678888",
            "oppijaOid": "$opiskeluoikeusOppijaOid1",
            "versionumero": 1,
            "aikaleima": "2025-02-23T10:00:00.000000",
            "suoritukset": []
          },
          {
            "oid": "1.2.246.562.15.12345678999",
            "oppijaOid": "$opiskeluoikeusOppijaOid2",
            "versionumero": 1,
            "aikaleima": "2025-02-23T10:00:00.000000",
            "suoritukset": []
          }
        ]
      }
    ]"""

    val inputStream = new java.io.ByteArrayInputStream(minimalJsonData.getBytes("UTF-8"))
    val splitData = KoskiIntegration.splitKoskiDataByHenkilo(inputStream).toList

    // Verify parsing extracts correct oppijaOid for version saving
    splitData.foreach(koskiDataForOppija => {
      koskiDataForOppija.opiskeluoikeudet.foreach {
        case Right(opiskeluoikeus) =>
          val expectedOid = opiskeluoikeus.oid match {
            case "1.2.246.562.15.12345678888" => opiskeluoikeusOppijaOid1
            case "1.2.246.562.15.12345678999" => opiskeluoikeusOppijaOid2
          }
          val oppijaOidInOpiskeluoikeus = opiskeluoikeus.oppijaOid
          Assertions.assertNotEquals(masterOid, oppijaOidInOpiskeluoikeus)
          Assertions.assertEquals(expectedOid, oppijaOidInOpiskeluoikeus)
        case Left(exception) => Assertions.fail(exception)
      }
    })
  }

  @Test def testDiaTutkinto(): Unit = {
    val fileName = "/1_2_246_562_24_12308879060.json"
    val splitData = KoskiIntegration.splitKoskiDataByHenkilo(this.getClass.getResourceAsStream(fileName)).toList
    val oikeudet: Seq[GeneerinenOpiskeluoikeus] = splitData.flatMap(henkilo => {
      henkilo.opiskeluoikeudet.flatMap {
        case Right(opiskeluoikeus) =>
          val koskiOpiskeluoikeus = KoskiParser.parseKoskiData(opiskeluoikeus.data)
          KoskiToSuoritusConverter.parseOpiskeluoikeudet(Seq(koskiOpiskeluoikeus), DUMMY_KOODISTOPROVIDER).collect {
            case o: GeneerinenOpiskeluoikeus => o
          }
        case Left(exception) => Assertions.fail(exception)
      }
    })

    val tutkinto = oikeudet.head.suoritukset.collect {case dia: DIATutkinto => dia}.head

    Assertions.assertNotNull(tutkinto.tunniste)
    Assertions.assertEquals(Koodi("301103", "koulutus", Some(12)), tutkinto.koodi)
    Assertions.assertEquals("Deutsche Internationale Abitur; Reifeprüfung", tutkinto.nimi.fi.get)
    Assertions.assertEquals(Some(LocalDate.parse("2012-09-01")), tutkinto.aloitusPaivamaara)
    Assertions.assertEquals(Some(LocalDate.parse("2016-06-04")), tutkinto.vahvistusPaivamaara)
    Assertions.assertEquals(Koodi("EN", "kieli", Some(1)), tutkinto.suorituskieli)
    Assertions.assertTrue(tutkinto.osasuoritukset.nonEmpty, "osasuoritukset should not be empty")

    //Kirjallinen koe pitäisi löytyä äidinkielelle
    val aidinkieli = tutkinto.osasuoritukset.filter(_.koodi.arvo == "AI").head
    Assertions.assertEquals("DE", aidinkieli.kieli.map(_.arvo).get)
    Assertions.assertTrue(aidinkieli.kirjallinenKoe.isDefined)
    val kirjallinenKoe = aidinkieli.kirjallinenKoe.get
    Assertions.assertEquals(Koodi("kirjallinenkoe", "diapaattokoe", Some(1)), kirjallinenKoe.koodi)
    Assertions.assertEquals("5", kirjallinenKoe.arvosana.arvosana.arvo)
    Assertions.assertEquals(true, kirjallinenKoe.arvosana.hyvaksytty)

    //Vastaavuustodistuksen tiedot pitäisi löytyä äidinkielelle
    Assertions.assertEquals(BigDecimal("4.0"), aidinkieli.vastaavuustodistuksenTiedot.get.keskiarvo)

    //Suullinen koe pitäisi löytyä matematiikalle
    val matematiikka = tutkinto.osasuoritukset.filter(_.koodi.arvo == "MA").head
    Assertions.assertTrue(matematiikka.suullinenKoe.isDefined)
    val suullinenKoe = matematiikka.suullinenKoe.get
    Assertions.assertEquals(Koodi("suullinenkoe", "diapaattokoe", Some(1)), suullinenKoe.koodi)
    Assertions.assertEquals("6", suullinenKoe.arvosana.arvosana.arvo)
    Assertions.assertEquals(true, suullinenKoe.arvosana.hyvaksytty)

    //Näyttötutkinto pitäisi löytyä biologialle, eikä muilla oppiaineilla ole näyttöä
    val biologia = tutkinto.osasuoritukset.filter(_.koodi.arvo == "BI").head
    Assertions.assertTrue(biologia.naytto.isDefined)
    val naytto = biologia.naytto.get
    Assertions.assertEquals(Koodi("nayttotutkinto", "diapaattokoe", Some(1)), naytto.koodi)
    Assertions.assertEquals("4", naytto.arvosana.arvosana.arvo)
    Assertions.assertEquals(true, naytto.arvosana.hyvaksytty)
    Assertions.assertTrue(biologia.kirjallinenKoe.isEmpty)
    Assertions.assertTrue(biologia.suullinenKoe.isEmpty)
    Assertions.assertTrue(aidinkieli.naytto.isEmpty)
    Assertions.assertTrue(matematiikka.naytto.isEmpty)

    //Mukana olevaa A-kieli ei pidä löytyä osasuorituksista, koska sillä ei ole kirjallista koetta, suullista koetta tai vastaavuustodistuksen tietoja.
    val aKieli = tutkinto.osasuoritukset.filter(_.koodi.arvo == "A")
    Assertions.assertTrue(aKieli.isEmpty, "A-kieli should not be present")
  }
}
