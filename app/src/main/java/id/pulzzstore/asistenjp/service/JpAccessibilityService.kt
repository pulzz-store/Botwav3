package id.pulzzstore.asistenjp.service

import android.accessibilityservice.AccessibilityService
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import id.pulzzstore.asistenjp.core.Prefs
import id.pulzzstore.asistenjp.core.ProductMatcher
import id.pulzzstore.asistenjp.core.ServiceState
import java.util.Locale
import kotlin.random.Random

class JpAccessibilityService : AccessibilityService() {

    private lateinit var prefs: Prefs
    private val handler = Handler(Looper.getMainLooper())
    private var pendingCheckRunnable: Runnable? = null

    private enum class ForwardStep {
        IDLE,
        WAIT_CYCLE_CONFIRM,
        CLICKED_FORWARD_ICON,
        SELECTING_TARGET
    }

    private var step: ForwardStep = ForwardStep.IDLE
    private var activeFingerprint: String = ""
    private var activeContentKey: String = ""

    companion object {
        @Volatile
        var instance: JpAccessibilityService? = null
            private set
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        prefs = Prefs(this)
        prefs.appendLog("Layanan Aksesibilitas terhubung.")
        ServiceState.statusText = if (prefs.isRunning) "Berjalan" else "Siaga"
        ServiceState.notifyChanged()
    }

    override fun onDestroy() {
        pendingCheckRunnable?.let { handler.removeCallbacks(it) }
        instance = null
        ServiceState.statusText = "Terputus"
        ServiceState.notifyChanged()
        super.onDestroy()
    }

    override fun onInterrupt() {
        step = ForwardStep.IDLE
        ServiceState.statusText = "Dijeda sistem"
        ServiceState.notifyChanged()
    }

    fun resetSession() {
        pendingCheckRunnable?.let { handler.removeCallbacks(it) }
        step = ForwardStep.IDLE
        ServiceState.isResting = false
        ServiceState.restEndsAtMs = 0L
        ServiceState.sessionStartedAtMs = if (prefs.isRunning) System.currentTimeMillis() else 0L
        ServiceState.statusText = if (prefs.isRunning) "Memantau WA" else "Siaga"
        ServiceState.notifyChanged()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || !::prefs.isInitialized) return
        if (!prefs.isRunning) {
            step = ForwardStep.IDLE
            return
        }

        val pkg = event.packageName?.toString() ?: return
        if (pkg != "com.whatsapp" && pkg != "com.whatsapp.w4b") return

        val now = System.currentTimeMillis()

        // 1. Cek batas harian
        if (prefs.getTodayCount() >= prefs.maxDailyActions) {
            prefs.isRunning = false
            ServiceState.statusText = "Batas harian tercapai"
            prefs.appendLog("Berhenti otomatis: batas harian ${prefs.maxDailyActions} tercapai.")
            ServiceState.notifyChanged()
            return
        }

        // 2. Cek jadwal istirahat otomatis (default: 3 menit setiap 10 menit aktif)
        if (ServiceState.sessionStartedAtMs == 0L) {
            ServiceState.sessionStartedAtMs = now
        }
        if (ServiceState.isResting) {
            if (now >= ServiceState.restEndsAtMs) {
                ServiceState.isResting = false
                ServiceState.sessionStartedAtMs = now
                prefs.appendLog("Istirahat selesai. Melanjutkan pemantauan.")
                ServiceState.statusText = "Memantau WA"
                ServiceState.notifyChanged()
            } else {
                val remSec = ((ServiceState.restEndsAtMs - now) / 1000L).coerceAtLeast(1L)
                ServiceState.statusText = "Istirahat ${remSec}d"
                ServiceState.notifyChanged()
                return
            }
        } else {
            val activeMs = now - ServiceState.sessionStartedAtMs
            val intervalMs = prefs.restIntervalMinutes * 60_000L
            if (activeMs >= intervalMs) {
                ServiceState.isResting = true
                ServiceState.restEndsAtMs = now + (prefs.restDurationMinutes * 60_000L)
                step = ForwardStep.IDLE
                prefs.appendLog("Istirahat otomatis ${prefs.restDurationMinutes} menit (setiap ${prefs.restIntervalMinutes} menit).")
                ServiceState.statusText = "Istirahat ${prefs.restDurationMinutes}m"
                ServiceState.notifyChanged()
                return
            }
        }

        // 3. Hormati jeda acak antar aksi (default 8-15 detik)
        if (now < ServiceState.nextAllowedActionAtMs && step == ForwardStep.IDLE) {
            val remSec = ((ServiceState.nextAllowedActionAtMs - now) / 1000L).coerceAtLeast(1L)
            ServiceState.statusText = "Jeda ${remSec}d"
            ServiceState.notifyChanged()
            return
        }

        val root = rootInActiveWindow ?: return

        // Jika sedang tahap pilih target di layar Teruskan (Forward)
        if (step == ForwardStep.SELECTING_TARGET && !prefs.simulationMode) {
            handleTargetSelection(root)
            return
        }

        if (step != ForwardStep.IDLE) return

        // 4. Kumpulkan teks pesan di layar WA secara lokal
        val texts = mutableListOf<String>()
        collectVisibleTexts(root, texts, 0)
        if (texts.isEmpty()) return

        // Gunakan blok teks terpanjang yang relevan sebagai kandidat pesan jaspost
        val productKws = prefs.csvToList(prefs.productKeywordsCsv)
        val blockedKws = prefs.csvToList(prefs.blockedKeywordsCsv)

        val candidates = texts.filter { it.length >= 16 }.takeLast(12)
        for (candidate in candidates.asReversed()) {
            val result = ProductMatcher.evaluate(
                rawText = candidate,
                productKeywords = productKws,
                blockedKeywords = blockedKws,
                minScore = 2
            )
            if (!result.matched) continue
            if (result.fingerprint.isBlank() || prefs.hasSeenFingerprint(result.fingerprint)) {
                continue
            }

            // Jadwalkan konfirmasi siklus (default 10 detik cek -> aksi)
            activeFingerprint = result.fingerprint
            activeContentKey = result.contentKey
            ServiceState.lastDetectedKey = result.contentKey
            step = ForwardStep.WAIT_CYCLE_CONFIRM

            val cycleSec = prefs.cycleSeconds
            ServiceState.statusText = "Cek ${cycleSec}d: ${result.contentKey.take(20)}"
            prefs.appendLog("Terdeteksi [${result.contentKey}] skor=${result.score}. Menunggu siklus ${cycleSec}d.")
            ServiceState.notifyChanged()

            pendingCheckRunnable?.let { handler.removeCallbacks(it) }
            val runnable = Runnable {
                completeCycleAction()
            }
            pendingCheckRunnable = runnable
            handler.postDelayed(runnable, cycleSec * 1000L)
            break
        }
    }

    private fun completeCycleAction() {
        if (!prefs.isRunning) {
            step = ForwardStep.IDLE
            return
        }
        val fp = activeFingerprint
        val key = activeContentKey

        // Hitung jeda acak berikutnya (default 8-15 detik)
        val minD = prefs.minDelaySec
        val maxD = prefs.maxDelaySec
        val randomDelaySec = if (maxD > minD) Random.nextInt(minD, maxD + 1) else minD
        ServiceState.nextAllowedActionAtMs = System.currentTimeMillis() + (randomDelaySec * 1000L)

        if (prefs.simulationMode) {
            prefs.markFingerprintSeen(fp)
            val count = prefs.incrementTodayCount()
            prefs.appendLog("[SIMULASI] Lolos siklus: $key ($count/${prefs.maxDailyActions}). Jeda acak ${randomDelaySec}d.")
            ServiceState.statusText = "Simulasi ok · Jeda ${randomDelaySec}d"
            step = ForwardStep.IDLE
            ServiceState.notifyChanged()
            return
        }

        // Mode aktif: cari tombol Teruskan / Forward yang aman tanpa klik buta
        val targets = prefs.csvToList(prefs.targetAdminsCsv)
        if (targets.isEmpty()) {
            prefs.appendLog("Target admin kosong! Isi dulu di pengaturan.")
            ServiceState.statusText = "Target kosong"
            step = ForwardStep.IDLE
            ServiceState.notifyChanged()
            return
        }

        val root = rootInActiveWindow
        if (root == null) {
            step = ForwardStep.IDLE
            return
        }

        val forwardBtn = findClickableByTextOrDesc(root, listOf("teruskan", "forward"))
        if (forwardBtn != null) {
            val clicked = forwardBtn.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            if (clicked) {
                step = ForwardStep.SELECTING_TARGET
                ServiceState.statusText = "Pilih target..."
                prefs.appendLog("Klik tombol Teruskan untuk [$key].")
                ServiceState.notifyChanged()
                handler.postDelayed({
                    if (step == ForwardStep.SELECTING_TARGET) {
                        step = ForwardStep.IDLE
                        ServiceState.statusText = "Timeout target"
                        prefs.appendLog("Timeout pilih target, kembali siaga.")
                        ServiceState.notifyChanged()
                    }
                }, 6000L)
                return
            }
        }

        prefs.appendLog("Tombol Teruskan belum dipilih/terlihat untuk [$key]. Tahan pesan secara manual di mode aman.")
        ServiceState.statusText = "Menunggu tombol Forward"
        step = ForwardStep.IDLE
        ServiceState.notifyChanged()
    }

    private fun handleTargetSelection(root: AccessibilityNodeInfo) {
        val targets = prefs.csvToList(prefs.targetAdminsCsv)
        for (target in targets) {
            val node = findClickableByTextOrDesc(root, listOf(target))
            if (node != null) {
                node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                val sendBtn = findClickableByTextOrDesc(root, listOf("kirim", "send"))
                if (sendBtn != null) {
                    sendBtn.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                }
                prefs.markFingerprintSeen(activeFingerprint)
                val count = prefs.incrementTodayCount()
                prefs.appendLog("Selesai forward [$activeContentKey] -> $target ($count/${prefs.maxDailyActions}).")
                ServiceState.statusText = "Terkirim ($count/${prefs.maxDailyActions})"
                step = ForwardStep.IDLE
                ServiceState.notifyChanged()
                return
            }
        }
    }

    private fun collectVisibleTexts(node: AccessibilityNodeInfo?, out: MutableList<String>, depth: Int) {
        if (node == null || depth > 18 || out.size >= 80) return
        val txt = node.text?.toString()?.trim()
        if (!txt.isNullOrBlank()) {
            out.add(txt)
        }
        for (i in 0 until node.childCount) {
            collectVisibleTexts(node.getChild(i), out, depth + 1)
        }
    }

    private fun findClickableByTextOrDesc(
        node: AccessibilityNodeInfo?,
        needles: List<String>
    ): AccessibilityNodeInfo? {
        if (node == null) return null
        val text = node.text?.toString()?.lowercase(Locale.ROOT) ?: ""
        val desc = node.contentDescription?.toString()?.lowercase(Locale.ROOT) ?: ""
        val matches = needles.any { n -> text.contains(n) || desc.contains(n) }
        if (matches) {
            var cur: AccessibilityNodeInfo? = node
            while (cur != null) {
                if (cur.isClickable) return cur
                cur = cur.parent
            }
        }
        for (i in 0 until node.childCount) {
            val found = findClickableByTextOrDesc(node.getChild(i), needles)
            if (found != null) return found
        }
        return null
    }
}
