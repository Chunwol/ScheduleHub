package com.moa.schedulehub.core.llm

/**
 * 읽어 낸 줄이 **사람이 읽을 만한 글자인지** 점수로 매긴다. 0.0 ~ 1.0.
 *
 * 포스터 제목은 대개 장식 글꼴로 크게 쓴다. 그래서 글자 크기만 보고 제목을 고르면
 * 정작 로고나 무늬를 글자로 잘못 읽은 줄이 제일 크게 잡혀 제목이 된다.
 * 실제로 44장을 돌려 보니 `2999999990발90-g`, `O1는외트업`, `VOUNG LABON CLUB`,
 * `펑~크린에이터|` 같은 것들이 제목 자리에 올라왔다.
 *
 * ML Kit 이 주는 신뢰도만으로는 이게 안 걸러진다. 장식 글꼴을 또렷하게 잘못 읽으면
 * 신뢰도가 높게 나오기 때문이다. 그래서 **글자 생김새 자체**를 따로 본다.
 *
 * 규칙은 전부 "깨진 티가 날 때만 깎는다" 쪽이다. 멀쩡한 제목을 깎으면 잃는 게 더 크다.
 */
internal object LineQuality {

    /**
     * @return 1.0 이면 깎을 데가 없는 줄, 0.0 에 가까우면 깨진 줄
     */
    fun readability(text: String): Float {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return 0f

        var score = 1f
        score *= brokenLetterPenalty(trimmed)
        score *= symbolPenalty(trimmed)
        score *= mixedWordPenalty(trimmed)
        score *= repeatedDigitPenalty(trimmed)
        return score.coerceIn(0f, 1f)
    }

    /**
     * 홀로 선 자음·모음(ㄱ, ㅏ)은 글자가 깨졌다는 뜻이다. 온전한 한글은 '가'~'힣' 안에 있다.
     * 'ㅋㅋ' 처럼 일부러 쓰는 경우가 있어 하나까지는 봐 준다.
     */
    private fun brokenLetterPenalty(text: String): Float {
        val broken = text.count { it in JAMO }
        return when {
            broken == 0 -> 1f
            broken == 1 -> 0.8f
            else -> 0.3f
        }
    }

    /**
     * 글자도 숫자도 아닌 것이 많으면 무늬를 글자로 읽은 것이다.
     * 제목에 쓰는 문장부호(`:`, `!`, `-`, `~`)는 셈에서 뺀다.
     */
    private fun symbolPenalty(text: String): Float {
        val meaningful = text.count { it.isLetterOrDigit() || it.isWhitespace() || it in TITLE_PUNCTUATION }
        val ratio = meaningful.toFloat() / text.length
        return when {
            ratio >= 0.9f -> 1f
            ratio >= 0.75f -> 0.7f
            else -> 0.3f
        }
    }

    /**
     * 한 낱말 안에서 **한글 뒤에 로마자가 따라 나오면** 잘못 읽은 것으로 본다.
     * `디지E`(디자인), `옥외광고M` 같은 것들이 그랬다.
     *
     * 반대 순서는 깎지 않는다. `AI활용`, `K컬쳐`, `e스포츠` 처럼 로마자를 앞에 붙여 쓰는 말은
     * 멀쩡한 표기라서다. 대소문자가 뒤죽박죽인 낱말(`KoMaP` 은 정상, `VoUng` 은 아님)도 같이 본다.
     *
     * 이 규칙 하나로 깨진 줄을 다 잡지는 못한다. `O1는외트업`(외투기업)처럼
     * 생김새만으로는 멀쩡해 보이는 것도 있다. 그런 줄은 ML Kit 신뢰도가 낮게 나오므로
     * **제목을 고르는 쪽에서 신뢰도와 같이 본다**. 여기서 억지로 다 잡으려 들면
     * 멀쩡한 제목까지 깎게 된다.
     */
    private fun mixedWordPenalty(text: String): Float {
        val suspicious = text.split(WHITESPACE).count { word ->
            val firstHangul = word.indexOfFirst { it in HANGUL }
            if (firstHangul < 0) return@count false
            val romanAfterHangul = word.drop(firstHangul).any { it in 'A'..'Z' || it in 'a'..'z' }
            if (romanAfterHangul) return@count true

            // 'AI활용' 처럼 로마자가 통째로 대문자거나 통째로 소문자면 멀쩡한 말일 수 있다
            val romans = word.filter { it in 'A'..'Z' || it in 'a'..'z' }
            romans.length >= 2 && !(romans.all { it.isUpperCase() } || romans.all { it.isLowerCase() })
        }
        return if (suspicious > 0) 0.4f else 1f
    }

    /** `2999999990발90-g` 처럼 같은 숫자가 길게 이어지면 무늬를 읽은 것이다 */
    private fun repeatedDigitPenalty(text: String): Float {
        var run = 0
        var longest = 0
        var previous: Char? = null
        text.forEach { c ->
            run = if (c.isDigit() && c == previous) run + 1 else 1
            if (c.isDigit() && run > longest) longest = run
            previous = c
        }
        return if (longest >= 4) 0.3f else 1f
    }

    private val JAMO = 'ㄱ'..'ㅣ'
    private val HANGUL = '가'..'힣'
    private val TITLE_PUNCTUATION = setOf(':', '!', '?', '-', '~', '.', ',', '&', '/', '(', ')', '\'', '"', '·')
    private val WHITESPACE = Regex("""\s+""")
}
