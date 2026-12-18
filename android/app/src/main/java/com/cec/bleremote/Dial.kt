package com.cec.bleremote

/* Dial.kt - the rotary tuning knob (drag around the centre; every 12 degrees is one step, clockwise = up), the S-meter bar and the
   picture crop frame of the SSTV upload. */
import android.content.Context
import android.graphics.*
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

class Dial(ctx: Context, private val onStep: (Int) -> Unit) : View(ctx) {
    private val d = ctx.resources.displayMetrics.density
    private val body = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2 * d; color = C.LINE }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3 * d; color = C.ACC; strokeCap = Paint.Cap.ROUND }
    private val tick = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 1.5f * d; color = Color.rgb(64, 78, 102) }
    private val grip = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(46, 58, 80) }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = C.ACC }
    private var angle = 0.0
    private var last = Double.NaN; private var acc = 0.0
    private var active = false

    override fun onDraw(c: Canvas) {
        val cx = width / 2f; val cy = height / 2f; val r = min(cx, cy) - 6 * d
        body.shader = RadialGradient(cx - r * 0.3f, cy - r * 0.4f, r * 1.4f, Color.rgb(44, 54, 74), Color.rgb(16, 21, 31), Shader.TileMode.CLAMP)
        for (i in 0 until 60) {
            val a = Math.toRadians(i * 6.0)
            val r1 = r + 1 * d; val r2 = r + (if (i % 5 == 0) 5 else 3) * d
            c.drawLine(cx + r1 * sin(a).toFloat(), cy - r1 * cos(a).toFloat(), cx + r2 * sin(a).toFloat(), cy - r2 * cos(a).toFloat(), tick)
        }
        c.drawCircle(cx, cy, r - 2 * d, body); c.drawCircle(cx, cy, r - 2 * d, rim)
        if (active) c.drawCircle(cx, cy, r - 2 * d, glow)
        for (i in 0 until 24) {                                   /* the grip dimples turn with the knob */
            val a = Math.toRadians(angle + i * 15.0); val rr = r * 0.82f
            c.drawCircle(cx + rr * sin(a).toFloat(), cy - rr * cos(a).toFloat(), 2.2f * d, grip)
        }
        val a = Math.toRadians(angle)
        c.drawCircle(cx + r * 0.58f * sin(a).toFloat(), cy - r * 0.58f * cos(a).toFloat(), r * 0.09f, dot)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val dx = (e.x - width / 2f).toDouble(); val dy = (e.y - height / 2f).toDouble()
        val deg = Math.toDegrees(atan2(dx, -dy))
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { last = deg; acc = 0.0; active = true; parent?.requestDisallowInterceptTouchEvent(true); invalidate() }
            MotionEvent.ACTION_MOVE -> if (!last.isNaN()) {
                var dd = deg - last; if (dd > 180) dd -= 360; if (dd < -180) dd += 360
                last = deg; acc += dd; angle += dd
                while (acc >= 12) { acc -= 12; onStep(1); performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }
                while (acc <= -12) { acc += 12; onStep(-1); performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { last = Double.NaN; active = false; invalidate() }
        }
        return true
    }
}

/** S0..S9 then +10..+60 in 15 segments (the Dock reports S 0..15). */
class SMeter(ctx: Context) : View(ctx) {
    private val d = ctx.resources.displayMetrics.density
    var s = 0; set(v) { field = v; if (v > peak) { peak = v; peakT = System.currentTimeMillis() }; invalidate() }
    var tx = false; set(v) { field = v; invalidate() }
    private var peak = 0; private var peakT = 0L
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val t = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = C.DIM; textSize = 10 * d; textAlign = Paint.Align.CENTER }
    override fun onDraw(c: Canvas) {
        if (System.currentTimeMillis() - peakT > 1500 && peak > s) { peak = s; peakT = System.currentTimeMillis() }
        val n = 15; val gap = 3 * d; val h = height - 14 * d
        val w = (width - gap * (n - 1)) / n
        for (i in 0 until n) {
            val lit = i < s || i == peak - 1
            p.color = when {
                !lit -> Color.rgb(30, 38, 54)
                tx -> C.RED
                i < 9 -> C.GREEN
                i < 12 -> C.AMBER
                else -> C.RED
            }
            val x = i * (w + gap)
            c.drawRoundRect(x, 0f, x + w, h, 2 * d, 2 * d, p)
        }
        val labels = mapOf(0 to "1", 2 to "3", 4 to "5", 6 to "7", 8 to "9", 10 to "+20", 12 to "+40", 14 to "+60")
        for ((i, l) in labels) c.drawText(l, i * (w + gap) + w / 2, height.toFloat() - 1 * d, t)
    }
}

/** A picture with a fixed 5:4 frame (240 x 192): drag to move, pinch to zoom. crop() gives the 240 x 192 bitmap. */
class CropView(ctx: Context) : View(ctx) {
    private val d = ctx.resources.displayMetrics.density
    var bitmap: Bitmap? = null; set(v) { field = v; reset() }
    private var scale = 1f; private var ox = 0f; private var oy = 0f
    private val frame = RectF()
    private val shade = Paint().apply { color = Color.argb(150, 0, 0, 0) }
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2 * d; color = C.ACC }
    private val bp = Paint(Paint.FILTER_BITMAP_FLAG)
    private var lx = 0f; private var ly = 0f
    private val sg = ScaleGestureDetector(ctx, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(g: ScaleGestureDetector): Boolean {
            val b = bitmap ?: return true
            val ns = (scale * g.scaleFactor).coerceIn(minScale(b), minScale(b) * 6)
            ox = g.focusX - (g.focusX - ox) * ns / scale; oy = g.focusY - (g.focusY - oy) * ns / scale; scale = ns; clamp(); invalidate(); return true
        }
    })
    private fun layoutFrame() {
        val w = width - 24 * d; val h = w * 192f / 240f
        val fh = min(h, height - 24 * d); val fw = fh * 240f / 192f
        frame.set((width - fw) / 2, (height - fh) / 2, (width + fw) / 2, (height + fh) / 2)
    }
    private fun minScale(b: Bitmap) = max(frame.width() / b.width, frame.height() / b.height)
    fun reset() {
        val b = bitmap ?: return; if (width == 0) { post { reset() }; return }
        layoutFrame(); scale = minScale(b)
        ox = frame.centerX() - b.width * scale / 2; oy = frame.centerY() - b.height * scale / 2; invalidate()
    }
    private fun clamp() {
        val b = bitmap ?: return
        ox = ox.coerceIn(frame.right - b.width * scale, frame.left); oy = oy.coerceIn(frame.bottom - b.height * scale, frame.top)
    }
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { reset() }
    override fun onDraw(c: Canvas) {
        val b = bitmap ?: return
        c.save(); c.translate(ox, oy); c.scale(scale, scale); c.drawBitmap(b, 0f, 0f, bp); c.restore()
        c.drawRect(0f, 0f, width.toFloat(), frame.top, shade); c.drawRect(0f, frame.bottom, width.toFloat(), height.toFloat(), shade)
        c.drawRect(0f, frame.top, frame.left, frame.bottom, shade); c.drawRect(frame.right, frame.top, width.toFloat(), frame.bottom, shade)
        c.drawRect(frame, edge)
    }
    override fun onTouchEvent(e: MotionEvent): Boolean {
        sg.onTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { lx = e.x; ly = e.y; parent?.requestDisallowInterceptTouchEvent(true) }
            MotionEvent.ACTION_MOVE -> if (!sg.isInProgress && e.pointerCount == 1) { ox += e.x - lx; oy += e.y - ly; clamp(); invalidate(); lx = e.x; ly = e.y }
            MotionEvent.ACTION_POINTER_UP -> { val i = if (e.actionIndex == 0) 1 else 0; lx = e.getX(i); ly = e.getY(i) }
        }
        return true
    }
    fun crop(): Bitmap? {
        val b = bitmap ?: return null
        val out = Bitmap.createBitmap(240, 192, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val k = 240f / frame.width()
        c.scale(k, k); c.translate(ox - frame.left, oy - frame.top); c.scale(scale, scale)
        c.drawBitmap(b, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG))
        return out
    }
}
