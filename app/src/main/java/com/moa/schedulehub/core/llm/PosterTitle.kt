package com.moa.schedulehub.core.llm

import com.moa.schedulehub.core.model.RecognizedText
import com.moa.schedulehub.core.model.TextLine
import kotlin.math.abs
import kotlin.math.min

/** 큰 글자 한 줄이 아닌, 같은 제목 영역의 줄들을 읽는 순서로 묶는다. */
internal object PosterTitle {
    private val money = Regex("상금|\\d[\\d,.]*\\s*(?:만\\s*원|원|만원)")
    private val field = Regex("^(?:공모|모집|참가|접수|지원|응모)?\\s*(?:일정|기간|자격|방법|대상|규모|내용|주제|혜택)$|^문의|^주최|^주관|^후원")
    private val detail = Regex("누구나|지원\\s*가능|참여\\s*가능|개인\\s*또는|팀\\s*모두|만\\s*\\d+\\s*세")
    private val ordinal = Regex("^(?:20\\d{2}\\s*년?\\s*)?(?:제?\\s*\\d+\\s*회)?$")
    private val clockOrDate = Regex("\\d\\s*(?:월|[./])\\s*\\d|\\d\\s*:\\s*\\d")
    private val kind = Regex("공모전|경진대회|콘테스트|페스티벌|광고제|어워드|contest|festival|conference|해커톤|특강|모집|세미나|설명회|토론대회|토크콘서트|봉사자|서포터즈", RegexOption.IGNORE_CASE)

    fun guess(source: RecognizedText): String? {
        val bottom = source.lines.maxOfOrNull { it.top + it.height } ?: return null
        if (bottom <= 0) return null
        val upperCandidates = source.lines.filter { it.top < bottom * .55 && it.height > 0 }
            .filter { it.text.length in 2..70 && eligible(it.text) }
        val bodyHeight=source.lines.filter { it.top>=bottom*.55 }.ifEmpty { source.lines }
            .map { glyphHeight(it) }.filter { it>0 }.sorted().let { it.getOrNull(it.size/2) ?: 1 }
        // 위쪽이 그림뿐인 축제 포스터는 행사명을 아래에 쓴다. 날짜/기관 로고를 무조건 고르지 않는다.
        val footerMinimum=source.lines.filter { eligible(it.text) && it.text.length>=2 }
            .maxOfOrNull(::glyphHeight)?.times(.75) ?: bodyHeight*1.5
        val candidates=if(upperCandidates.any { !ordinal.matches(it.text.trim()) })upperCandidates else
            source.lines.filter { it.height>0 && it.text.length in 2..70 && eligible(it.text) &&
                glyphHeight(it)>=footerMinimum && (kind.containsMatchIn(it.text) ||
                    source.lines.any { name -> kind.containsMatchIn(name.text) && eligible(name.text) &&
                        glyphHeight(name)>=footerMinimum && neighbor(it,name) }) }
        // 큰 슬로건보다 작은 정식 행사명이 있는 포스터가 많다. 본문보다 큰 명칭을 먼저 찾는다.
        val named=candidates.filter { kind.containsMatchIn(it.text) && glyphHeight(it)>=bodyHeight*1.25 &&
            !Regex("합니다|통해|바랍니다|주세요|누구나|다운로드|운영\\s*사무국").containsMatchIn(it.text) }
        val anchor = (named.ifEmpty { candidates }).filterNot { ordinal.matches(it.text.trim()) }
            .maxByOrNull { score(it) } ?: return null
        val group = mutableListOf(anchor)
        // 옆 열의 문구나 멀리 떨어진 소제목은 묶지 않는다.
        repeat(4) {
            val next = candidates.filter { it !in group && glyphHeight(it) >= glyphHeight(anchor) * .35 &&
                // 행사명 뒤의 설명 문장은 붙이지 않는다.
                !Regex("[,，?？]|하고|함께\\s*만드|찾습니다|기다립니다").containsMatchIn(it.text) }
                .filter { line -> group.any { neighbor(it, line) && source.lines.none { barrier ->
                    barrier.top>minOf(it.top,line.top) && barrier.top<maxOf(it.top,line.top) && clockOrDate.containsMatchIn(barrier.text)
                } } }
                .minByOrNull { line -> group.minOf { abs(it.top - line.top) } }
            if (next != null && group.sumOf { it.text.length } + next.text.length < 100) group += next
        }
        return group.sortedWith(compareBy<TextLine> { it.top }.thenBy { it.left })
            .joinToString(" ") { it.text }.take(100)
    }

    private fun eligible(text: String): Boolean = !money.containsMatchIn(text) &&
        !field.containsMatchIn(text.trim()) && !detail.containsMatchIn(text) &&
        !clockOrDate.containsMatchIn(text) && !text.contains('@') && !text.contains('#') && !text.contains("http") &&
        LineQuality.readability(text) >= .7f &&
        // 로고를 'r99일'처럼 읽은 짧은 숫자 혼합 덩어리는 제목 후보에서 제외한다.
        !(text.count(Char::isDigit) >= 2 && text.count { it in '가'..'힣' } <= 1 &&
            text.length < 9 && !ordinal.matches(text))

    private fun glyphHeight(line: TextLine): Int = if(line.width>0)min(line.height,line.width)else line.height

    private fun score(line: TextLine): Double = glyphHeight(line).toDouble() *
        (if (line.confidence == 0f) 1.0 else line.confidence.coerceAtLeast(.18f).toDouble()) *
        (if (kind.containsMatchIn(line.text)) 1.5 else 1.0)

    private fun neighbor(a: TextLine, b: TextLine): Boolean {
        // 한 줄의 제목이 두 박스로 나뉜 경우(영문 기관명 + 한글 행사명 포함).
        if(a.width>0 && b.width>0 && abs(a.top+a.height/2-b.top-b.height/2)<=min(a.height,b.height)*.45) {
            val gap=maxOf(a.left,b.left)-min(a.left+a.width,b.left+b.width)
            if(gap in -min(a.width,b.width)/3..maxOf(a.height,b.height))return true
        }
        val upper = if (a.top < b.top) a else b
        val lower = if (a.top < b.top) b else a
        val gap = lower.top - (upper.top + upper.height)
        if (gap < -min(a.height,b.height)*.25 || gap > maxOf(a.height,b.height)*.8) return false
        if (a.width == 0 || b.width == 0) return abs(a.left-b.left) <= maxOf(a.height,b.height)
        val overlap = min(a.left+a.width,b.left+b.width) - maxOf(a.left,b.left)
        return overlap >= min(a.width,b.width)*.45
    }
}
