package fi.oph.suorituspalvelu.ovara

import ch.qos.logback.classic.{Level, Logger, LoggerContext}
import ch.qos.logback.classic.joran.JoranConfigurator
import ch.qos.logback.classic.spi.{ILoggingEvent, LoggingEvent}
import ch.qos.logback.core.OutputStreamAppender
import ch.qos.logback.core.status.Status
import fi.oph.suorituspalvelu.util.{LogContext, LogMetricsOperation}
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import tools.jackson.databind.json.JsonMapper

import java.nio.charset.StandardCharsets
import scala.jdk.CollectionConverters.*

/**
 * Varmistaa, että ovara-eräajon logback.xml latautuu ilman virheitä ja että lokirivit kirjoitetaan
 * JSON-muodossa samoilla kentillä kuin suorituspalvelu-servicessä.
 */
class OvaraLogbackKonfiguraatioTest {

  private val mapper = JsonMapper.builder().build()

  private def lataaKonfiguraatio(): LoggerContext = {
    val context = new LoggerContext()
    val configurator = new JoranConfigurator()
    configurator.setContext(context)

    val configUrl = getClass.getClassLoader.getResource("logback.xml")
    assertNotNull(configUrl, "logback.xml ei löytynyt classpathilta")
    configurator.doConfigure(configUrl)
    context
  }

  private def lokitaRiviksi(context: LoggerContext, event: LoggingEvent): String = {
    val appender = context.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME).getAppender("JSON")
    assertNotNull(appender, "JSON-appenderia ei ole liitetty root-loggeriin")
    val rivi = new String(appender.asInstanceOf[OutputStreamAppender[ILoggingEvent]].getEncoder.encode(event), StandardCharsets.UTF_8)
    assertEquals(1, rivi.linesIterator.size, s"Lokitapahtuman pitää olla yhdellä rivillä: $rivi")
    rivi
  }

  private def lokitaJsoniksi(context: LoggerContext, event: LoggingEvent): java.util.Map[String, Object] =
    mapper.readValue(lokitaRiviksi(context, event), classOf[java.util.Map[String, Object]])

  // Poikkeus, jonka stack trace on varmasti syvä: heitetään rekursion pohjalta.
  private def syvaPoikkeus(syvyys: Int, viesti: String, cause: Throwable = null): RuntimeException =
    if (syvyys == 0) new RuntimeException(viesti, cause) else syvaPoikkeus(syvyys - 1, viesti, cause)

  private def tapahtuma(logger: Logger, level: Level, viesti: String, throwable: Throwable = null, mdc: Map[String, String] = Map.empty): LoggingEvent = {
    val event = new LoggingEvent(classOf[OvaraLogbackKonfiguraatioTest].getName, logger, level, viesti, throwable, null)
    event.setMDCPropertyMap(mdc.asJava)
    event
  }

  @Test
  def testLogbackKonfiguraatioLatautuuIlmanVirheita(): Unit = {
    val errors = lataaKonfiguraatio().getStatusManager.getCopyOfStatusList.asScala
      .filter(_.getLevel == Status.ERROR)
      .map(s => s"${s.getMessage} ${Option(s.getThrowable).map(_.toString).getOrElse("")}")
      .toList

    assertTrue(errors.isEmpty, s"Logback-konfiguraatiossa virheitä: ${errors.mkString("; ")}")
  }

  @Test
  def testLokiriviOnJsonia(): Unit = {
    val context = lataaKonfiguraatio()
    val logger = context.getLogger(classOf[OvaraRunner])

    val json = lokitaJsoniksi(context, tapahtuma(logger, Level.INFO, s"Operaatio ${LogMetricsOperation.OVARASIIRTOTIEDOSTOT} valmis",
      mdc = Map(LogContext.LOGMETRICSOPERATION_KEY -> LogMetricsOperation.OVARASIIRTOTIEDOSTOT.toString)))

    assertTrue(json.get("time").toString.matches("""\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}\.\d{3}Z"""), s"time: ${json.get("time")}")
    assertEquals("INFO", json.get("level"))
    // Loggerin nimi lyhennetään kuten servicessä (%logger{35}).
    assertEquals("f.o.s.ovara.OvaraRunner", json.get("logger"))
    assertEquals("Operaatio OVARASIIRTOTIEDOSTOT valmis", json.get("message"))
    // MDC-kentät kirjoitetaan juuritasolle, jotta CloudWatchin metriikkasuodatin voi käyttää niitä ($.logMetricsOperation).
    assertEquals("OVARASIIRTOTIEDOSTOT", json.get(LogContext.LOGMETRICSOPERATION_KEY))
    assertFalse(json.containsKey("stack_trace"), "stack_trace ei saisi olla läsnä ilman poikkeusta")
  }

  @Test
  def testPoikkeusLokitetaanTaulukkona(): Unit = {
    val context = lataaKonfiguraatio()
    val logger = context.getLogger(classOf[OvaraRunner])

    val json = lokitaJsoniksi(context, tapahtuma(logger, Level.ERROR, "Operaatio epäonnistui odottamattomasti",
      throwable = new IllegalStateException("boom", new RuntimeException("juurisyy"))))

    assertEquals("ERROR", json.get("level"))
    val stackTrace = json.get("stack_trace").asInstanceOf[java.util.List[String]].asScala.toList
    // Juurisyy kirjoitetaan ensin (rootCauseFirst), käärivä poikkeus sen jälkeen.
    assertTrue(stackTrace.head.contains("juurisyy"), s"Ensimmäinen rivi: ${stackTrace.head}")
    assertTrue(stackTrace.exists(_.contains("boom")), "Käärivän poikkeuksen viestiä ei löytynyt")
  }

  @Test
  def testPitkaStackTraceRajataanAlle16Kilotavun(): Unit = {
    val context = lataaKonfiguraatio()
    val logger = context.getLogger(classOf[OvaraRunner])

    // Fargate pilkkoo yli 16 kt:n rivit useaksi CloudWatch-tapahtumaksi, jolloin JSON hajoaa.
    val poikkeus = syvaPoikkeus(400, "uloin", syvaPoikkeus(400, "keskimmäinen", syvaPoikkeus(400, "juurisyy")))
    val rivi = lokitaRiviksi(context, tapahtuma(logger, Level.ERROR, "Operaatio epäonnistui odottamattomasti", throwable = poikkeus))

    val tavuja = rivi.getBytes(StandardCharsets.UTF_8).length
    assertTrue(tavuja < 16 * 1024, s"Lokirivi on $tavuja tavua, pitäisi olla alle 16 kt")

    // Katkaistunkin rivin pitää olla ehjää JSONia ja juurisyyn pitää säilyä.
    val json = mapper.readValue(rivi, classOf[java.util.Map[String, Object]])
    val stackTrace = json.get("stack_trace").asInstanceOf[java.util.List[String]].asScala.toList
    assertTrue(stackTrace.head.contains("juurisyy"), s"Ensimmäinen rivi: ${stackTrace.head}")
  }
}
