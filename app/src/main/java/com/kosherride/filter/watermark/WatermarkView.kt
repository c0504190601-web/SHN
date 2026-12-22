package com.kosherride.filter.watermark

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.view.View

/**
 * הסמל הקבוע (לוגו 3): מגן ובתוכו כביש שנמשך קדימה עם קו הפרדה, ומתחתיו "נסיעה כשרה".
 * מצויר בקוד (ולא כתמונה) כדי שיהיה חד בכל גודל מסך. מערכת צירים פנימית: 132×178.
 */
class WatermarkView(ctx: Context) : View(ctx) {

    private val green = 0xFF00573F.toInt()

    private val shield = Path().apply {
        moveTo(66f, 0f); lineTo(132f, 24f); lineTo(132f, 86f)
        cubicTo(132f, 130f, 102f, 160f, 66f, 178f)
        cubicTo(30f, 160f, 0f, 130f, 0f, 86f)
        lineTo(0f, 24f); close()
    }
    // שולי הכביש: מתכנסים כלפי מעלה (פרספקטיבה)
    private val roadEdges = Path().apply {
        moveTo(48f, 118f); lineTo(61f, 30f)
        moveTo(84f, 118f); lineTo(71f, 30f)
    }
    private val centerLine = Path().apply { moveTo(66f, 116f); lineTo(66f, 34f) }

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = green; alpha = 40 }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; color = green; strokeWidth = 4f; strokeJoin = Paint.Join.ROUND
    }
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; color = green; strokeWidth = 5f; strokeCap = Paint.Cap.ROUND
    }
    private val dash = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; color = green; strokeWidth = 3.5f
        pathEffect = DashPathEffect(floatArrayOf(10f, 8f), 0f)
    }
    private val big = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = green; textSize = 16f; textAlign = Paint.Align.CENTER
        typeface = runCatching { androidx.core.content.res.ResourcesCompat.getFont(context, com.kosherride.filter.R.font.rubik_bold) }.getOrNull()
            ?: Typeface.DEFAULT_BOLD
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val pad = 4f
        val s = minOf((width - pad * 2) / 132f, (height - pad * 2) / 178f)
        if (s <= 0f) return
        canvas.save()
        canvas.translate((width - 132f * s) / 2f, (height - 178f * s) / 2f)
        canvas.scale(s, s)
        canvas.drawPath(shield, fill)
        canvas.drawPath(shield, ring)
        canvas.drawPath(roadEdges, edge)
        canvas.drawPath(centerLine, dash)
        canvas.drawText("נסיעה כשרה", 66f, 146f, big)
        canvas.restore()
    }
}
