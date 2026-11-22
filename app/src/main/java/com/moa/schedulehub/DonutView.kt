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

    // 진행 중, 종료, 완료, 예정 순서의 색상 (수정 가능성 높아서 kt파일에 작성)
    private val colors = listOf(
        Color.parseColor("#A5E3D2"),
        Color.parseColor("#D99E98"),
        Color.parseColor("#A2BBDD"),
        Color.parseColor("#F5EDB4")
    )

    private var values = listOf(0, 0, 0, 0)

    // 그래프 데이터를 변경하고 화면에 반영
    fun setData(data: List<Int>) {
        values = data
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        // 도넛 그래프의 최대 크기 제한
        val density = resources.displayMetrics.density
        val maxSize = 160f * density
        val size = minOf(
            width.toFloat(),
            height.toFloat(),
            maxSize
        )

        // 도넛의 두께와 위치 계산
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

        // 데이터가 x 도넛 색상 지정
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
        // 각 상태의 비율에 따라 도넛 그래프 그리기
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
