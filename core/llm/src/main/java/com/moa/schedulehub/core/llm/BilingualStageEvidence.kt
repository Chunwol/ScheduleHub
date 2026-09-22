package com.moa.schedulehub.core.llm

import com.moa.schedulehub.core.model.RecognizedText
import java.time.LocalDate

/** 한영 병기의 날짜행은 자기 영문 표제를 먼저 쓴다. 옆 한국어 열의 다른 단계는 빌리지 않는다. */
internal object BilingualStageEvidence {
    private val labels=listOf(
        Regex("online\\s+evaluation\\s+results",RegexOption.IGNORE_CASE) to "온라인 심사 발표",
        Regex("final\\s+(?:judging|dudging)\\s+results",RegexOption.IGNORE_CASE) to "최종 심사 발표",
        Regex("(?:awards?|aavards|auvards)\\s+ceremony",RegexOption.IGNORE_CASE) to "시상식",
        Regex("\\bexhibition\\b",RegexOption.IGNORE_CASE) to "전시",
        Regex("actual\\s*pieces",RegexOption.IGNORE_CASE) to "실물 작품접수",
    )
    fun apply(source:RecognizedText,today:LocalDate):RecognizedText {
        if(source.text.none { it in '가'..'힣' })return source
        return source.copy(lines=source.lines.map { line ->
            if(line.text.any { it in '가'..'힣' } && !line.text.contains("ActualPieces",true))return@map line
            val readings=(listOf(line.text)+line.alternatives+listOfNotNull(line.numericReading?.takeIf { line.numericConfidence>=.93f }))
            val names=readings.flatMap { reading -> labels.filter { it.first.containsMatchIn(reading) }.map { it.second } }.distinct()
            if(names.size!=1)return@map line
            if(KoreanDateParser.mentionedDates(line.text,today).isEmpty() &&
                !(names.single()=="실물 작품접수" && line.text.length<=60))return@map line
            // 숫자는 어떤 경우에도 이 보완의 대상이 아니다. 저장 원문도 원본 RecognizedText에 남는다.
            line.copy(text=names.single()+" "+line.text)
        })
    }
}
