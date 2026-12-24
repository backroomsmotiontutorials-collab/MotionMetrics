package com.motionmetrics

import android.content.Context
import android.graphics.Color
import org.json.JSONArray
import org.json.JSONObject

data class Widget(var metric: Metric, var x: Float, var y: Float, var scale: Float, var color: Int) {
    fun json() = JSONObject().put("m", metric.name).put("x", x.toDouble()).put("y", y.toDouble())
        .put("s", scale.toDouble()).put("c", color)

    companion object {
        fun from(o: JSONObject) = Widget(
            Metric.valueOf(o.getString("m")), o.getDouble("x").toFloat(), o.getDouble("y").toFloat(),
            o.getDouble("s").toFloat(), o.getInt("c")
        )
    }
}

class Profile(
    var advanced: Boolean = false,
    var background: Boolean = true,
    var opacity: Int = 85,
    var fontSize: Int = 18,
    var spacing: Int = 8,
    var widgets: MutableList<Widget> = mutableListOf(),
    var graphs: MutableList<Metric> = mutableListOf()
) {
    fun json() = JSONObject().put("adv", advanced).put("bg", background).put("op", opacity)
        .put("font", fontSize).put("space", spacing)
        .put("w", JSONArray(widgets.map { it.json() }))
        .put("g", JSONArray(graphs.map { it.name }))

    fun copy() = from(json())

    companion object {
        fun from(o: JSONObject): Profile {
            val w = o.getJSONArray("w")
            val g = o.getJSONArray("g")
            return Profile(
                o.getBoolean("adv"), o.getBoolean("bg"), o.getInt("op"), o.getInt("font"), o.getInt("space"),
                MutableList(w.length()) { Widget.from(w.getJSONObject(it)) },
                MutableList(g.length()) { Metric.valueOf(g.getString(it)) }
            )
        }

        fun default(accent: Int) = Profile(
            widgets = mutableListOf(
                Widget(Metric.FPS, 0.02f, 0.04f, 1.4f, accent),
                Widget(Metric.GPU, 0.52f, 0.04f, 1f, Color.WHITE),
                Widget(Metric.CPU, 0.02f, 0.40f, 1f, Color.WHITE),
                Widget(Metric.BATTERY, 0.52f, 0.40f, 1f, Color.WHITE)
            )
        )
    }
}

data class GraphCfg(var metric: Metric, var area: Boolean, var color: Int, var visible: Boolean) {
    fun json() = JSONObject().put("m", metric.name).put("a", area).put("c", color).put("v", visible)

    companion object {
        fun from(o: JSONObject) =
            GraphCfg(Metric.valueOf(o.getString("m")), o.getBoolean("a"), o.getInt("c"), o.getBoolean("v"))
    }
}

class Store(context: Context) {
    private val p = context.getSharedPreferences("motion_metrics", Context.MODE_PRIVATE)

    private fun int(key: String, def: Int) = p.getInt(key, def)
    private fun put(key: String, v: Int) = p.edit().putInt(key, v).apply()

    var accent get() = int("accent", Color.rgb(255, 122, 26)); set(v) = put("accent", v)
    var metricMs get() = int("metricMs", 1000); set(v) = put("metricMs", v)
    var graphMs get() = int("graphMs", 1000); set(v) = put("graphMs", v)
    var minFps get() = int("minFps", 65); set(v) = put("minFps", v)
    var maxCpu get() = int("maxCpu", 90); set(v) = put("maxCpu", v)
    var maxGpu get() = int("maxGpu", 90); set(v) = put("maxGpu", v)
    var maxTemp get() = int("maxTemp", 45); set(v) = put("maxTemp", v)
    var minBattery get() = int("minBattery", 20); set(v) = put("minBattery", v)
    var profileIndex get() = int("profile", 0); set(v) = put("profile", v)

    var batterySaver get() = p.getBoolean("saver", false); set(v) = p.edit().putBoolean("saver", v).apply()
    var autoStart get() = p.getBoolean("auto", false); set(v) = p.edit().putBoolean("auto", v).apply()
    var beep get() = p.getBoolean("beep", false); set(v) = p.edit().putBoolean("beep", v).apply()
    var defaultAdvanced get() = p.getBoolean("defAdv", false); set(v) = p.edit().putBoolean("defAdv", v).apply()

    fun thresholds() = Thresholds(minFps, maxCpu, maxGpu, maxTemp, minBattery)

    fun profile(i: Int = profileIndex): Profile =
        p.getString("profile$i", null)?.let { s -> runCatching { Profile.from(JSONObject(s)) }.getOrNull() }
            ?: Profile.default(accent).also { it.advanced = defaultAdvanced }

    fun saveProfile(profile: Profile, i: Int = profileIndex) =
        p.edit().putString("profile$i", profile.json().toString()).apply()

    fun graphs(): MutableList<GraphCfg> {
        val saved = p.getString("graphs", null)?.let { s ->
            runCatching { JSONArray(s).let { a -> MutableList(a.length()) { GraphCfg.from(a.getJSONObject(it)) } } }.getOrNull()
        }
        return saved ?: mutableListOf(
            GraphCfg(Metric.FPS, false, accent, true),
            GraphCfg(Metric.GPU, true, accent, true)
        )
    }

    fun saveGraphs(g: List<GraphCfg>) = p.edit().putString("graphs", JSONArray(g.map { it.json() }).toString()).apply()

    fun benchmarks(): List<JSONObject> = runCatching {
        val a = JSONArray(p.getString("bench", "[]"))
        List(a.length()) { a.getJSONObject(it) }
    }.getOrDefault(emptyList())

    /** Newest first, keeps the latest 20. */
    fun addBenchmark(result: JSONObject) =
        p.edit().putString("bench", JSONArray(listOf(result) + benchmarks().take(19)).toString()).apply()

    fun clearBenchmarks() = p.edit().remove("bench").apply()

    fun reset() = p.edit().clear().apply()
}
