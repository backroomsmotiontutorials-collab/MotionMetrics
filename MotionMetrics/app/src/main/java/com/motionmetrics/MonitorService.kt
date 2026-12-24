package com.motionmetrics

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import org.json.JSONObject

/** Shared state between the service and the screens. Touch only on the main thread. */
object Monitor {
    val history = ArrayList<Sample>()
    var running = false
    var latest: Sample? = null
    var warnings: List<String> = emptyList()
    var vrLive = false
    val listeners = LinkedHashSet<() -> Unit>()

    var benchStart = 0L
    private var benchElapsedStart = 0L
    val bench = ArrayList<Sample>()

    fun add(s: Sample) {
        latest = s
        history.add(s)
        // About 4 hours at one sample per second.
        if (history.size > 15000) history.subList(0, 600).clear()
        if (benchStart > 0 && bench.size < 15000) bench.add(s)
        listeners.toList().forEach { it() }
    }

    fun startBench() {
        bench.clear()
        benchStart = System.currentTimeMillis()
        benchElapsedStart = SystemClock.elapsedRealtime()
    }

    fun benchSeconds() = if (benchStart > 0) (SystemClock.elapsedRealtime() - benchElapsedStart) / 1000 else 0

    fun stopBench(store: Store) {
        if (benchStart == 0L) return
        val result = JSONObject().put("time", benchStart).put("seconds", benchSeconds())
        for (m in Metric.values()) {
            val st = Stats.of(bench.mapNotNull { it[m] }) ?: continue
            result.put(m.name, JSONObject().put("n", st.count).put("avg", st.avg.toDouble())
                .put("min", st.min.toDouble()).put("max", st.max.toDouble()))
        }
        store.addBenchmark(result)
        benchStart = 0
        bench.clear()
    }
}

class MonitorService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var collector: Collector
    private lateinit var store: Store
    private var lastAlert = 0L
    private var tone: ToneGenerator? = null

    private val tick = object : Runnable {
        override fun run() {
            val s = collector.read()
            Monitor.vrLive = collector.vrLive()
            Monitor.warnings = warnings(s, store.thresholds())
            Monitor.add(s)
            getSystemService(NotificationManager::class.java).notify(1, notification(s))
            alert()
            handler.postDelayed(this, if (store.batterySaver) maxOf(store.metricMs, 5000).toLong() else store.metricMs.toLong())
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        collector = Collector(this)
        store = Store(this)
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("monitor", "Monitoring", NotificationManager.IMPORTANCE_LOW))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(1, notification(null))
        Monitor.running = true
        collector.startLog()
        handler.removeCallbacks(tick)
        handler.post(tick)
        return START_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        collector.stopLog()
        tone?.release()
        Monitor.stopBench(store)
        Monitor.running = false
        Monitor.vrLive = false
        Monitor.listeners.toList().forEach { it() }
        super.onDestroy()
    }

    private fun alert() {
        val now = SystemClock.elapsedRealtime()
        if (!store.beep || Monitor.warnings.isEmpty() || now - lastAlert < 30_000) return
        lastAlert = now
        runCatching {
            val t = tone ?: ToneGenerator(AudioManager.STREAM_MUSIC, 60).also { tone = it }
            t.startTone(ToneGenerator.TONE_PROP_BEEP2, 250)
        }
    }

    private fun notification(s: Sample?): Notification {
        val text = if (s == null) "Starting" else
            listOf(Metric.FPS, Metric.GPU, Metric.CPU, Metric.BATTERY).joinToString("  ") { "${it.label} ${it.format(s[it])}" }
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, "monitor")
            .setSmallIcon(R.drawable.icon)
            .setContentTitle(Monitor.warnings.firstOrNull() ?: "Motion Metrics is recording")
            .setContentText(text)
            .setContentIntent(open)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .build()
    }
}
