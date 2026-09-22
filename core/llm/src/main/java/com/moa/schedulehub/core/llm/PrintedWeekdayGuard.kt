package com.moa.schedulehub.core.llm

import java.time.LocalDate

/** 연도·날짜·요일이 서로 안 맞는 원문은 날짜를 바꾸지 않고 확인 대상으로 둔다. */
internal object PrintedWeekdayGuard {
    private val weekday=Regex("[.(（\\[]\\s*([월화수목금토일])(?:요일)?(?=[)）.@\\]\\s]|$)")
    private val bareWeekday=Regex("(?<![가-힣])([월화수목금토일])요일(?=$|[\\s\\d:：])")
    private val english=Regex("(?i)(?<![A-Za-z])(Mon(?:day)?|Tue(?:sday)?|Wed(?:nesday)?|Thu(?:rsday)?|Fri(?:day)?|Sat(?:urday)?|Sun(?:day)?)(?![A-Za-z])")
    private val englishDays=listOf("mon","tue","wed","thu","fri","sat","sun")
    data class Observation(val date:LocalDate,val weekday:Int) {
        val agrees get() = date.dayOfWeek.value == weekday
    }
    fun observations(text:String,today:LocalDate):List<Observation> {
        val dates=KoreanDateParser.datesWithRanges(text,today)
        fun observe(match:MatchResult,expected:Int):Observation? {
            val candidate=dates.lastOrNull { it.second.last<match.range.first } ?: return null
            val gap=text.substring(candidate.second.last+1,match.range.first)
            if(gap.length>8 || !gap.matches(Regex("[.\\s(（）\\[:：]*")))return null
            return Observation(candidate.first,expected)
        }
        return (weekday.findAll(text).mapNotNull { observe(it,"월화수목금토일".indexOf(it.groupValues[1])+1) } +
            bareWeekday.findAll(text).mapNotNull { observe(it,"월화수목금토일".indexOf(it.groupValues[1])+1) } +
            english.findAll(text).mapNotNull { observe(it,englishDays.indexOf(it.groupValues[1].take(3).lowercase(java.util.Locale.ROOT))+1) }).distinct().toList()
    }
    fun conflicts(text:String,today:LocalDate):Boolean = observations(text,today).any { !it.agrees }
}
