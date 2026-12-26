package com.example.budsalert

import android.content.Context
import android.graphics.*
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import kotlin.math.*

object Fx {
    var x = 0f; var y = 0f; var a = 0f; var d = 1f
    var accent = 0xFF3D8BFF.toInt(); var neighbor = true; var contour = true
}

private const val SPOT = """
uniform float2 p; uniform float r; uniform float a;
half4 main(float2 c) { float q = distance(c, p) / r; float g = exp(-q * q * 3.0) * a; return half4(g, g, g, g); }"""

/** Rounded panel. Cards have a plain border; elements have a soft rim. Both catch the finger light. */
class Panel(c: Context, private val card: Boolean) : LinearLayout(c) {
    var selectedFill = false
        set(v) { field = v; invalidate() }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val spot = RuntimeShader(SPOT)
    private val box = RectF()
    private val at = IntArray(2)
    init { setWillNotDraw(false) }
    private val radius get() = min(height / 2f, 28 * Fx.d)

    override fun onDraw(c: Canvas) {
        box.set(1f, 1f, width - 1f, height - 1f)
        paint.shader = null; paint.style = Paint.Style.FILL
        paint.color = if (card) 0xFF0B0B0C.toInt() else if (selectedFill) 0xFF404047.toInt() else 0xFF1C1C1F.toInt()
        c.drawRoundRect(box, radius, radius, paint)
        paint.style = Paint.Style.STROKE; paint.strokeWidth = Fx.d
        paint.color = if (card) 0xFF3A3A41.toInt() else Color.WHITE
        if (!card && !Fx.contour) return
        if (!card) paint.shader = LinearGradient(0f, 0f, 0f, height.toFloat(),
            intArrayOf(0x24FFFFFF, 0x04FFFFFF, 0x38FFFFFF), null, Shader.TileMode.CLAMP)
        c.drawRoundRect(box, radius, radius, paint)
    }

    override fun draw(c: Canvas) {
        super.draw(c)
        if (Fx.a <= 0f) return
        getLocationOnScreen(at)
        val x = Fx.x - at[0]; val y = Fx.y - at[1]
        if (!Fx.neighbor && card) return // a card would light its neighbours too
        if (!Fx.neighbor && (x < 0 || y < 0 || x > width || y > height)) return
        spot.setFloatUniform("p", x, y); spot.setFloatUniform("r", 50 * Fx.d); spot.setFloatUniform("a", 0.07f * Fx.a)
        paint.style = Paint.Style.FILL; paint.color = Color.WHITE; paint.shader = spot
        c.drawRoundRect(box, radius, radius, paint)
        if (!Fx.contour) return
        paint.style = Paint.Style.STROKE; paint.strokeWidth = 1.5f * Fx.d
        paint.shader = RadialGradient(x, y, 75 * Fx.d,
            Color.argb((115 * Fx.a).toInt(), 255, 255, 255), 0x00FFFFFF, Shader.TileMode.CLAMP)
        c.drawRoundRect(box, radius, radius, paint)
    }
}

class Toggle(c: Context) : View(c) {
    var on = false
        set(v) { field = v; invalidate() }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun setPressed(pressed: Boolean) { super.setPressed(pressed); invalidate() }
    override fun onDraw(c: Canvas) {
        val d = Fx.d
        paint.color = if (on) Fx.accent else 0xFF444444.toInt()
        if (isPressed) paint.setShadowLayer(8 * d, 0f, 0f, Fx.accent) else paint.clearShadowLayer()
        c.drawRoundRect(8 * d, 8 * d, 52 * d, 32 * d, 12 * d, 12 * d, paint)
        paint.clearShadowLayer(); paint.color = Color.WHITE
        c.drawCircle((if (on) 40 else 20) * d, 20 * d, 9 * d, paint)
    }
}

/** -5..5 slider with a short comet tail while held. */
class Comet(c: Context, private val done: (Int) -> Unit) : View(c) {
    var value = 0
        set(v) { if (!held) { field = v.coerceIn(-5, 5); invalidate() } }
    private var held = false
    private var pos = 0
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private fun xAt(v: Int) = 12 * Fx.d + (width - 24 * Fx.d) * (v + 5) / 10f

    override fun onDraw(c: Canvas) {
        val d = Fx.d; val cy = 18 * d; val x = xAt(if (held) pos else value)
        paint.shader = null; paint.color = 0xFF35353A.toInt()
        c.drawRoundRect(3 * d, cy - 9 * d, width - 3 * d, cy + 9 * d, 9 * d, 9 * d, paint)
        paint.color = Fx.accent
        c.drawRoundRect(3 * d, cy - 9 * d, x + 9 * d, cy + 9 * d, 9 * d, 9 * d, paint)
        if (held) {
            val from = max(3 * d, x - 60 * d)
            paint.shader = LinearGradient(from, 0f, x, 0f, Fx.accent and 0xFFFFFF, Fx.accent, Shader.TileMode.CLAMP)
            paint.setShadowLayer(9 * d, 0f, 0f, Fx.accent)
            c.drawRoundRect(from, cy - 8 * d, x, cy + 8 * d, 8 * d, 8 * d, paint)
            paint.shader = null
        }
        paint.color = Color.WHITE
        c.drawCircle(x, cy, 7 * d, paint)
        paint.clearShadowLayer(); paint.textSize = 10 * d
        for (v in -5..5) {
            paint.color = 0xB3FFFFFF.toInt(); c.drawCircle(xAt(v), cy, 1.5f * d, paint)
            paint.color = 0xFF999999.toInt(); c.drawText("$v", xAt(v), 42 * d, paint)
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        parent.requestDisallowInterceptTouchEvent(true)
        pos = (((e.x - 12 * Fx.d) / (width - 24 * Fx.d) * 10).roundToInt() - 5).coerceIn(-5, 5)
        held = e.actionMasked != MotionEvent.ACTION_UP && e.actionMasked != MotionEvent.ACTION_CANCEL
        if (e.actionMasked == MotionEvent.ACTION_UP) { value = pos; done(pos) }
        invalidate()
        return true
    }
}

/** Six vertical bands, -6..6 dB. */
class Eq(c: Context, private val done: (List<Int>) -> Unit) : View(c) {
    private val gains = IntArray(6)
    private var held = -1
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    fun show(values: List<Int>) { if (held < 0) { values.forEachIndexed { i, v -> gains[i] = v.coerceIn(-6, 6) }; invalidate() } }
    private fun x(i: Int) = width * (i + 0.5f) / 6
    private fun y(g: Int) = 12 * Fx.d + (height - 40 * Fx.d) * (6 - g) / 12f
    override fun onDraw(c: Canvas) {
        val d = Fx.d
        for (i in 0..5) {
            paint.color = 0xFF35353A.toInt(); paint.strokeWidth = 6 * d; paint.strokeCap = Paint.Cap.ROUND
            c.drawLine(x(i), y(6), x(i), y(-6), paint)
            paint.color = 0xFF999999.toInt(); paint.textSize = 11 * d
            c.drawText(listOf("62", "250", "1k", "4k", "8k", "16k")[i], x(i), height - 6 * d, paint)
        }
        paint.color = Fx.accent; paint.strokeWidth = 4 * d
        if (held >= 0) paint.setShadowLayer(8 * d, 0f, 0f, Fx.accent)
        for (i in 0..4) c.drawLine(x(i), y(gains[i]), x(i + 1), y(gains[i + 1]), paint)
        paint.clearShadowLayer()
        for (i in 0..5) {
            paint.color = Fx.accent
            if (i == held) paint.setShadowLayer(12 * d, 0f, 0f, Fx.accent)
            c.drawCircle(x(i), y(gains[i]), 9 * d, paint)
            paint.clearShadowLayer(); paint.color = Color.WHITE
            c.drawCircle(x(i), y(gains[i]), 6 * d, paint)
        }
    }
    override fun onTouchEvent(e: MotionEvent): Boolean {
        parent.requestDisallowInterceptTouchEvent(true)
        if (e.actionMasked == MotionEvent.ACTION_DOWN) held = (e.x / width * 6).toInt().coerceIn(0, 5)
        if (held < 0) return true
        gains[held] = (6 - (e.y - 12 * Fx.d) / (height - 40 * Fx.d) * 12).roundToInt().coerceIn(-6, 6)
        if (e.actionMasked == MotionEvent.ACTION_UP) { held = -1; done(gains.toList()) }
        if (e.actionMasked == MotionEvent.ACTION_CANCEL) held = -1
        invalidate()
        return true
    }
}

class Wheel(c: Context, private val pick: (Int) -> Unit) : View(c) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(c: Canvas) {
        val x = width / 2f; val y = height / 2f; val r = min(x, y)
        paint.shader = SweepGradient(x, y, intArrayOf(Color.RED, Color.YELLOW, Color.GREEN,
            Color.CYAN, Color.BLUE, Color.MAGENTA, Color.RED), null)
        c.drawCircle(x, y, r, paint)
        paint.shader = RadialGradient(x, y, r, Color.WHITE, 0x00FFFFFF, Shader.TileMode.CLAMP)
        c.drawCircle(x, y, r, paint)
    }
    override fun onTouchEvent(e: MotionEvent): Boolean {
        parent.requestDisallowInterceptTouchEvent(true)
        val dx = e.x - width / 2f; val dy = e.y - height / 2f
        val hue = (atan2(dy, dx) * 180 / PI.toFloat() + 360) % 360
        pick(Color.HSVToColor(floatArrayOf(hue, min(1f, hypot(dx, dy) / (min(width, height) / 2f)), 1f)))
        return true
    }
}
