package com.techpulse.pipeline

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import java.security.MessageDigest
import java.text.Normalizer

object Text {
    private val ZERO_WIDTH = Regex("[\\u200B-\\u200F\\u202A-\\u202E\\u2060-\\u2064\\uFEFF]")
    private val CONTROL = Regex("[\\p{Cntrl}&&[^\\n\\t]]")
    private val WS = Regex("[ \\t\\x0B\\f\\r]+")
    private val MULTI_NL = Regex("\\n{3,}")
    private val NON_WORD = Regex("[^\\p{L}\\p{N}]+")

    private val TRACKING_PARAMS = setOf("fbclid", "gclid", "mc_cid", "mc_eid", "ref", "ref_src", "source", "cmpid", "sc_channel", "trk")

    private val STOP_WORDS = setOf(
        "a", "an", "the", "and", "or", "of", "to", "in", "on", "for", "with", "at", "by", "from", "is", "are", "be",
        "new", "now", "how", "all", "your", "our", "we", "you", "it", "its", "this", "that", "as", "into", "about", "available",
    )

    /** Converts (possibly entity-escaped) HTML to readable plain text. */
    fun htmlToText(html: String?): String {
        if (html.isNullOrBlank()) return ""
        var source = html
        // Some APIs (Greenhouse) return HTML whose tags are themselves entity-escaped.
        if (source.contains("&lt;") && !source.contains('<')) source = Parser.unescapeEntities(source, false)
        val doc = Jsoup.parse(source)
        doc.select("script, style, noscript, iframe, svg, form").remove()
        doc.select("br").append("\\n")
        doc.select("p, li, h1, h2, h3, h4, h5, h6, div, tr").prepend("\\n")
        val text = doc.text().replace("\\n", "\n")
        return clean(text)
    }

    /** Removes invisible/control characters and normalizes whitespace. */
    /** Emoji and pictographs (plus their joiners/selectors): the product is text-and-icon only. */
    private val EMOJI = Regex(
        "[\\x{1F000}-\\x{1FAFF}\\x{2600}-\\x{27BF}\\x{2B00}-\\x{2BFF}\\x{FE0F}\\x{200D}\\x{20E3}\\x{E0020}-\\x{E007F}]",
    )

    fun clean(s: String?): String {
        if (s == null) return ""
        val n = Normalizer.normalize(s, Normalizer.Form.NFKC)
        return n.replace(EMOJI, "")
            .replace(ZERO_WIDTH, "")
            .replace(CONTROL, " ")
            .lines().joinToString("\n") { it.replace(WS, " ").trim() }
            .replace(MULTI_NL, "\n\n")
            .trim()
    }

    fun cleanTitle(s: String?): String = clean(Parser.unescapeEntities(s ?: "", false)).replace('\n', ' ').take(400)

    /** Canonical form used for exact-URL duplicate detection. */
    fun canonicalUrl(raw: String?): String? {
        val url = raw?.trim()?.toHttpUrlOrNull() ?: return null
        val b = url.newBuilder().fragment(null)
        url.queryParameterNames.forEach { name ->
            if (name.startsWith("utm_") || name.lowercase() in TRACKING_PARAMS) b.removeAllQueryParameters(name)
        }
        b.scheme("https")
        var host = url.host.lowercase()
        if (host.startsWith("www.")) host = host.removePrefix("www.")
        b.host(host)
        if (url.encodedPath.length > 1 && url.encodedPath.endsWith("/")) b.encodedPath(url.encodedPath.trimEnd('/'))
        return b.build().toString()
    }

    fun sha256(s: String): String =
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    /** Hash of the meaningful content, insensitive to whitespace and case. */
    fun contentHash(title: String, content: String?): String =
        sha256((normalizeTitle(title) + "|" + (content ?: "").lowercase().replace(NON_WORD, " ").trim().take(5000)))

    fun normalizeTitle(title: String): String =
        Normalizer.normalize(title, Normalizer.Form.NFKD).lowercase().replace(NON_WORD, " ").trim()

    fun tokens(title: String): Set<String> =
        normalizeTitle(title).split(' ').filter { (it.length > 1 || it.all(Char::isDigit)) && it.isNotEmpty() && it !in STOP_WORDS }.toSet()

    /** Jaccard similarity of title token sets, in [0, 1]. */
    fun similarity(a: String, b: String): Double {
        val ta = tokens(a)
        val tb = tokens(b)
        if (ta.isEmpty() || tb.isEmpty()) return 0.0
        val inter = ta.intersect(tb).size.toDouble()
        return inter / (ta.size + tb.size - inter)
    }

    /** Lead sentences of a text, used for the non-AI fallback summary. */
    fun leadSentences(text: String, maxChars: Int): String {
        val flat = text.replace('\n', ' ').replace(WS, " ").trim()
        if (flat.length <= maxChars) return flat
        val sentences = flat.split(Regex("(?<=[.!?])\\s+"))
        val sb = StringBuilder()
        for (s in sentences) {
            if (sb.length + s.length + 1 > maxChars) break
            if (sb.isNotEmpty()) sb.append(' ')
            sb.append(s)
        }
        return if (sb.isNotEmpty()) sb.toString() else flat.take(maxChars - 1).trimEnd() + "…"
    }

    fun containsWord(haystack: String, needle: String): Boolean {
        val n = needle.trim().lowercase()
        if (n.isEmpty()) return false
        return Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(n) + "(?![\\p{L}\\p{N}])").containsMatchIn(haystack.lowercase())
    }
}
