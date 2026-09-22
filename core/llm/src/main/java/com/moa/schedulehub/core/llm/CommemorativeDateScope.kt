package com.moa.schedulehub.core.llm

import com.moa.schedulehub.core.model.RecognizedText

/** 작품 주제 설명의 기념일 괄호만 분석 대상에서 뺀다. 저장하는 원문은 호출자가 그대로 보관한다. */
internal object CommemorativeDateScope {
    private val reference=Regex("(?:의\\s*날|기념일)\\s*([（(][^()（）]{2,24}[）)])")
    private val date=Regex("\\d{1,2}\\s*(?:월|[./])\\s*\\d{1,2}")
    private val connection=Regex("^\\s*(?:[과와]\\s*연계|[을를]\\s*중심으로|[을를]?\\s*기념)")
    private val creative=Regex("광고|포스터|작품|기사|콘텐츠|메시지|공모\\s*주제")
    private val attendance=Regex("개최|진행|모임|봉사활동|집결|관람|촬영")
    fun apply(source:RecognizedText):RecognizedText=source.copy(lines=source.lines.map { line ->
        val next=source.lines.filter { it!==line && line.width>0 && it.width>0 && it.top>=line.top+line.height*.7 &&
            it.top-line.top<=maxOf(it.height,line.height)*2 &&
            minOf(it.left+it.width,line.left+line.width)-maxOf(it.left,line.left)>=minOf(it.width,line.width)*.5 }
            .minByOrNull { it.top }?.text.orEmpty()
        val revised=strip(line.text,next)
        if(revised==line.text)line else line.copy(text=revised,alternatives=line.alternatives.map { strip(it,next) })
    })
    private fun strip(text:String,next:String):String {
        val removals=reference.findAll(text).mapNotNull { match ->
            val parenthesis=match.groups[1] ?: return@mapNotNull null
            val suffix=text.substring(match.range.last+1)
            if(!date.containsMatchIn(parenthesis.value) || !connection.containsMatchIn(suffix))return@mapNotNull null
            val context="$text $next"
            if(!creative.containsMatchIn(context))return@mapNotNull null
            val otherDates=date.containsMatchIn(suffix)
            if(attendance.containsMatchIn(context) && !otherDates)return@mapNotNull null
            parenthesis.range
        }.toList()
        var result=text
        removals.asReversed().forEach { result=result.removeRange(it) }
        return result
    }
}
