package id.pulzzstore.asistenjp

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.random.Random

class BotAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: BotAccessibilityService? = null
            private set

        private val snapshotListeners = CopyOnWriteArrayList<(RuntimeSnapshot) -> Unit>()

        @Volatile
        private var lastSnapshot = RuntimeSnapshot()

        fun currentSnapshot(): RuntimeSnapshot = lastSnapshot

        fun addSnapshotListener(listener: (RuntimeSnapshot) -> Unit) {
            snapshotListeners.add(listener)
            listener.invoke(lastSnapshot)
        }

        fun removeSnapshotListener(listener: (RuntimeSnapshot) -> Unit) {
            snapshotListeners.remove(listener)
        }

        private fun publish(snapshot: RuntimeSnapshot) {
            lastSnapshot = snapshot
            for (l in snapshotListeners) {
                try {
                    l.invoke(snapshot)
                } catch (_: Exception) {
                }
            }
        }
    }

    private data class ChatRowItem(
        val key: String,
        val title: String,
        val snippet: String,
        val dateText: String,
        val rowNode: AccessibilityNodeInfo
    )

    private data class MessageBubbleItem(
        val text: String,
        val node: AccessibilityNodeInfo,
        val bounds: Rect,
        val isOutgoing: Boolean
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private var overlayController: OverlayController? = null
    private var config: BotConfig = BotConfig()

    private var isRunning = false
    private var step: BotStep = BotStep.IDLE
    private var stateEnteredAt = 0L

    private var checkedCount = 0
    private var matchedCount = 0
    private var forwardedCount = 0
    private var cycleCount = 0

    // Run/rest pacing
    private var runWindowStartMs = 0L
    private var restUntilMs = 0L
    private var resumeStepAfterRest: BotStep = BotStep.SCAN_CHAT_LIST

    // Sapubersih chat tracking
    private val visitedChats = LinkedHashSet<String>()
    private val forwardedSignatures = LinkedHashSet<String>()
    private var lastPageVisibleKeys: Set<String> = emptySet()
    private var noNewScrollCount = 0
    private var topScrollAttempts = 0
    private var lastTopRowKey = ""

    // Current chat & forward state
    private var currentChatTitle = ""
    private var currentMatchedText = ""
    private var currentMatchedRule = ""
    private var currentMatchedSignature = ""
    private var targetBatches: List<List<String>> = emptyList()
    private var batchIndex = 0
    private var targetInBatchIndex = 0
    private var selectedCountInBatch = 0
    private var forwardRetryCount = 0
    private var backAttempts = 0

    private val tickRunnable = Runnable {
        if (isRunning) {
            try {
                executeTick()
            } catch (e: Exception) {
                ActionLog.add("Error loop: ${e.message ?: e.javaClass.simpleName}")
                transitionTo(BotStep.RETURN_TO_CHAT_LIST)
                scheduleNext(1500L)
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        config = ConfigStore.load(this)
        forwardedSignatures.clear()
        forwardedSignatures.addAll(ConfigStore.loadSentHashes(this))

        overlayController = OverlayController(this) {
            if (isRunning) stopBot("Dihentikan lewat tombol mengambang")
            else startBot()
        }
        syncOverlayVisibility()
        ActionLog.add("Layanan Aksesibilitas Asisten JP terhubung.")
        emitSnapshot("SIAP", "Terhubung. Siap menjalankan otomatisasi.")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Alur dikendalikan loop timer terkontrol agar jeda konsisten & hemat CPU Oppo A18.
    }

    override fun onInterrupt() {
        stopBot("Layanan diinterupsi sistem Android")
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        isRunning = false
        overlayController?.hide()
        overlayController = null
        instance = null
        emitSnapshot("OFF", "Layanan Aksesibilitas tidak aktif.")
        super.onDestroy()
    }

    fun refreshConfigAndOverlay() {
        config = ConfigStore.load(this)
        syncOverlayVisibility()
    }

    fun syncOverlayVisibility() {
        if (config.showOverlay) {
            overlayController?.show()
        } else {
            overlayController?.hide()
        }
        overlayController?.update(lastSnapshot)
    }

    fun reloadSentHashes() {
        forwardedSignatures.clear()
        forwardedSignatures.addAll(ConfigStore.loadSentHashes(this))
    }

    fun startBot() {
        config = ConfigStore.load(this)
        if (config.rules.none { it.enabled }) {
            ActionLog.add("Gagal mulai: belum ada aturan kunci konten yang aktif.")
            emitSnapshot("ERROR", "Tambahkan minimal 1 aturan aktif di aplikasi.")
            return
        }
        if (!config.dryRun && config.targets.isEmpty()) {
            ActionLog.add("Gagal mulai: tujuan Teruskan (JP) masih kosong.")
            emitSnapshot("ERROR", "Isi minimal 1 nama kontak/grup tujuan JP.")
            return
        }

        mainHandler.removeCallbacksAndMessages(null)
        forwardedSignatures.clear()
        forwardedSignatures.addAll(ConfigStore.loadSentHashes(this))

        isRunning = true
        visitedChats.clear()
        lastPageVisibleKeys = emptySet()
        noNewScrollCount = 0
        topScrollAttempts = 0
        checkedCount = 0
        matchedCount = 0
        forwardedCount = 0
        cycleCount = 1
        runWindowStartMs = SystemClock.elapsedRealtime()
        restUntilMs = 0L

        syncOverlayVisibility()
        transitionTo(BotStep.WAITING_WHATSAPP)

        val modeLabel = if (config.dryRun) "SIMULASI" else "LIVE"
        ActionLog.add("Mulai [$modeLabel] • Target: ${config.targets.size} • Putaran #1")
        emitSnapshot("JALAN", "Membuka/menunggu layar WhatsApp...")
        scheduleNext(800L)
    }

    fun stopBot(reason: String = "Dihentikan pengguna") {
        mainHandler.removeCallbacksAndMessages(null)
        isRunning = false
        step = BotStep.IDLE
        restUntilMs = 0L
        ActionLog.add("STOP: $reason")
        emitSnapshot("SIAP", reason)
    }

    private fun transitionTo(next: BotStep) {
        step = next
        stateEnteredAt = SystemClock.elapsedRealtime()
    }

    private fun scheduleNext(delayMs: Long) {
        mainHandler.removeCallbacks(tickRunnable)
        if (isRunning) {
            mainHandler.postDelayed(tickRunnable, delayMs.coerceAtLeast(180L))
        }
    }

    private fun randomChatDelayMs(): Long {
        val minMs = config.delayMinSec.coerceAtLeast(3) * 1000L
        val maxMs = config.delayMaxSec.coerceAtLeast(config.delayMinSec) * 1000L
        return if (maxMs <= minMs) minMs else Random.nextLong(minMs, maxMs + 1L)
    }

    private fun randomMicroDelayMs(): Long = Random.nextLong(1100L, 2100L)

    private fun emitSnapshot(badge: String, detail: String, restRemSec: Int = 0) {
        val snap = RuntimeSnapshot(
            running = isRunning,
            serviceConnected = instance != null,
            step = step,
            badgeText = badge,
            detailText = detail,
            checkedCount = checkedCount,
            matchedCount = matchedCount,
            forwardedCount = forwardedCount,
            cycleCount = cycleCount,
            restRemainingSec = restRemSec
        )
        publish(snap)
        overlayController?.update(snap)
    }

    private fun shouldTakeRoutineRest(): Boolean {
        val elapsed = SystemClock.elapsedRealtime() - runWindowStartMs
        return elapsed >= config.runWindowMinutes.coerceAtLeast(1) * 60_000L
    }

    private fun enterRest(durationMs: Long, resumeStep: BotStep, reason: String) {
        resumeStepAfterRest = resumeStep
        restUntilMs = SystemClock.elapsedRealtime() + durationMs
        val targetStep = if (resumeStep == BotStep.SCROLL_TO_TOP) BotStep.RESTING_CYCLE else BotStep.RESTING_INTERVAL
        transitionTo(targetStep)
        ActionLog.add(reason)
        scheduleNext(500L)
    }

    private fun executeTick() {
        val now = SystemClock.elapsedRealtime()

        // 1. Handle rest timers first
        if (step == BotStep.RESTING_INTERVAL || step == BotStep.RESTING_CYCLE) {
            val remainingMs = restUntilMs - now
            if (remainingMs > 0L) {
                val sec = ((remainingMs + 999L) / 1000L).toInt()
                val label = if (step == BotStep.RESTING_CYCLE) "Jeda putaran" else "Istirahat rutin"
                emitSnapshot("ISTIRAHAT", "$label ($sec dtk lagi)", restRemSec = sec)
                scheduleNext(1000L)
                return
            } else {
                runWindowStartMs = SystemClock.elapsedRealtime()
                restUntilMs = 0L
                ActionLog.add("Istirahat selesai, lanjut jalan.")
                transitionTo(resumeStepAfterRest)
                scheduleNext(700L)
                return
            }
        }

        // 2. Routine anti-ban pause when sitting safely at chat list scan
        if (step == BotStep.SCAN_CHAT_LIST && shouldTakeRoutineRest()) {
            val restMs = config.restMinutes.coerceAtLeast(1) * 60_000L
            enterRest(
                restMs,
                BotStep.SCAN_CHAT_LIST,
                "Istirahat rutin ${config.restMinutes} menit (setelah ${config.runWindowMinutes} menit jalan)."
            )
            return
        }

        // 3. Watchdog anti-nyangkut (timeout 18 detik per step)
        if (step != BotStep.WAITING_WHATSAPP && now - stateEnteredAt > 18_000L) {
            ActionLog.add("Timeout di tahap $step -> kembali ke daftar chat.")
            transitionTo(BotStep.RETURN_TO_CHAT_LIST)
            backAttempts = 0
            scheduleNext(600L)
            return
        }

        // 4. Pastikan layar aktif adalah WhatsApp
        val root = rootInActiveWindow
        val pkg = root?.packageName?.toString() ?: ""
        if (root == null || !config.allowedPackages().contains(pkg)) {
            if (step != BotStep.WAITING_WHATSAPP) {
                ActionLog.add("Menunggu jendela WhatsApp kembali aktif...")
            }
            transitionTo(BotStep.WAITING_WHATSAPP)
            emitSnapshot("TUNGGU", "Buka halaman utama Chat WhatsApp...")
            scheduleNext(1500L)
            return
        }

        val screenW = resources.displayMetrics.widthPixels
        val screenH = resources.displayMetrics.heightPixels

        when (step) {
            BotStep.WAITING_WHATSAPP -> handleWaitingWhatsapp(root, screenW, screenH)
            BotStep.SCAN_CHAT_LIST -> handleScanChatList(root, screenW, screenH)
            BotStep.SCROLLING_CHAT_LIST -> handleAfterScrollChatList(root, screenW, screenH)
            BotStep.WAIT_CHAT_OPEN -> handleWaitChatOpen(root, screenW, screenH)
            BotStep.CHECK_CHAT_MESSAGES -> handleCheckChatMessages(root, screenW, screenH)
            BotStep.LONG_CLICK_MESSAGE -> handleLongClickMessage(root, screenW, screenH)
            BotStep.CLICK_FORWARD_ICON -> handleClickForwardIcon(root, screenW, screenH)
            BotStep.FORWARD_SEARCH_OPEN -> handleForwardSearchOpen(root, screenW, screenH)
            BotStep.FORWARD_TYPE_TARGET -> handleForwardTypeTarget(root, screenW, screenH)
            BotStep.FORWARD_WAIT_RESULTS -> handleForwardWaitResults()
            BotStep.FORWARD_SELECT_TARGET -> handleForwardSelectTarget(root, screenW, screenH)
            BotStep.FORWARD_CLICK_SEND -> handleForwardClickSend(root, screenW, screenH)
            BotStep.RETURN_TO_CHAT_LIST -> handleReturnToChatList(root, screenW, screenH)
            BotStep.SCROLL_TO_TOP -> handleScrollToTop(root, screenW, screenH)
            else -> scheduleNext(1000L)
        }
    }

    // -------------------------------------------------------------------------
    // Screen Handlers
    // -------------------------------------------------------------------------
    private fun handleWaitingWhatsapp(root: AccessibilityNodeInfo, screenW: Int, screenH: Int) {
        when {
            isMainChatListScreen(root, screenW, screenH) -> {
                transitionTo(BotStep.SCAN_CHAT_LIST)
                emitSnapshot("JALAN", "Membaca daftar chat putaran #$cycleCount")
                scheduleNext(900L)
            }
            isInsideChatScreen(root, screenW, screenH) || isForwardScreen(root, screenH) -> {
                performGlobalAction(GLOBAL_ACTION_BACK)
                scheduleNext(1000L)
            }
            else -> {
                if (clickChatsTab(root, screenH)) {
                    scheduleNext(1200L)
                } else {
                    emitSnapshot("TUNGGU", "Arahkan ke halaman utama daftar Chat WA")
                    scheduleNext(1500L)
                }
            }
        }
    }

    private fun handleScanChatList(root: AccessibilityNodeInfo, screenW: Int, screenH: Int) {
        if (!isMainChatListScreen(root, screenW, screenH)) {
            if (isInsideChatScreen(root, screenW, screenH) || isForwardScreen(root, screenH)) {
                transitionTo(BotStep.RETURN_TO_CHAT_LIST)
                backAttempts = 0
            } else {
                clickChatsTab(root, screenH)
            }
            scheduleNext(900L)
            return
        }

        val rows = findChatRows(root, screenW, screenH)
        if (rows.isEmpty()) {
            emitSnapshot("SCAN", "Daftar chat belum terbaca, mencoba ulang...")
            scheduleNext(1200L)
            return
        }

        var candidate: ChatRowItem? = null
        for (item in rows) {
            if (visitedChats.contains(item.key)) continue
            if (ProductMatcher.isBlacklisted(item.title, config.blacklist)) {
                visitedChats.add(item.key)
                continue
            }
            candidate = item
            break
        }

        if (candidate != null) {
            noNewScrollCount = 0
            visitedChats.add(candidate.key)
            currentChatTitle = candidate.title
            checkedCount++
            ActionLog.add("Cek [$checkedCount]: ${candidate.title}")
            emitSnapshot("CEK CHAT", candidate.title)

            val clicked = performClickOrGesture(candidate.rowNode)
            if (clicked) {
                transitionTo(BotStep.WAIT_CHAT_OPEN)
                scheduleNext(1200L)
            } else {
                ActionLog.add("Gagal klik baris: ${candidate.title}")
                scheduleNext(700L)
            }
        } else {
            lastPageVisibleKeys = rows.map { it.key }.toSet()
            val listNode = findMainChatListNode(root, screenW, screenH)
            val scrolled = if (listNode != null) {
                performScrollDown(listNode, screenW, screenH)
            } else {
                dispatchSwipe(
                    screenW * 0.5f, screenH * 0.78f,
                    screenW * 0.5f, screenH * 0.28f,
                    440L
                )
            }

            if (!scrolled) {
                finishCycleAndRestart()
            } else {
                transitionTo(BotStep.SCROLLING_CHAT_LIST)
                emitSnapshot("SCROLL", "Menggulir ke daftar chat berikutnya...")
                scheduleNext(1300L)
            }
        }
    }

    private fun handleAfterScrollChatList(root: AccessibilityNodeInfo, screenW: Int, screenH: Int) {
        if (!isMainChatListScreen(root, screenW, screenH)) {
            transitionTo(BotStep.SCAN_CHAT_LIST)
            scheduleNext(900L)
            return
        }

        val rows = findChatRows(root, screenW, screenH)
        val newKeys = rows.map { it.key }.toSet()
        val hasNewUnvisited = newKeys.any { !visitedChats.contains(it) }
        val listChanged = newKeys != lastPageVisibleKeys

        if (hasNewUnvisited) {
            noNewScrollCount = 0
            transitionTo(BotStep.SCAN_CHAT_LIST)
            scheduleNext(550L)
            return
        }

        if (!listChanged) {
            noNewScrollCount++
        } else {
            noNewScrollCount = 0
        }

        if (noNewScrollCount >= 3) {
            finishCycleAndRestart()
            return
        }

        lastPageVisibleKeys = newKeys
        val listNode = findMainChatListNode(root, screenW, screenH)
        val scrolled = if (listNode != null) {
            performScrollDown(listNode, screenW, screenH)
        } else {
            dispatchSwipe(
                screenW * 0.5f, screenH * 0.78f,
                screenW * 0.5f, screenH * 0.28f,
                440L
            )
        }
        if (!scrolled) {
            finishCycleAndRestart()
        } else {
            transitionTo(BotStep.SCROLLING_CHAT_LIST)
            scheduleNext(1300L)
        }
    }

    private fun finishCycleAndRestart() {
        ActionLog.add("Selesai putaran #$cycleCount (mentok bawah) • Total cek: $checkedCount • Terkirim: $forwardedCount")
        if (!config.autoLoop) {
            stopBot("Selesai 1 putaran penuh (auto-loop nonaktif).")
            return
        }

        visitedChats.clear()
        noNewScrollCount = 0
        topScrollAttempts = 0
        lastTopRowKey = ""
        if (config.resetForwardedEachCycle) {
            forwardedSignatures.clear()
            ConfigStore.clearSentHashes(this)
            ActionLog.add("Riwayat pesan terkirim direset untuk putaran baru.")
        }
        cycleCount++

        val restMs = config.cycleRestSeconds.coerceAtLeast(10) * 1000L
        enterRest(
            restMs,
            BotStep.SCROLL_TO_TOP,
            "Istirahat ${config.cycleRestSeconds} dtk sebelum ulang ke paling atas..."
        )
    }

    private fun handleScrollToTop(root: AccessibilityNodeInfo, screenW: Int, screenH: Int) {
        if (!isMainChatListScreen(root, screenW, screenH)) {
            if (isInsideChatScreen(root, screenW, screenH) || isForwardScreen(root, screenH)) {
                performGlobalAction(GLOBAL_ACTION_BACK)
                scheduleNext(900L)
                return
            }
            clickChatsTab(root, screenH)
            scheduleNext(1000L)
            return
        }

        if (topScrollAttempts == 0) {
            clickChatsTab(root, screenH)
            topScrollAttempts++
            emitSnapshot("ATAS", "Kembali ke daftar chat paling atas...")
            scheduleNext(1000L)
            return
        }

        val rows = findChatRows(root, screenW, screenH)
        val firstKey = rows.firstOrNull()?.key ?: ""
        val listNode = findMainChatListNode(root, screenW, screenH)
        val canScrollUp = listNode?.isScrollable == true &&
            listNode.actionList.any { it.id == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD }

        if (!canScrollUp || (topScrollAttempts >= 2 && firstKey == lastTopRowKey) || topScrollAttempts >= 40) {
            ActionLog.add("Mulai putaran #$cycleCount dari chat paling atas.")
            transitionTo(BotStep.SCAN_CHAT_LIST)
            emitSnapshot("JALAN", "Putaran #$cycleCount dimulai...")
            scheduleNext(900L)
            return
        }

        lastTopRowKey = firstKey
        topScrollAttempts++
        val scrolledUp = listNode?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) ?: false
        if (!scrolledUp) {
            dispatchSwipe(
                screenW * 0.5f, screenH * 0.28f,
                screenW * 0.5f, screenH * 0.80f,
                380L
            )
        }
        scheduleNext(800L)
    }

    private fun handleWaitChatOpen(root: AccessibilityNodeInfo, screenW: Int, screenH: Int) {
        if (isInsideChatScreen(root, screenW, screenH)) {
            val headerTitle = readOpenChatTitle(root, screenH)
            if (headerTitle.isNotBlank()) currentChatTitle = headerTitle
            transitionTo(BotStep.CHECK_CHAT_MESSAGES)
            scheduleNext(800L)
        } else if (SystemClock.elapsedRealtime() - stateEnteredAt > 5500L) {
            ActionLog.add("Chat gagal terbuka, lewati.")
            transitionTo(BotStep.SCAN_CHAT_LIST)
            scheduleNext(700L)
        } else {
            scheduleNext(600L)
        }
    }

    private fun handleCheckChatMessages(root: AccessibilityNodeInfo, screenW: Int, screenH: Int) {
        if (!isInsideChatScreen(root, screenW, screenH)) {
            transitionTo(BotStep.RETURN_TO_CHAT_LIST)
            backAttempts = 0
            scheduleNext(700L)
            return
        }

        val bubbles = findMessageBubbles(root, screenW, screenH)
            .takeLast(config.lastMessagesToCheck.coerceIn(1, 10))
            .asReversed()

        if (bubbles.isEmpty()) {
            ActionLog.add("Skip: $currentChatTitle (tidak ada pesan teks/caption)")
            transitionTo(BotStep.RETURN_TO_CHAT_LIST)
            backAttempts = 0
            scheduleNext(randomChatDelayMs())
            return
        }

        var matchedBubble: MessageBubbleItem? = null
        var matchedResult: MatchResult? = null

        for (bubble in bubbles) {
            if (config.skipOwnMessages && bubble.isOutgoing) continue
            val res = ProductMatcher.match(bubble.text, config.rules)
            if (res.matched) {
                matchedBubble = bubble
                matchedResult = res
                break
            }
        }

        if (matchedBubble == null || matchedResult == null) {
            ActionLog.add("Skip: $currentChatTitle (tidak cocok aturan JP)")
            transitionTo(BotStep.RETURN_TO_CHAT_LIST)
            backAttempts = 0
            scheduleNext(randomChatDelayMs())
            return
        }

        val sig = ProductMatcher.buildSignature(currentChatTitle, matchedBubble.text)
        if (config.forwardOncePerMessage && forwardedSignatures.contains(sig)) {
            ActionLog.add("Lewati: $currentChatTitle (pesan sama sudah pernah di-JP)")
            transitionTo(BotStep.RETURN_TO_CHAT_LIST)
            backAttempts = 0
            scheduleNext(randomChatDelayMs())
            return
        }

        matchedCount++
        currentMatchedText = matchedBubble.text
        currentMatchedRule = matchedResult.ruleName ?: "Rule"
        currentMatchedSignature = sig

        val keysInfo = matchedResult.matchedKeys.take(4).joinToString(", ")
        if (config.dryRun) {
            ActionLog.add("[SIMULASI] COCOK [$currentMatchedRule] di $currentChatTitle ($keysInfo)")
            emitSnapshot("SIMULASI", "Cocok: $currentChatTitle")
            transitionTo(BotStep.RETURN_TO_CHAT_LIST)
            backAttempts = 0
            scheduleNext(randomChatDelayMs())
            return
        }

        ActionLog.add("COCOK [$currentMatchedRule] di $currentChatTitle ($keysInfo) -> Forward...")
        targetBatches = config.targets.chunked(5)
        batchIndex = 0
        targetInBatchIndex = 0
        selectedCountInBatch = 0
        forwardRetryCount = 0
        transitionTo(BotStep.LONG_CLICK_MESSAGE)
        emitSnapshot("FORWARD", "Memilih pesan di $currentChatTitle")
        scheduleNext(randomMicroDelayMs())
    }

    private fun handleLongClickMessage(root: AccessibilityNodeInfo, screenW: Int, screenH: Int) {
        if (!isInsideChatScreen(root, screenW, screenH)) {
            transitionTo(BotStep.RETURN_TO_CHAT_LIST)
            backAttempts = 0
            scheduleNext(800L)
            return
        }

        val bubbles = findMessageBubbles(root, screenW, screenH)
        val normTarget = ProductMatcher.normalizeText(currentMatchedText).take(60)
        val targetBubble = bubbles.lastOrNull {
            ProductMatcher.normalizeText(it.text).take(60) == normTarget
        } ?: bubbles.lastOrNull {
            normTarget.isNotEmpty() && ProductMatcher.normalizeText(it.text).contains(normTarget.take(25))
        }

        if (targetBubble == null) {
            ActionLog.add("Pesan cocok bergeser/hilang di $currentChatTitle, lewati.")
            transitionTo(BotStep.RETURN_TO_CHAT_LIST)
            backAttempts = 0
            scheduleNext(900L)
            return
        }

        val longClicked = performLongClickMessageBubble(targetBubble)
        if (longClicked) {
            transitionTo(BotStep.CLICK_FORWARD_ICON)
            scheduleNext(1000L)
        } else {
            forwardRetryCount++
            if (forwardRetryCount >= 2) {
                ActionLog.add("Gagal tekan tahan pesan di $currentChatTitle.")
                transitionTo(BotStep.RETURN_TO_CHAT_LIST)
                backAttempts = 0
                scheduleNext(900L)
            } else {
                scheduleNext(900L)
            }
        }
    }

    private fun handleClickForwardIcon(root: AccessibilityNodeInfo, screenW: Int, screenH: Int) {
        if (isForwardScreen(root, screenH)) {
            transitionTo(BotStep.FORWARD_SEARCH_OPEN)
            scheduleNext(randomMicroDelayMs())
            return
        }

        val fwdBtn = findForwardIconButton(root, screenH)
        if (fwdBtn != null) {
            performClickOrGesture(fwdBtn)
            transitionTo(BotStep.FORWARD_SEARCH_OPEN)
            scheduleNext(1200L)
            return
        }

        forwardRetryCount++
        if (forwardRetryCount >= 4) {
            ActionLog.add("Ikon Teruskan tidak muncul, batal forward.")
            performGlobalAction(GLOBAL_ACTION_BACK)
            transitionTo(BotStep.RETURN_TO_CHAT_LIST)
            backAttempts = 0
            scheduleNext(1000L)
        } else {
            scheduleNext(800L)
        }
    }

    private fun handleForwardSearchOpen(root: AccessibilityNodeInfo, screenW: Int, screenH: Int) {
        if (!isForwardScreen(root, screenH)) {
            forwardRetryCount++
            if (forwardRetryCount >= 5) {
                ActionLog.add("Layar 'Teruskan ke...' tidak terbuka.")
                transitionTo(BotStep.RETURN_TO_CHAT_LIST)
                backAttempts = 0
                scheduleNext(900L)
            } else {
                scheduleNext(800L)
            }
            return
        }

        val searchInput = findSearchEditText(root, screenH)
        if (searchInput != null) {
            transitionTo(BotStep.FORWARD_TYPE_TARGET)
            scheduleNext(500L)
            return
        }

        val searchBtn = findForwardSearchIcon(root, screenH)
        if (searchBtn != null) {
            performClickOrGesture(searchBtn)
            transitionTo(BotStep.FORWARD_TYPE_TARGET)
            scheduleNext(900L)
        } else {
            forwardRetryCount++
            if (forwardRetryCount >= 5) {
                ActionLog.add("Tombol cari di layar Teruskan tidak ditemukan.")
                transitionTo(BotStep.RETURN_TO_CHAT_LIST)
                backAttempts = 0
                scheduleNext(900L)
            } else {
                scheduleNext(800L)
            }
        }
    }

    private fun handleForwardTypeTarget(root: AccessibilityNodeInfo, screenW: Int, screenH: Int) {
        val batch = targetBatches.getOrNull(batchIndex) ?: emptyList()
        val targetName = batch.getOrNull(targetInBatchIndex)
        if (targetName.isNullOrBlank()) {
            if (selectedCountInBatch > 0) {
                transitionTo(BotStep.FORWARD_CLICK_SEND)
                scheduleNext(randomMicroDelayMs())
            } else {
                transitionTo(BotStep.RETURN_TO_CHAT_LIST)
                backAttempts = 0
                scheduleNext(900L)
            }
            return
        }

        val searchInput = findSearchEditText(root, screenH)
        if (searchInput == null) {
            val searchBtn = findForwardSearchIcon(root, screenH)
            if (searchBtn != null) {
                performClickOrGesture(searchBtn)
            }
            scheduleNext(900L)
            return
        }

        searchInput.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, targetName)
        }
        val ok = searchInput.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        if (ok) {
            emitSnapshot("PILIH", "Cari tujuan: $targetName")
            transitionTo(BotStep.FORWARD_WAIT_RESULTS)
            scheduleNext(1250L)
        } else {
            ActionLog.add("Gagal mengetik tujuan: $targetName")
            advanceOrSendBatch()
        }
    }

    private fun handleForwardWaitResults() {
        transitionTo(BotStep.FORWARD_SELECT_TARGET)
        scheduleNext(650L)
    }

    private fun handleForwardSelectTarget(root: AccessibilityNodeInfo, screenW: Int, screenH: Int) {
        val batch = targetBatches.getOrNull(batchIndex) ?: emptyList()
        val targetName = batch.getOrNull(targetInBatchIndex) ?: ""
        val resultRow = findForwardTargetRow(root, targetName, screenH)

        if (resultRow != null) {
            performClickOrGesture(resultRow)
            selectedCountInBatch++
            ActionLog.add("Centang tujuan: $targetName")
        } else {
            ActionLog.add("Tujuan tidak ditemukan di hasil cari: $targetName")
        }

        advanceOrSendBatch()
    }

    private fun advanceOrSendBatch() {
        val batch = targetBatches.getOrNull(batchIndex) ?: emptyList()
        targetInBatchIndex++
        if (targetInBatchIndex < batch.size) {
            transitionTo(BotStep.FORWARD_TYPE_TARGET)
            scheduleNext(randomMicroDelayMs())
        } else if (selectedCountInBatch > 0) {
            transitionTo(BotStep.FORWARD_CLICK_SEND)
            scheduleNext(Random.nextLong(1200L, 2300L))
        } else {
            ActionLog.add("Tidak ada tujuan tercentang di batch ${batchIndex + 1}, batal kirim.")
            transitionTo(BotStep.RETURN_TO_CHAT_LIST)
            backAttempts = 0
            scheduleNext(900L)
        }
    }

    private fun handleForwardClickSend(root: AccessibilityNodeInfo, screenW: Int, screenH: Int) {
        if (!isForwardScreen(root, screenH)) {
            ActionLog.add("Layar kirim sudah tertutup.")
            transitionTo(BotStep.RETURN_TO_CHAT_LIST)
            backAttempts = 0
            scheduleNext(900L)
            return
        }

        val sendBtn = findForwardSendButton(root, screenW, screenH)
        if (sendBtn == null) {
            forwardRetryCount++
            if (forwardRetryCount >= 4) {
                ActionLog.add("Tombol Kirim tidak ditemukan, kembali ke chat.")
                transitionTo(BotStep.RETURN_TO_CHAT_LIST)
                backAttempts = 0
                scheduleNext(900L)
            } else {
                scheduleNext(800L)
            }
            return
        }

        performClickOrGesture(sendBtn)
        val batchTargets = targetBatches.getOrNull(batchIndex)?.joinToString(", ") ?: ""
        ActionLog.add("TERKIRIM JP [$currentChatTitle] -> $batchTargets")

        batchIndex++
        if (batchIndex < targetBatches.size) {
            targetInBatchIndex = 0
            selectedCountInBatch = 0
            forwardRetryCount = 0
            transitionTo(BotStep.LONG_CLICK_MESSAGE)
            scheduleNext(Random.nextLong(2200L, 3500L))
        } else {
            forwardedCount++
            if (config.forwardOncePerMessage && currentMatchedSignature.isNotEmpty()) {
                forwardedSignatures.add(currentMatchedSignature)
                ConfigStore.saveSentHashes(this, forwardedSignatures)
            }
            emitSnapshot("TERKIRIM", "Total JP: $forwardedCount • Dari: $currentChatTitle")
            transitionTo(BotStep.RETURN_TO_CHAT_LIST)
            backAttempts = 0
            scheduleNext(randomChatDelayMs())
        }
    }

    private fun handleReturnToChatList(root: AccessibilityNodeInfo, screenW: Int, screenH: Int) {
        if (isMainChatListScreen(root, screenW, screenH)) {
            transitionTo(BotStep.SCAN_CHAT_LIST)
            scheduleNext(750L)
            return
        }

        if (backAttempts >= 4) {
            clickChatsTab(root, screenH)
            transitionTo(BotStep.SCAN_CHAT_LIST)
            scheduleNext(1200L)
            return
        }

        backAttempts++
        performGlobalAction(GLOBAL_ACTION_BACK)
        scheduleNext(950L)
    }

    // -------------------------------------------------------------------------
    // Screen Detectors
    // -------------------------------------------------------------------------
    private fun isForwardScreen(root: AccessibilityNodeInfo, screenH: Int): Boolean {
        val topTexts = collectTextInRegion(root, 0, (screenH * 0.16f).toInt())
        val joined = topTexts.joinToString(" ").lowercase()
        return joined.contains("teruskan ke") ||
            joined.contains("forward to") ||
            joined.contains("kirim ke") ||
            joined.contains("send to") ||
            joined.contains("sering dihubungi") ||
            joined.contains("frequently contacted")
    }

    private fun isInsideChatScreen(root: AccessibilityNodeInfo, screenW: Int, screenH: Int): Boolean {
        if (isForwardScreen(root, screenH)) return false
        val byId = findFirstByViewIdSuffix(root, ":id/entry")
        if (byId != null && byId.isVisibleToUser) return true

        val edit = findBottomEditText(root, screenH)
        if (edit != null) {
            val hint = (edit.hintText ?: edit.contentDescription ?: edit.text ?: "").toString().lowercase()
            if (hint.contains("pesan") || hint.contains("message") || hint.contains("ketik") || hint.isEmpty()) {
                return true
            }
        }
        return false
    }

    private fun isMainChatListScreen(root: AccessibilityNodeInfo, screenW: Int, screenH: Int): Boolean {
        if (isForwardScreen(root, screenH)) return false
        if (isInsideChatScreen(root, screenW, screenH)) return false
        val rowsById = findAllByViewIdSuffix(root, ":id/conversations_row_contact_name")
        if (rowsById.isNotEmpty()) return true
        return findChatRowsFallback(root, screenW, screenH).isNotEmpty()
    }

    // -------------------------------------------------------------------------
    // Node Finders (ID utama + fallback struktur UI)
    // -------------------------------------------------------------------------
    private fun findMainChatListNode(
        root: AccessibilityNodeInfo,
        screenW: Int,
        screenH: Int
    ): AccessibilityNodeInfo? {
        val byId = findFirstByViewIdSuffix(root, ":id/list")
        if (byId != null && byId.isScrollable) return byId

        val candidates = mutableListOf<AccessibilityNodeInfo>()
        walk(root, 0) { node ->
            if (node.isVisibleToUser && node.isScrollable) {
                val cls = node.className?.toString() ?: ""
                if (cls.contains("RecyclerView") || cls.contains("ListView")) {
                    val r = Rect()
                    node.getBoundsInScreen(r)
                    if (r.width() > screenW * 0.7 && r.height() > screenH * 0.35) {
                        candidates.add(node)
                    }
                }
            }
        }
        return candidates.maxByOrNull {
            val r = Rect()
            it.getBoundsInScreen(r)
            r.width() * r.height()
        }
    }

    private fun findChatRows(
        root: AccessibilityNodeInfo,
        screenW: Int,
        screenH: Int
    ): List<ChatRowItem> {
        val titleNodes = findAllByViewIdSuffix(root, ":id/conversations_row_contact_name")
        if (titleNodes.isNotEmpty()) {
            val items = mutableListOf<ChatRowItem>()
            for (titleNode in titleNodes) {
                if (!titleNode.isVisibleToUser) continue
                val title = titleNode.text?.toString()?.trim() ?: continue
                if (title.isEmpty()) continue
                val row = findClickableAncestor(titleNode, 5) ?: continue
                val r = Rect()
                row.getBoundsInScreen(r)
                if (r.bottom < screenH * 0.10f || r.top > screenH * 0.90f) continue

                val snippetNode = findFirstByViewIdSuffix(row, ":id/single_msg_tv")
                val dateNode = findFirstByViewIdSuffix(row, ":id/conversations_row_date")
                val snippet = snippetNode?.text?.toString()?.trim() ?: ""
                val date = dateNode?.text?.toString()?.trim() ?: ""
                val key = "${ProductMatcher.normalizeText(title)}|${ProductMatcher.normalizeText(date)}"
                items.add(ChatRowItem(key, title, snippet, date, row))
            }
            if (items.isNotEmpty()) return items
        }
        return findChatRowsFallback(root, screenW, screenH)
    }

    private fun findChatRowsFallback(
        root: AccessibilityNodeInfo,
        screenW: Int,
        screenH: Int
    ): List<ChatRowItem> {
        val listNode = findMainChatListNode(root, screenW, screenH) ?: return emptyList()
        val density = resources.displayMetrics.density
        val minH = (48 * density).toInt()
        val maxH = (150 * density).toInt()
        val items = mutableListOf<ChatRowItem>()

        for (i in 0 until listNode.childCount) {
            val child = listNode.getChild(i) ?: continue
            if (!child.isVisibleToUser || !child.isClickable) continue
            val r = Rect()
            child.getBoundsInScreen(r)
            if (r.width() < screenW * 0.65f || r.height() < minH || r.height() > maxH) continue
            if (r.bottom < screenH * 0.10f || r.top > screenH * 0.90f) continue

            val texts = mutableListOf<Pair<Rect, String>>()
            walk(child, 0) { n ->
                if (n.isVisibleToUser && n.className?.toString()?.contains("TextView") == true) {
                    val t = n.text?.toString()?.trim() ?: ""
                    if (t.isNotEmpty()) {
                        val tr = Rect()
                        n.getBoundsInScreen(tr)
                        texts.add(tr to t)
                    }
                }
            }
            if (texts.isEmpty()) continue
            val sorted = texts.sortedWith(compareBy({ it.first.top }, { it.first.left }))
            val title = sorted.first().second
            if (title.length < 2) continue
            val date = sorted.firstOrNull { it.first.left > screenW * 0.65f }?.second ?: ""
            val snippet = sorted.getOrNull(1)?.second ?: ""
            val key = "${ProductMatcher.normalizeText(title)}|${ProductMatcher.normalizeText(date)}"
            items.add(ChatRowItem(key, title, snippet, date, child))
        }
        return items
    }

    private fun readOpenChatTitle(root: AccessibilityNodeInfo, screenH: Int): String {
        val byId = findFirstByViewIdSuffix(root, ":id/conversation_contact_name")
        val text = byId?.text?.toString()?.trim() ?: ""
        if (text.isNotEmpty()) return text

        val topTexts = collectTextInRegion(root, 0, (screenH * 0.13f).toInt())
        return topTexts.firstOrNull { it.length >= 2 } ?: ""
    }

    private fun findMessageBubbles(
        root: AccessibilityNodeInfo,
        screenW: Int,
        screenH: Int
    ): List<MessageBubbleItem> {
        val msgNodes = mutableListOf<AccessibilityNodeInfo>()
        walk(root, 0) { node ->
            if (!node.isVisibleToUser) return@walk
            val id = node.viewIdResourceName ?: ""
            if (id.endsWith(":id/message_text") || id.endsWith(":id/caption")) {
                msgNodes.add(node)
            }
        }

        val items = mutableListOf<MessageBubbleItem>()
        if (msgNodes.isNotEmpty()) {
            for (n in msgNodes) {
                val txt = n.text?.toString()?.trim() ?: continue
                if (ProductMatcher.isIgnorableChatMessage(txt)) continue
                val r = Rect()
                n.getBoundsInScreen(r)
                if (r.top < screenH * 0.08f || r.bottom > screenH * 0.89f) continue
                val isOut = detectIsOutgoingBubble(n, screenW, screenH)
                items.add(MessageBubbleItem(txt, n, r, isOut))
            }
        } else {
            val listNode = findMainChatListNode(root, screenW, screenH) ?: root
            walk(listNode, 0) { n ->
                if (!n.isVisibleToUser) return@walk
                if (n.className?.toString()?.contains("TextView") != true) return@walk
                val txt = n.text?.toString()?.trim() ?: return@walk
                if (ProductMatcher.isIgnorableChatMessage(txt)) return@walk
                val r = Rect()
                n.getBoundsInScreen(r)
                if (r.top < screenH * 0.11f || r.bottom > screenH * 0.87f) return@walk
                if (r.width() < 24 || r.height() < 18) return@walk
                val isOut = detectIsOutgoingBubble(n, screenW, screenH)
                items.add(MessageBubbleItem(txt, n, r, isOut))
            }
        }

        return items.sortedBy { it.bounds.bottom }
    }

    private fun detectIsOutgoingBubble(
        msgNode: AccessibilityNodeInfo,
        screenW: Int,
        screenH: Int
    ): Boolean {
        var cur: AccessibilityNodeInfo? = msgNode
        var depth = 0
        while (cur != null && depth < 4) {
            val r = Rect()
            cur.getBoundsInScreen(r)
            if (r.height() < screenH * 0.65f && r.width() < screenW * 0.96f) {
                val statusTick = findFirstByViewIdSuffix(cur, ":id/status")
                if (statusTick != null) return true
                if (r.left > screenW * 0.18f && r.right > screenW * 0.91f) return true
            }
            cur = cur.parent
            depth++
        }
        return false
    }

    private fun findForwardIconButton(root: AccessibilityNodeInfo, screenH: Int): AccessibilityNodeInfo? {
        val byId = findFirstByViewIdSuffix(root, ":id/menuitem_forward")
        if (byId != null && byId.isVisibleToUser) return byId

        val candidates = mutableListOf<AccessibilityNodeInfo>()
        walk(root, 0) { node ->
            if (!node.isVisibleToUser) return@walk
            val r = Rect()
            node.getBoundsInScreen(r)
            if (r.bottom > screenH * 0.25f) return@walk
            val desc = (node.contentDescription ?: node.text ?: "").toString().lowercase()
            if (desc.contains("teruskan") || desc.contains("forward")) {
                candidates.add(node)
            }
        }
        return candidates.firstOrNull()
    }

    private fun findForwardSearchIcon(root: AccessibilityNodeInfo, screenH: Int): AccessibilityNodeInfo? {
        val byId = findFirstByViewIdSuffix(root, ":id/menuitem_search")
        if (byId != null && byId.isVisibleToUser) return byId

        val candidates = mutableListOf<AccessibilityNodeInfo>()
        walk(root, 0) { node ->
            if (!node.isVisibleToUser) return@walk
            val r = Rect()
            node.getBoundsInScreen(r)
            if (r.bottom > screenH * 0.22f) return@walk
            val desc = (node.contentDescription ?: node.text ?: "").toString().lowercase()
            if (desc.contains("cari") || desc.contains("search")) {
                candidates.add(node)
            }
        }
        return candidates.firstOrNull()
    }

    private fun findSearchEditText(root: AccessibilityNodeInfo, screenH: Int): AccessibilityNodeInfo? {
        val byId = findFirstByViewIdSuffix(root, ":id/search_src_text")
        if (byId != null && byId.isVisibleToUser) return byId

        var found: AccessibilityNodeInfo? = null
        walk(root, 0) { node ->
            if (found != null || !node.isVisibleToUser) return@walk
            if (node.className?.toString()?.contains("EditText") == true) {
                val r = Rect()
                node.getBoundsInScreen(r)
                if (r.bottom < screenH * 0.35f) {
                    found = node
                }
            }
        }
        return found
    }

    private fun findForwardTargetRow(
        root: AccessibilityNodeInfo,
        targetName: String,
        screenH: Int
    ): AccessibilityNodeInfo? {
        val normTarget = ProductMatcher.normalizeText(targetName)
        if (normTarget.isEmpty()) return null

        val searchBox = findSearchEditText(root, screenH)
        val searchBottom = if (searchBox != null) {
            val sr = Rect()
            searchBox.getBoundsInScreen(sr)
            sr.bottom + 8
        } else {
            (screenH * 0.16f).toInt()
        }

        val exactMatches = mutableListOf<AccessibilityNodeInfo>()
        val prefixMatches = mutableListOf<AccessibilityNodeInfo>()
        val containsMatches = mutableListOf<AccessibilityNodeInfo>()

        walk(root, 0) { node ->
            if (!node.isVisibleToUser) return@walk
            if (node.className?.toString()?.contains("TextView") != true) return@walk
            val txt = node.text?.toString()?.trim() ?: return@walk
            if (txt.isEmpty()) return@walk
            val r = Rect()
            node.getBoundsInScreen(r)
            if (r.top < searchBottom || r.bottom > screenH * 0.88f) return@walk

            val desc = node.contentDescription?.toString()?.lowercase() ?: ""
            if (desc.contains("hapus") || desc.contains("remove")) return@walk

            val normTxt = ProductMatcher.normalizeText(txt)
            val clickable = findClickableAncestor(node, 4) ?: node
            when {
                normTxt == normTarget -> exactMatches.add(clickable)
                normTxt.startsWith(normTarget) -> prefixMatches.add(clickable)
                normTxt.contains(normTarget) -> containsMatches.add(clickable)
            }
        }

        return exactMatches.firstOrNull()
            ?: prefixMatches.firstOrNull()
            ?: containsMatches.firstOrNull()
    }

    private fun findForwardSendButton(
        root: AccessibilityNodeInfo,
        screenW: Int,
        screenH: Int
    ): AccessibilityNodeInfo? {
        val byId = findFirstByViewIdSuffix(root, ":id/send")
        if (byId != null && byId.isVisibleToUser) return byId

        val candidates = mutableListOf<AccessibilityNodeInfo>()
        walk(root, 0) { node ->
            if (!node.isVisibleToUser) return@walk
            val r = Rect()
            node.getBoundsInScreen(r)
            if (r.bottom < screenH * 0.72f || r.left < screenW * 0.55f) return@walk
            val desc = (node.contentDescription ?: node.text ?: "").toString().lowercase()
            if (desc.contains("kirim") || desc.contains("send")) {
                candidates.add(node)
            }
        }
        return candidates.firstOrNull()
    }

    private fun clickChatsTab(root: AccessibilityNodeInfo, screenH: Int): Boolean {
        val candidates = mutableListOf<AccessibilityNodeInfo>()
        walk(root, 0) { node ->
            if (!node.isVisibleToUser) return@walk
            val r = Rect()
            node.getBoundsInScreen(r)
            if (r.top < screenH * 0.82f) return@walk
            val txt = (node.text ?: node.contentDescription ?: "").toString().trim().lowercase()
            if (txt == "chat" || txt == "chats" || txt == "obrolan") {
                candidates.add(findClickableAncestor(node, 3) ?: node)
            }
        }
        val tab = candidates.firstOrNull() ?: return false
        return performClickOrGesture(tab)
    }

    // -------------------------------------------------------------------------
    // Generic Helpers & Gestures
    // -------------------------------------------------------------------------
    private fun findBottomEditText(root: AccessibilityNodeInfo, screenH: Int): AccessibilityNodeInfo? {
        var found: AccessibilityNodeInfo? = null
        walk(root, 0) { node ->
            if (found != null || !node.isVisibleToUser) return@walk
            if (node.className?.toString()?.contains("EditText") == true) {
                val r = Rect()
                node.getBoundsInScreen(r)
                if (r.bottom > screenH * 0.70f) found = node
            }
        }
        return found
    }

    private fun findFirstByViewIdSuffix(root: AccessibilityNodeInfo, suffix: String): AccessibilityNodeInfo? {
        var found: AccessibilityNodeInfo? = null
        walk(root, 0) { node ->
            if (found != null) return@walk
            val id = node.viewIdResourceName ?: ""
            if (id.endsWith(suffix)) {
                found = node
            }
        }
        return found
    }

    private fun findAllByViewIdSuffix(root: AccessibilityNodeInfo, suffix: String): List<AccessibilityNodeInfo> {
        val list = mutableListOf<AccessibilityNodeInfo>()
        walk(root, 0) { node ->
            val id = node.viewIdResourceName ?: ""
            if (id.endsWith(suffix)) list.add(node)
        }
        return list
    }

    private fun findClickableAncestor(node: AccessibilityNodeInfo, maxUp: Int): AccessibilityNodeInfo? {
        var cur: AccessibilityNodeInfo? = node
        var depth = 0
        while (cur != null && depth <= maxUp) {
            if (cur.isClickable) return cur
            cur = cur.parent
            depth++
        }
        return null
    }

    private fun collectTextInRegion(root: AccessibilityNodeInfo, minY: Int, maxY: Int): List<String> {
        val out = mutableListOf<String>()
        walk(root, 0) { node ->
            if (!node.isVisibleToUser) return@walk
            val r = Rect()
            node.getBoundsInScreen(r)
            if (r.top >= minY && r.bottom <= maxY) {
                val t = node.text?.toString()?.trim() ?: ""
                if (t.isNotEmpty()) out.add(t)
            }
        }
        return out
    }

    private fun walk(node: AccessibilityNodeInfo?, depth: Int, action: (AccessibilityNodeInfo) -> Unit) {
        if (node == null || depth > 28) return
        action(node)
        val count = node.childCount
        for (i in 0 until count) {
            val child = node.getChild(i)
            if (child != null) walk(child, depth + 1, action)
        }
    }

    private fun performClickOrGesture(node: AccessibilityNodeInfo): Boolean {
        val clickable = findClickableAncestor(node, 3) ?: node
        if (clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true

        val r = Rect()
        node.getBoundsInScreen(r)
        if (r.isEmpty) return false
        return dispatchTap(r.exactCenterX(), r.exactCenterY(), 70L)
    }

    private fun performLongClickMessageBubble(bubble: MessageBubbleItem): Boolean {
        val target = findClickableAncestor(bubble.node, 3)
        if (target != null && target.isLongClickable) {
            if (target.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK)) return true
        }
        if (bubble.node.isLongClickable) {
            if (bubble.node.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK)) return true
        }
        val r = bubble.bounds
        if (r.isEmpty) return false
        val tapX = (r.left + (r.width() * 0.22f)).coerceIn(r.left + 8f, r.right - 8f)
        val tapY = (r.top + 22f).coerceIn(r.top + 8f, r.bottom - 8f)
        return dispatchTap(tapX, tapY, 680L)
    }

    private fun performScrollDown(listNode: AccessibilityNodeInfo, screenW: Int, screenH: Int): Boolean {
        if (listNode.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) return true
        val r = Rect()
        listNode.getBoundsInScreen(r)
        val cx = if (r.isEmpty) screenW * 0.5f else r.exactCenterX()
        val y1 = if (r.isEmpty) screenH * 0.78f else r.bottom - r.height() * 0.18f
        val y2 = if (r.isEmpty) screenH * 0.28f else r.top + r.height() * 0.20f
        return dispatchSwipe(cx, y1, cx, y2, 440L)
    }

    private fun dispatchTap(x: Float, y: Float, durationMs: Long): Boolean {
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return dispatchGesture(gesture, null, null)
    }

    private fun dispatchSwipe(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        durationMs: Long
    ): Boolean {
        val path = Path().apply {
            moveTo(startX, startY)
            lineTo(endX, endY)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return dispatchGesture(gesture, null, null)
    }
}
