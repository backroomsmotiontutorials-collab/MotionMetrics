package com.motionmetrics

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {
    private lateinit var store: Store
    private lateinit var collector: Collector
    private lateinit var nav: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var page: LinearLayout
    private lateinit var graphs: MutableList<GraphCfg>
    private lateinit var draft: Profile

    private val tabs = listOf("Dashboard", "HUD Editor", "Graphs", "Performance", "Settings")
    private val colorNames = listOf("Orange", "White", "Green", "Cyan", "Yellow", "Red")
    private val colors = listOf(Color.rgb(255, 122, 26), Color.WHITE, Color.rgb(80, 220, 120),
        Color.rgb(70, 200, 255), Color.rgb(255, 215, 60), Color.rgb(255, 80, 80))
    private val ranges = listOf(30, 60, 300, 900, 0)

    private var tab = 0
    private var range = 60
    private var lastGraphDraw = 0L
    private var refresh: () -> Unit = {}
    private val update: () -> Unit = { refresh() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(this)
        collector = Collector(this)
        graphs = store.graphs()
        draft = store.profile()

        val root = column().apply { setBackgroundColor(Color.rgb(12, 12, 14)) }
        nav = row()
        page = column().apply { setPadding(dp(16), dp(8), dp(16), dp(24)) }
        scroll = ScrollView(this).apply { addView(page) }
        root.addView(nav)
        root.addView(scroll, LinearLayout.LayoutParams(MATCH, 0, 1f))
        setContentView(root)
        show(0)
        if (store.autoStart && !Monitor.running) window.decorView.post { setMonitoring(true) }
    }

    override fun onStart() {
        super.onStart()
        Monitor.listeners.add(update)
        show(tab)
    }

    override fun onStop() {
        Monitor.listeners.remove(update)
        super.onStop()
    }

    private fun setMonitoring(on: Boolean) {
        val i = Intent(this, MonitorService::class.java)
        if (on) startForegroundService(i) else stopService(i)
        window.decorView.postDelayed({ show(tab) }, 300)
    }

    private fun show(index: Int) {
        val keep = if (index == tab) scroll.scrollY else 0
        val changed = index != tab
        tab = index
        nav.removeAllViews()
        tabs.forEachIndexed { i, name ->
            nav.addView(button(name, i == tab) { show(i) }, LinearLayout.LayoutParams(0, WRAP, 1f))
        }
        page.removeAllViews()
        refresh = {}
        when (tab) {
            0 -> dashboard()
            1 -> hudEditor()
            2 -> graphsTab()
            3 -> performance()
            else -> settings()
        }
        if (changed) {
            page.alpha = 0f
            page.animate().alpha(1f).setDuration(180).start()
        }
        scroll.post { scroll.scrollTo(0, keep) }
    }

    // ---------- Dashboard ----------

    private fun dashboard() {
        val status = card()
        page.add(button(if (Monitor.running) "Stop monitoring" else "Start monitoring", true) {
            setMonitoring(!Monitor.running)
        })
        page.add(button("Open HUD window (not drawn over VR games)") { openHud() })

        val cards = Metric.values().toList().chunked(3).flatMap { group ->
            val r = row()
            val views = group.map { m ->
                m to card().also { r.addView(it, LinearLayout.LayoutParams(0, MATCH, 1f).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) }) }
            }
            page.add(r)
            views
        }
        val info = card().also { page.add(it) }
        page.addView(status, 0)

        refresh = {
            val s = Monitor.latest.takeIf { Monitor.running }
            cards.forEach { (m, v) -> v.text = "${m.label}\n${m.format(s?.get(m))}" }
            val log = when {
                !collector.hasLogPermission() -> "VR stats off. FPS and GPU need one adb command (see Settings)."
                Monitor.vrLive -> "Receiving VR runtime stats."
                else -> "Log permission granted, no VR stats arriving. Open a VR app, or restart monitoring and allow log access."
            }
            val health = when {
                !Monitor.running -> "Monitoring stopped"
                Monitor.warnings.isEmpty() -> "Monitoring · no warnings"
                else -> Monitor.warnings.joinToString(" · ")
            }
            status.text = "$health\n$log"
            val charging = collector.battery()?.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            val up = SystemClock.elapsedRealtime() / 1000
            info.text = "${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE}\n" +
                "Uptime ${up / 3600}h ${up % 3600 / 60}m · Battery " +
                when (charging) {
                    BatteryManager.BATTERY_STATUS_CHARGING -> "charging"
                    BatteryManager.BATTERY_STATUS_FULL -> "full"
                    null, -1 -> "state N/A"
                    else -> "not charging"
                }
        }
        refresh()
    }

    private fun openHud() = startActivity(Intent(this, HudActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT))

    // ---------- HUD editor ----------

    private fun hudEditor() {
        val preview = HudView(this, draft, true)
        val chosen = card()
        fun sel() = draft.widgets.getOrNull(preview.selected)
        fun describe() {
            chosen.text = sel()?.let { "Selected: ${it.metric.label} (size ${"%.1f".format(it.scale)}x)" }
                ?: "Point at a widget to select it, then drag to move."
        }
        preview.onSelect = { describe() }

        val profiles = row()
        for (i in 0..2) profiles.addView(button("Profile ${i + 1}", i == store.profileIndex) {
            store.profileIndex = i
            draft = store.profile()
            show(1)
        }, LinearLayout.LayoutParams(0, WRAP, 1f))
        page.add(profiles)
        page.add(preview, dp(340))
        page.add(chosen)

        page.add(buttons(
            "Add widget" to {
                pickMetric { m ->
                    draft.widgets.add(Widget(m, 0.3f, 0.3f, 1f, Color.WHITE))
                    preview.selected = draft.widgets.lastIndex
                    describe(); preview.invalidate()
                }
            },
            "Remove" to {
                if (sel() != null) draft.widgets.removeAt(preview.selected)
                preview.selected = -1
                describe(); preview.invalidate()
            },
            "Smaller" to { sel()?.let { it.scale = (it.scale - 0.2f).coerceAtLeast(0.6f) }; describe(); preview.invalidate() },
            "Larger" to { sel()?.let { it.scale = (it.scale + 0.2f).coerceAtMost(3f) }; describe(); preview.invalidate() },
            "Color" to { pickColor { c -> sel()?.color = c; preview.invalidate() } }
        ))
        page.add(buttons(
            (if (draft.advanced) "Layout: Advanced" else "Layout: Compact") to { draft.advanced = !draft.advanced; show(1) },
            (if (draft.background) "Backgrounds: on" else "Backgrounds: off") to { draft.background = !draft.background; show(1) },
            "Remove HUD graphs" to { draft.graphs.clear(); preview.invalidate() }
        ))
        slider("Opacity", 20, 100, draft.opacity, "%") { draft.opacity = it; preview.invalidate() }
        slider("Font size", 10, 40, draft.fontSize, "") { draft.fontSize = it; preview.invalidate() }
        slider("Spacing", 0, 24, draft.spacing, "") { draft.spacing = it; preview.invalidate() }
        page.add(button("Apply and save", true) { store.saveProfile(draft); toast("Profile saved") })
        page.add(button("Discard changes") { draft = store.profile(); show(1) })
        describe()
        refresh = { preview.invalidate() }
    }

    // ---------- Graphs ----------

    private fun graphsTab() {
        val top = row()
        ranges.forEach { r ->
            val name = when (r) { 0 -> "Session"; 30 -> "30 s"; else -> "${r / 60} min" }
            top.addView(button(name, r == range) { range = r; show(2) }, LinearLayout.LayoutParams(0, WRAP, 1f))
        }
        page.add(top)
        val views = mutableListOf<GraphView>()
        page.add(buttons(
            "Add graph" to { pickMetric { graphs.add(GraphCfg(it, false, store.accent, true)); saveGraphs() } },
            "Zoom in" to { views.forEach { if (it.rangeSec != 0) it.rangeSec = maxOf(it.rangeSec / 2, 10); it.invalidate() } },
            "Zoom out" to { views.forEach { if (it.rangeSec != 0) it.rangeSec = minOf(it.rangeSec * 2, 14400); it.invalidate() } },
            "Jump to now" to { views.forEach { it.offsetMs = 0; it.invalidate() } }
        ))

        graphs.forEachIndexed { i, cfg ->
            if (cfg.visible) {
                val g = GraphView(this, cfg)
                g.rangeSec = range
                views.add(g)
                page.add(g, dp(170))
            } else {
                page.add(card().apply { text = "${cfg.metric.label} (hidden)" })
            }
            page.add(buttons(
                (if (cfg.area) "Area" else "Line") to { cfg.area = !cfg.area; saveGraphs() },
                "Color" to { pickColor { cfg.color = it; saveGraphs() } },
                (if (cfg.visible) "Hide" else "Show") to { cfg.visible = !cfg.visible; saveGraphs() },
                "Up" to { if (i > 0) { graphs.add(i - 1, graphs.removeAt(i)); saveGraphs() } },
                "To HUD" to {
                    val p = store.profile()
                    if (cfg.metric !in p.graphs && p.graphs.size < 3) p.graphs.add(cfg.metric)
                    store.saveProfile(p)
                    draft = p.copy()
                    toast("HUD holds up to 3 graphs")
                },
                "Remove" to { graphs.removeAt(i); saveGraphs() }
            ))
        }
        refresh = {
            val now = SystemClock.elapsedRealtime()
            if (now - lastGraphDraw >= store.graphMs) {
                lastGraphDraw = now
                views.forEach { it.invalidate() }
            }
        }
    }

    private fun saveGraphs() {
        store.saveGraphs(graphs)
        show(2)
    }

    // ---------- Performance and benchmarking ----------

    private fun performance() {
        val warn = card().also { page.add(it) }
        val bench = card().also { page.add(it) }
        page.add(button(if (Monitor.benchStart > 0) "Stop and save benchmark" else "Start benchmark", true) {
            if (Monitor.benchStart > 0) Monitor.stopBench(store)
            else {
                Monitor.startBench()
                if (!Monitor.running) setMonitoring(true)
            }
            show(3)
        })
        val stats = card().also { page.add(it) }

        page.add(heading("Saved benchmarks (newest first, compared with the one before)"))
        val saved = store.benchmarks()
        val date = SimpleDateFormat("MMM d, HH:mm", Locale.US)
        saved.forEachIndexed { i, b ->
            val prev = saved.getOrNull(i + 1)
            val lines = Metric.values().mapNotNull { m ->
                val o = b.optJSONObject(m.name) ?: return@mapNotNull null
                val avg = o.getDouble("avg").toFloat()
                val delta = prev?.optJSONObject(m.name)?.let { " (%+.1f)".format(avg - it.getDouble("avg")) } ?: ""
                "${m.label}: avg ${m.format(avg)}$delta, min ${m.format(o.getDouble("min").toFloat())}, max ${m.format(o.getDouble("max").toFloat())}"
            }
            val fps = if (b.has(Metric.FPS.name)) "" else "\nFPS: not measured (no VR runtime stats)"
            page.add(card().apply {
                text = "${date.format(Date(b.getLong("time")))} · ${b.getLong("seconds")} s\n${lines.joinToString("\n")}$fps"
            })
        }
        if (saved.isEmpty()) page.add(card().apply { text = "None yet." })
        else page.add(button("Delete saved benchmarks") { confirm("Delete all benchmarks?") { store.clearBenchmarks(); show(3) } })

        refresh = {
            warn.text = if (Monitor.warnings.isEmpty()) "No active warnings" else Monitor.warnings.joinToString("\n")
            bench.text = if (Monitor.benchStart > 0) "Benchmark running: ${Monitor.benchSeconds()} s, ${Monitor.bench.size} samples"
            else "No benchmark running"
            stats.text = "Session statistics\n" + Metric.values().joinToString("\n") { m ->
                val st = Stats.of(Monitor.history.mapNotNull { it[m] })
                if (st == null) "${m.label}: N/A"
                else "${m.label}: avg ${m.format(st.avg)}, min ${m.format(st.min)}, max ${m.format(st.max)}, trend ${"%+.1f".format(st.trend)}"
            }
        }
        refresh()
    }

    // ---------- Settings ----------

    private fun settings() {
        page.add(heading("Overlay over VR games"))
        page.add(card().apply {
            text = "Motion Metrics cannot draw over immersive apps. Meta's OVR Metrics Tool has its own persistent overlay: " +
                "install it, then turn on Enable Persistent Overlay."
        })
        page.add(button("Open OVR Metrics Tool") {
            val i = packageManager.getLaunchIntentForPackage("com.oculus.ovrmonitormetricsservice")
            if (i == null) toast("OVR Metrics Tool is not installed") else startActivity(i)
        })
        page.add(heading("VR statistics (FPS, GPU, clocks)"))
        page.add(card().apply {
            setTextIsSelectable(true)
            text = "Permission: ${if (collector.hasLogPermission()) "granted" else "not granted"}\n" +
                "From a computer with the headset in developer mode:\n" +
                "adb shell pm grant $packageName android.permission.READ_LOGS\n" +
                "Then restart the app, start monitoring and allow log access. The app reads only the VrApi tag."
        })
        page.add(heading("Monitoring"))
        slider("Metric update interval", 1, 10, store.metricMs / 1000, " s") { store.metricMs = it * 1000 }
        slider("Graph update interval", 1, 10, store.graphMs / 1000, " s") { store.graphMs = it * 1000 }
        toggle("Battery saver (sample every 5 s or slower)", store.batterySaver) { store.batterySaver = it }
        toggle("Start monitoring when the app opens", store.autoStart) { store.autoStart = it }
        toggle("Beep on warnings (at most every 30 s)", store.beep) { store.beep = it }
        page.add(heading("Warning thresholds"))
        slider("Low FPS below", 20, 120, store.minFps, "") { store.minFps = it }
        slider("High CPU above", 50, 100, store.maxCpu, "%") { store.maxCpu = it }
        slider("High GPU above", 50, 100, store.maxGpu, "%") { store.maxGpu = it }
        slider("High temperature above", 30, 90, store.maxTemp, " °C") { store.maxTemp = it }
        slider("Low battery below", 5, 50, store.minBattery, "%") { store.minBattery = it }
        page.add(heading("Appearance"))
        page.add(button("Accent color") { pickColor { store.accent = it; show(4) } })
        toggle("New HUD profiles use Advanced mode", store.defaultAdvanced) { store.defaultAdvanced = it }
        slider("HUD opacity (current profile)", 20, 100, store.profile().opacity, "%") {
            val p = store.profile()
            p.opacity = it
            store.saveProfile(p)
            draft = p.copy()
        }
        page.add(button("Reset all settings") {
            confirm("Delete all settings, profiles and benchmarks?") {
                store.reset()
                graphs = store.graphs()
                draft = store.profile()
                show(4)
            }
        })
    }

    // ---------- Widgets ----------

    private val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
    private val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun row() = LinearLayout(this)

    private fun rounded(color: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(12).toFloat()
    }

    private fun LinearLayout.add(v: View, height: Int = WRAP) =
        addView(v, LinearLayout.LayoutParams(MATCH, height).apply { setMargins(0, dp(4), 0, dp(4)) })

    private fun card() = TextView(this).apply {
        setTextColor(Color.WHITE)
        textSize = 16f
        setPadding(dp(14), dp(12), dp(14), dp(12))
        background = rounded(Color.rgb(28, 28, 33))
    }

    private fun heading(s: String) = TextView(this).apply {
        text = s
        textSize = 18f
        setTextColor(store.accent)
        setPadding(0, dp(12), 0, dp(4))
    }

    private fun button(label: String, primary: Boolean = false, action: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        setTextColor(if (primary) Color.BLACK else Color.WHITE)
        background = rounded(if (primary) store.accent else Color.rgb(44, 44, 52))
        setOnClickListener { action() }
    }

    private fun buttons(vararg items: Pair<String, () -> Unit>) = row().also { r ->
        items.forEach { (label, action) ->
            r.addView(button(label, false, action), LinearLayout.LayoutParams(0, WRAP, 1f).apply { setMargins(dp(3), 0, dp(3), 0) })
        }
    }

    private fun toggle(label: String, value: Boolean, set: (Boolean) -> Unit) {
        page.add(button("$label: ${if (value) "on" else "off"}") { set(!value); show(tab) })
    }

    private fun slider(label: String, min: Int, max: Int, value: Int, unit: String, set: (Int) -> Unit) {
        val text = card().apply { this.text = "$label: $value$unit" }
        val bar = SeekBar(this).apply {
            this.max = max - min
            progress = (value - min).coerceIn(0, max - min)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    text.text = "$label: ${p + min}$unit"
                    set(p + min)
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        page.add(text)
        page.add(bar, dp(40))
    }

    private fun pickMetric(done: (Metric) -> Unit) {
        AlertDialog.Builder(this).setTitle("Metric")
            .setItems(Metric.values().map { it.label }.toTypedArray()) { _, i -> done(Metric.values()[i]) }
            .show()
    }

    private fun pickColor(done: (Int) -> Unit) {
        AlertDialog.Builder(this).setTitle("Color")
            .setItems(colorNames.toTypedArray()) { _, i -> done(colors[i]) }
            .show()
    }

    private fun confirm(message: String, yes: () -> Unit) {
        AlertDialog.Builder(this).setMessage(message)
            .setPositiveButton("Yes") { _, _ -> yes() }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun toast(s: String) = android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show()
}
