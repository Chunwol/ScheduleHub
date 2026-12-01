package com.moa.schedulehub.core.ocr

import com.moa.schedulehub.core.model.TextLine
import kotlin.math.max
import kotlin.math.min

/** 확대 재인식 결과를 같은 위치끼리 비교한다. 다른 위치의 날짜는 합치지 않는다. */
internal object OcrLineMerger {
    fun merge(base: List<TextLine>, extra: List<TextLine>): List<TextLine> {
        val result=base.toMutableList()
        extra.forEach { line ->
            val overlaps=result.indices.filter { overlap(result[it],line) >= .55 }
            if(overlaps.isEmpty()) result += line
            else if(overlaps.size==1) {
                val index=overlaps.single()
                if(score(line)>score(result[index])+.035) result[index]=line.copy(blockId=result[index].blockId)
            }
        }
        return result.sortedWith(compareBy<TextLine> { it.top }.thenBy { it.left })
    }
    private fun overlap(a: TextLine,b: TextLine): Double {
        val w=(min(a.left+a.width,b.left+b.width)-max(a.left,b.left)).coerceAtLeast(0)
        val h=(min(a.top+a.height,b.top+b.height)-max(a.top,b.top)).coerceAtLeast(0)
        return w.toDouble()*h/max(1,max(a.width*a.height,b.width*b.height))
    }
    private fun score(line: TextLine): Double {
        val useful=line.text.count { it.isLetterOrDigit() }.toDouble()/line.text.length.coerceAtLeast(1)
        return line.confidence*.8+useful*.2
    }
}
