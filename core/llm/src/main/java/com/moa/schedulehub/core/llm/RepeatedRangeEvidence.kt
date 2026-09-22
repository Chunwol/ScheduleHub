package com.moa.schedulehub.core.llm

import com.moa.schedulehub.core.model.RecognizedText
import java.time.LocalDate

/** 세로 배너 끝의 잘린 숫자: 다른 OCR과 가로 본문 양쪽 날짜가 모두 뒷받침할 때만 복원한다. */
internal object RepeatedRangeEvidence {
    fun repair(source:RecognizedText,today:LocalDate):RecognizedText {
        val reference=KoreanDateParser.referenceDate(source.text,today)
        val supported=source.lines.filter { it.width>it.height && it.confidence>=.95f }
            .flatMap { KoreanDateParser.mentionedDates(it.text,reference) }.toSet()
        if(supported.size<2)return source
        val lines=source.lines.map { line ->
            val compact=line.text.filterNot(Char::isWhitespace)
            if(line.width<=0 || line.height<=line.width*3 || !compact.matches(Regex("[0-9./~〜–—-]+")) ||
                KoreanDateParser.mentionedDates(compact,reference).size!=2 || KoreanDateParser.parse(compact,reference).end!=null)return@map line
            val choices=line.alternatives.filter { other ->
                val value=other.filterNot(Char::isWhitespace)
                value.startsWith(compact) && value.length==compact.length+1 && value.last().isDigit() &&
                    KoreanDateParser.parse(value,reference).end!=null &&
                    KoreanDateParser.mentionedDates(value,reference).let { it.size==2 && supported.containsAll(it) }
            }.distinctBy { it.filterNot(Char::isWhitespace) }
            if(choices.size!=1)line else line.copy(text=choices.single(),
                alternatives=(listOf(line.text)+line.alternatives).distinct())
        }
        return source.copy(lines=lines,sourceTexts=source.sourceTexts.ifEmpty { listOf(source.text) })
    }
}
