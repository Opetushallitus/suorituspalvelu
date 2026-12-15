package fi.oph.suorituspalvelu.service

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.scala.DefaultScalaModule
import com.github.kagkarlsson.scheduler.Scheduler
import com.github.kagkarlsson.scheduler.task.{FailureHandler, TaskDescriptor}
import com.github.kagkarlsson.scheduler.task.helper.Tasks
import fi.oph.suorituspalvelu.business.{KantaOperaatiot, Lahdejarjestelma, ParserVersions, VersioEntiteetti}
import fi.oph.suorituspalvelu.integration.{OnrIntegration, SyncResultForHenkilo, TarjontaIntegration, Util}
import fi.oph.suorituspalvelu.integration.client.{HakemuspalveluClientImpl, RetryConfig}
import fi.oph.suorituspalvelu.integration.virta.VirtaClient
import fi.oph.suorituspalvelu.jobs.{SupaJobContext, SupaScheduler}
import fi.oph.suorituspalvelu.parsing.virta.{VirtaParser, VirtaToSuoritusConverter}
import fi.oph.suorituspalvelu.util.{LogContext, LogMetricsOperation, logOperation}
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.{Autowired, Value}
import org.springframework.context.annotation.{Bean, Configuration}
import org.springframework.stereotype.Component

import java.io.ByteArrayInputStream
import java.time.Duration.ofSeconds
import java.time.{Duration, Instant}
import java.util.UUID
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.concurrent.duration.DurationInt
import fi.oph.suorituspalvelu.service.VirtaService.LOG
import org.springframework.beans.factory.InitializingBean
import slick.jdbc.JdbcBackend

import java.util.concurrent.Executors
import scala.collection.immutable
import scala.jdk.CollectionConverters.*

object VirtaService {

  val LOG = LoggerFactory.getLogger(classOf[VirtaService])
}

object VirtaUtil {
  val replacementHetu = "010190-937W"

  //For now, we don't really need/want to store such information.
  def replaceHetusWithPlaceholder(xml: String): String = {
    val start = "<virta:Henkilotunnus>"
    val end = "</virta:Henkilotunnus>"
    val replacement = start + replacementHetu + end
    val pattern = s"(?<=$start).*?(?=$end)".r
    pattern.replaceAllIn(xml, replacement)
  }
}

@Component
class VirtaService(scheduler: SupaScheduler, database: JdbcBackend.JdbcDatabaseDef, tarjontaIntegration: TarjontaIntegration,
                   onrIntegration: OnrIntegration, virtaClient: VirtaClient, hakemuspalveluClient: HakemuspalveluClientImpl,
                   @Value("${integrations.virta.cron}") cron: String, @Value("${integrations.virta.cron-job-enabled}") cronJobEnabled: Boolean) {

  implicit val executionContext: ExecutionContext = ExecutionContext.fromExecutor(Executors.newFixedThreadPool(2))
  implicit val onrRetryConfig: RetryConfig = RetryConfig()

  val mapper = new ObjectMapper()
  mapper.registerModule(DefaultScalaModule)

  final val ONR_TIMEOUT = 5.minutes
  final val HAKEMUSPALVELU_TIMEOUT = 1.minutes
  final val VIRTA_TIMEOUT = 2.minutes //Timeout yhden henkilön tietojen haulle ja persistoinnille

  final val VIRTA_CONCURRENCY = 3

  def persist(oppijaNumero: String, virtaXmls: Seq[String], fetchedAt: Instant, ctx: SupaJobContext): Option[VersioEntiteetti] = {
    val hetulessXmls = virtaXmls.map(xml => VirtaUtil.replaceHetusWithPlaceholder(xml))
    LOG.info(s"(job id: ${ctx.getJobId}) Tallennetaan VIRTA-tiedot henkilölle $oppijaNumero")

    val kantaOperaatiot = KantaOperaatiot(database)
    val versio: Option[VersioEntiteetti] = kantaOperaatiot.tallennaJarjestelmaVersio(oppijaNumero, Lahdejarjestelma.VIRTA, Seq.empty, hetulessXmls, fetchedAt, Lahdejarjestelma.defaultLahdeTunniste(Lahdejarjestelma.VIRTA), None)

    versio.foreach(v => {
      LOG.info(s"(job id: ${ctx.getJobId}) Tallennettiin versio: $v")
      val virtaOpiskelijat = hetulessXmls.flatMap(VirtaParser.parseVirtaOpiskelijat)
      val konvertoidut = VirtaToSuoritusConverter.toOpiskeluoikeudet(virtaOpiskelijat)
      kantaOperaatiot.tallennaVersioonLiittyvatEntiteetit(v, konvertoidut.toSet, Seq.empty, ParserVersions.VIRTA)
      LOG.info(s"(job id: ${ctx.getJobId}) Tallennettiin VIRTA-tiedot oppijanumerolle $oppijaNumero, yhteensä ${konvertoidut.size} suoritusta.")
    })

    versio
  }

  def refreshVirtaForPersonOids(ctx: SupaJobContext, personOids: Set[String]): Seq[SyncResultForHenkilo] = {
    LOG.info(s"(job id ${ctx.getJobId}) Aloitetaan VIRTA-tietojen päivitys henkilöille: ${personOids.mkString(", ")}")
    val masterHenkilot = Await.result(onrIntegration.getMasterHenkilosForPersonOids(personOids), ONR_TIMEOUT).values.toSet
    val masterOids = masterHenkilot.map(_.oidHenkilo)
    val duplikaatit = Await.result(onrIntegration.getAliasesForPersonOids(masterHenkilot.map(_.oidHenkilo)), ONR_TIMEOUT).allOids
      .filter(oid => !masterOids.contains(oid))

    // konstruoidaan lista (henkiloOid, Set[hetu]) tupleja joille sitten suoritetaan Virtahaku, muiden kuin masterhenkilöiden
    // hetut ovat tyhjä joukko
    val virtaHaut = masterHenkilot.map(h => (h.oidHenkilo, h.combinedHetut)) ++ duplikaatit.map(a => (a, Set.empty[String]))
    // Virtahaun tulos käsitellään toisessa säikeessä, jonne lokikonteksti (mm. jobin nimi) ei muuten siirry
    val logContext = LogContext.capture()
    val tulokset = Util.toIterator(virtaHaut.iterator.map((oppijaNumero, hetut) => {
      Future.sequence(Seq(
          Seq(virtaClient.haeTiedotOppijanumerolle(oppijaNumero)),
          hetut.map(hetu => virtaClient.haeTiedotHetulle(hetu))
        ).flatten)
        .map(xmls => logContext(() => SyncResultForHenkilo(oppijaNumero, persist(oppijaNumero, xmls, Instant.now(), ctx), None)))
        .recover {
          case e: Exception =>
            val message = s"(job id ${ctx.getJobId}) Henkilon $oppijaNumero VIRTA-tietojen päivittäminen epäonnistui"
            logContext(() => LOG.error(message, e))
            ctx.reportError(message, Some(e))
            SyncResultForHenkilo(oppijaNumero, None, Some(e))
          case t: Throwable => throw t
        }
    }), VIRTA_CONCURRENCY, VIRTA_TIMEOUT).toList

    val succeeded = tulokset.filter(_.exception.isEmpty)
    val failed = tulokset.filter(_.exception.isDefined)
    LOG.info(s"(job id ${ctx.getJobId}) Päivitettiin onnistuneesti ${succeeded.size} personOidia (sisältäen aliakset) VIRTA-tietojen synkronoinnissa. ${failed.size} henkilön tietojen haussa oli ongelmia.")
    failed.foreach(r => LOG.error(s"(job id ${ctx.getJobId}) Henkilön ${r.henkiloOid} VIRTA-tietojen päivitys epäonnistui: ${r.exception.get.getMessage}"))

    tulokset
  }

  private val refreshOppijaJob = scheduler.registerJob(
    "refresh-virta-for-oppija",
    (ctx, oppijaNumerot) => refreshVirtaForPersonOids(ctx, mapper.readValue(oppijaNumerot, classOf[Set[String]])),
    Seq(Duration.ofSeconds(30),
      Duration.ofSeconds(60))
  )

  def startRefreshForHenkilot(henkiloNumerot: Set[String]): UUID = refreshOppijaJob.run(mapper.writeValueAsString(henkiloNumerot))

  private def refreshVirtaForHaut(ctx: SupaJobContext, hakuOids: Seq[String]): Unit = {
    hakuOids.zipWithIndex.foreach((hakuOid, index) => {
      try
        val henkiloNumerot = Await.result(hakemuspalveluClient.getHaunHakijat(hakuOid), HAKEMUSPALVELU_TIMEOUT).flatMap(_.personOid).toSet
        LOG.info(s"(job id ${ctx.getJobId}) Haetaan VIRTA-tiedot haun $hakuOid hakijoille (${henkiloNumerot.size} henkilöä)")
        refreshVirtaForPersonOids(ctx, henkiloNumerot)
        LOG.info(s"(job id ${ctx.getJobId}) VIRTA-tietojen hakeminen haun $hakuOid hakijoille onnistui")
      catch
        case e: Exception =>
          val message = s"VIRTA-tietojen päivitys haulle $hakuOid epäonnistui"
          LOG.error(s"(job id ${ctx.getJobId}) $message", e)
          ctx.reportError(message, Some(e))
      ctx.updateProgress((index + 1).toDouble / hakuOids.size.toDouble)
    })
  }

  private def refreshVirtaForHautJob(ctx: SupaJobContext, data: String): Unit = {
    val hakuOids: Seq[String] = mapper.readValue(data, classOf[Seq[String]])
    LOG.info(s"(job id ${ctx.getJobId}) Aloitetaan VIRTA-tietojen päivitys valituille hauille (${hakuOids.size} kpl)")
    refreshVirtaForHaut(ctx, hakuOids)
    LOG.info(s"(job id ${ctx.getJobId}) VIRTA-tietojen päivitys valituille hauille (${hakuOids.size} kpl) on valmis")
  }

  private val refreshHautJobHandle = scheduler.registerJob("refresh-virta-for-haut", refreshVirtaForHautJob, Seq.empty)

  def syncVirtaForHaut(hakuOids: Seq[String]): UUID = refreshHautJobHandle.run(mapper.writeValueAsString(hakuOids))

  private def refreshVirtaForAktiivisetHautJob(ctx: SupaJobContext, data: String): Unit = {
    val paivitettavatHaut = tarjontaIntegration.aktiivisetHaut()
    LOG.info(s"(job id ${ctx.getJobId}) Aloitetaan VIRTA-tietojen päivitys aktiivisille hauille (${paivitettavatHaut.size} kpl)")
    refreshVirtaForHaut(ctx, paivitettavatHaut.map(_.oid))
    LOG.info(s"(job id ${ctx.getJobId}) VIRTA-tietojen päivitys aktiivisille hauille (${paivitettavatHaut.size} kpl) on valmis")
  }

  private val refreshAktiivisetHautJobHandle = scheduler.registerJob("refresh-virta-for-aktiiviset-haut", refreshVirtaForAktiivisetHautJob, Seq.empty)

  def syncVirtaForAktiivisetHaut(): UUID = refreshAktiivisetHautJobHandle.run("")

  if(cronJobEnabled) {
    LOG.info(s"Ajastetaan Virta-ajo (virta-refresh-aktiiviset) cronilla $cron koska integrations.virta.cron-job-enabled on $cronJobEnabled")
    scheduler.scheduleJob("virta-refresh-aktiiviset", (ctx, data) => {
      refreshVirtaForAktiivisetHautJob(ctx, data)
      LOG.logOperation(LogMetricsOperation.VIRTAREFRESHAKTIIVISET)
      null
    }, cron)
  } else {
    LOG.info(s"Ei ajasteta Virta-ajoa (virta-refresh-aktiiviset) cronilla $cron koska integrations.virta.cron-job-enabled on $cronJobEnabled")
  }
}
