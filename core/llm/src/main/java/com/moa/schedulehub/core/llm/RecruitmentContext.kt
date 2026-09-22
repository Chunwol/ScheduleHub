package com.moa.schedulehub.core.llm

import com.moa.schedulehub.core.model.RecognizedText
import com.moa.schedulehub.core.model.ScheduleRole
import java.time.LocalDate

/** 무표제 날짜를 접수로 판단할 때 쓰는 주변 근거. 역할이 적힌 날짜에는 적용하지 않는다. */
internal object RecruitmentContext {
    fun heading(part: String, source: RecognizedText, lines: List<String>, today: LocalDate): String? {
        if (ScheduleSemantics.role(part) != ScheduleRole.UNKNOWN) return null
        val parsed = KoreanDateParser.parse(part, today)
        val start = parsed.start ?: return null
        // 공모전의 유일한 기간에 끝 시각만 있고 실제 접수 경로도 명시된 경우다.
        // 시작 시각이 있는 당일 프로그램이나 명시된 본선·교육 기간에는 적용하지 않는다.
        if(parsed.end!=null && parsed.end.toLocalDate()!=start.toLocalDate() &&
            CategoryGuesser.guess(source.text)==com.moa.schedulehub.core.model.Category.CONTEST &&
            Regex("접수(?:페이지|사이트)|(?:응모|접수|신청)방법|(?:구글폼|네이버폼)(?:접수|제출)").containsMatchIn(source.text.replace(Regex("\\s+"),"")) &&
            lines.count { !ScheduleSemantics.nonEvent(it) && KoreanDateParser.mentionedDates(it,today).isNotEmpty() }==1) {
            val last=parsed.matchedRanges.lastOrNull()
            if(last!=null && !ActivityExtractor.hasTime(part.take(last.first)) && ActivityExtractor.hasTime(part.drop(last.last+1)))return "접수기간"
        }
        if(parsed.end==null && part.trim().endsWith("까지") &&
            source.lines.any { Regex("참가(?:팀|자)\\s*모집").containsMatchIn(it.text) } &&
            lines.count { KoreanDateParser.mentionedDates(it,today).isNotEmpty() }==1)return "모집마감"
        if (parsed.end != null && !ActivityExtractor.hasTime(part) && lines.count { KoreanDateParser.parse(it, today).end != null } == 1) {
            val row = source.lines.singleOrNull { it.text == part }
            if (row != null && row.width > 0 && source.lines.any { caption ->
                caption.text.length <= 30 && caption.text.trim().endsWith("모집") &&
                    ScheduleSemantics.role(caption.text) == ScheduleRole.APPLICATION &&
                    caption.height >= row.height && caption.top + caption.height <= row.top &&
                    row.top - caption.top - caption.height <= row.height * 2 &&
                    minOf(caption.left + caption.width, row.left + row.width) > maxOf(caption.left, row.left)
            }) return "모집기간"
        }
        // 신청 QR과 운영일이 따로 있는 안내문에서, 그보다 앞선 유일한 '까지' 날짜.
        if (parsed.end == null && part.trim().endsWith("까지") &&
            source.lines.any { it.text.replace(" ", "").matches(Regex("(?:구글폼|네이버폼|온라인|QR(?:코드)?)신청", RegexOption.IGNORE_CASE)) } &&
            lines.count { it.trim().endsWith("까지") && KoreanDateParser.mentionedDates(it, today).isNotEmpty() } == 1 &&
            lines.none { ScheduleSemantics.role(it) == ScheduleRole.APPLICATION && KoreanDateParser.mentionedDates(it, today).isNotEmpty() } &&
            lines.any { ScheduleSemantics.role(it) == ScheduleRole.EVENT && KoreanDateParser.parse(it, today).start?.isAfter(start) == true })
            return "신청마감"
        return null
    }
}
