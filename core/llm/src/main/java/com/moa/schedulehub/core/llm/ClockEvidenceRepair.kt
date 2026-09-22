package com.moa.schedulehub.core.llm

import com.moa.schedulehub.core.model.TextLine
import java.time.LocalDate

/** 날짜 바로 뒤 시각의 깨진 단위만 복원한다. 시·분 숫자는 다른 OCR에서도 같아야 한다. */
internal object ClockEvidenceRepair {
    private val prefix = Regex("^[\\s.,:：]*(?:[（(][월화수목금토일]?(?:요일)?[）)]\\s*)?")
    private val clock = Regex("^(\\d{1,2})(?:\\s*(시[|ㅣ]?|1[|ㅣ]|[Jj][1lI]|[nM][|lI]|[)）])\\s*(?:(\\d{1,2})\\s*분)?|\\s*:\\s*([0-5]\\d)|\\s+(\\d{1,2})\\s*분|(?=\\s*$))")
    private data class Reading(val hour: Int, val minute: Int, val start: Int, val end: Int, val unit: Boolean)

    fun repair(line: TextLine, today: LocalDate): TextLine {
        if (line.width <= 0 || ActivityExtractor.hasTime(line.text)) return line
        val dates = KoreanDateParser.mentionedDates(line.text, today)
        if (dates.isEmpty()) return line
        fun read(text: String): Reading? {
            if (KoreanDateParser.mentionedDates(text, today) != dates) return null
            val dateEnd = KoreanDateParser.parse(text, today).matchedRanges.maxOfOrNull { it.last + 1 } ?: return null
            val start = dateEnd + prefix.find(text.substring(dateEnd))!!.value.length
            val match = clock.find(text.substring(start)) ?: return null
            val hour = match.groupValues[1].toInt()
            val minute = (match.groupValues[3].ifEmpty { match.groupValues[4] }.ifEmpty { match.groupValues[5] }).toIntOrNull() ?: 0
            if (hour !in 0..23 || minute !in 0..59) return null
            val tail = text.substring(start + match.value.length)
            // 호실·금액·소요시간을 시각으로 바꾸지 않는다.
            if (Regex("^\\s*(?:호|원|명|개|시간|분간|간)").containsMatchIn(tail)) return null
            return Reading(hour, minute, start, start + match.value.length, match.groupValues[2].isNotEmpty() || match.groupValues[4].isNotEmpty())
        }
        val current = read(line.text) ?: run {
            val dateEnd=KoreanDateParser.parse(line.text,today).matchedRanges.maxOfOrNull { it.last+1 } ?: return line
            val tail=line.text.substring(dateEnd).replaceFirst(prefix,"")
            val broken=Regex("^([0-9BOIlS]{1,2})[ \\t]*시(?!간)").find(tail)?.groupValues?.get(1)
            // '1B시'를 18시로 추측하거나, 시각 없는 종일 일정으로 확정하지 않는다.
            return if(broken?.any(Char::isLetter)==true)line.copy(requiresReview=true)else line
        }
        val others = (line.alternatives + listOfNotNull(line.numericReading?.takeIf { line.numericConfidence >= .90f }))
            .distinct().filter { it != line.text }.mapNotNull(::read)
        val same = others.filter { it.hour == current.hour && it.minute == current.minute }
        if (same.isEmpty() || (!current.unit && same.none { it.unit })) return line
        if (others.any { it.hour != current.hour || it.minute != current.minute }) return line
        val replacement = "${current.hour}시" + if (current.minute == 0) "" else " ${current.minute}분"
        return line.copy(text = line.text.replaceRange(current.start, current.end, replacement + " ").trimEnd(),
            alternatives = (line.alternatives + line.text).distinct())
    }
}
