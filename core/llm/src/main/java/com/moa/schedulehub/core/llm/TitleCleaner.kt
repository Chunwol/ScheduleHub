package com.moa.schedulehub.core.llm

/**
 * 포스터에서 뽑은 제목을 다듬는다.
 *
 * 포스터 제목 줄에는 본문과 상관없는 장식이 자주 붙는다. `[공지]`, `【모집】`, 별표, 따옴표 같은 것들이다.
 * 캘린더 목록에서는 이런 게 앞에 붙어 있으면 정작 중요한 글자가 잘려 보인다.
 *
 * 규칙은 전부 "덜 지운다" 쪽이다. 잘못 지우면 사용자가 다시 타이핑해야 하지만,
 * 덜 지우면 조금 지저분할 뿐이다.
 */
object TitleCleaner {

    /** 제목 앞에 붙는 꼬리표. 괄호 안이 짧을 때만 뗀다 */
    private val LEADING_TAG = Regex("""^\s*[\[\(<【〔《]\s*[^\]\)>】〕》]{1,10}\s*[\]\)>】〕》]\s*""")

    /** 장식용 기호. 글자 사이에 있는 가운뎃점(·)이나 물결(~)은 뜻이 있어 건드리지 않는다 */
    private val DECORATION = Regex("""[★☆✦✧◆◇■□▶▷※♥♡✨🔥📢📌]+""")

    /** 통째로 감싼 따옴표 */
    private val WRAPPING_QUOTES = listOf('"' to '"', '\'' to '\'', '“' to '”', '‘' to '’', '<' to '>', '《' to '》')

    /**
     * 제목 뒤에 남는 일반 명사. 앞에 진짜 제목이 남을 때만 뗀다.
     * "모집 안내" 처럼 두 단어인 경우가 있어 긴 것부터 본다.
     */
    private val TRAILING_NOISE = listOf(
        "모집 안내", "참가자 모집 안내", "신청 안내", "행사 안내", "안내문",
        "안내", "포스터", "공고", "공지",
    )

    /** 이 길이보다 짧게 남으면 지우지 않는다. 다듬다가 제목이 사라지는 게 더 나쁘다 */
    private const val MIN_KEPT_LENGTH = 2

    fun clean(raw: String?): String? {
        val start = raw?.trim().orEmpty()
        if (start.isEmpty()) return null

        var text = start
        text = keepIfMeaningful(text) { LEADING_TAG.replace(it, "") }
        text = keepIfMeaningful(text) { DECORATION.replace(it, " ") }
        text = keepIfMeaningful(text, ::unwrapQuotes)
        text = keepIfMeaningful(text, ::dropTrailingNoise)
        text = text.replace(WHITESPACE, " ").trim().trim('-', '–', ':', '·', ',')

        return text.trim().ifEmpty { start }
    }

    private fun unwrapQuotes(text: String): String {
        val trimmed = text.trim()
        val pair = WRAPPING_QUOTES.firstOrNull { (open, close) ->
            trimmed.length >= 2 && trimmed.first() == open && trimmed.last() == close
        } ?: return trimmed
        return trimmed.substring(1, trimmed.length - 1).trim().also { _ -> pair }
    }

    private fun dropTrailingNoise(text: String): String {
        var result = text.trim()
        // "OO 모집 안내" 처럼 두 번 겹쳐 붙는 경우가 있어 더 뗄 게 없을 때까지 돈다
        var changed = true
        while (changed) {
            changed = false
            for (noise in TRAILING_NOISE) {
                if (!result.endsWith(noise)) continue
                val head = result.dropLast(noise.length).trimEnd().trimEnd('-', '–', ':', '·', ',')
                // 붙여 쓴 낱말을 자르지 않도록, 뗀 자리 앞이 공백이나 문장부호였을 때만 인정한다
                val boundary = result.length - noise.length
                val separated = boundary == 0 || !result[boundary - 1].isLetterOrDigit()
                if (separated && head.length >= MIN_KEPT_LENGTH) {
                    result = head
                    changed = true
                    break
                }
            }
        }
        return result
    }

    /** 다듬은 결과가 너무 짧아지면 다듬기 전으로 되돌린다 */
    private fun keepIfMeaningful(text: String, transform: (String) -> String): String {
        val next = transform(text).trim()
        return if (next.length >= MIN_KEPT_LENGTH) next else text
    }

    private val WHITESPACE = Regex("""\s+""")
}
