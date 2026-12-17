package br.com.streamhub

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable

/**
 * Avatar de perfil no estilo dos ícones da Netflix: quadrado colorido com um rostinho desenhado
 * (olhos, boca e detalhes), sem emoji. Cada índice de [Ui.AVATARS] é um personagem diferente.
 */
class AvatarDrawable(idx: Int, private val ring: Boolean = false) : Drawable() {
    private val a = Ui.AVATARS[idx.coerceIn(0, Ui.AVATARS.size - 1)]
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rf = RectF()
    private val path = Path()

    private fun stroke(w: Float, color: Int) {
        p.style = Paint.Style.STROKE
        p.strokeWidth = w
        p.strokeCap = Paint.Cap.ROUND
        p.color = color
    }

    private fun fill(color: Int) {
        p.style = Paint.Style.FILL
        p.color = color
    }

    override fun draw(c: Canvas) {
        val b = bounds
        if (b.width() <= 0 || b.height() <= 0) return
        val s = minOf(b.width(), b.height()) / 100f
        c.save()
        c.translate(b.left.toFloat(), b.top.toFloat())
        c.scale(s, s)
        p.shader = null
        fill(a.color)
        rf.set(0f, 0f, 100f, 100f)
        c.drawRoundRect(rf, 14f, 14f, p)
        // brilho suave no alto
        p.shader = LinearGradient(0f, 0f, 0f, 100f, 0x2EFFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP)
        p.style = Paint.Style.FILL
        c.drawRoundRect(rf, 14f, 14f, p)
        p.shader = null
        val lum = 0.299 * Color.red(a.color) + 0.587 * Color.green(a.color) + 0.114 * Color.blue(a.color)
        val ink = if (lum > 135) 0xFF16161A.toInt() else Color.WHITE
        eyes(c, ink)
        mouth(c, ink)
        extra(c, ink)
        if (ring) {
            stroke(6f, Color.WHITE)
            rf.set(3f, 3f, 97f, 97f)
            c.drawRoundRect(rf, 12f, 12f, p)
        }
        c.restore()
    }

    private fun eyes(c: Canvas, ink: Int) {
        val lx = 34f
        val rx = 66f
        val y = 40f
        when (a.eyes) {
            0 -> {
                fill(ink)
                rf.set(lx - 5, y - 9, lx + 5, y + 9); c.drawOval(rf, p)
                rf.set(rx - 5, y - 9, rx + 5, y + 9); c.drawOval(rf, p)
            }
            1 -> { fill(ink); c.drawCircle(lx, y, 6f, p); c.drawCircle(rx, y, 6f, p) }
            2 -> {
                stroke(5f, ink)
                rf.set(lx - 9, y - 6, lx + 9, y + 12); c.drawArc(rf, 200f, 140f, false, p)
                rf.set(rx - 9, y - 6, rx + 9, y + 12); c.drawArc(rf, 200f, 140f, false, p)
            }
            3 -> {
                fill(ink); c.drawCircle(lx, y, 6f, p)
                stroke(5f, ink)
                rf.set(rx - 9, y - 6, rx + 9, y + 12); c.drawArc(rf, 200f, 140f, false, p)
            }
            4 -> {
                fill(ink)
                rf.set(15f, 30f, 47f, 52f); c.drawRoundRect(rf, 9f, 9f, p)
                rf.set(53f, 30f, 85f, 52f); c.drawRoundRect(rf, 9f, 9f, p)
                stroke(4f, ink); c.drawLine(46f, 36f, 54f, 36f, p)
                stroke(2.5f, 0x77FFFFFF); c.drawLine(22f, 37f, 29f, 37f, p); c.drawLine(60f, 37f, 67f, 37f, p)
            }
            5 -> {
                stroke(5f, ink)
                c.drawLine(lx - 7, y - 7, lx + 7, y + 7, p); c.drawLine(lx - 7, y + 7, lx + 7, y - 7, p)
                c.drawLine(rx - 7, y - 7, rx + 7, y + 7, p); c.drawLine(rx - 7, y + 7, rx + 7, y - 7, p)
            }
            6 -> {
                stroke(5f, ink)
                rf.set(lx - 9, y - 10, lx + 9, y + 8); c.drawArc(rf, 20f, 140f, false, p)
                rf.set(rx - 9, y - 10, rx + 9, y + 8); c.drawArc(rf, 20f, 140f, false, p)
            }
            else -> {
                fill(Color.WHITE); c.drawCircle(lx, y, 11f, p); c.drawCircle(rx, y, 11f, p)
                fill(0xFF16161A.toInt()); c.drawCircle(lx + 2, y + 1, 5.5f, p); c.drawCircle(rx + 2, y + 1, 5.5f, p)
            }
        }
    }

    private fun mouth(c: Canvas, ink: Int) {
        when (a.mouth) {
            0 -> { stroke(5.5f, ink); rf.set(28f, 40f, 72f, 78f); c.drawArc(rf, 30f, 120f, false, p) }
            1 -> {
                fill(ink); rf.set(28f, 36f, 72f, 80f); c.drawArc(rf, 0f, 180f, true, p)
                fill(0xFFE8566B.toInt()); rf.set(41f, 67f, 59f, 79f); c.drawOval(rf, p)
            }
            2 -> {
                fill(0xFFE8566B.toInt()); rf.set(45f, 70f, 59f, 86f); c.drawRoundRect(rf, 7f, 7f, p)
                stroke(5.5f, ink); rf.set(28f, 40f, 72f, 78f); c.drawArc(rf, 30f, 120f, false, p)
            }
            3 -> { stroke(5f, ink); c.drawLine(36f, 66f, 64f, 66f, p) }
            4 -> { fill(ink); rf.set(43f, 60f, 57f, 78f); c.drawOval(rf, p) }
            5 -> {
                fill(Color.WHITE); rf.set(30f, 56f, 70f, 76f); c.drawRoundRect(rf, 10f, 10f, p)
                stroke(4f, ink); c.drawRoundRect(rf, 10f, 10f, p)
                stroke(3f, ink); c.drawLine(50f, 56f, 50f, 76f, p)
            }
            6 -> {
                stroke(5.5f, ink)
                path.reset(); path.moveTo(34f, 64f); path.quadTo(52f, 78f, 70f, 56f)
                c.drawPath(path, p)
            }
            else -> { stroke(5f, ink); rf.set(38f, 54f, 62f, 74f); c.drawArc(rf, 30f, 120f, false, p) }
        }
    }

    private fun extra(c: Canvas, ink: Int) {
        when (a.extra) {
            1 -> { fill(0x66FF4D6D); c.drawCircle(21f, 62f, 7f, p); c.drawCircle(79f, 62f, 7f, p) }
            2 -> {
                stroke(4f, ink)
                rf.set(23f, 14f, 45f, 30f); c.drawArc(rf, 200f, 140f, false, p)
                rf.set(55f, 14f, 77f, 30f); c.drawArc(rf, 200f, 140f, false, p)
            }
            3 -> {
                fill(ink)
                rf.set(28f, 50f, 51f, 59f); c.drawOval(rf, p)
                rf.set(49f, 50f, 72f, 59f); c.drawOval(rf, p)
            }
            4 -> {
                stroke(5f, ink)
                c.drawLine(50f, 6f, 50f, 17f, p); c.drawLine(39f, 8f, 43f, 17f, p); c.drawLine(61f, 8f, 57f, 17f, p)
            }
            5 -> {
                fill(0x55000000)
                path.reset(); path.moveTo(5f, 5f); path.lineTo(32f, 5f); path.lineTo(5f, 32f); path.close(); c.drawPath(path, p)
                path.reset(); path.moveTo(95f, 5f); path.lineTo(68f, 5f); path.lineTo(95f, 32f); path.close(); c.drawPath(path, p)
            }
            6 -> {
                fill((ink and 0x00FFFFFF) or 0x66000000)
                for (x in floatArrayOf(25f, 31f, 37f, 63f, 69f, 75f)) c.drawCircle(x, if (x == 31f || x == 69f) 57f else 52f, 1.9f, p)
            }
            7 -> {
                stroke(5f, ink)
                c.drawLine(19f, 21f, 44f, 29f, p); c.drawLine(81f, 21f, 56f, 29f, p)
            }
            else -> {}
        }
    }

    override fun setAlpha(alpha: Int) { p.alpha = alpha }
    override fun setColorFilter(cf: ColorFilter?) { p.colorFilter = cf }
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
