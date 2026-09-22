package com.moa.schedulehub.core.llm

import com.moa.schedulehub.core.model.ExtractedEvent
import com.moa.schedulehub.core.model.RecognizedText
import com.moa.schedulehub.core.model.TextLine
import java.time.LocalDate

/**
 * 통신 없이 도는 기본 추출기.
 *
 * 모델이 답할 때까지 몇 초 걸리는 동안 화면을 먼저 채우는 게 이 클래스의 일이다.
 * 날짜 형태가 뚜렷하면 꽤 맞고, 제목·장소는 휴리스틱이라 틀릴 때가 있다.
 * 어차피 확인·수정 화면을 거치므로 초안으로 충분하다.
 */
class RegexEventExtractor : EventExtractor {

    override val name: String = "정규식"

    override suspend fun extract(text: String, today: LocalDate): Result<ExtractedEvent> =
        extract(RecognizedText.ofPlainText(text), today)

    override suspend fun extract(
        recognized: RecognizedText,
        today: LocalDate,
    ): Result<ExtractedEvent> {
        if (recognized.isEmpty) {
            return Result.success(ExtractedEvent(source = ExtractedEvent.Source.REGEX))
        }

        val text = recognized.text
        val found = KoreanDateParser.parse(text, today)
        // 포스터 제목에는 [공지] 같은 꼬리표가 자주 붙는다. 목록에서 정작 중요한 글자가 밀리지 않게 떼어 둔다
        val title = TitleCleaner.clean(guessTitle(recognized))
        val place = guessPlace(recognized.lines.map { it.text })

        // 날짜를 찾았으면 그래도 쓸 만한 초안, 못 찾았으면 낮게
        val confidence = when {
            found.start != null && title != null -> 0.6f
            found.start != null -> 0.4f
            else -> 0.1f
        }

        return Result.success(
            ExtractedEvent(
                title = title,
                startAt = found.start,
                endAt = found.end,
                place = place,
                category = CategoryGuesser.guess(text),
                confidence = confidence,
                source = ExtractedEvent.Source.REGEX,
            )
        )
    }

    /**
     * 제목 후보: '일시:' '장소:' 처럼 항목을 적은 줄과 날짜·연락처 줄을 뺀 나머지 중 하나.
     *
     * 포스터는 제목을 제일 크게 쓴다. 그래서 글자 크기가 가장 큰 단서인데, **크기만 보면
     * 자주 틀린다.** 실제 포스터 44장을 돌려 보니 로고나 무늬를 글자로 잘못 읽은 줄이
     * 제일 크게 잡혀 `2999999990발90-g` 같은 것이 제목 자리에 올라왔다.
     *
     * 그래서 세 가지를 같이 본다.
     *  - **크기**: 클수록 제목
     *  - **신뢰도**: ML Kit 이 이 줄을 얼마나 확신하는지. 장식 글꼴 위에서 흐려진 줄이 걸린다
     *  - **읽을만함**: 글자 생김새([LineQuality]). 신뢰도가 높아도 무늬면 여기서 걸린다
     *
     * 크기를 모르면(텍스트를 직접 붙여 넣은 경우) 앞쪽 줄일수록 제목일 가능성이 높다고 보고
     * 글자 수에서 줄 순서만큼 깎아 고른다.
     */
    private fun guessTitle(recognized: RecognizedText): String? {
        if (recognized.lines.any { it.top > 0 }) PosterTitle.guess(recognized)?.let { return it }
        val candidates = recognized.lines
            .take(TITLE_SCAN_LINES)
            .withIndex()
            .filterNot { (_, line) ->
                NOISE.containsMatchIn(line.text) || LABEL_LINE.containsMatchIn(line.text)
            }
            .filter { (_, line) -> line.text.length in 4..40 }
        if (candidates.isEmpty()) return null

        val knowsSize = recognized.lines.any { it.height > 0 }
        if (!knowsSize) {
            return candidates.maxByOrNull { (index, line) -> line.text.length - index * ORDER_PENALTY }
                ?.value?.text
        }
        return candidates.maxByOrNull { (_, line) -> titleScore(recognized, line) }?.value?.text
    }

    /**
     * 제목일 가능성. 곱해서 내는 이유는 **하나라도 확실히 아니면 탈락**시키려는 것이다.
     * 더하기로 하면 글자가 아주 크다는 이유만으로 깨진 줄이 올라온다.
     */
    private fun titleScore(recognized: RecognizedText, line: TextLine): Float =
        recognized.relativeSize(line) *
            confidenceWeight(recognized, line) *
            LineQuality.readability(line.text)

    /**
     * 신뢰도를 0.3 ~ 1.0 사이의 가중치로 바꾼다.
     *
     * 0 으로 떨어뜨리지 않는 건, 신뢰도가 낮아도 그게 유일한 후보일 수 있어서다.
     * 제목이 아예 없는 것보다는 흐린 제목이라도 채워 주는 편이 낫다. 사용자가 고칠 수 있다.
     *
     * 신뢰도를 주지 않는 경로(텍스트 직접 입력)에서는 이 값이 전부 0 이라 순위가 뒤집히지
     * 않도록 그대로 1 을 준다.
     */
    private fun confidenceWeight(recognized: RecognizedText, line: TextLine): Float {
        if (recognized.lines.none { it.confidence > 0f }) return 1f
        val ratio = (line.confidence - LOW_CONFIDENCE) / (GOOD_CONFIDENCE - LOW_CONFIDENCE)
        return 0.3f + 0.7f * ratio.coerceIn(0f, 1f)
    }

    /**
     * '장소:' 라벨이 있으면 그 뒤를 쓴다. 없으면 건물 이름처럼 보이는 낱말이 있는 줄을 찾는다.
     *
     * 낱말 경계를 따지는 이유가 있다. 예전에는 '관' 한 글자만 찾았더니
     * 실제 포스터의 "대상: 외투기업 취업에 **관심**있는 학생" 줄을 장소로 잡았다.
     * 그래서 '관·홀' 같은 한 글자 꼬리는 **앞에 이름이 붙고 뒤에 한글이 이어지지 않을 때만** 인정한다.
     */
    private fun guessPlace(lines: List<String>): String? {
        lines.firstNotNullOfOrNull { line ->
            if(Regex("장소\\s*및|장소.*(?:안내|통보|추후|미정)").containsMatchIn(line))return@firstNotNullOfOrNull null
            PLACE_LABEL.find(line)?.let { m ->
                line.substring(m.range.last + 1).trim().takeIf { it.isNotBlank() }
            }
        }?.let { return it }

        return lines.firstOrNull { line ->
            line.length <= 30 &&
                !NOISE.containsMatchIn(line) &&
                // '대상:' '문의:' 처럼 다른 항목을 적은 줄은 장소가 아니다
                !LABEL_LINE.containsMatchIn(line) &&
                // '교육기부 우수기관'의 관은 건물 이름이 아니다.
                PLACE_WORD.findAll(line).any { !it.value.endsWith("기관") }
        }
    }

    private companion object {
        const val TITLE_SCAN_LINES = 8

        /** 이 아래면 거의 못 읽은 줄로 본다. 44장 평균 신뢰도가 0.67 이었다 */
        const val LOW_CONFIDENCE = 0.45f

        /** 이 위면 또렷하게 읽은 줄. 더 올라가도 더 쳐 주지 않는다 */
        const val GOOD_CONFIDENCE = 0.80f

        /** 크기를 모를 때, 뒤로 갈수록 제목일 가능성이 떨어지므로 글자 수에서 이만큼씩 깎는다 */
        const val ORDER_PENALTY = 6

        val NOISE = Regex("""\d{2,4}[-.]\d{3,4}[-.]\d{4}|@|https?://|\d{1,2}\s*[월/.]\s*\d{1,2}|\d{1,2}:\d{2}""")

        /** '일시:' '장소:' 처럼 항목 이름으로 시작하는 줄은 제목이 아니다 */
        val LABEL_LINE = Regex(
            """^\s*(일시|일자|날짜|시간|장소|위치|대상|접수|신청|모집\s*기간|기간|마감|문의|주최|주관|후원|""" +
                """시상|상금|혜택|참가비|인원|정원|방법|내용|비고|기타|date|time|place|venue|contact)\s*[:：]""",
            RegexOption.IGNORE_CASE,
        )
        val PLACE_LABEL = Regex("""(장소|위치|place)(?![가-힣A-Za-z])\s*[:：]?""", RegexOption.IGNORE_CASE)

        /**
         * 건물·공간 이름. 한 글자 꼬리(관·홀·층·호)는 앞에 이름이 붙고 뒤에 한글이 없을 때만 인정한다.
         * 그러지 않으면 '관심', '홀로', '관련' 같은 낱말에 걸린다.
         */
        val PLACE_WORD = Regex(
            """[가-힣A-Za-z0-9]{2,12}(관|홀|층|호|캠퍼스|강당|센터|광장|운동장|도서관|강의실|세미나실|체육관|극장|라운지|로비)(?![가-힣])""" +
                """|(?<![A-Za-z])(?:Hall|Room)(?![A-Za-z])\s*\d*""",
            RegexOption.IGNORE_CASE,
        )
    }
}

/** 테스트에서 글자 크기를 흉내 내려고 쓴다 */
internal fun textLine(text: String, height: Int = 0, top: Int = 0) = TextLine(text, height, top)
