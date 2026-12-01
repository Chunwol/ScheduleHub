package com.moa.schedulehub.core.ocr

import android.content.Context
import android.net.Uri
import android.util.Log
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

interface LinkFinder {

    suspend fun find(imageUri: Uri, recognizedText: String): String?

    fun findInText(text: String): String?
}

fun createLinkFinder(context: Context): LinkFinder = MlKitLinkFinder(context.applicationContext)

internal class MlKitLinkFinder(private val context: Context) : LinkFinder {

    private val scanner by lazy { BarcodeScanning.getClient() }

    override suspend fun find(imageUri: Uri, recognizedText: String): String? =
        fromQrCode(imageUri) ?: findInText(recognizedText)

    override fun findInText(text: String): String? = UrlExtractor.best(text)

    private suspend fun fromQrCode(imageUri: Uri): String? = withContext(Dispatchers.IO) {
        runCatching {
            val image = InputImage.fromFilePath(context, imageUri)
            val barcodes = suspendCancellableCoroutine { cont ->
                scanner.process(image)
                    .addOnSuccessListener { cont.resume(it) }
                    .addOnFailureListener { cont.cancel(it) }
            }
            barcodes.firstNotNullOfOrNull { code ->
                when (code.valueType) {
                    Barcode.TYPE_URL -> code.url?.url

                    else -> code.rawValue
                }?.let(UrlExtractor::normalizeQr)
            }
        }.onFailure { Log.w(TAG, "QR 읽기 실패: ${it.message}") }.getOrNull()
    }

    private companion object {
        const val TAG = "LinkFinder"
    }
}

object UrlExtractor {

    private const val MIN_HOST_LENGTH = 4

    private val APPLY_HINT = Regex(
        """신청|접수|지원|참가|응모|등록|링크|apply|register|form""",
        RegexOption.IGNORE_CASE,
    )

    private val FORM_HOSTS = listOf(
        "forms.gle", "docs.google.com/forms", "form.naver.com", "naver.me",
        "tally.so", "typeform.com", "open.kakao.com", "bit.ly", "url.kr", "vo.la",
    )

    private val KNOWN_TLDS = listOf(
        "ac.kr", "go.kr", "or.kr", "co.kr", "re.kr", "kr",
        "com", "net", "org", "io", "me", "ly", "gle", "so", "app", "dev", "edu",
    )

    private val SCHEME_URL = Regex("""https?\s*:\s*/\s*/\s*[^\s가-힣]+""", RegexOption.IGNORE_CASE)
    private val WWW_URL = Regex("""www\s*\.\s*[^\s가-힣]+""", RegexOption.IGNORE_CASE)
    private val BARE_URL = Regex("""[a-z0-9][a-z0-9-]*(?:\s*\.\s*[a-z0-9-]+)+(?:/[^\s가-힣]*)?""", RegexOption.IGNORE_CASE)
    private val INSTAGRAM = Regex("""(?:인스타(?:그램)?|instagram|insta)\s*[:：]?\s*@?([a-z0-9._]{2,30})""", RegexOption.IGNORE_CASE)
    private val EMAIL = Regex("""[a-z0-9._%+-]+@[a-z0-9.-]+\.[a-z]{2,}""", RegexOption.IGNORE_CASE)

    private val FILE_EXTENSIONS = listOf("jpg", "jpeg", "png", "gif", "pdf", "hwp", "docx", "xlsx", "zip", "mp4")

    private data class Candidate(val url: String, val line: Int, val position: Int, val score: Int)

    fun best(text: String): String? = candidates(text).minWithOrNull(
        compareByDescending<Candidate> { it.score }.thenBy { it.line }.thenBy { it.position }
    )?.url

    fun all(text: String): List<String> = candidates(text)
        .sortedWith(compareByDescending<Candidate> { it.score }.thenBy { it.line }.thenBy { it.position })
        .map { it.url }
        .distinct()

    fun normalizeQr(raw: String): String? {
        val text = raw.trim()
        if (text.isEmpty()) return null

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

                if (emailRanges.any { match.range.first in it }) return
                val url = normalize(match.value) ?: return
                result += Candidate(url, index, match.range.first, base + hostScore(url) + if (hinted) HINT_BONUS else 0)
            }

            SCHEME_URL.findAll(line).forEach { add(it, SCHEME_BASE) }
            WWW_URL.findAll(line).forEach { add(it, WWW_BASE) }
            BARE_URL.findAll(line).forEach { match ->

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

    internal fun normalize(raw: String): String? {
        var text = raw.trim()

            .replace(SPACES, "")
            .replace("：", ":")
            .replace("／", "/")
        if (text.isEmpty()) return null

        text = text.trimEnd('.', ',', ')', ']', '}', '>', '"', '\'', '·', '…')

        text = text.takeWhile { it !in HANGUL }
        if (text.isEmpty()) return null

        val hasWebScheme = text.startsWith("http://", ignoreCase = true) || text.startsWith("https://", ignoreCase = true)
        val withScheme = if (hasWebScheme) text else "https://$text"
        val host = withScheme.substringAfter("//").substringBefore('/')
        if (host.length < MIN_HOST_LENGTH || '.' !in host) return null
        if (host.substringAfterLast('.').all { it.isDigit() }) return null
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
