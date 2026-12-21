package id.pulzzstore.asistenjp.core

import java.security.MessageDigest
import java.util.Locale

data class MatchResult(
    val matched: Boolean,
    val score: Int,
    val contentKey: String,
    val fingerprint: String,
    val matchedKeywords: List<String>,
    val reason: String
)

object ProductMatcher {

    // Raw triple-quoted strings prevent Kotlin illegal escape errors on \s, \d, \b
    private val whitespaceRegex = Regex("""\s+""")
    private val zeroWidthRegex = Regex("[\u200B-\u200D\uFEFF]")
    private val nonWordRegex = Regex("""[^\p{L}\p{N}\s:./-]""")
    private val priceTokenRegex = Regex("""\b(?:rp\.?\s*)?\d{1,3}(?:[.,]\d{3})+\b|\b\d+(?:[.,]\d+)?\s*(?:k|rb|ribu|jt|juta)\b""")
    private val structTokenRegex = Regex("""\b(?:id|kategori|judul|harga|bayar|qris|dana|ovo|gopay|list|paket|order|format|promo|jasun|jaspost|mursun|reseller|ready)\b""")
    private val buyerQuestionRegex = Regex("""\b(?:berapa|brp|gimana|ready\s*\?|masih\s+ada\s*\?|cara\s+order|mau\s+beli|bisa\s+pesan|kak\s+mau|bang\s+mau)\b""")

    fun normalize(raw: String): String {
        return raw
            .replace(zeroWidthRegex, "")
            .lowercase(Locale.ROOT)
            .replace(nonWordRegex, " ")
            .replace(whitespaceRegex, " ")
            .trim()
    }

    fun evaluate(
        rawText: String,
        productKeywords: List<String>,
        blockedKeywords: List<String>,
        minScore: Int = 2
    ): MatchResult {
        val clean = normalize(rawText)
        if (clean.length < 10) {
            return MatchResult(
                matched = false,
                score = 0,
                contentKey = "-",
                fingerprint = "",
                matchedKeywords = emptyList(),
                reason = "Teks terlalu pendek"
            )
        }

        // 1. Tolak kata kunci terlarang (FF, MLM, HP, chat pembeli)
        for (blocked in blockedKeywords) {
            if (blocked.isBlank()) continue
            val pattern = Regex("""\b""" + Regex.escape(blocked) + """\b""")
            if (pattern.containsMatchIn(clean)) {
                return MatchResult(
                    matched = false,
                    score = 0,
                    contentKey = "-",
                    fingerprint = "",
                    matchedKeywords = emptyList(),
                    reason = "Ditolak (kata blokir: $blocked)"
                )
            }
        }

        // 2. Tolak kalimat tanya pembeli umum
        if (buyerQuestionRegex.containsMatchIn(clean)) {
            return MatchResult(
                matched = false,
                score = 0,
                contentKey = "-",
                fingerprint = "",
                matchedKeywords = emptyList(),
                reason = "Ditolak (indikasi chat pembeli)"
            )
        }

        // 3. Hitung skor kecocokan produk jasun / katalog
        val hitKeywords = mutableListOf<String>()
        var score = 0
        for (kw in productKeywords) {
            if (kw.isBlank()) continue
            val matchedKw = if (kw.contains(" ")) {
                clean.contains(kw)
            } else {
                Regex("""\b""" + Regex.escape(kw) + """\b""").containsMatchIn(clean)
            }
            if (matchedKw) {
                hitKeywords.add(kw)
                score += if (kw in setOf("suntik", "jasun", "serba 3k", "3k", "mursun", "pulzz")) 2 else 1
            }
        }

        // 4. Tambah skor jika memiliki struktur katalog / harga Jaspost
        val priceTokens = priceTokenRegex.findAll(clean).map { it.value.replace(whitespaceRegex, "") }.distinct().toList()
        val structHits = structTokenRegex.findAll(clean).map { it.value }.distinct().toList()

        if (priceTokens.isNotEmpty()) score += 2
        if (structHits.size >= 2) score += 2 else if (structHits.size == 1) score += 1

        // 5. Susun kunci konten stabil lintas variasi format admin
        val keyParts = (hitKeywords.take(4) + priceTokens.take(3)).distinct().sorted()
        val contentKey = if (keyParts.isNotEmpty()) keyParts.joinToString("+") else "-"
        val fingerprint = if (contentKey != "-") sha256Short(contentKey) else ""

        val ok = hitKeywords.isNotEmpty() && score >= minScore
        val reason = when {
            ok -> "Cocok (skor $score, harga: ${if (priceTokens.isEmpty()) "-" else priceTokens.joinToString(",")})"
            hitKeywords.isEmpty() -> "Tidak ada kata kunci produk"
            else -> "Skor kurang ($score < $minScore)"
        }

        return MatchResult(
            matched = ok,
            score = score,
            contentKey = contentKey,
            fingerprint = fingerprint,
            matchedKeywords = hitKeywords,
            reason = reason
        )
    }

    private fun sha256Short(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(input.toByteArray(Charsets.UTF_8))
        return digest.take(8).joinToString("") { "%02x".format(it) }
    }
}
