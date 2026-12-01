package com.moa.schedulehub.core.llm

import com.moa.schedulehub.core.model.TextLine
import java.time.LocalDate

/** 둥근 요일 배지가 날짜 뒤의0/8/@로 읽힌 경우. 숫자 모델과 다른 OCR이 모두 같은 기간을 지지해야 한다. */
internal object DecorativeDateRepair {
    private val period=Regex("^\\s*(\\d{1,2})[.,/]\\s*(\\d{1,2})(?:[08Oo@])?\\s*[~〜–—-]\\s*(\\d{1,2})[.,/]\\s*(\\d{1,2})(?:[08Oo@])?\\s*$")
    fun repair(line:TextLine,today:LocalDate):TextLine? {
        if(line.numericConfidence<.90f || !period.matches(line.text))return null
        val numericReading=line.numericReading ?: return null
        if(KoreanDateParser.mentionedDates(line.text,today).isNotEmpty())return null
        fun candidate(text:String):String? {
            val m=period.matchEntire(text) ?: return null
            val value="${m.groupValues[1]}.${m.groupValues[2]}~${m.groupValues[3]}.${m.groupValues[4]}"
            val result=KoreanDateParser.parse(value,today)
            if(result.start==null || result.end==null || KoreanDateParser.mentionedDates(value,today).size!=2)return null
            return value
        }
        val numeric=candidate(numericReading) ?: return null
        val numericDates=KoreanDateParser.mentionedDates(numeric,today)
        val support=line.alternatives.filter { it!=numericReading && it!=line.text }
            .mapNotNull(::candidate).any { KoreanDateParser.mentionedDates(it,today)==numericDates }
        return if(support)line.copy(text=numeric,requiresReview=false,
            alternatives=(line.alternatives+line.text+numericReading).distinct())else null
    }
}
