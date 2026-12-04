package com.kmh.speedometer

import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.View
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

class SpeedometerView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var currentSpeedKmh: Float = 0f
    private var isOverLimit: Boolean = false
    private val maxDialSpeed: Float = 240f

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#1E293B")
        style = Paint.Style.STROKE
        strokeWidth = 34f
        strokeCap = Paint.Cap.ROUND
    }

    private val progressPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 34f
        strokeCap = Paint.Cap.ROUND
    }

    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#64748B")
        strokeWidth = 4f
        strokeCap = Paint.Cap.ROUND
    }

    private val tickLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#94A3B8")
        textSize = 26f
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    private val speedTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F8FAFC")
        textSize = 120f
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    private val unitTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#00F5D4")
        textSize = 32f
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        letterSpacing = 0.15f
    }

    private val arcRect = RectF()

    fun setSpeed(speedKmh: Float, overLimit: Boolean = false) {
        currentSpeedKmh = speedKmh.coerceIn(0f, maxDialSpeed)
        isOverLimit = overLimit
        speedTextPaint.color = if (overLimit) Color.parseColor("#EF4444") else Color.parseColor("#F8FAFC")
        unitTextPaint.color = if (overLimit) Color.parseColor("#EF4444") else Color.parseColor("#00F5D4")
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        val cx = width / 2f
        val cy = height / 2f
        val radius = min(cx, cy) - 42f

        arcRect.set(cx - radius, cy - radius, cx + radius, cy + radius)

        val startAngle = 135f
        val sweepAngle = 270f

        canvas.drawArc(arcRect, startAngle, sweepAngle, false, trackPaint)

        if (isOverLimit) {
            progressPaint.shader = null
            progressPaint.color = Color.parseColor("#EF4444")
        } else {
            progressPaint.color = Color.WHITE
            val gradient = SweepGradient(
                cx, cy,
                intArrayOf(
                    Color.parseColor("#00F5D4"),
                    Color.parseColor("#38BDF8"),
                    Color.parseColor("#FF5400"),
                    Color.parseColor("#00F5D4")
                ),
                floatArrayOf(0.0f, 0.45f, 0.85f, 1.0f)
            )
            val matrix = Matrix()
            matrix.postRotate(120f, cx, cy)
            gradient.setLocalMatrix(matrix)
            progressPaint.shader = gradient
        }

        val progressSweep = (currentSpeedKmh / maxDialSpeed) * sweepAngle
        if (progressSweep > 0f) {
            canvas.drawArc(arcRect, startAngle, progressSweep, false, progressPaint)
        }

        val steps = 8
        for (i in 0..steps) {
            val fraction = i.toFloat() / steps
            val angleDeg = startAngle + fraction * sweepAngle
            val angleRad = Math.toRadians(angleDeg.toDouble())

            val innerTickR = radius - 30f
            val outerTickR = radius - 46f
            val labelR = radius - 74f

            val x1 = cx + (innerTickR * cos(angleRad)).toFloat()
            val y1 = cy + (innerTickR * sin(angleRad)).toFloat()
            val x2 = cx + (outerTickR * cos(angleRad)).toFloat()
            val y2 = cy + (outerTickR * sin(angleRad)).toFloat()
            canvas.drawLine(x1, y1, x2, y2, tickPaint)

            val lx = cx + (labelR * cos(angleRad)).toFloat()
            val ly = cy + (labelR * sin(angleRad)).toFloat() + 9f
            val labelValue = (i * 30).toString()
            canvas.drawText(labelValue, lx, ly, tickLabelPaint)
        }

        val displaySpeed = currentSpeedKmh.toInt().toString()
        canvas.drawText(displaySpeed, cx, cy + 28f, speedTextPaint)
        canvas.drawText("KM/S", cx, cy + 82f, unitTextPaint)
    }
}
