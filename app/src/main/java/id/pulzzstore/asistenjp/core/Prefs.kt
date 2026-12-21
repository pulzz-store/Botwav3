package id.pulzzstore.asistenjp.core

import android.content.Context
import android.content.SharedPreferences
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class Prefs(context: Context) {

    private val sp: SharedPreferences =
        context.getSharedPreferences("asistenjp_prefs_v3", Context.MODE_PRIVATE)

    companion object {
        const val DEFAULT_PRODUCTS =
            "suntik,jasun,followers,follower,likes,like,views,view,ig,instagram,tiktok,tt,wa,whatsapp,channel,saluran,serba 3k,3k,reseller,mursun,pulzz"
        const val DEFAULT_BLOCKED =
            "ff,free fire,ml,mobile legends,akun game,mlm,hp,jual hp,beli,butuh,mau order,tanya harga,kak mau,bang mau,rekber,saldo dana,pulsa"
        const val DEFAULT_OWN_MARKERS =
            "pulzzstore,pulzz store"
        private const val MAX_LOGS = 80
        private const val MAX_SEEN = 120
    }

    var isRunning: Boolean
        get() = sp.getBoolean("is_running", false)
        set(value) = sp.edit().putBoolean("is_running", value).apply()

    var simulationMode: Boolean
        get() = sp.getBoolean("simulation_mode", true)
        set(value) = sp.edit().putBoolean("simulation_mode", value).apply()

    var cycleSeconds: Int
        get() = sp.getInt("cycle_seconds", 10).coerceIn(5, 60)
        set(value) = sp.edit().putInt("cycle_seconds", value.coerceIn(5, 60)).apply()

    var minDelaySec: Int
        get() = sp.getInt("min_delay_sec", 8).coerceIn(3, 120)
        set(value) = sp.edit().putInt("min_delay_sec", value.coerceIn(3, 120)).apply()

    var maxDelaySec: Int
        get() = sp.getInt("max_delay_sec", 15).coerceIn(minDelaySec, 180)
        set(value) = sp.edit().putInt("max_delay_sec", value.coerceIn(minDelaySec, 180)).apply()

    var restIntervalMinutes: Int
        get() = sp.getInt("rest_interval_min", 10).coerceIn(2, 120)
        set(value) = sp.edit().putInt("rest_interval_min", value.coerceIn(2, 120)).apply()

    var restDurationMinutes: Int
        get() = sp.getInt("rest_duration_min", 3).coerceIn(1, 30)
        set(value) = sp.edit().putInt("rest_duration_min", value.coerceIn(1, 30)).apply()

    var maxDailyActions: Int
        get() = sp.getInt("max_daily_actions", 60).coerceIn(1, 500)
        set(value) = sp.edit().putInt("max_daily_actions", value.coerceIn(1, 500)).apply()

    var targetAdminsCsv: String
        get() = sp.getString("target_admins_csv", "") ?: ""
        set(value) = sp.edit().putString("target_admins_csv", value.trim()).apply()

    var productKeywordsCsv: String
        get() = sp.getString("product_keywords_csv", DEFAULT_PRODUCTS) ?: DEFAULT_PRODUCTS
        set(value) = sp.edit().putString("product_keywords_csv", value.trim()).apply()

    var blockedKeywordsCsv: String
        get() = sp.getString("blocked_keywords_csv", DEFAULT_BLOCKED) ?: DEFAULT_BLOCKED
        set(value) = sp.edit().putString("blocked_keywords_csv", value.trim()).apply()

    var ownMarkersCsv: String
        get() = sp.getString("own_markers_csv", DEFAULT_OWN_MARKERS) ?: DEFAULT_OWN_MARKERS
        set(value) = sp.edit().putString("own_markers_csv", value.trim()).apply()

    fun csvToList(raw: String): List<String> =
        raw.split(",")
            .map { it.trim().lowercase(Locale.ROOT) }
            .filter { it.isNotEmpty() }

    private fun todayKey(): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    fun getTodayCount(): Int {
        val key = todayKey()
        if (sp.getString("count_day", "") != key) {
            sp.edit()
                .putString("count_day", key)
                .putInt("count_today", 0)
                .apply()
            return 0
        }
        return sp.getInt("count_today", 0)
    }

    fun incrementTodayCount(): Int {
        val next = getTodayCount() + 1
        sp.edit()
            .putString("count_day", todayKey())
            .putInt("count_today", next)
            .apply()
        return next
    }

    fun resetTodayCount() {
        sp.edit()
            .putString("count_day", todayKey())
            .putInt("count_today", 0)
            .remove("seen_fingerprints")
            .apply()
    }

    fun hasSeenFingerprint(hash: String): Boolean {
        val raw = sp.getString("seen_fingerprints", "") ?: ""
        return raw.split("|").contains(hash)
    }

    fun markFingerprintSeen(hash: String) {
        val raw = sp.getString("seen_fingerprints", "") ?: ""
        val list = raw.split("|").filter { it.isNotBlank() && it != hash }.toMutableList()
        list.add(0, hash)
        val trimmed = list.take(MAX_SEEN).joinToString("|")
        sp.edit().putString("seen_fingerprints", trimmed).apply()
    }

    fun appendLog(message: String) {
        val stamp = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        val line = "[$stamp] $message"
        val current = getLogsList().toMutableList()
        current.add(0, line)
        val trimmed = current.take(MAX_LOGS).joinToString(separator = "\n")
        sp.edit().putString("activity_logs", trimmed).apply()
    }

    fun getLogsText(): String {
        val raw = sp.getString("activity_logs", "") ?: ""
        return if (raw.isBlank()) "Belum ada log." else raw
    }

    private fun getLogsList(): List<String> {
        val raw = sp.getString("activity_logs", "") ?: ""
        if (raw.isBlank()) return emptyList()
        return raw.split("\n").filter { it.isNotBlank() }
    }

    fun clearLogs() {
        sp.edit().remove("activity_logs").apply()
    }
}
