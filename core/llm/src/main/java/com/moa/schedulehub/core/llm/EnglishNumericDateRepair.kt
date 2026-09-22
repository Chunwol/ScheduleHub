package com.moa.schedulehub.core.llm

import com.moa.schedulehub.core.model.TextLine
import java.time.LocalDate

/** 영문 요일 옆의 3O/30 오독. 숫자 모델과 별도 OCR 근거가 함께 있을 때만 교정한다. */
internal object EnglishNumericDateRepair {
    fun repair(line:TextLine,today:LocalDate):TextLine? {
        val numeric=line.numericReading ?: return null
        if(line.numericConfidence<.95f || !Regex("MON|TUE|WED|THU|FRI|SAT|SUN",RegexOption.IGNORE_CASE).containsMatchIn(line.text))return null
        val shape=Regex("(?i)^[\\s~〜–—-]*(?:\\d{1,2}[./][O0-9]{1,2}|(?:JAN|FEB|MAR|APR|MAY|JUN|JUL|AUG|SEP|SEPT|OCT|NOV|DEC)\\.?\\s*[O0-9]{1,2}(?:ST|ND|RD|TH)?)[. ()A-Z,0-9]*$")
        if(!shape.matches(line.text) || !shape.matches(numeric))return null
        val dates=KoreanDateParser.mentionedDates(numeric,today)
        if(dates.size!=1)return null
        val support=(line.alternatives+line.text).any { reading ->
            val repaired=reading.replace(Regex("(?<=\\d)[Oo](?=[.\\s)]|(?:ST|ND|RD|TH))",RegexOption.IGNORE_CASE),"0")
            repaired!=reading && KoreanDateParser.mentionedDates(repaired,today)==dates
        }
        if(!support)return null
        // 요일 충돌은 여기서 지우지 않는다. 후속 PrintedWeekdayGuard에서 사용자 확인으로 남긴다.
        return line.copy(text=numeric,alternatives=(line.alternatives+line.text+numeric).distinct())
    }
}
