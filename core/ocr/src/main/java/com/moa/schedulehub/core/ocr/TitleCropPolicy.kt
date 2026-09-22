package com.moa.schedulehub.core.ocr

import com.moa.schedulehub.core.model.TextLine

/** 제목의 한 글자 충돌만 다시 읽는다. 숫자·날짜·문장 생성은 이 경로의 역할이 아니다. */
internal object TitleCropPolicy {
    fun key(text:String)=text.filter { it in '가'..'힣' || it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' }
        .lowercase(java.util.Locale.ROOT)

    private fun oneChange(first:String,second:String)=first.length==second.length &&
        first.zip(second).count { (a,b)->a!=b }==1

    fun candidates(lines:List<TextLine>,titles:List<String>):List<TextLine> {
        val names=titles.map(::key)
        return lines.filter { line ->
            val value=key(line.text)
            line.confidence>0f && line.confidence<.95f && value.length in 3..80 &&
                line.width>0 && line.height>0 && line.text.none(Char::isDigit) &&
                names.any { value in it } && line.alternatives.any { other ->
                    other.none(Char::isDigit) && oneChange(value,key(other)) }
        }.sortedBy { it.confidence }.take(8)
    }

    fun choose(line:TextLine,readings:List<Pair<String,Float>>):String? {
        if(readings.size!=2 || readings.any { it.first.any(Char::isDigit) || !it.second.isFinite() || it.second<.85f })return null
        val value=key(readings[0].first)
        if(value!=key(readings[1].first) || !oneChange(key(line.text),value) ||
            readings.map { it.second }.average()<=line.confidence+.01)return null
        // 같은 모델의 두 번 읽기를 독립 투표처럼 취급하지 않는다. 다른 OCR의 기존 후보도 필요하다.
        return line.alternatives.firstOrNull { it.none(Char::isDigit) && key(it)==value }
    }
}
