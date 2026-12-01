package com.moa.schedulehub.core.llm

import java.time.LocalDate

/** 같은 줄의 '(10.5 휴강)'은 수업 기간의 세 번째 경계가 아니라 제외일이다. */
internal object WeeklyExceptionClauses {
    private val parentheses=Regex("[（(][^()（）]*[）)]")
    private val holiday=Regex("휴강|휴무|쉬는\\s*날")
    fun periodText(text:String):String=parentheses.replace(text) { if(holiday.containsMatchIn(it.value))" "else it.value }
    fun excludedDates(text:String,today:LocalDate):Set<LocalDate> {
        val clauses=parentheses.findAll(text).filter { holiday.containsMatchIn(it.value) }.map { it.value }.toList()
        val remainder=periodText(text)
        // 별도 휴강 안내 줄은 그대로 읽되 반복 규칙 전체의 시작·끝은 휴강일로 읽지 않는다.
        val standalone=remainder.takeIf { holiday.containsMatchIn(it) && !Regex("매주|각\\s*주차별|격주|2\\s*주(?:마다|간격)").containsMatchIn(it) }
        return (clauses+listOfNotNull(standalone)).flatMap { KoreanDateParser.mentionedDates(it,today) }.toSet()
    }
}
