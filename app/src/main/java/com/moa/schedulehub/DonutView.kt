package com.moa.schedulehub

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View

class DonutView(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    private val colors = listOf(
        Color.parseColor("#A5E3D2"),
        Color.parseColor("#D99E98"),
        Color.parseColor("#A2BBDD"),
        Color.parseColor("#E5EAF0")
    )

    private var values = listOf(0, 0, 0, 0)

    fun setData(data: List<Int>) {
        values = data
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        val density = resources.displayMetrics.density
        val maxSize = 160f * density
        val size = minOf(
            width.toFloat(),
            height.toFloat(),
            maxSize
        )

        val stroke = size * 0.20f
        val radius = (size - stroke) / 2f

        val cx = width / 2f
        val cy = height / 2f

        val rect = RectF(
            cx - radius,
            cy - radius,
            cx + radius,
            cy + radius
        )

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = stroke
        paint.strokeCap = Paint.Cap.BUTT

        val total = values.sum()

        if (total == 0) {
            paint.color = Color.LTGRAY
            canvas.drawArc(
                rect,
                0f,
                360f,
                false,
                paint
            )
            return
        }

        var start = -90f

        values.forEachIndexed { index, value ->
            if (value > 0) {
                val angle =
                    value.toFloat() / total * 360f
                paint.color = colors[index % colors.size]

                canvas.drawArc(
                    rect,
                    start,
                    angle,
                    false,
                    paint
                )
                start += angle
            }
        }
    }
}
