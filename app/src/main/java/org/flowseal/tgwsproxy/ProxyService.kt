package org.flowseal.tgwsproxy

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.ConnectivityManager.NetworkCallback
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import org.json.JSONArray
import java.io.File
import java.util.concurrent.Executors

class ProxyService : Service() {
    private val worker = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private var pythonModule: com.chaquo.python.PyObject? = null
    @Volatile private var stopping = false
    @Volatile private var pendingStart = false
    private var networkCallback: NetworkCallback? = null
    private var networkSignature: String? = null
    private var lastTrafficRefresh = 0L
    private var lastNotificationCountdown: String? = null
    private val networkRefresh = Runnable { refreshDefaultNetwork() }

    override fun onCreate() {
        super.onCreate()
        runningService = this
        val connectivity = getSystemService(ConnectivityManager::class.java)
        networkSignature = activeNetworkSignature(connectivity)
        networkCallback = object : NetworkCallback() {
            override fun onAvailable(network: Network) = queueNetworkRefresh()
            override fun onLost(network: Network) = queueNetworkRefresh()
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) = queueNetworkRefresh()
        }
        runCatching { connectivity.registerDefaultNetworkCallback(networkCallback!!) }
    }

    private fun queueNetworkRefresh() {
        handler.removeCallbacks(networkRefresh)
        handler.postDelayed(networkRefresh, 1200)
    }

    private fun refreshDefaultNetwork() {
        val connectivity = getSystemService(ConnectivityManager::class.java)
        val next = activeNetworkSignature(connectivity)
        val old = networkSignature
        networkSignature = next
        if (old == null || old == next || !Prefs.boolean(this, Prefs.RUNNING, false)) return
        val reset = runCatching { pythonModule?.callAttr("network_changed")?.toBoolean() == true }.getOrDefault(false)
        appendLog("INFO Смена сети обнаружена ($old → $next); обновление соединений${if (reset) " запрошено" else " не удалось запустить"}")
        updateNotification("Обновляю соединения после смены сети")
    }

    private fun activeNetworkSignature(connectivity: ConnectivityManager): String {
        val network = connectivity.activeNetwork ?: return "none"
        val capabilities = connectivity.getNetworkCapabilities(network) ?: return "$network|unknown"
        val transport = when {
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cell"
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
            else -> "other"
        }
        return "$network|$transport|${capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)}"
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            pendingStart = false
            stopProxy()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_AUTO_STOP) {
            pendingStart = false
            appendLog("INFO Таймер автоотключения сработал")
            stopProxy()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_RESTART) {
            restartProxy(startId)
            return START_STICKY
        }
        if (stopping) {
            pendingStart = true
            Prefs.defaults(this).edit().putBoolean(Prefs.STARTING, true).apply()
            updateNotification("Запуск после остановки…")
            return START_STICKY
        }
        val prefs = Prefs.defaults(this)
        if (pythonModule != null || Prefs.boolean(this, Prefs.RUNNING, false)
            || Prefs.boolean(this, Prefs.STARTING, false)) return START_STICKY
        createChannel()
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification("Запуск прокси…"),
            if (Build.VERSION.SDK_INT >= 34) android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0)
        prefs.edit().putBoolean(Prefs.RUNNING, false).putBoolean(Prefs.STARTING, true).apply()
        prefs.edit().putString("traffic_up", "0").putString("traffic_down", "0").apply()
        worker.execute {
            try {
                val requestedPort = Prefs.int(this, "port", 1443)
                val key = Prefs.ensureSecret(this)
                val fakeTls = Prefs.string(this, "fake_tls", "")
                                if (!Python.isStarted()) Python.start(AndroidPlatform(this))
                val python = Python.getInstance()
                val updatedSource = File(filesDir, "upstream/active")
                if (File(updatedSource, "proxy/__init__.py").isFile) {
                    python.getModule("sys").get("path")?.callAttr("insert", 0, updatedSource.absolutePath)
                }
                val module = python.getModule("android_proxy")
                pythonModule = module
                val p = Prefs.defaults(this)
                val cf = Prefs.boolean(this, "cf", true)
                val ok = module.callAttr(
                    "start",
                    requestedPort, key,
                    Prefs.string(this, "dc", Prefs.DEFAULT_DC),
                    Prefs.int(this, "pool", 0),
                    if (Prefs.boolean(this, "cf_custom_enabled", false)) Prefs.string(this, "cf_domains", "") else "",
                    if (Prefs.boolean(this, "worker_enabled", false)) Prefs.string(this, "worker_domains", "") else "",
                    Prefs.boolean(this, "h2", true), cf, !Prefs.boolean(this, "disable_secure", false),
                    fakeTls, Prefs.boolean(this, "test_dc", false),
                    Prefs.boolean(this, "proxy_protocol", false), Prefs.int(this, "buffer_kb", 256),
                    Prefs.boolean(this, "verbose", false), File(filesDir, "tg-ws-proxy.log").absolutePath,
                    Prefs.string(this, "log_max_mb", "5")
                ).toBoolean()
                if (!ok) {
                    if (stopping) return@execute
                    prefs.edit().putBoolean(Prefs.RUNNING, false).putBoolean(Prefs.STARTING, false).apply()
                    val reason = module.callAttr("get_failure").toString().ifBlank { "Не удалось запустить прокси (порт занят или ошибка конфигурации)." }
                    appendLog("ERROR $reason")
                    updateNotification("Ошибка запуска")
                    stopSelf()
                    return@execute
                }
                if (stopping) {
                    runCatching { module.callAttr("request_stop") }
                    return@execute
                }
                prefs.edit()
                    .putInt("active_port", requestedPort)
                    .putString("active_secret", key)
                    .putString("active_fake_tls", fakeTls)
                    .apply()
                prefs.edit().putBoolean(Prefs.RUNNING, true).putBoolean(Prefs.STARTING, false).apply()
                scheduleAutoStop()
                updateNotification("Прокси включён")
                handler.post(logPump)
            } catch (t: Throwable) {
                if (stopping) return@execute
                prefs.edit().putBoolean(Prefs.RUNNING, false).putBoolean(Prefs.STARTING, false).apply()
                appendLog("ERROR ${t.message ?: t.javaClass.simpleName}")
                updateNotification("Ошибка запуска")
                stopSelf()
            }
        }
        return START_STICKY
    }

    private val logPump = object : Runnable {
        override fun run() {
            if (handleExpiredTimer()) return
            val module = pythonModule ?: return
            try {
                val data = JSONArray(module.callAttr("drain_logs").toString())
                if (data.length() > 0) {
                    appendLogs(List(data.length()) { data.getJSONObject(it).optString("message") })
                }
                val alive = module.callAttr("is_running").toBoolean()
                if (SystemClock.elapsedRealtime() - lastTrafficRefresh >= 15_000) {
                    lastTrafficRefresh = SystemClock.elapsedRealtime()
                    updateTrafficNotification(module)
                }
                if (!alive && !stopping) {
                    Prefs.defaults(this@ProxyService).edit()
                        .putBoolean(Prefs.RUNNING, false).putBoolean(Prefs.STARTING, false).apply()
                    updateNotification("Прокси остановлен")
                    stopSelf()
                    return
                }
            } catch (_: Throwable) { }
            if (!stopping) handler.postDelayed(this, 5000)
        }
    }

    private fun stopProxy() {
        if (stopping) return
        stopping = true
        cancelAutoStop()
        Prefs.defaults(this).edit().putBoolean(Prefs.RUNNING, false).putBoolean(Prefs.STARTING, false).apply()
        handler.removeCallbacks(logPump)
        worker.execute {
            val module = pythonModule
            try { module?.callAttr("request_stop") } catch (_: Throwable) { }
            val fullyStopped = module == null || runCatching {
                module.callAttr("wait_stopped", 17.0).toBoolean()
            }.getOrDefault(false)
            if (!fullyStopped) {
                pendingStart = false
                stopping = false
                Prefs.defaults(this).edit().putBoolean(Prefs.RUNNING, false).putBoolean(Prefs.STARTING, false).apply()
                appendLog("ERROR Не удалось полностью остановить предыдущий прокси; повторный запуск отменён, чтобы не создать второй сервер.")
                updateNotification("Не удалось завершить остановку")
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return@execute
            }
            pythonModule = null
            appendLog("INFO Остановка прокси запрошена")
            val restart = pendingStart
            pendingStart = false
            stopping = false
            Prefs.defaults(this).edit().putBoolean(Prefs.RUNNING, false).putBoolean(Prefs.STARTING, false).apply()
            if (restart) {
                appendLog("INFO Запускаю прокси после завершения предыдущего соединения")
                handler.post { onStartCommand(Intent(this, ProxyService::class.java).setAction(ACTION_START), 0, 0) }
            } else {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    private fun restartProxy(startId: Int) {
        if (stopping) {
            pendingStart = true
            return
        }
        if (!Prefs.boolean(this, Prefs.RUNNING, false) && !Prefs.boolean(this, Prefs.STARTING, false)) return
        pendingStart = true
        handler.removeCallbacks(logPump)
        updateNotification("Перезапуск прокси…")
        stopProxy()
    }

    private fun handleExpiredTimer(): Boolean {
        if (stopping) return false
        val deadline = Prefs.defaults(this).getLong("auto_stop_deadline_elapsed", 0L)
        if (deadline <= 0 || SystemClock.elapsedRealtime() < deadline) return false
        if (Prefs.boolean(this, "auto_restart_enabled", false)) {
            appendLog("INFO Таймер: перезапускаю прокси")
            restartProxy(0)
        } else {
            appendLog("INFO Таймер: останавливаю прокси")
            pendingStart = false
            stopProxy()
        }
        return true
    }

    private fun autoStopPendingIntent(): PendingIntent = PendingIntent.getBroadcast(
        this, AUTO_STOP_REQUEST, Intent(this, AutoStopReceiver::class.java).putExtra("auto_stop", true),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    private fun scheduleAutoStop() {
        val enabled = Prefs.boolean(this, "auto_stop_enabled", true)
        val alarm = getSystemService(android.app.AlarmManager::class.java)
        alarm.cancel(autoStopPendingIntent())
        if (!enabled) {
            Prefs.defaults(this).edit().putLong("auto_stop_deadline_elapsed", 0L).apply()
            return
        }
        val hours = Prefs.string(this, "auto_stop_hours", "3").toIntOrNull()?.coerceIn(1, 24) ?: 3
        val deadline = SystemClock.elapsedRealtime() + hours * 60L * 60L * 1000L
        Prefs.defaults(this).edit().putLong("auto_stop_deadline_elapsed", deadline).apply()
        alarm.setAndAllowWhileIdle(android.app.AlarmManager.ELAPSED_REALTIME_WAKEUP, deadline, autoStopPendingIntent())
        appendLog("INFO Автоотключение запланировано через $hours ч")
    }

    private fun cancelAutoStop() {
        getSystemService(android.app.AlarmManager::class.java).cancel(autoStopPendingIntent())
        Prefs.defaults(this).edit().putLong("auto_stop_deadline_elapsed", 0L).apply()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        cancelAutoStop()
        networkCallback?.let { callback -> runCatching { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(callback) } }
        Prefs.defaults(this).edit().putBoolean(Prefs.RUNNING, false).putBoolean(Prefs.STARTING, false).apply()
        worker.shutdown()
        if (runningService === this) runningService = null
        super.onDestroy()
    }

    private fun appendLog(line: String) = appendLogs(listOf(line))

    @Synchronized
    private fun appendLogs(lines: List<String>) {
        val prefs = Prefs.defaults(this)
        val all = (prefs.getString(Prefs.LOGS, "") ?: "").lines().filter { it.isNotBlank() }.toMutableList()
        val time = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date())
        all += lines.map { "$time  $it" }
        prefs.edit().putString(Prefs.LOGS, all.takeLast(500).joinToString("\n")).apply()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "Управление прокси TGWSP", NotificationManager.IMPORTANCE_DEFAULT)
                    .apply { setSound(null, null); enableVibration(false) }
            )
        }
    }

    private fun notification(text: String): Notification {
        val stopIntent = PendingIntent.getService(this, 2,
            Intent(this, ProxyService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val openIntent = PendingIntent.getActivity(this, 1, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val restartIntent = PendingIntent.getService(this, 3,
            Intent(this, ProxyService::class.java).setAction(ACTION_RESTART),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_proxy_tile)
            .setContentTitle("TGWSP")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(listOf(text, trafficSummary(), autoStopSummary()).filter { it.isNotBlank() }.joinToString("\n")))
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .addAction(android.R.drawable.ic_media_pause, "Остановить", stopIntent)
            .addAction(android.R.drawable.ic_popup_sync, "Перезапустить", restartIntent)
            .build()
    }

    private fun trafficSummary(): String {
        val up = Prefs.string(this, "traffic_up", "0").toLongOrNull() ?: 0L
        val down = Prefs.string(this, "traffic_down", "0").toLongOrNull() ?: 0L
        return "↑ ${humanBytes(up)} отправлено · ↓ ${humanBytes(down)} получено"
    }

    private fun autoStopSummary(): String {
        if (!Prefs.boolean(this, Prefs.RUNNING, false) || !Prefs.boolean(this, "auto_stop_enabled", true)) return ""
        val deadline = Prefs.defaults(this).getLong("auto_stop_deadline_elapsed", 0L)
        if (deadline <= 0L) return ""
        val remainingMinutes = ((deadline - SystemClock.elapsedRealtime()).coerceAtLeast(0L) + 59_999L) / 60_000L
        return "Автоотключение через ${remainingMinutes / 60} ч ${remainingMinutes % 60} мин"
    }

    private fun updateTrafficNotification(module: com.chaquo.python.PyObject) {
        try {
            val value = org.json.JSONObject(module.callAttr("get_traffic").toString())
            val up = value.optLong("up").toString()
            val down = value.optLong("down").toString()
            val prefs = Prefs.defaults(this)
            val changed = prefs.getString("traffic_up", null) != up ||
                prefs.getString("traffic_down", null) != down
            if (changed) prefs.edit().putString("traffic_up", up).putString("traffic_down", down).apply()
            val countdown = autoStopSummary()
            if (changed || countdown != lastNotificationCountdown) {
                lastNotificationCountdown = countdown
                updateNotification("Прокси включён")
            }
        } catch (_: Throwable) { }
    }

    private fun humanBytes(value: Long): String {
        if (value < 1024) return "$value Б"
        val units = arrayOf("КБ", "МБ", "ГБ")
        var amount = value.toDouble()
        var index = -1
        do { amount /= 1024.0; index++ } while (amount >= 1024 && index < units.lastIndex)
        return "%.1f %s".format(java.util.Locale.getDefault(), amount, units[index])
    }

    private fun updateNotification(text: String) {
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(text))
    }

    companion object {
        private var runningService: ProxyService? = null

        // The tile and alarm receiver run on the main thread in the same process.
        fun requestStop(context: Context, fromTimer: Boolean = false) {
            val service = runningService
            if (service == null) {
                context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
                Prefs.defaults(context).edit()
                    .putBoolean(Prefs.RUNNING, false)
                    .putBoolean(Prefs.STARTING, false)
                    .putLong("auto_stop_deadline_elapsed", 0L)
                    .apply()
                return
            }
            if (fromTimer) {
                service.handleExpiredTimer()
                return
            }
            service.pendingStart = false
            service.stopProxy()
        }

        const val ACTION_STOP = "org.flowseal.tgwsproxy.STOP"
        const val ACTION_AUTO_STOP = "org.flowseal.tgwsproxy.AUTO_STOP"
        const val ACTION_START = "org.flowseal.tgwsproxy.START"
        const val ACTION_RESTART = "org.flowseal.tgwsproxy.RESTART"
        private const val AUTO_STOP_REQUEST = 1402
        private const val CHANNEL = "tgwsproxy_controls"
        private const val NOTIFICATION_ID = 1401
    }
}
