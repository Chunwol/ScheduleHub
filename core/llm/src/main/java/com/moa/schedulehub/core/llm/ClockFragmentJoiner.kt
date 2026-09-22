package com.moa.schedulehub.core.llm

import com.moa.schedulehub.core.model.TextLine
import kotlin.math.abs

/** 'am / 10:00 / -pm / 17:00'처럼 나뉜 시각. 인쇄된 범위 구분자가 있을 때만 잇는다. */
internal object ClockFragmentJoiner {
    private val clock=Regex("(?:[01]?\\d|2[0-3]):[0-5]\\d")
    private val separator=Regex("[~〜–—-]\\s*(AM|PM)?",RegexOption.IGNORE_CASE)
    private val meridiem=Regex("AM|PM",RegexOption.IGNORE_CASE)
    fun join(lines:List<TextLine>):List<TextLine> {
        val consumed=mutableSetOf<Int>()
        val replacements=mutableMapOf<Int,TextLine>()
        fun sameRow(a:TextLine,b:TextLine)=abs(a.top+a.height/2.0-b.top-b.height/2.0)<=minOf(a.height,b.height)*.65
        val clocks=lines.withIndex().filter { it.value.width>0 && it.value.height>0 && clock.matches(it.value.text.trim()) }.sortedBy { it.value.left }
        for(start in clocks) {
            if(start.index in consumed)continue
            val a=start.value
            val matches=clocks.filter { end -> end.index!=start.index && end.index !in consumed &&
                end.value.left>a.left+a.width*.8 && end.value.left-a.left-a.width<=maxOf(a.height,end.value.height)*5 && sameRow(a,end.value)
            }.mapNotNull { end ->
                val b=end.value
                val bridge=lines.withIndex().filter { it.index !in consumed && it.index!=start.index && it.index!=end.index &&
                    it.value.width>0 && it.value.height>0 && sameRow(a,it.value) && sameRow(b,it.value) &&
                    it.value.left+it.value.width/2.0 in (a.left+a.width*.8)..(b.left+b.width*.2) }
                val mark=bridge.singleOrNull()?.takeIf { separator.matches(it.value.text.trim()) } ?: return@mapNotNull null
                end to mark
            }
            val (end,mark)=matches.singleOrNull() ?: continue
            val prefix=lines.withIndex().filter { it.index !in consumed && meridiem.matches(it.value.text.trim()) &&
                it.value.width>0 && it.value.height>0 && sameRow(a,it.value) &&
                it.value.left+it.value.width<=a.left+a.height*.15 && a.left-it.value.left-it.value.width<=a.height*1.5 }.singleOrNull()
            val endMeridiem=separator.matchEntire(mark.value.text.trim())!!.groupValues[1].uppercase(java.util.Locale.ROOT)
            val startMeridiem=prefix?.value?.text?.trim()?.uppercase(java.util.Locale.ROOT).orEmpty()
            val parts=listOfNotNull(a,end.value,mark.value,prefix?.value)
            val left=parts.minOf { it.left };val top=parts.minOf { it.top }
            val text=listOf(a.text.trim(),startMeridiem,"~",end.value.text.trim(),endMeridiem).filter { it.isNotEmpty() }.joinToString(" ")
            replacements[start.index]=a.copy(text=text,left=left,top=top,width=parts.maxOf { it.left+it.width }-left,
                height=parts.maxOf { it.top+it.height }-top,
                confidence=parts.minOf { it.confidence },requiresReview=parts.any { it.requiresReview })
            consumed+=end.index;consumed+=mark.index;prefix?.let { consumed+=it.index }
        }
        return lines.mapIndexedNotNull { index,line -> if(index in consumed)null else replacements[index] ?: line }
    }
}
