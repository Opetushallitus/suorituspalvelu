package fi.oph.suorituspalvelu.jobs

import ch.qos.logback.classic.{Level, Logger}
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import fi.oph.suorituspalvelu.BaseIntegraatioTesti
import fi.oph.suorituspalvelu.util.LogContext
import org.junit.jupiter.api.{Assertions, Test}
import org.slf4j.{LoggerFactory, MDC}

import java.time.Duration
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import scala.jdk.CollectionConverters.*

class SupaSchedulerTest extends BaseIntegraatioTesti {

  @Test def testRunBasicJob(): Unit =
    // luodaan scheduler
    val scheduler = SupaScheduler(1, Duration.ofMillis(100), this.datasource, this.kantaOperaatiot, (name, errors) => {})
    val payload = "payload"
    var result: String = null

    // rekisteröidään jobi, joka tallentaa payload-arvon result-muuttujaan
    val testJob = scheduler.registerJob("testjob", (ctx, data) => {
      result = data
    }, Seq.empty)

    // pyöräytetään scheduleria
    scheduler.start()
    waitUntilReady(testJob.run(payload))
    scheduler.stop()

    // jobi ajanut
    Assertions.assertEquals(payload, result)


  @Test def testJobRetries(): Unit =
    // luodaan scheduler
    val scheduler = SupaScheduler(1, Duration.ofMillis(100), this.datasource, this.kantaOperaatiot, (name, errors) => {})
    var failures: Int = 0

    // rekisteröidään jobi joka menee läpi toisella retryllä
    val testJob = scheduler.registerJob("testjob", (ctx, data) => {
      failures += 1
      if(failures<2) throw new RuntimeException()
    }, Seq(Duration.ofMillis(10), Duration.ofMillis(10)))

    // pyöräytetään scheduleria
    scheduler.start()
    waitUntilReady(testJob.run(null))
    scheduler.stop()

    // jobi feilannut kaksi kertaa
    Assertions.assertEquals(2, failures)

  @Test def testScheduledJob(): Unit =
    // luodaan scheduler
    val scheduler = SupaScheduler(1, Duration.ofMillis(100), this.datasource, this.kantaOperaatiot, (name, errors) => {})
    var counter: Int = 0

    // määritellään jobi joka ajaa joka sekunti ja lisää counterin arvoa yhdellä
    scheduler.scheduleJob("testjob", (ctx, data) => {
      counter = Option.apply(data).map(d => d.toInt + 1).getOrElse(0)
      counter.toString
    }, "* * * * * *")

    // pyöräytetään scheduleria ja odotetaan että jobi ajanut kaksi kertaa
    scheduler.start()
    def waitUntilReady(retries: Int = 20): Unit =
      if(retries == 0) Assertions.fail("Jobi ei valmistunut")
      if(counter!=2) {
        Thread.sleep(200)
        waitUntilReady(retries - 1)
      }
    waitUntilReady()
    scheduler.stop()

  /**
   * Kerää SupaSchedulerin lokitapahtumat testin ajaksi ja antaa testille funktion, joka palauttaa ERROR-tason
   * tapahtumat.
   */
  private def withSchedulerErrors(test: (() => Seq[ILoggingEvent]) => Unit): Unit =
    val logger = LoggerFactory.getLogger(classOf[SupaScheduler]).asInstanceOf[Logger]
    val appender = new ListAppender[ILoggingEvent]()
    appender.start()
    logger.addAppender(appender)
    try
      test(() => appender.synchronized {
        appender.list.asScala.toList.filter(_.getLevel == Level.ERROR)
      })
    finally
      logger.detachAppender(appender)

  private def jobName(event: ILoggingEvent): String = event.getMDCPropertyMap.get(LogContext.JOBNAME_KEY)

  private def waitUntil(kuvaus: String, retries: Int = 50)(ehto: => Boolean): Unit =
    if(retries == 0) Assertions.fail(kuvaus)
    if(!ehto)
      Thread.sleep(200)
      waitUntil(kuvaus, retries - 1)(ehto)

  @Test def testJobNameInLogContext(): Unit =
    val scheduler = SupaScheduler(1, Duration.ofMillis(100), this.datasource, this.kantaOperaatiot, (name, errors) => {})
    // jobit ajetaan schedulerin säikeissä ja tulos luetaan testisäikeessä
    val jobNames = new ConcurrentLinkedQueue[String]()

    // rekisteröidään erikseen ajettava ja toistuva jobi, jotka tallentavat lokikontekstissa olevan jobin nimen
    val testJob = scheduler.registerJob("testjob-logcontext", (ctx, data) => {
      jobNames.add(String.valueOf(MDC.get(LogContext.JOBNAME_KEY)))
    }, Seq.empty)
    scheduler.scheduleJob("testjob-logcontext-scheduled", (ctx, data) => {
      jobNames.add(String.valueOf(MDC.get(LogContext.JOBNAME_KEY)))
      null
    }, "* * * * * *")

    // pyöräytetään scheduleria kunnes molemmat jobit on ajettu
    scheduler.start()
    testJob.run(null)
    waitUntil("Jobit eivät valmistuneet")(jobNames.asScala.toSet.size == 2)
    scheduler.stop()

    // kumpikin jobi ajettiin omalla nimellään
    Assertions.assertEquals(Set("testjob-logcontext", "testjob-logcontext-scheduled"), jobNames.asScala.toSet)

  @Test def testFailedJobErrorHasJobName(): Unit =
    withSchedulerErrors(errors => {
      val reported = new ConcurrentLinkedQueue[(String, Seq[String])]()
      val scheduler = SupaScheduler(1, Duration.ofMillis(100), this.datasource, this.kantaOperaatiot,
        (name, errors) => reported.add((name, errors.map(_._1))))

      // rekisteröidään jobi joka raportoi virheen, epäonnistuu eikä yritä uudestaan
      val testJob = scheduler.registerJob("testjob-failing", (ctx, data) => {
        ctx.reportError("raportoitu virhe", None)
        throw new RuntimeException("kaatui")
      }, Seq.empty)

      scheduler.start()
      testJob.run(null)
      waitUntil("Jobin epäonnistumista ei lokitettu")(errors().nonEmpty)
      scheduler.stop()

      // epäonnistuminen lokitettu virheenä jobin nimellä ja syyllä
      Assertions.assertEquals(Seq("testjob-failing"), errors().map(jobName))
      Assertions.assertEquals("kaatui", errors().head.getThrowableProxy.getMessage)
      // ennen kaatumista kerätyt virheet raportoitu
      Assertions.assertEquals(Seq(("testjob-failing", Seq("raportoitu virhe"))), reported.asScala.toSeq)
    })

  @Test def testFailedScheduledJobErrorHasJobName(): Unit =
    withSchedulerErrors(errors => {
      val reported = new ConcurrentLinkedQueue[(String, Seq[String])]()
      val scheduler = SupaScheduler(1, Duration.ofMillis(100), this.datasource, this.kantaOperaatiot,
        (name, errors) => reported.add((name, errors.map(_._1))))

      // määritellään jobi joka ajaa joka sekunti, raportoi virheen ja epäonnistuu
      scheduler.scheduleJob("testjob-failing-scheduled", (ctx, data) => {
        ctx.reportError("raportoitu virhe", None)
        throw new RuntimeException("kaatui")
      }, "* * * * * *")

      scheduler.start()
      waitUntil("Jobin epäonnistumista ei lokitettu")(errors().nonEmpty)
      scheduler.stop()

      // epäonnistuminen lokitettu virheenä jobin nimellä ja syyllä
      Assertions.assertEquals(Set("testjob-failing-scheduled"), errors().map(jobName).toSet)
      Assertions.assertEquals("kaatui", errors().head.getThrowableProxy.getMessage)
      // ennen kaatumista kerätyt virheet raportoitu
      Assertions.assertEquals(("testjob-failing-scheduled", Seq("raportoitu virhe")), reported.peek())
    })
}
