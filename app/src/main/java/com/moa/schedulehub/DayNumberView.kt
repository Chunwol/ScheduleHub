package com.moa.schedulehub

import android.content.Context
import android.graphics.Canvas
import android.graphics.Rect
import android.util.AttributeSet
import androidx.appcompat.widget.AppCompatTextView

class DayNumberView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = android.R.attr.textViewStyle,
) : AppCompatTextView(context, attrs, defStyleAttr) {
    private val glyphBounds = Rect()

    override fun onDraw(canvas: Canvas) {
        val layout = layout
        val value = text?.toString().orEmpty()
        if (layout == null || value.isEmpty()) {
            super.onDraw(canvas)
            return
        }
        paint.getTextBounds(value, 0, value.length, glyphBounds)
        val baseline = baseline.toFloat()
        val textLeft = totalPaddingLeft + layout.getLineLeft(0)
        val dx = glyphCenterShift(
            paddingLeft.toFloat(), (width - paddingRight).toFloat(),
            textLeft + glyphBounds.left, textLeft + glyphBounds.right,
        )
        val dy = glyphCenterShift(
            paddingTop.toFloat(), (height - paddingBottom).toFloat(),
            baseline + glyphBounds.top, baseline + glyphBounds.bottom,
        )
        canvas.save()
        canvas.translate(dx, dy)
        super.onDraw(canvas)
        canvas.restore()
    }
}
