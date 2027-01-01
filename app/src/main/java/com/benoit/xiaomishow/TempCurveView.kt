package com.benoit.xiaomishow

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class TempPoint(val timestamp: Long, val temp: Float)

class TempCurveView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val points = mutableListOf<TempPoint>()
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FB923C")
        strokeWidth = 6f
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#1E293B")
        strokeWidth = 2f
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#94A3B8")
        textSize = 26f
    }
    private val timeFmt = SimpleDateFormat("HH:mm", Locale.FRANCE)

    fun addPoint(temp: Float, timestamp: Long = System.currentTimeMillis()) {
        points.add(TempPoint(timestamp, temp))
        if (points.size > 120) points.removeAt(0)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val padL = 70f
        val padR = 24f
        val padT = 20f
        val padB = 42f
        val w = width - padL - padR
        val h = height - padT - padB
        if (w <= 0 || h <= 0) return

        // Grille horizontale
        for (i in 0..3) {
            val y = padT + h * (i / 3f)
            canvas.drawLine(padL, y, width - padR, y, gridPaint)
        }

        if (points.size < 2) {
            textPaint.textAlign = Paint.Align.CENTER
            canvas.drawText("En attente de mesures BLE (LYWSD03MMC)…", width / 2f, height / 2f, textPaint)
            return
        }

        val minT = (points.minOf { it.temp } - 0.5f)
        val maxT = (points.maxOf { it.temp } + 0.5f)
        val rangeT = (maxT - minT).coerceAtLeast(1f)

        val path = Path()
        points.forEachIndexed { idx, pt ->
            val x = padL + (idx.toFloat() / (points.size - 1)) * w
            val y = padT + h - ((pt.temp - minT) / rangeT) * h
            if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        canvas.drawPath(path, linePaint)

        // Labels température
        textPaint.textAlign = Paint.Align.RIGHT
        canvas.drawText(String.format(Locale.FRANCE, "%.1f°", maxT), padL - 10f, padT + 22f, textPaint)
        canvas.drawText(String.format(Locale.FRANCE, "%.1f°", minT), padL - 10f, padT + h, textPaint)

        // Labels heure début / fin
        textPaint.textAlign = Paint.Align.LEFT
        canvas.drawText(timeFmt.format(Date(points.first().timestamp)), padL, height - 10f, textPaint)
        textPaint.textAlign = Paint.Align.RIGHT
        canvas.drawText(timeFmt.format(Date(points.last().timestamp)), width - padR, height - 10f, textPaint)
    }
}
