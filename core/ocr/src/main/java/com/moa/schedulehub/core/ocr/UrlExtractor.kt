package com.moa.schedulehub.core.ocr

/**
 * 글자에서 신청 주소를 찾는다. 안드로이드 없이 돌아가서 기기 없이 시험한다.
 *
 * 포스터에는 주소가 여러 개 적혀 있는 일이 많다. 학과 홈페이지, 주최 기관, 인스타그램,
 * 그리고 진짜 필요한 **신청 폼**. 사용자가 캘린더에서 누를 주소는 신청 폼이므로
 * 아무거나 첫 번째를 집으면 엉뚱한 데로 보낸다. 그래서 순위를 매긴다.
 *
 * OCR 이 만들어 내는 잡음도 여기서 정리한다. 띄어쓰기가 끼어들거나("www. example.com"),
 * 조사가 붙거나("forms.gle/abc에서"), 문장부호가 딸려 온다.
 */
object UrlExtractor {

    private const val MIN_HOST_LENGTH = 4

    /** 이 낱말이 있는 줄(또는 바로 윗줄)의 주소가 신청 주소일 가능성이 높다 */
    private val APPLY_HINT = Regex(
        """신청|접수|지원|참가|응모|등록|링크|apply|register|form""",
        RegexOption.IGNORE_CASE,
    )

    /** 신청을 받는 데 흔히 쓰는 곳 */
    private val FORM_HOSTS = listOf(
        "forms.gle", "docs.google.com/forms", "form.naver.com", "naver.me",
        "tally.so", "typeform.com", "open.kakao.com", "bit.ly", "url.kr", "vo.la",
    )

    /** 주소로 자주 쓰이는 최상위 도메인. 사람 이름이나 소수점과 구분하려고 목록으로 둔다 */
    private val KNOWN_TLDS = listOf(
        "ac.kr", "go.kr", "or.kr", "co.kr", "re.kr", "kr",
        "com", "net", "org", "io", "me", "ly", "gle", "so", "app", "dev", "edu",
    )

    private val SCHEME_URL = Regex("""https?\s*:\s*/\s*/\s*[^\s가-힣]+""", RegexOption.IGNORE_CASE)
    private val WWW_URL = Regex("""www\s*\.\s*[^\s가-힣]+""", RegexOption.IGNORE_CASE)
    private val BARE_URL = Regex("""[a-z0-9][a-z0-9-]*(?:\s*\.\s*[a-z0-9-]+)+(?:/[^\s가-힣]*)?""", RegexOption.IGNORE_CASE)
    private val INSTAGRAM = Regex("""(?:인스타(?:그램)?|instagram|insta)\s*[:：]?\s*@?([a-z0-9._]{2,30})""", RegexOption.IGNORE_CASE)
    private val EMAIL = Regex("""[a-z0-9._%+-]+@[a-z0-9.-]+\.[a-z]{2,}""", RegexOption.IGNORE_CASE)

    /** 파일 이름이 주소로 잡히는 걸 막는다 */
    private val FILE_EXTENSIONS = listOf("jpg", "jpeg", "png", "gif", "pdf", "hwp", "docx", "xlsx", "zip", "mp4")

    private data class Candidate(val url: String, val line: Int, val position: Int, val score: Int)

    /** 글자 전체에서 가장 그럴듯한 신청 주소 하나 */
    fun best(text: String): String? = candidates(text).minWithOrNull(
        compareByDescending<Candidate> { it.score }.thenBy { it.line }.thenBy { it.position }
    )?.url

    /** 찾은 주소 전부. 순위 순 (테스트와 디버깅용) */
    fun all(text: String): List<String> = candidates(text)
        .sortedWith(compareByDescending<Candidate> { it.score }.thenBy { it.line }.thenBy { it.position })
        .map { it.url }
        .distinct()

    /** QR 내용. 주소가 아니면 null */
    fun normalizeQr(raw: String): String? {
        val text = raw.trim()
        if (text.isEmpty()) return null

        // 연락처 QR 은 주소 항목만 쓴다. 와이파이 접속 정보 같은 건 열 수 있는 주소가 아니다
        if (text.startsWith("WIFI:", ignoreCase = true)) return null
        VCARD_URL.find(text)?.groupValues?.get(1)?.let { return normalize(it) }

        return best(text) ?: normalize(text)
    }

    private val VCARD_URL = Regex("""(?:^|[\n;])URL[;:]([^\n;]+)""", RegexOption.IGNORE_CASE)

    private fun candidates(text: String): List<Candidate> {
        val lines = text.lines()
        val result = mutableListOf<Candidate>()

        lines.forEachIndexed { index, line ->
            val emailRanges = EMAIL.findAll(line).map { it.range }.toList()
            val hinted = APPLY_HINT.containsMatchIn(line) ||
                (index > 0 && APPLY_HINT.containsMatchIn(lines[index - 1]) && lines[index - 1].none { it == '/' })

            fun add(match: MatchResult, base: Int) {
                // 이메일 주소 안의 도메인을 주소로 착각하지 않는다
                if (emailRanges.any { match.range.first in it }) return
                val url = normalize(match.value) ?: return
                result += Candidate(url, index, match.range.first, base + hostScore(url) + if (hinted) HINT_BONUS else 0)
            }

            SCHEME_URL.findAll(line).forEach { add(it, SCHEME_BASE) }
            WWW_URL.findAll(line).forEach { add(it, WWW_BASE) }
            BARE_URL.findAll(line).forEach { match ->
                // 이미 http/www 로 잡힌 자리면 건너뛴다
                if (result.any { it.line == index && match.range.first >= it.position && looksCovered(line, it, match) }) return@forEach
                if (!hasKnownTld(match.value)) return@forEach
                add(match, BARE_BASE)
            }
            INSTAGRAM.find(line)?.let { match ->
                val handle = match.groupValues[1].trim('.', '_')
                if (handle.length >= 2) {
                    result += Candidate(
                        "https://www.instagram.com/$handle",
                        index,
                        match.range.first,
                        WWW_BASE + if (hinted) HINT_BONUS else 0,
                    )
                }
            }
        }
        return result.distinctBy { it.url }
    }

    private fun looksCovered(line: String, existing: Candidate, match: MatchResult): Boolean =
        line.indexOf(match.value, startIndex = 0) >= 0 && existing.url.contains(match.value.filterNot { it.isWhitespace() })

    private fun hostScore(url: String): Int {
        val lower = url.lowercase()
        return if (FORM_HOSTS.any { lower.contains(it) }) FORM_HOST_BONUS else 0
    }

    private fun hasKnownTld(raw: String): Boolean {
        val host = raw.filterNot { it.isWhitespace() }.substringBefore('/').lowercase()
        if (host.length < MIN_HOST_LENGTH) return false
        return KNOWN_TLDS.any { host.endsWith(".$it") }
    }

    /**
     * OCR 은 줄 끝의 마침표나 괄호를 주소에 붙여 읽고, 한국어 조사가 그대로 붙기도 한다.
     * `www.` 로 시작하면 브라우저가 열 수 있게 https 를 붙인다.
     */
    internal fun normalize(raw: String): String? {
        var text = raw.trim()
            // "https : // forms.gle/abc" 처럼 사이에 낀 공백을 없앤다
            .replace(SPACES, "")
            .replace("：", ":")
            .replace("／", "/")
        if (text.isEmpty()) return null

        text = text.trimEnd('.', ',', ')', ']', '}', '>', '"', '\'', '·', '…')
        // 조사가 붙어 오는 일이 잦다. 주소에 한글이 올 일은 없으므로 한글부터는 잘라 낸다
        text = text.takeWhile { it !in HANGUL }
        if (text.isEmpty()) return null

        val hasWebScheme = text.startsWith("http://", ignoreCase = true) || text.startsWith("https://", ignoreCase = true)
        val withScheme = if (hasWebScheme) text else "https://$text"
        val host = withScheme.substringAfter("//").substringBefore('/')
        if (host.length < MIN_HOST_LENGTH || '.' !in host) return null
        if (host.substringAfterLast('.').all { it.isDigit() }) return null   // 2026.10.15 같은 날짜
        if (isFileName(withScheme)) return null
        return withScheme
    }

    private fun isFileName(url: String): Boolean {
        val tail = url.substringAfterLast('/').substringBefore('?').lowercase()
        return FILE_EXTENSIONS.any { tail.endsWith(".$it") }
    }

    private const val SCHEME_BASE = 30
    private const val WWW_BASE = 20
    private const val BARE_BASE = 10
    private const val FORM_HOST_BONUS = 25
    private const val HINT_BONUS = 40

    private val SPACES = Regex("""\s+""")
    private val HANGUL = 'ㄱ'..'힣'
}
