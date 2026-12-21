package id.pulzzstore.asistenjp

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class JpRule(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val contentKeys: List<String>,
    val requiredCount: Int = 2,
    val enabled: Boolean = true
)

data class BotConfig(
    val targets: List<String> = emptyList(),
    val blacklist: List<String> = defaultBlacklist(),
    val rules: List<JpRule> = defaultRules(),
    val delayMinSec: Int = 8,
    val delayMaxSec: Int = 13,
    val runWindowMinutes: Int = 10,
    val restMinutes: Int = 3,
    val cycleRestSeconds: Int = 60,
    val lastMessagesToCheck: Int = 3,
    val autoLoop: Boolean = true,
    val dryRun: Boolean = false,
    val showOverlay: Boolean = true,
    val skipOwnMessages: Boolean = true,
    val forwardOncePerMessage: Boolean = true,
    val resetForwardedEachCycle: Boolean = false,
    val supportBusinessWa: Boolean = true
) {
    fun allowedPackages(): Set<String> {
        val pkgs = LinkedHashSet<String>()
        pkgs.add("com.whatsapp")
        if (supportBusinessWa) pkgs.add("com.whatsapp.w4b")
        return pkgs
    }

    companion object {
        fun defaultBlacklist(): List<String> = listOf(
            "mama",
            "ibu",
            "ayah",
            "bapak",
            "kakak",
            "adik",
            "keluarga",
            "buyer",
            "pembeli"
        )

        fun defaultRules(): List<JpRule> = listOf(
            JpRule(
                id = "default_game",
                name = "Contoh Akun Game",
                contentKeys = listOf("ff", "akun", "spek", "jual", "stok", "-sold", "-laku", "-terjual"),
                requiredCount = 2,
                enabled = true
            ),
            JpRule(
                id = "default_smm",
                name = "Contoh Jasun SMM",
                contentKeys = listOf("followers", "likes", "tiktok", "instagram", "jasun", "suntik", "-tutup", "-closed"),
                requiredCount = 2,
                enabled = true
            )
        )
    }
}

object ConfigStore {
    private const val PREF_NAME = "asisten_jp_prefs"
    private const val KEY_TARGETS = "targets"
    private const val KEY_BLACKLIST = "blacklist"
    private const val KEY_RULES = "rules_json"
    private const val KEY_DELAY_MIN = "delay_min_sec"
    private const val KEY_DELAY_MAX = "delay_max_sec"
    private const val KEY_RUN_WINDOW = "run_window_min"
    private const val KEY_REST_MIN = "rest_min"
    private const val KEY_CYCLE_REST = "cycle_rest_sec"
    private const val KEY_LAST_MSGS = "last_msgs"
    private const val KEY_AUTO_LOOP = "auto_loop"
    private const val KEY_DRY_RUN = "dry_run"
    private const val KEY_SHOW_OVERLAY = "show_overlay"
    private const val KEY_SKIP_OWN = "skip_own"
    private const val KEY_FORWARD_ONCE = "forward_once"
    private const val KEY_RESET_CYCLE = "reset_cycle"
    private const val KEY_SUPPORT_W4B = "support_w4b"
    private const val KEY_SENT_HASHES = "sent_hashes_json"
    private const val MAX_SENT_HASHES = 600

    fun load(context: Context): BotConfig {
        val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val targets = parseLines(sp.getString(KEY_TARGETS, "") ?: "")
        val blacklistRaw = sp.getString(KEY_BLACKLIST, null)
        val blacklist = if (blacklistRaw == null) {
            BotConfig.defaultBlacklist()
        } else {
            parseLines(blacklistRaw)
        }

        val rulesJson = sp.getString(KEY_RULES, null)
        val rules = if (rulesJson == null) {
            BotConfig.defaultRules()
        } else {
            decodeRules(rulesJson)
        }

        val dMin = sp.getInt(KEY_DELAY_MIN, 8).coerceIn(3, 120)
        val dMax = sp.getInt(KEY_DELAY_MAX, 13).coerceIn(dMin, 180)

        return BotConfig(
            targets = targets,
            blacklist = blacklist,
            rules = rules,
            delayMinSec = dMin,
            delayMaxSec = dMax,
            runWindowMinutes = sp.getInt(KEY_RUN_WINDOW, 10).coerceIn(1, 180),
            restMinutes = sp.getInt(KEY_REST_MIN, 3).coerceIn(1, 60),
            cycleRestSeconds = sp.getInt(KEY_CYCLE_REST, 60).coerceIn(10, 3600),
            lastMessagesToCheck = sp.getInt(KEY_LAST_MSGS, 3).coerceIn(1, 10),
            autoLoop = sp.getBoolean(KEY_AUTO_LOOP, true),
            dryRun = sp.getBoolean(KEY_DRY_RUN, false),
            showOverlay = sp.getBoolean(KEY_SHOW_OVERLAY, true),
            skipOwnMessages = sp.getBoolean(KEY_SKIP_OWN, true),
            forwardOncePerMessage = sp.getBoolean(KEY_FORWARD_ONCE, true),
            resetForwardedEachCycle = sp.getBoolean(KEY_RESET_CYCLE, false),
            supportBusinessWa = sp.getBoolean(KEY_SUPPORT_W4B, true)
        )
    }

    fun save(context: Context, config: BotConfig) {
        val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val minD = config.delayMinSec.coerceIn(3, 120)
        val maxD = config.delayMaxSec.coerceIn(minD, 180)
        sp.edit()
            .putString(KEY_TARGETS, config.targets.joinToString("\n"))
            .putString(KEY_BLACKLIST, config.blacklist.joinToString("\n"))
            .putString(KEY_RULES, encodeRules(config.rules))
            .putInt(KEY_DELAY_MIN, minD)
            .putInt(KEY_DELAY_MAX, maxD)
            .putInt(KEY_RUN_WINDOW, config.runWindowMinutes.coerceIn(1, 180))
            .putInt(KEY_REST_MIN, config.restMinutes.coerceIn(1, 60))
            .putInt(KEY_CYCLE_REST, config.cycleRestSeconds.coerceIn(10, 3600))
            .putInt(KEY_LAST_MSGS, config.lastMessagesToCheck.coerceIn(1, 10))
            .putBoolean(KEY_AUTO_LOOP, config.autoLoop)
            .putBoolean(KEY_DRY_RUN, config.dryRun)
            .putBoolean(KEY_SHOW_OVERLAY, config.showOverlay)
            .putBoolean(KEY_SKIP_OWN, config.skipOwnMessages)
            .putBoolean(KEY_FORWARD_ONCE, config.forwardOncePerMessage)
            .putBoolean(KEY_RESET_CYCLE, config.resetForwardedEachCycle)
            .putBoolean(KEY_SUPPORT_W4B, config.supportBusinessWa)
            .apply()
    }

    fun loadSentHashes(context: Context): LinkedHashSet<String> {
        val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val raw = sp.getString(KEY_SENT_HASHES, "[]") ?: "[]"
        val out = LinkedHashSet<String>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val item = arr.optString(i, "")
                if (item.isNotBlank()) out.add(item)
            }
        } catch (_: Exception) {
        }
        return out
    }

    fun saveSentHashes(context: Context, hashes: LinkedHashSet<String>) {
        val list = hashes.toList()
        val trimmed = if (list.size > MAX_SENT_HASHES) {
            list.takeLast(MAX_SENT_HASHES)
        } else {
            list
        }
        val arr = JSONArray()
        for (h in trimmed) arr.put(h)
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_SENT_HASHES, arr.toString())
            .apply()
    }

    fun clearSentHashes(context: Context) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_SENT_HASHES)
            .apply()
    }

    fun parseLines(raw: String): List<String> =
        raw.split("\n", "\r")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()

    private fun encodeRules(rules: List<JpRule>): String {
        val arr = JSONArray()
        for (rule in rules) {
            val obj = JSONObject()
            obj.put("id", rule.id)
            obj.put("name", rule.name)
            obj.put("requiredCount", rule.requiredCount)
            obj.put("enabled", rule.enabled)
            val keysArr = JSONArray()
            for (k in rule.contentKeys) keysArr.put(k)
            obj.put("contentKeys", keysArr)
            arr.put(obj)
        }
        return arr.toString()
    }

    private fun decodeRules(raw: String): List<JpRule> {
        val result = mutableListOf<JpRule>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id", UUID.randomUUID().toString())
                val name = obj.optString("name", "Aturan ${i + 1}").trim()
                val req = obj.optInt("requiredCount", 1).coerceAtLeast(1)
                val enabled = obj.optBoolean("enabled", true)
                val keysArr = obj.optJSONArray("contentKeys") ?: JSONArray()
                val keys = mutableListOf<String>()
                for (j in 0 until keysArr.length()) {
                    val k = keysArr.optString(j, "").trim()
                    if (k.isNotEmpty()) keys.add(k)
                }
                if (keys.isNotEmpty()) {
                    result.add(JpRule(id = id, name = name, contentKeys = keys, requiredCount = req, enabled = enabled))
                }
            }
        } catch (_: Exception) {
            return BotConfig.defaultRules()
        }
        return result
    }
}
