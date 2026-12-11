package fi.oph.suorituspalvelu.ovara

import fi.oph.suorituspalvelu.business.{KantaOperaatiot, SiirtotiedostoOperaatio}
import fi.oph.suorituspalvelu.configuration.{DBConfiguration, IntegrationConfiguration}
import fi.oph.suorituspalvelu.service.{MuodostamisTulos, OvaraParams, OvaraService, ValintaDataService}
import fi.oph.suorituspalvelu.util.{LogMetricsOperation, logOperation}
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.{Banner, CommandLineRunner, SpringApplication}
import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration
import org.springframework.boot.webmvc.autoconfigure.error.ErrorMvcAutoConfiguration
import org.springframework.context.annotation.{ComponentScan, Import}
import org.springframework.stereotype.Component

// Scan only packages that OvaraApp needs. Explicit package list avoids web-only
// configuration classes (Tomcat, WebMvcConfigurer, etc.) in the service module.
@SpringBootApplication(exclude = Array(
  classOf[WebMvcAutoConfiguration],
  classOf[ErrorMvcAutoConfiguration]
))
@ComponentScan(basePackages = Array(
  "fi.oph.suorituspalvelu.mankeli",
  "fi.oph.suorituspalvelu.parsing",
  "fi.oph.suorituspalvelu.ovara"
))
@Import(Array(
  classOf[IntegrationConfiguration],
  classOf[DBConfiguration],
  classOf[OvaraService],
  classOf[ValintaDataService]
))
class OvaraApp

@Component
class OvaraRunner extends CommandLineRunner {

  private val LOG = LoggerFactory.getLogger(classOf[OvaraRunner])

  @Autowired var ovaraService: OvaraService = _
  @Autowired var kantaOperaatiot: KantaOperaatiot = _

  override def run(args: String*): Unit = {
    val executionId = java.util.UUID.randomUUID().toString
    if (kantaOperaatiot.onkoKaynnissaOlevaOperaatio()) {
      LOG.info(s"($executionId) Käynnissä oleva operaatio löytyi (alle 3 tuntia vanha, ei ole päättynyt), ei aloiteta uutta.")
      System.exit(0)
    }
    val operaatio: SiirtotiedostoOperaatio = kantaOperaatiot.aloitaSiirtotiedostoOperaatio(executionId)
    val params = OvaraParams(
      executionId = executionId,
      vainAktiiviset = true,
      windowStart = Some(operaatio.windowStart),
      windowEnd = Some(operaatio.windowEnd)
    )
    LOG.info(s"(${params.executionId}) Siirtotiedostonmuodostusoperaatio aloitettu (#${operaatio.id}), ikkuna: ${operaatio.windowStart} – ${operaatio.windowEnd}. $operaatio")
    try {
      val opiskeluoikeudetOnnistuneet = ovaraService.muodostaOpiskeluoikeusSiirtotiedostot(params)

      val paivittaisetTulos = if (operaatio.paivittaiset) {
        LOG.info(s"(${params.executionId}) Muodostetaan paivittaiset siirtotiedostot (valintadata, harkinnanvaraiset, ensikertalaisuudet)")
        ovaraService.muodostaPaivittaisetHauille(params)
      } else MuodostamisTulos(0, Map.empty)

      val errorMessage = if (paivittaisetTulos.epaonnistuneetHaut.nonEmpty)
        Some(s"Epäonnistuneet haut: ${paivittaisetTulos.epaonnistuneetHaut.map((oid, msg) => s"$oid: $msg").mkString(", ")}")
      else None
      //Tulkitaan onnistuneeksi operaatioksi sellainenkin muodostus, jossa joillekin hauille tapahtui virheitä.
      kantaOperaatiot.paataSiirtotiedostoOperaatio(
        operaatio.id,
        success = true,
        errorMessage,
        Map("valintadata" -> paivittaisetTulos.onnistuneet, "opiskeluoikeudet" -> opiskeluoikeudetOnnistuneet)
      )
      // Valmistumismerkintä CloudWatchin lokimetriikkaa varten: cloud-basen suorituspalvelu-metrics-stack
      // hälyttää, jos tätä riviä ei ole lokitettu määräajassa. Lokitetaan vain loppuun asti ajetusta
      // operaatiosta (ei silloin kun ajo ohitetaan käynnissä olevan operaation takia tai se kaatuu).
      LOG.logOperation(LogMetricsOperation.OVARASIIRTOTIEDOSTOT)
    } catch {
      case e: Exception =>
        LOG.error(s"(${params.executionId}) Operaatio epäonnistui odottamattomasti", e)
        kantaOperaatiot.paataSiirtotiedostoOperaatio(operaatio.id, false, Some(e.getMessage), Map.empty)
        System.exit(1)
    }
    System.exit(0)
  }
}

object OvaraApp {

  def main(args: Array[String]): Unit =
    val app = new SpringApplication(classOf[OvaraApp])
    // Lokit kirjoitetaan stdoutiin JSON-muodossa (logback.xml), joten tekstimuotoinen banneri jätetään pois.
    app.setBannerMode(Banner.Mode.OFF)
    app.run(args*)
}
