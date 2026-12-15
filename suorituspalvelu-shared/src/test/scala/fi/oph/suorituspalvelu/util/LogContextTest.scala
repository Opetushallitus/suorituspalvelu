package fi.oph.suorituspalvelu.util

import org.junit.jupiter.api.{Assertions, Test}
import org.slf4j.MDC

import java.util.concurrent.{Callable, Executors}

class LogContextTest {

  // ajaa funktion toisessa säikeessä, jossa on valmiiksi oma lokikontekstinsa
  private def runInOtherThread[A](f: () => A): A =
    val executor = Executors.newSingleThreadExecutor()
    try
      executor.submit((() => {
        MDC.put(LogContext.PATH_KEY, "/muu")
        f()
      }): Callable[A]).get()
    finally
      executor.shutdown()

  @Test def testCapturedContextIsUsedInOtherThread(): Unit =
    val captured = LogContext(jobName = "testjob")(() => LogContext.capture())

    val (during, after) = runInOtherThread(() => {
      val during = captured(() => (MDC.get(LogContext.JOBNAME_KEY), MDC.get(LogContext.PATH_KEY)))
      (during, (MDC.get(LogContext.JOBNAME_KEY), MDC.get(LogContext.PATH_KEY)))
    })

    // ajon aikana voimassa tallennettu konteksti, sen jälkeen säikeen oma
    Assertions.assertEquals(("testjob", null), during)
    Assertions.assertEquals((null, "/muu"), after)

  @Test def testEmptyCapturedContextLeavesThreadContextUntouched(): Unit =
    MDC.clear()
    val captured = LogContext.capture()

    val during = runInOtherThread(() => captured(() => MDC.get(LogContext.PATH_KEY)))

    Assertions.assertEquals("/muu", during)
}
