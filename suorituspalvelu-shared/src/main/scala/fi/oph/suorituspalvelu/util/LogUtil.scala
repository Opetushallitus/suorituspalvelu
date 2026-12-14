package fi.oph.suorituspalvelu.util

import org.slf4j.{Logger, MDC}

/**
 * Luokka jonka avulla lokiviesteihin voi liittää metatietoa.
 */
object LogContext {

  final val PATH_KEY                  = "path"
  final val OPPIJANUMERO_KEY         = "liiteTunniste"
  final val IDENTITEETTI_KEY          = "identiteetti"
  final val LOGMETRICSOPERATION_KEY   = "logMetricsOperation"
  // Ajossa olevan jobin nimi. AWS CloudWatchin lokimetriikat erottelevat tämän avulla jobien virheet muista virheistä.
  final val JOBNAME_KEY               = "jobName"

  def apply[A](identiteetti: String = null, path: String = null, oppijaNumero: String = null, logMetricsOperation: String = null, jobName: String = null)(f: () => A): A =

    val prevPath = MDC.get(PATH_KEY)
    val prevOppijaNumero = MDC.get(OPPIJANUMERO_KEY)
    val prevIdentiteetti = MDC.get(IDENTITEETTI_KEY)
    val prevLogMetricsOperation = MDC.get(LOGMETRICSOPERATION_KEY)
    val prevJobName = MDC.get(JOBNAME_KEY)

    if(path!=null) MDC.put(PATH_KEY, path);
    if(oppijaNumero!=null) MDC.put(OPPIJANUMERO_KEY, oppijaNumero)
    if(identiteetti!=null) MDC.put(IDENTITEETTI_KEY, identiteetti)
    if(logMetricsOperation!=null) MDC.put(LOGMETRICSOPERATION_KEY, logMetricsOperation)
    if(jobName!=null) MDC.put(JOBNAME_KEY, jobName)

    try
      f()
    finally
      if(path!=null) MDC.put(PATH_KEY, prevPath)
      if(oppijaNumero!=null) MDC.put(OPPIJANUMERO_KEY, prevOppijaNumero)
      if(identiteetti!=null) MDC.put(IDENTITEETTI_KEY, prevIdentiteetti)
      if(logMetricsOperation!=null) MDC.put(LOGMETRICSOPERATION_KEY, prevLogMetricsOperation)
      if(jobName!=null) MDC.put(JOBNAME_KEY, prevJobName)

  /**
   * Tallentaa kutsuhetken lokikontekstin. Palautetulla oliolla koodia voi ajaa samassa kontekstissa toisessa
   * säikeessä (esim. Future-callback tai virtuaalisäie), jonne lokikonteksti ei muuten siirry.
   */
  def capture(): CapturedLogContext = new CapturedLogContext(MDC.getCopyOfContextMap)
}

class CapturedLogContext(context: java.util.Map[String, String]) {

  /**
   * Ajaa funktion tallennetussa lokikontekstissa ja palauttaa sen jälkeen säikeen aiemman kontekstin. Jos
   * tallennettu konteksti on tyhjä, säikeen kontekstiin ei kosketa.
   */
  def apply[A](f: () => A): A =
    if(context==null || context.isEmpty)
      f()
    else
      val prev = MDC.getCopyOfContextMap
      MDC.setContextMap(context)
      try
        f()
      finally
        if(prev!=null) MDC.setContextMap(prev) else MDC.clear()
}

enum LogMetricsOperation:
  case KOSKIPOLLMUUTTUNEET
  case ATARUPOLLMUUTTUNEET
  case VIRTAREFRESHAKTIIVISET
  case YTRREFRESHAKTIIVISET
  case OVARASIIRTOTIEDOSTOT

extension (logger: Logger) {

  // Operaatio jonka avulla lokitetaan tapahtumia AWS CloudWatchin lokimetriikoita varten. Tarkoitus on että varsinaiset
  // operaation tietoa lokittavat kutsut tehdään erikseen.
  def logOperation(operation: LogMetricsOperation): Unit = {
    LogContext(logMetricsOperation = operation.toString)(() =>
      logger.info(s"Operaatio ${operation.toString} valmis"))
  }
}
