package com.motionmetrics

import android.Manifest
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.os.BatteryManager
import android.os.SystemClock
import android.view.Display
import java.io.File

/** Gathers real readings. A source that cannot be read is simply left out. */
class Collector(private val context: Context) {
    @Volatile private var vr: Map<Metric, Float> = emptyMap()
    @Volatile private var vrAt = 0L
    private var logcat: Process? = null
    private var lastCpu: Pair<Long, Long>? = null

    fun hasLogPermission() =
        context.checkSelfPermission(Manifest.permission.READ_LOGS) == PackageManager.PERMISSION_GRANTED

    fun vrLive() = SystemClock.elapsedRealtime() - vrAt < 3000

    /** Must be called while the app is in the foreground: Android 13+ asks for log access then. */
    fun startLog() {
        if (logcat != null || !hasLogPermission()) return
        val p = runCatching {
            ProcessBuilder("logcat", "-v", "brief", "-T", "1", "-s", "VrApi").redirectErrorStream(true).start()
        }.getOrNull() ?: return
        logcat = p
        Thread {
            runCatching {
                p.inputStream.bufferedReader().forEachLine { line ->
                    VrApiParser.parse(line)?.let {
                        vr = it
                        vrAt = SystemClock.elapsedRealtime()
                    }
                }
            }
        }.apply { isDaemon = true }.start()
    }

    fun stopLog() {
        logcat?.destroy()
        logcat = null
        vrAt = 0
    }

    fun read(): Sample {
        val out = mutableMapOf<Metric, Float>()

        val mem = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java).getMemoryInfo(mem)
        if (mem.totalMem > 0) out[Metric.RAM] = (mem.totalMem - mem.availMem) * 100f / mem.totalMem

        battery()?.let { b ->
            val level = b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = b.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
            if (level >= 0 && scale > 0) out[Metric.BATTERY] = level * 100f / scale
            val temp = b.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
            if (temp != Int.MIN_VALUE) out[Metric.BATTERY_TEMP] = temp / 10f
        }

        context.getSystemService(DisplayManager::class.java)
            .getDisplay(Display.DEFAULT_DISPLAY)?.let { out[Metric.REFRESH] = it.refreshRate }

        cpuMhz()?.let { out[Metric.CPU_MHZ] = it }
        cpuUsage()?.let { out[Metric.CPU] = it }
        number("/sys/class/kgsl/kgsl-3d0/gpuclk")?.let { out[Metric.GPU_MHZ] = it / 1_000_000f }
        firstLine("/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage")
            ?.removeSuffix("%")?.trim()?.toFloatOrNull()?.let { out[Metric.GPU] = it }
        thermal("cpu")?.let { out[Metric.CPU_TEMP] = it }
        thermal("gpu")?.let { out[Metric.GPU_TEMP] = it }

        // The VR runtime's own numbers win over the generic ones while fresh.
        if (vrLive()) out.putAll(vr)
        return Sample(System.currentTimeMillis(), out)
    }

    fun battery(): Intent? = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))

    private fun firstLine(path: String): String? =
        runCatching { File(path).bufferedReader().use { it.readLine() } }.getOrNull()

    private fun number(path: String): Float? = firstLine(path)?.trim()?.toFloatOrNull()

    private fun cpuMhz(): Float? {
        val all = (0..7).mapNotNull { number("/sys/devices/system/cpu/cpu$it/cpufreq/scaling_cur_freq") }
        return all.maxOrNull()?.div(1000f)
    }

    private fun cpuUsage(): Float? {
        val parts = firstLine("/proc/stat")?.trim()?.split(Regex("\\s+"))?.drop(1)
            ?.mapNotNull { it.toLongOrNull() } ?: return null
        if (parts.size < 5) return null
        val total = parts.take(8).sum()
        val idle = parts[3] + parts[4]
        val prev = lastCpu
        lastCpu = total to idle
        if (prev == null || total <= prev.first) return null
        return (100f * (1f - (idle - prev.second).toFloat() / (total - prev.first))).coerceIn(0f, 100f)
    }

    private fun thermal(kind: String): Float? {
        for (i in 0..60) {
            val dir = "/sys/class/thermal/thermal_zone$i"
            if (firstLine("$dir/type")?.startsWith(kind, ignoreCase = true) != true) continue
            val raw = number("$dir/temp") ?: continue
            val c = if (raw > 1000) raw / 1000f else raw
            if (c in 1f..150f) return c
        }
        return null
    }
}
