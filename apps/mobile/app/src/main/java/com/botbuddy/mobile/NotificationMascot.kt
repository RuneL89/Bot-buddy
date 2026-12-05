package com.botbuddy.mobile

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import com.botbuddy.mobile.data.Mood

/**
 * ISSUE-5 (plan §4.11): notifications carry the mascot as their large icon, drawn in the
 * mood matching the event (alert for approvals, happy for results, concerned for failures)
 * as a still image — the animated Compose mascot cannot render inside a service, so this
 * is a plain-graphics still of the same character (plan §5.4 geometry, simplified):
 * navy rounded head, cyan eyes, coral smile, antenna tip, on the navy tile background.
 */
object NotificationMascot {

    private const val BG = 0xFF0A0C11.toInt()
    private const val HEAD = 0xFF2C3446.toInt()
    private const val HEAD_EDGE = 0xFF3A4459.toInt()
    private const val EYE = 0xFF4FD1C5.toInt()
    private const val MOUTH = 0xFFFF9A7D.toInt()
    private const val TIP = 0xFFFF7A59.toInt()
    private const val TIP_ALERT = 0xFFF0B35B.toInt()
    private const val STALK = 0xFF3A4459.toInt()

    fun bitmap(context: Context, mood: Mood = Mood.IDLE): Bitmap {
        val density = context.resources.displayMetrics.density
        val size = (96 * density).toInt().coerceAtLeast(96)
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val u = size / 100f // 100×100 unit space, matching the Compose mascot's geometry

        fun paint(color: Int, style: Paint.Style = Paint.Style.FILL): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            this.style = style
        }

        canvas.drawColor(BG)

        // Antenna stalk + tip (tip goes amber on alert, dim on concerned/offline).
        canvas.drawRect(48 * u, 4 * u, 52 * u, 22 * u, paint(STALK))
        val tipColor = when (mood) {
            Mood.ALERT -> TIP_ALERT
            Mood.CONCERNED, Mood.OFFLINE -> STALK
            else -> TIP
        }
        canvas.drawCircle(50 * u, 8 * u, 6 * u, paint(tipColor))

        // Head: rounded rectangle with an edge (42/42/38/38 feel at this size).
        val headPaint = paint(HEAD).apply { setShadowLayer(2 * u, 0f, 1 * u, Color.BLACK) }
        val head = Path().apply {
            addRoundRect(14 * u, 20 * u, 86 * u, 76 * u, 12 * u, 12 * u, Path.Direction.CW)
        }
        canvas.drawPath(head, headPaint)
        canvas.drawPath(head, paint(HEAD_EDGE, Paint.Style.STROKE).apply { strokeWidth = u })

        // Eyes: cyan dots; dashes when offline, half-closed when concerned.
        val eyePaint = paint(EYE)
        when (mood) {
            Mood.OFFLINE -> {
                canvas.drawRect(30 * u, 42 * u, 42 * u, 45 * u, eyePaint)
                canvas.drawRect(58 * u, 42 * u, 70 * u, 45 * u, eyePaint)
            }
            Mood.CONCERNED -> {
                canvas.drawCircle(35 * u, 45 * u, 4 * u, eyePaint)
                canvas.drawCircle(65 * u, 45 * u, 4 * u, eyePaint)
            }
            else -> {
                canvas.drawCircle(35 * u, 45 * u, 6 * u, eyePaint)
                canvas.drawCircle(65 * u, 45 * u, 6 * u, eyePaint)
            }
        }

        // Mouth: coral smile; wider when happy; a flat line when concerned.
        val mouth = paint(MOUTH, Paint.Style.STROKE).apply {
            strokeWidth = 2 * u
            strokeCap = Paint.Cap.ROUND
        }
        val mouthPath = Path()
        when (mood) {
            Mood.HAPPY, Mood.ALERT -> mouthPath.addArc(38 * u, 52 * u, 62 * u, 70 * u, 20f, 140f)
            Mood.CONCERNED, Mood.OFFLINE -> {
                mouthPath.moveTo(42 * u, 62 * u)
                mouthPath.lineTo(58 * u, 62 * u)
            }
            else -> mouthPath.addArc(40 * u, 54 * u, 60 * u, 68 * u, 30f, 120f)
        }
        canvas.drawPath(mouthPath, mouth)

        return bitmap
    }
}
