package app.kliper

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger

fun startWork(ctx: Context, job: String) {
    ctx.startForegroundService(Intent(ctx, WorkService::class.java).putExtra("job", job))
}

class WorkService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val jobs = AtomicInteger(0)
    private var wake: PowerManager.WakeLock? = null
    private var ticker: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val p = AppState.project
        createChannels()
        startForeground(1, notif("Клипер работает", "Подготовка…", -1f), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        if (wake == null) {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "kliper:work").apply { acquire(6 * 60 * 60 * 1000L) }
        }
        if (ticker == null) {
            ticker = scope.launch {
                while (isActive) {
                    update()
                    delay(1500)
                }
            }
        }
        jobs.incrementAndGet()
        when (intent?.getStringExtra("job")) {
            "scan" -> runScan(p)
            "export" -> runExport(p)
            "transcribe" -> runTranscribe(p)
            "cloud" -> runAi(p) {
                cloudTranscribe(applicationContext, p, p.uri!!)
                if (p.autoUnderstand) aiUnderstand(applicationContext, p)
                if (p.autoCorrect) aiCorrect(applicationContext, p)
            }
            "understand" -> runAi(p) { aiUnderstand(applicationContext, p) }
            "correct" -> runAi(p) { aiCorrect(applicationContext, p) }
            "rate" -> runAi(p) { aiRate(p, p.rateTargets) }
            "montage" -> runAi(p, true) { montage(applicationContext, p) }
            "manga" -> runAi(p, true) { mangaBuild(applicationContext, p, AppState.manga) }
            "topic" -> runAi(p, true, own = true, done = { AppState.topic.status }, track = { AppState.topic.job = it }) { topicBuild(applicationContext, p, AppState.topic) }
            "edits" -> runAi(p, true, own = true, done = { AppState.edits.status }, track = { AppState.edits.job = it }) { buildEdit(applicationContext, p, AppState.edits) }
            "auto" -> runAuto(p)
            "edit" -> runAi(p, true) { exportTimeline(applicationContext, p) }
            "autoclip" -> runAi(p, true) {
                val o = AutoOpts(intArrayOf(3, 5, 8)[p.acCount.coerceIn(0, 2)], intArrayOf(6, 7, 8)[p.acMin.coerceIn(0, 2)])
                val n = autoClipRun(applicationContext, p, p.uri!!, p.name, o) { t, f ->
                    p.aiStatus = t
                    p.trProgress = f
                }
                p.aiStatus = "Готово: клипов $n. Они в «Архиве» и в галерее, папка Movies/Klipper."
            }
            "queue" -> runQueue(p)
            "translate" -> runAi(p, false) { aiTranslate(applicationContext, p, p.translateLang) }
            else -> finishOne(false)
        }
        return START_NOT_STICKY
    }

    private fun runScan(p: Project) {
        val u = p.uri
        if (u == null || p.durMs <= 0L) {
            p.scanning = false
            finishOne(false)
            return
        }
        val gen = p.scanGen
        p.scanJob = scope.launch {
            try {
                val cuts = detectScenes(applicationContext, u, p.durMs) { f -> if (p.scanGen == gen) p.scanProgress = f }
                saveCuts(applicationContext, u, p.durMs, cuts)
                if (p.scanGen == gen) p.cuts = cuts
            } catch (e: Exception) {
            } finally {
                if (p.scanGen == gen) p.scanning = false
                finishOne(false)
            }
        }
    }

    private fun runTranscribe(p: Project) {
        val u = p.uri
        if (u == null || p.durMs <= 0L) {
            p.transcribing = false
            finishOne(false)
            return
        }
        p.trJob = scope.launch {
            try {
                transcribe(applicationContext, p, u)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) {
                    p.trStatus = "Остановлено. Результат сохранён: нажми «Распознать на телефоне», чтобы продолжить."
                } else {
                    AppLog.err("распознавание", e)
                    p.trStatus = "Ошибка распознавания: ${e.message}"
                }
                // Готовое лежит в файле и вернётся при следующем запуске; из памяти убираем, чтобы вернулась кнопка запуска.
                if (p.trProgress < 0.999f) p.segs.clear()
            } finally {
                p.transcribing = false
                finishOne(false)
            }
        }
    }

    // own = true: задача ведёт свой статус (как «Видео по теме») и не занимает общий флаг «ИИ занят».
    private fun runAi(p: Project, notify: Boolean = false, own: Boolean = false, done: () -> String = { AppState.project.status }, track: ((Job) -> Unit)? = null, block: suspend () -> Unit) {
        if (!own) p.aiBusy = true
        val job = scope.launch {
            try {
                block()
            } catch (e: Exception) {
                AppLog.err("ИИ", e)
                if (!own) p.aiStatus = if (e is kotlinx.coroutines.CancellationException) "Остановлено." else "Ошибка ИИ: " + friendlyError(e)
            } finally {
                if (!own) p.aiBusy = false
                finishOne(notify, done())
            }
        }
        if (track != null) track(job) else p.trJob = job
    }

    private fun runQueue(p: Project) {
        AppState.queueRunning = true
        AppState.queueJob = scope.launch {
            try {
                val o = AutoOpts(intArrayOf(3, 5, 8)[p.acCount.coerceIn(0, 2)], intArrayOf(6, 7, 8)[p.acMin.coerceIn(0, 2)])
                for (item in AppState.queue.toList()) {
                    if (item.status.startsWith("готово")) continue
                    item.status = "в работе"
                    try {
                        val n = autoClipRun(applicationContext, p, item.uri, item.name, o) { t, _ ->
                            AppState.queueStatus = item.name + ": " + t
                            item.status = t
                        }
                        item.status = "готово: клипов $n"
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        item.status = "остановлено"
                        throw e
                    } catch (e: Exception) {
                        AppLog.err("очередь", e)
                        item.status = "ошибка: " + friendlyError(e)
                    }
                }
                AppState.queueStatus = "Очередь обработана."
            } catch (e: kotlinx.coroutines.CancellationException) {
                AppState.queueStatus = "Очередь остановлена."
            } finally {
                AppState.queueRunning = false
                finishOne(false)
            }
        }
    }

    private fun runAuto(p: Project) {
        val a = AppState.auto
        a.job = scope.launch {
            try {
                autoLoop(applicationContext, p, a)
            } catch (e: Exception) {
                a.say("Остановлено: " + (e.message ?: ""))
            } finally {
                a.running = false
                finishOne(false)
            }
        }
    }

    private fun runExport(p: Project) {
        val ranges = p.pending
        p.pending = emptyList()
        scope.launch {
            p.safe.clear()
            p.status = "Ищу вебку и лица…"
            safePrepare(applicationContext, p, ranges)
            withContext(Dispatchers.Main) {
                exportClips(applicationContext, p, ranges) { finishOne(true) }
            }
        }
    }

    private fun finishOne(done: Boolean, text: String = AppState.project.status) {
        if (done) notifyDone(text)
        if (jobs.decrementAndGet() <= 0) {
            Handler(Looper.getMainLooper()).post {
                ticker?.cancel()
                ticker = null
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    private fun update() {
        val p = AppState.project
        val n = when {
            p.busy -> notif("Сохраняю клипы", p.status, p.progress)
            p.aiBusy -> notif("ИИ работает", p.aiStatus, p.trProgress)
            AppState.edits.building -> notif("Эдит под музыку", AppState.edits.status, AppState.edits.progress)
            AppState.topic.building -> notif("Видео по теме", AppState.topic.status, AppState.topic.progress)
            p.transcribing -> notif("Распознаю речь", "${(p.trProgress * 100).toInt()}%", p.trProgress)
            p.scanning -> notif("Ищу смены сцен", "${(p.scanProgress * 100).toInt()}%", p.scanProgress)
            AppState.auto.running -> notif("Автопилот стримов", AppState.auto.status, -1f)
            AppState.queueRunning -> notif("Очередь видео", AppState.queueStatus, -1f)
            else -> return
        }
        getSystemService(NotificationManager::class.java).notify(1, n)
    }

    private fun openApp(): PendingIntent = PendingIntent.getActivity(
        this, 0,
        Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE
    )

    private val etas = HashMap<String, EtaCalc>()

    private fun notif(title: String, text0: String, progress: Float): Notification {
        val eta = if (progress in 0f..1f) etas.getOrPut(title) { EtaCalc() }.update(progress, System.currentTimeMillis()) else ""
        val text = if (eta.isNotEmpty()) text0 + " · " + eta else text0
        val b = NotificationCompat.Builder(this, "work")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(tr(title))
            .setContentText(tr(text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openApp())
        if (progress >= 0f) b.setProgress(100, (progress * 100).toInt(), false) else b.setProgress(0, 0, true)
        return b.build()
    }

    private fun notifyDone(text: String) {
        val n = NotificationCompat.Builder(this, "done")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("Клипер")
            .setContentText(text)
            .setAutoCancel(true)
            .setContentIntent(openApp())
            .build()
        getSystemService(NotificationManager::class.java).notify(2, n)
    }

    private fun createChannels() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("work", "Работа Клипера", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel("done", "Готово", NotificationManager.IMPORTANCE_DEFAULT))
    }

    override fun onDestroy() {
        scope.cancel()
        wake?.let { if (it.isHeld) it.release() }
        super.onDestroy()
    }
}
