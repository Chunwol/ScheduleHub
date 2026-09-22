package com.moa.schedulehub.core.model

import java.text.Normalizer

/** 원문에 표시된 항목만 정리한다. 다른 자료의 값을 덮어쓰지 않아 출처별로 확인할 수 있다. */
object ActivityFacts {
    private val labels = linkedMapOf(
        "지원 자격" to "지원\\s*자격|참가\\s*자격|대상",
        "제출물" to "제출물|제출\\s*서류|제출\\s*자료",
        "준비물" to "준비물", "시상" to "시상|상금|혜택",
        "문의" to "문의|연락처", "주최" to "주최|주관",
        "평가 기준" to "평가\\s*기준|심사\\s*기준", "장소" to "장소|위치",
        "팀 구성" to "팀원|팀\\s*구성|역할\\s*분담",
    )
    fun read(text: String): Map<String,String> = buildMap {
        labels.forEach { (label,pattern) ->
            val regex=Regex("^\\s*(?:$pattern)\\s*[:：]\\s*(.+)$")
            val values=text.lines().mapNotNull { regex.find(it)?.groupValues?.get(1)?.trim() }
                .distinctBy(::comparisonKey)
            if(values.isNotEmpty())put(label,values.joinToString("\n"))
        }
    }

    // 두 OCR의 띄어쓰기와 목록 구분자 차이만 합친다. 수량·날짜·다른 제출 항목은 유지한다.
    private fun comparisonKey(value: String): String = Normalizer.normalize(value, Normalizer.Form.NFKC)
        .replace(Regex("\\s+"), "")
        .replace(Regex("[·ㆍ•、]"), ",")
}
