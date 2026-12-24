package com.motionmetrics

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.MotionEvent
import android.view.View

private fun View.dp(v: Float) = v * resources.displayMetrics.density

/** History of one metric. Drag sideways to scroll. rangeSec = 0 shows the whole session. */
class GraphView(context: Context, private val cfg: GraphCfg) : View(context) {
    var rangeSec = 60
    var offsetMs = 0L
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var lastX = 0f

    override fun onDraw(c: Canvas) {
        val h = height.toFloat()
        val w = width.toFloat()
        paint.style = Paint.Style.FILL
        paint.color = Color.rgb(28, 28, 33)
        c.drawRoundRect(0f, 0f, w, h, dp(12f), dp(12f), paint)

        val all = Monitor.history
        val end = (all.lastOrNull()?.time ?: System.currentTimeMillis()) - offsetMs
        val start = if (rangeSec == 0) all.firstOrNull()?.time ?: (end - 1000) else end - rangeSec * 1000L
        val pts = all.filter { it.time in start..end && it[cfg.metric] != null }

        paint.textSize = dp(14f)
        paint.color = Color.WHITE
        val last = pts.lastOrNull()?.get(cfg.metric)
        c.drawText("${cfg.metric.label}  ${cfg.metric.format(last)}", dp(12f), dp(20f), paint)
        if (pts.isEmpty()) {
            paint.color = Color.GRAY
            c.drawText("No readings in this range", dp(12f), h / 2, paint)
            return
        }

        val max = maxOf(pts.maxOf { it[cfg.metric]!! } * 1.1f, 1f)
        val top = dp(30f)
        val bottom = h - dp(8f)
        val span = maxOf(end - start, 1L).toFloat()
        fun px(s: Sample) = dp(8f) + (s.time - start) / span * (w - dp(16f))
        fun py(s: Sample) = bottom - s[cfg.metric]!! / max * (bottom - top)

        // Break the line where readings are missing instead of bridging the gap.
        val gap = maxOf(Store(context).metricMs * 3L, 16_000L)
        val segments = mutableListOf(mutableListOf(pts.first()))
        for (i in 1 until pts.size) {
            if (pts[i].time - pts[i - 1].time > gap) segments.add(mutableListOf())
            segments.last().add(pts[i])
        }
        for (seg in segments) {
            val line = Path()
            line.moveTo(px(seg[0]), py(seg[0]))
            seg.drop(1).forEach { line.lineTo(px(it), py(it)) }
            if (cfg.area) {
                val fill = Path(line)
                fill.lineTo(px(seg.last()), bottom)
                fill.lineTo(px(seg[0]), bottom)
                fill.close()
                paint.style = Paint.Style.FILL
                paint.color = (cfg.color and 0x00FFFFFF) or 0x44000000
                c.drawPath(fill, paint)
            }
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = dp(2f)
            paint.color = cfg.color
            c.drawPath(line, paint)
            if (seg.size == 1) c.drawCircle(px(seg[0]), py(seg[0]), dp(2f), paint)
        }
        paint.style = Paint.Style.FILL
        paint.color = Color.GRAY
        paint.textSize = dp(11f)
        c.drawText("max %.0f".format(max), w - dp(64f), dp(20f), paint)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (rangeSec == 0) return false
        if (e.action == MotionEvent.ACTION_DOWN) parent.requestDisallowInterceptTouchEvent(true)
        if (e.action == MotionEvent.ACTION_MOVE && width > 0) {
            val oldest = Monitor.history.firstOrNull()?.time ?: return true
            val limit = maxOf(Monitor.history.last().time - oldest - rangeSec * 1000L, 0L)
            offsetMs = (offsetMs + ((e.x - lastX) / width * rangeSec * 1000).toLong()).coerceIn(0L, limit)
            invalidate()
        }
        lastX = e.x
        return true
    }
}

/** Draws a HUD profile. With editable = true, widgets can be selected and dragged. */
class HudView(context: Context, var profile: Profile, private val editable: Boolean) : View(context) {
    var selected = -1
    var onSelect: (Int) -> Unit = {}
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var dx = 0f
    private var dy = 0f

    private fun size(w: Widget) = dp(profile.fontSize * w.scale)
    private fun boxWidth(w: Widget) = size(w) * 6f
    private fun boxHeight(w: Widget) = size(w) * (if (profile.advanced) 2.4f else 1.3f) + dp(profile.spacing.toFloat()) * 2

    override fun onDraw(c: Canvas) {
        c.drawColor(Color.BLACK)
        val alpha = profile.opacity * 255 / 100
        profile.widgets.forEachIndexed { i, w ->
            val x = w.x * width
            val y = w.y * height
            if (profile.background) {
                paint.style = Paint.Style.FILL
                paint.color = Color.argb(alpha, 34, 34, 40)
                c.drawRoundRect(x, y, x + boxWidth(w), y + boxHeight(w), dp(10f), dp(10f), paint)
            }
            paint.style = Paint.Style.FILL
            paint.color = w.color
            paint.alpha = alpha
            paint.textSize = size(w)
            val pad = dp(profile.spacing.toFloat())
            val value = w.metric.format(Monitor.latest?.get(w.metric))
            c.drawText(if (profile.advanced) value else "${w.metric.label.substringBefore(' ')} $value",
                x + pad, y + pad + size(w), paint)
            if (profile.advanced) {
                paint.textSize = size(w) * 0.6f
                val st = Stats.of(Monitor.history.takeLast(60).mapNotNull { it[w.metric] })
                val detail = if (st == null) "" else " · avg %.0f".format(st.avg)
                c.drawText(w.metric.label + detail, x + pad, y + pad + size(w) * 2f, paint)
            }
            if (editable && i == selected) {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = dp(2f)
                paint.color = Color.WHITE
                c.drawRect(x, y, x + boxWidth(w), y + boxHeight(w), paint)
            }
        }
        profile.graphs.forEachIndexed { i, m ->
            val h = height * 0.18f
            drawSpark(c, m, height - h * (i + 1), h, alpha)
        }
    }

    private fun drawSpark(c: Canvas, m: Metric, top: Float, h: Float, alpha: Int) {
        val v = Monitor.history.takeLast(60).map { it[m] }
        paint.style = Paint.Style.FILL
        paint.color = Color.GRAY
        paint.textSize = dp(11f)
        c.drawText(m.label, dp(4f), top + dp(12f), paint)
        val max = maxOf(v.filterNotNull().maxOrNull() ?: 1f, 1f)
        paint.color = Store(context).accent
        paint.alpha = alpha
        paint.strokeWidth = dp(2f)
        for (i in 1 until v.size) {
            val a = v[i - 1] ?: continue
            val b = v[i] ?: continue
            c.drawLine((i - 1) / 59f * width, top + h - a / max * (h - dp(14f)),
                i / 59f * width, top + h - b / max * (h - dp(14f)), paint)
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!editable) return super.onTouchEvent(e)
        when (e.action) {
            MotionEvent.ACTION_DOWN -> {
                parent.requestDisallowInterceptTouchEvent(true)
                selected = profile.widgets.indexOfLast {
                    val x = it.x * width
                    val y = it.y * height
                    e.x in x..(x + boxWidth(it)) && e.y in y..(y + boxHeight(it))
                }
                profile.widgets.getOrNull(selected)?.let {
                    dx = e.x - it.x * width
                    dy = e.y - it.y * height
                }
                onSelect(selected)
            }
            MotionEvent.ACTION_MOVE -> profile.widgets.getOrNull(selected)?.let {
                it.x = ((e.x - dx) / width).coerceIn(0f, 0.9f)
                it.y = ((e.y - dy) / height).coerceIn(0f, 0.9f)
            }
        }
        invalidate()
        return true
    }
}
