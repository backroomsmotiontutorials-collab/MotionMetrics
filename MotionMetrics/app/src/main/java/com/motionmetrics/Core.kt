package com.motionmetrics

// Pure Kotlin (no Android imports), so it can be tested on any JVM.

enum class Metric(val label: String, val unit: String, val source: String) {
    FPS("FPS", "", "VrApi log"),
    CPU("CPU usage", "%", "VrApi log or /proc/stat"),
    GPU("GPU usage", "%", "VrApi log or sysfs"),
    CPU_MHZ("CPU clock", "MHz", "VrApi log or sysfs"),
    GPU_MHZ("GPU clock", "MHz", "VrApi log or sysfs"),
    RAM("RAM used", "%", "Android"),
    CPU_TEMP("CPU temp", "°C", "sysfs (usually blocked)"),
    GPU_TEMP("GPU temp", "°C", "sysfs (usually blocked)"),
    BATTERY_TEMP("Battery temp", "°C", "Android"),
    BATTERY("Battery", "%", "Android"),
    REFRESH("Panel refresh", "Hz", "Android, this window"),
    FRAME_MS("App GPU time", "ms", "VrApi log");

    fun format(v: Float?): String = when {
        v == null -> "N/A"
        this == FRAME_MS || unit == "°C" -> "%.1f %s".format(v, unit)
        else -> "%.0f %s".format(v, unit).trim()
    }
}

class Sample(val time: Long, val values: Map<Metric, Float>) {
    operator fun get(m: Metric): Float? = values[m]
}

/** Reads one statistics line logged by the Quest VR runtime under the "VrApi" tag. */
object VrApiParser {
    private val fps = Regex("""\bFPS=(\d+)(?:/\d+)?""")
    private val clocks = Regex("""(\d+)/(\d+)MHz""")
    private val gpu = Regex("""\bGPU%=(\d+(?:\.\d+)?)""")
    private val cpu = Regex("""\bCPU%=(\d+(?:\.\d+)?)""")
    private val app = Regex("""\bApp=(\d+(?:\.\d+)?)ms""")

    fun parse(line: String): Map<Metric, Float>? {
        val f = fps.find(line)?.groupValues?.get(1)?.toFloatOrNull() ?: return null
        val out = mutableMapOf(Metric.FPS to f)
        clocks.find(line)?.let {
            out[Metric.CPU_MHZ] = it.groupValues[1].toFloat()
            out[Metric.GPU_MHZ] = it.groupValues[2].toFloat()
        }
        // The log reports utilisation as a 0..1 fraction.
        gpu.find(line)?.let { out[Metric.GPU] = it.groupValues[1].toFloat() * 100f }
        cpu.find(line)?.let { out[Metric.CPU] = it.groupValues[1].toFloat() * 100f }
        app.find(line)?.let { out[Metric.FRAME_MS] = it.groupValues[1].toFloat() }
        return out
    }
}

data class Stats(val count: Int, val avg: Float, val min: Float, val max: Float, val trend: Float) {
    companion object {
        /** trend = mean of the newer half minus mean of the older half. */
        fun of(values: List<Float>): Stats? {
            if (values.isEmpty()) return null
            val half = values.size / 2
            val trend = if (half == 0) 0f else
                (values.takeLast(half).average() - values.take(half).average()).toFloat()
            return Stats(values.size, values.average().toFloat(), values.minOrNull()!!, values.maxOrNull()!!, trend)
        }
    }
}

data class Thresholds(val minFps: Int, val maxCpu: Int, val maxGpu: Int, val maxTemp: Int, val minBattery: Int)

fun warnings(s: Sample, t: Thresholds): List<String> {
    val out = mutableListOf<String>()
    fun check(m: Metric, bad: (Float) -> Boolean, text: String) {
        val v = s[m] ?: return
        if (bad(v)) out += "$text: ${m.format(v)}"
    }
    check(Metric.FPS, { it < t.minFps }, "Low FPS")
    check(Metric.CPU, { it > t.maxCpu }, "High CPU")
    check(Metric.GPU, { it > t.maxGpu }, "High GPU")
    check(Metric.CPU_TEMP, { it > t.maxTemp }, "CPU hot")
    check(Metric.GPU_TEMP, { it > t.maxTemp }, "GPU hot")
    check(Metric.BATTERY_TEMP, { it > t.maxTemp }, "Battery hot")
    check(Metric.BATTERY, { it < t.minBattery }, "Low battery")
    return out
}
