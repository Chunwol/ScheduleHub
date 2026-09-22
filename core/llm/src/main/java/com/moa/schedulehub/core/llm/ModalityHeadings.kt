package com.moa.schedulehub.core.llm

import com.moa.schedulehub.core.model.*
import java.time.LocalDate
import kotlin.math.abs

/** 온라인·오프라인이 각각 별도 날짜 행을 가진 행사 안내에서만 구분 이름을 붙인다. */
internal object ModalityHeadings {
    fun apply(source:RecognizedText,today:LocalDate):RecognizedText {
        if(!Regex("행사|박람회|페스타|컨퍼런스|페스티벌|festival|conference",RegexOption.IGNORE_CASE).containsMatchIn(source.text))return source
        val labels=source.lines.filter { it.width>0 && it.text.trim() in setOf("온라인","오프라인") &&
            source.lines.any { date -> date.left>=it.left+it.width && date.left-it.left-it.width<=it.height*3 &&
                abs(date.top+date.height/2.0-it.top-it.height/2.0)<=maxOf(date.height,it.height)*.75 &&
                KoreanDateParser.mentionedDates(date.text,today).isNotEmpty() } }
        if(labels.map { it.text.trim() }.toSet()!=setOf("온라인","오프라인"))return source
        return source.copy(lines=source.lines.map { if(it in labels)it.copy(text=it.text.trim()+" 행사")else it })
    }
}
