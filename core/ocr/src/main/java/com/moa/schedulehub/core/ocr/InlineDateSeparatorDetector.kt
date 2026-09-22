package com.moa.schedulehub.core.ocr

import android.graphics.Bitmap
import com.moa.schedulehub.core.model.TextLine
import org.opencv.android.Utils
import org.opencv.core.Mat
import org.opencv.imgproc.Imgproc

/** 한 OCR 행 안에서 사라진 두 날짜 사이 가로선. 숫자는 그대로 두고 구분자만 복원한다. */
internal object InlineDateSeparatorDetector {
    private const val DAY = "(?:20\\d{2}[./]\\s*)?\\d{1,2}[./]\\d{1,2}\\.?\\s*(?:[（(][월화수목금토일]?[）)])?"
    private val pair = Regex("^\\s*($DAY)\\s*($DAY)\\s*$")
    fun repair(bitmap: Bitmap, line: TextLine): TextLine {
        val match = pair.matchEntire(line.text) ?: return line
        if (line.width < line.height * 3 || line.height < 20 || line.left < 0 || line.top < 0 ||
            line.left + line.width > bitmap.width || line.top + line.height > bitmap.height) return line
        val crop = Bitmap.createBitmap(bitmap, line.left, line.top, line.width, line.height)
        val input = Mat(); val gray = Mat(); val ink = Mat(); val labels = Mat(); val stats = Mat(); val centers = Mat()
        val found = try {
            Utils.bitmapToMat(crop, input)
            Imgproc.cvtColor(input, gray, Imgproc.COLOR_RGBA2GRAY)
            listOf(Imgproc.THRESH_BINARY, Imgproc.THRESH_BINARY_INV).any { mode ->
                Imgproc.threshold(gray, ink, 110.0, 255.0, mode)
                val count = Imgproc.connectedComponentsWithStats(ink, labels, stats, centers)
                val marks = (1 until count).count { index ->
                    val w = stats.get(index, Imgproc.CC_STAT_WIDTH)[0]
                    val h = stats.get(index, Imgproc.CC_STAT_HEIGHT)[0]
                    val x = stats.get(index, Imgproc.CC_STAT_LEFT)[0]
                    val y = centers.get(index, 1)[0]
                    w in line.height * .4..line.height * 2.2 && h <= line.height * .15 && w >= h * 5 &&
                        x >= line.width * .3 && x + w <= line.width * .7 && y in line.height * .35..line.height * .95
                }
                marks == 1
            }
        } finally {
            crop.recycle()
            listOf(input, gray, ink, labels, stats, centers).forEach(Mat::release)
        }
        if (!found) return line
        val boundary = match.groups[1]!!.range.last + 1
        return line.copy(text = line.text.substring(0, boundary) + " ~ " + line.text.substring(boundary).trimStart(),
            alternatives = (line.alternatives + line.text).distinct())
    }
}
