package com.moa.schedulehub.core.llm

import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * 모델에게 줄 글을 만든다. 안드로이드 없이 돌아가서 기기 없이 시험한다.
 *
 * 두 가지를 실제로 부딪혀 보고 정했다.
 * - `<start_of_turn>` 같은 대화 표시를 직접 넣으면 안 된다. MediaPipe 세션이 알아서 씌우기 때문에
 *   이중으로 감싸지면 모델이 제목만 뱉고 멈춘다.
 * - 지시만 주면 형식을 잘 어긴다. 주고받은 예시를 하나 보여 주는 쪽이 훨씬 안정적이다.
 */
object LlmPrompt {

    /**
     * 모델에 넣을 원문 길이 상한(글자 수).
     *
     * MediaPipe 는 프롬프트와 답이 [OnDeviceEventExtractor] 의 maxTokens 를 넘으면 그냥 실패한다.
     * 한국어는 글자당 토큰이 영어보다 많이 나와서(대략 한 글자에 1~2 토큰) 넉넉하게 잡으면 위험하다.
     * 지시와 예시가 약 300 토큰, 답이 약 150 토큰이라고 보고 원문 몫을 보수적으로 남긴다.
     */
    const val MAX_SOURCE_CHARS = 700

    /** 상한을 넘겼을 때, 뒤쪽에서도 살려 둘 만한 줄인지 */
    private val WORTH_KEEPING = Regex(
        """\d{1,2}\s*[월/.\-]\s*\d{1,2}|\d{1,2}\s*:\s*\d{2}|\d{1,2}\s*시|장소|위치|일시|기간|마감|접수|신청|https?://|www\.""",
    )

    private val EXAMPLE_INPUT = """
        제3회 창업 아이디어 경진대회
        일시: 2026.5.20(수) 오후 3시
        장소: 학생회관 대강당
        접수 마감: 2026.5.10
        대상: 재학생 누구나
    """.trimIndent()

    private const val EXAMPLE_OUTPUT =
        """{"title":"제3회 창업 아이디어 경진대회","startAt":"2026-05-20T15:00",""" +
            """"endAt":"","place":"학생회관 대강당","category":"공모전",""" +
            """"summary":"재학생 누구나 참가할 수 있고 5월 10일까지 접수한다."}"""

    fun build(text: String, today: LocalDate): String = """
        Convert Korean poster text into one JSON object. Output only JSON.
        Today is ${today.format(DateTimeFormatter.ISO_DATE)}. A date with no year means the next one that has not passed.
        startAt is the event date, not the application deadline. Use "" for anything not found.
        Copy place and title exactly as written; do not shorten them.
        category is one of 공모전, 특강, 학사, 동아리, 취업, 봉사, 문화, 기타.
        summary is one short Korean sentence about who can join and what they get.

        Example input:
        $EXAMPLE_INPUT

        Example output:
        $EXAMPLE_OUTPUT

        Input:
        ${trimSource(text)}

        Output:
    """.trimIndent()

    /**
     * 긴 포스터를 상한에 맞춰 줄인다.
     *
     * 제목과 일시는 대개 위쪽에 있으므로 앞줄부터 담는다. 자리가 다 차면 뒤쪽 줄은 버리되,
     * 날짜·시각·장소·링크가 들어 있는 줄은 마지막까지 훑어 끼워 넣는다.
     * 포스터 아래쪽에 "장소: ..." 가 오는 경우가 흔해서, 단순히 앞에서 자르면 장소를 통째로 잃는다.
     */
    fun trimSource(text: String, limit: Int = MAX_SOURCE_CHARS): String {
        if (text.length <= limit) return text

        val lines = text.lines()
        val keep = sortedSetOf<Int>()
        var used = 0

        // 날짜·장소·링크가 든 줄부터 자리를 잡는다.
        // 앞에서부터 채우면 포스터 아래쪽에 적힌 "장소: ..." 를 통째로 잃는다
        lines.forEachIndexed { index, line ->
            if (!WORTH_KEEPING.containsMatchIn(line)) return@forEachIndexed
            if (used + line.length + 1 > limit) return@forEachIndexed
            keep += index
            used += line.length + 1
        }

        // 남은 자리는 앞줄부터. 제목은 대개 맨 위에 있다
        lines.forEachIndexed { index, line ->
            if (index in keep) return@forEachIndexed
            if (used + line.length + 1 > limit) return@forEachIndexed
            keep += index
            used += line.length + 1
        }

        // 원래 순서대로 돌려준다. 순서가 섞이면 모델이 무엇이 제목인지 헷갈린다
        return keep.joinToString("\n") { lines[it] }.ifBlank { text.take(limit) }
    }
}
