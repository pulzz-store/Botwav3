package id.pulzzstore.asistenjp

import java.security.MessageDigest
import java.util.Locale

data class MatchResult(
    val matched: Boolean,
    val ruleName: String? = null,
    val matchedKeys: List<String> = emptyList(),
    val score: Double = 0.0,
    val reason: String = ""
)

object ProductMatcher {

    private val ID_LOCALE = Locale("id", "ID")
    private val NON_ALNUM_REGEX = Regex("[^\\p{L}\\p{N}\\s]")
    private val MULTI_SPACE_REGEX = Regex("\\s+")

    private val SYSTEM_SKIP_LABELS = listOf(
        "diarsipkan",
        "archived",
        "chat terkunci",
        "locked chats",
        "meta ai",
        "whatsapp",
        "saluran",
        "channels",
        "komunitas",
        "communities"
    )

    private val SYSTEM_MESSAGE_PATTERNS = listOf(
        "dienkripsi secara end-to-end",
        "end-to-end encrypted",
        "pesan ini telah dihapus",
        "this message was deleted",
        "anda menghapus pesan ini",
        "you deleted this message",
        "telah bergabung menggunakan tautan",
        "joined using this group",
        "menambahkan anda",
        "added you",
        "pesan sementara"
    )

    private val TIME_ONLY_REGEX = Regex("^\\d{1,2}[:.]\\d{2}(\\s?(am|pm))?$", RegexOption.IGNORE_CASE)

    fun normalizeText(raw: String): String {
        if (raw.isBlank()) return ""
        val lower = raw.lowercase(ID_LOCALE)
        val cleaned = NON_ALNUM_REGEX.replace(lower, " ")
        return MULTI_SPACE_REGEX.replace(cleaned, " ").trim()
    }

    fun compactText(normalized: String): String {
        if (normalized.isEmpty()) return ""
        return normalized.replace(" ", "")
    }

    fun isSystemChatTitle(title: String): Boolean {
        val norm = normalizeText(title)
        if (norm.isEmpty()) return true
        return SYSTEM_SKIP_LABELS.any { label ->
            norm == label || (label.length >= 8 && norm.startsWith(label))
        }
    }

    fun isBlacklisted(chatTitle: String, blacklist: List<String>): Boolean {
        val normTitle = normalizeText(chatTitle)
        if (normTitle.isEmpty()) return true
        if (isSystemChatTitle(chatTitle)) return true

        val compactTitle = compactText(normTitle)
        for (rawEntry in blacklist) {
            val normEntry = normalizeText(rawEntry)
            if (normEntry.isEmpty()) continue
            if (normEntry.length <= 2) {
                if (containsWholeToken(normTitle, normEntry)) return true
            } else {
                if (normTitle.contains(normEntry) || compactTitle.contains(compactText(normEntry))) {
                    return true
                }
            }
        }
        return false
    }

    fun isIgnorableChatMessage(rawText: String): Boolean {
        val trimmed = rawText.trim()
        if (trimmed.length < 3) return true
        if (TIME_ONLY_REGEX.matches(trimmed)) return true
        val norm = normalizeText(trimmed)
        if (norm.isEmpty()) return true
        if (norm == "hari ini" || norm == "today" || norm == "kemarin" || norm == "yesterday") {
            return true
        }
        if (SYSTEM_MESSAGE_PATTERNS.any { norm.contains(it) }) return true
        return false
    }

    fun match(messageText: String, rules: List<JpRule>): MatchResult {
        val normMsg = normalizeText(messageText)
        if (normMsg.isEmpty()) {
            return MatchResult(matched = false, reason = "Pesan kosong")
        }
        val compactMsg = compactText(normMsg)

        var bestResult: MatchResult? = null
        var bestKeyCount = -1

        for (rule in rules) {
            if (!rule.enabled) continue

            val positiveKeys = mutableListOf<String>()
            val negativeKeys = mutableListOf<String>()

            for (rawKey in rule.contentKeys) {
                val trimmed = rawKey.trim()
                if (trimmed.isEmpty()) continue
                if (trimmed.startsWith("-") || trimmed.startsWith("!")) {
                    val nk = normalizeText(trimmed.substring(1))
                    if (nk.isNotEmpty()) negativeKeys.add(nk)
                } else {
                    val pk = normalizeText(trimmed)
                    if (pk.isNotEmpty()) positiveKeys.add(pk)
                }
            }

            val distinctPos = positiveKeys.distinct()
            if (distinctPos.isEmpty()) continue

            var hitNegative = false
            for (neg in negativeKeys) {
                if (keyMatches(normMsg, compactMsg, neg)) {
                    hitNegative = true
                    break
                }
            }
            if (hitNegative) continue

            val hits = mutableListOf<String>()
            for (pos in distinctPos) {
                if (keyMatches(normMsg, compactMsg, pos)) {
                    hits.add(pos)
                }
            }

            val minReq = rule.requiredCount.coerceIn(1, distinctPos.size)
            if (hits.size >= minReq) {
                val score = hits.size.toDouble() / distinctPos.size.toDouble()
                val prev = bestResult
                val betterScore = prev == null || score > prev.score
                val tieBetterCount = prev != null && score == prev.score && hits.size > bestKeyCount
                if (betterScore || tieBetterCount) {
                    bestKeyCount = hits.size
                    bestResult = MatchResult(
                        matched = true,
                        ruleName = rule.name,
                        matchedKeys = hits,
                        score = score,
                        reason = "Cocok ${hits.size}/$minReq kunci"
                    )
                }
            }
        }

        return bestResult ?: MatchResult(matched = false, reason = "Tidak ada aturan yang cocok")
    }

    fun buildSignature(chatTitle: String, messageText: String): String {
        val normTitle = normalizeText(chatTitle)
        val normMsg = normalizeText(messageText).take(220)
        val payload = "$normTitle|$normMsg"
        return sha256(payload).take(24)
    }

    fun parseKeyInput(raw: String): List<String> =
        raw.split(",", "\n", ";")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()

    private fun keyMatches(normMsg: String, compactMsg: String, normKey: String): Boolean {
        if (normKey.isEmpty()) return false
        return if (normKey.length <= 2 || (!normKey.contains(" ") && normKey.length == 3)) {
            containsWholeToken(normMsg, normKey)
        } else {
            normMsg.contains(normKey) || compactMsg.contains(compactText(normKey))
        }
    }

    private fun containsWholeToken(normText: String, token: String): Boolean {
        if (normText.isEmpty() || token.isEmpty()) return false
        val pattern = "(?<![\\p{L}\\p{N}])${Regex.escape(token)}(?![\\p{L}\\p{N}])"
        return try {
            Regex(pattern).containsMatchIn(normText)
        } catch (_: Exception) {
            (" $normText ").contains(" $token ")
        }
    }

    private fun sha256(input: String): String {
        val md = MessageDigest.getInstance("SHA-256")
        val digest = md.digest(input.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            sb.append(String.format(Locale.US, "%02x", b))
        }
        return sb.toString()
    }
}
