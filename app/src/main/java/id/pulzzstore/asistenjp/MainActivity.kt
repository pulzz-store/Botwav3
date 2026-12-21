package id.pulzzstore.asistenjp

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var tvStatusBadge: TextView
    private lateinit var tvStatusDetail: TextView
    private lateinit var tvStatChecked: TextView
    private lateinit var tvStatMatched: TextView
    private lateinit var tvStatForwarded: TextView
    private lateinit var tvStatCycle: TextView
    private lateinit var tvPermStatus: TextView
    private lateinit var tvLog: TextView

    private lateinit var btnAccessibility: Button
    private lateinit var btnOverlayPerm: Button
    private lateinit var btnToggleRun: Button
    private lateinit var btnOpenWa: Button
    private lateinit var btnAddRule: Button
    private lateinit var btnSave: Button
    private lateinit var btnResetHistory: Button
    private lateinit var btnCopyLog: Button
    private lateinit var btnClearLog: Button

    private lateinit var swShowOverlay: Switch
    private lateinit var swDryRun: Switch
    private lateinit var swAutoLoop: Switch
    private lateinit var swSkipOwn: Switch
    private lateinit var swForwardOnce: Switch
    private lateinit var swResetEachCycle: Switch
    private lateinit var swSupportBusiness: Switch

    private lateinit var etTargets: EditText
    private lateinit var etBlacklist: EditText
    private lateinit var etDelayMin: EditText
    private lateinit var etDelayMax: EditText
    private lateinit var etRunWindow: EditText
    private lateinit var etRestMinutes: EditText
    private lateinit var etCycleRest: EditText
    private lateinit var etLastMessages: EditText

    private lateinit var llRulesContainer: LinearLayout

    private var workingRules: MutableList<JpRule> = mutableListOf()

    private val snapshotListener: (RuntimeSnapshot) -> Unit = { snap ->
        runOnUiThread {
            if (!isFinishing && !isDestroyed) renderSnapshot(snap)
        }
    }

    private val logListener: () -> Unit = {
        runOnUiThread {
            if (!isFinishing && !isDestroyed) tvLog.text = ActionLog.dump()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        bindViews()
        loadConfigIntoUi()
        wireEvents()
    }

    override fun onResume() {
        super.onResume()
        updatePermissionStatus()
        BotAccessibilityService.addSnapshotListener(snapshotListener)
        ActionLog.addListener(logListener)
        tvLog.text = ActionLog.dump()
        BotAccessibilityService.instance?.refreshConfigAndOverlay()
    }

    override fun onPause() {
        BotAccessibilityService.removeSnapshotListener(snapshotListener)
        ActionLog.removeListener(logListener)
        super.onPause()
    }

    private fun bindViews() {
        tvStatusBadge = findViewById(R.id.tvStatusBadge)
        tvStatusDetail = findViewById(R.id.tvStatusDetail)
        tvStatChecked = findViewById(R.id.tvStatChecked)
        tvStatMatched = findViewById(R.id.tvStatMatched)
        tvStatForwarded = findViewById(R.id.tvStatForwarded)
        tvStatCycle = findViewById(R.id.tvStatCycle)
        tvPermStatus = findViewById(R.id.tvPermStatus)
        tvLog = findViewById(R.id.tvLog)

        btnAccessibility = findViewById(R.id.btnAccessibility)
        btnOverlayPerm = findViewById(R.id.btnOverlayPerm)
        btnToggleRun = findViewById(R.id.btnToggleRun)
        btnOpenWa = findViewById(R.id.btnOpenWa)
        btnAddRule = findViewById(R.id.btnAddRule)
        btnSave = findViewById(R.id.btnSave)
        btnResetHistory = findViewById(R.id.btnResetHistory)
        btnCopyLog = findViewById(R.id.btnCopyLog)
        btnClearLog = findViewById(R.id.btnClearLog)

        swShowOverlay = findViewById(R.id.swShowOverlay)
        swDryRun = findViewById(R.id.swDryRun)
        swAutoLoop = findViewById(R.id.swAutoLoop)
        swSkipOwn = findViewById(R.id.swSkipOwn)
        swForwardOnce = findViewById(R.id.swForwardOnce)
        swResetEachCycle = findViewById(R.id.swResetEachCycle)
        swSupportBusiness = findViewById(R.id.swSupportBusiness)

        etTargets = findViewById(R.id.etTargets)
        etBlacklist = findViewById(R.id.etBlacklist)
        etDelayMin = findViewById(R.id.etDelayMin)
        etDelayMax = findViewById(R.id.etDelayMax)
        etRunWindow = findViewById(R.id.etRunWindow)
        etRestMinutes = findViewById(R.id.etRestMinutes)
        etCycleRest = findViewById(R.id.etCycleRest)
        etLastMessages = findViewById(R.id.etLastMessages)

        llRulesContainer = findViewById(R.id.llRulesContainer)
    }

    private fun loadConfigIntoUi() {
        val cfg = ConfigStore.load(this)
        workingRules = cfg.rules.toMutableList()
        etTargets.setText(cfg.targets.joinToString("\n"))
        etBlacklist.setText(cfg.blacklist.joinToString("\n"))
        etDelayMin.setText(cfg.delayMinSec.toString())
        etDelayMax.setText(cfg.delayMaxSec.toString())
        etRunWindow.setText(cfg.runWindowMinutes.toString())
        etRestMinutes.setText(cfg.restMinutes.toString())
        etCycleRest.setText(cfg.cycleRestSeconds.toString())
        etLastMessages.setText(cfg.lastMessagesToCheck.toString())

        swShowOverlay.isChecked = cfg.showOverlay
        swDryRun.isChecked = cfg.dryRun
        swAutoLoop.isChecked = cfg.autoLoop
        swSkipOwn.isChecked = cfg.skipOwnMessages
        swForwardOnce.isChecked = cfg.forwardOncePerMessage
        swResetEachCycle.isChecked = cfg.resetForwardedEachCycle
        swSupportBusiness.isChecked = cfg.supportBusinessWa

        renderRulesList()
    }

    private fun buildConfigFromUi(): BotConfig {
        val dMin = (etDelayMin.text.toString().toIntOrNull() ?: 8).coerceIn(3, 120)
        val dMax = (etDelayMax.text.toString().toIntOrNull() ?: 13).coerceIn(dMin, 180)
        return BotConfig(
            targets = ConfigStore.parseLines(etTargets.text.toString()),
            blacklist = ConfigStore.parseLines(etBlacklist.text.toString()),
            rules = workingRules.toList(),
            delayMinSec = dMin,
            delayMaxSec = dMax,
            runWindowMinutes = (etRunWindow.text.toString().toIntOrNull() ?: 10).coerceIn(1, 180),
            restMinutes = (etRestMinutes.text.toString().toIntOrNull() ?: 3).coerceIn(1, 60),
            cycleRestSeconds = (etCycleRest.text.toString().toIntOrNull() ?: 60).coerceIn(10, 3600),
            lastMessagesToCheck = (etLastMessages.text.toString().toIntOrNull() ?: 3).coerceIn(1, 10),
            autoLoop = swAutoLoop.isChecked,
            dryRun = swDryRun.isChecked,
            showOverlay = swShowOverlay.isChecked,
            skipOwnMessages = swSkipOwn.isChecked,
            forwardOncePerMessage = swForwardOnce.isChecked,
            resetForwardedEachCycle = swResetEachCycle.isChecked,
            supportBusinessWa = swSupportBusiness.isChecked
        )
    }

    private fun saveConfig(showToast: Boolean): BotConfig {
        val cfg = buildConfigFromUi()
        ConfigStore.save(this, cfg)
        BotAccessibilityService.instance?.refreshConfigAndOverlay()
        if (showToast) toast("Pengaturan tersimpan.")
        return cfg
    }

    private fun wireEvents() {
        btnAccessibility.setOnClickListener {
            try {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                toast("Cari & aktifkan 'Asisten JP' di menu Layanan yang diunduh.")
            } catch (_: Exception) {
                toast("Buka Pengaturan > Aksesibilitas secara manual.")
            }
        }

        btnOverlayPerm.setOnClickListener {
            try {
                val intent = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
                startActivity(intent)
            } catch (_: Exception) {
                toast("Izinkan 'Tampilkan di atas aplikasi lain' di info aplikasi.")
            }
        }

        btnOpenWa.setOnClickListener { openWhatsApp() }

        btnToggleRun.setOnClickListener {
            val svc = BotAccessibilityService.instance
            if (svc == null) {
                toast("Aktifkan Aksesibilitas Asisten JP dulu.")
                return@setOnClickListener
            }
            if (BotAccessibilityService.currentSnapshot().running) {
                svc.stopBot("Dihentikan dari aplikasi")
            } else {
                val cfg = saveConfig(showToast = false)
                if (!cfg.dryRun && cfg.targets.isEmpty()) {
                    toast("Isi minimal 1 tujuan Teruskan (JP) atau aktifkan Mode Simulasi.")
                    return@setOnClickListener
                }
                if (cfg.rules.none { it.enabled }) {
                    toast("Aktifkan minimal 1 aturan kunci konten.")
                    return@setOnClickListener
                }
                svc.startBot()
                openWhatsApp()
            }
        }

        btnAddRule.setOnClickListener { showRuleDialog(null) }
        btnSave.setOnClickListener { saveConfig(showToast = true) }

        btnResetHistory.setOnClickListener {
            ConfigStore.clearSentHashes(this)
            BotAccessibilityService.instance?.reloadSentHashes()
            ActionLog.add("Riwayat pesan terkirim dihapus manual.")
            toast("Riwayat terkirim dibersihkan.")
        }

        btnCopyLog.setOnClickListener {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("AsistenJP Log", ActionLog.dump()))
            toast("Log disalin.")
        }

        btnClearLog.setOnClickListener {
            ActionLog.clear()
            tvLog.text = ActionLog.dump()
        }

        swShowOverlay.setOnCheckedChangeListener { _, _ -> saveConfig(showToast = false) }
    }

    private fun renderRulesList() {
        llRulesContainer.removeAllViews()
        val density = resources.displayMetrics.density

        if (workingRules.isEmpty()) {
            val emptyTv = TextView(this).apply {
                text = "Belum ada aturan. Klik + Tambah untuk membuat aturan kunci konten."
                setTextColor(ContextCompat.getColor(context, R.color.text_muted))
                textSize = 12f
                setPadding(0, (6 * density).toInt(), 0, (4 * density).toInt())
            }
            llRulesContainer.addView(emptyTv)
            return
        }

        workingRules.forEachIndexed { idx, rule ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = ContextCompat.getDrawable(context, R.drawable.bg_input)
                val p = (10 * density).toInt()
                setPadding(p, p, p, p)
            }
            val cardLp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                if (idx > 0) topMargin = (8 * density).toInt()
            }

            val topRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            val sw = Switch(this).apply {
                text = rule.name
                isChecked = rule.enabled
                setTextColor(ContextCompat.getColor(context, R.color.text_primary))
                textSize = 13f
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                setOnCheckedChangeListener { _, checked ->
                    workingRules[idx] = rule.copy(enabled = checked)
                    saveConfig(showToast = false)
                }
            }
            topRow.addView(sw)

            val keysTv = TextView(this).apply {
                text = "Min ${rule.requiredCount} cocok • Kunci: ${rule.contentKeys.joinToString(", ")}"
                setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
                textSize = 11.5f
                setPadding(0, (3 * density).toInt(), 0, (6 * density).toInt())
            }

            val actionRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            val editBtn = Button(this).apply {
                text = "Ubah"
                isAllCaps = false
                textSize = 11f
                background = ContextCompat.getDrawable(context, R.drawable.bg_btn_secondary)
                setTextColor(ContextCompat.getColor(context, R.color.text_primary))
                layoutParams = LinearLayout.LayoutParams(0, (36 * density).toInt(), 1f).apply {
                    marginEnd = (6 * density).toInt()
                }
                setOnClickListener { showRuleDialog(idx) }
            }
            val delBtn = Button(this).apply {
                text = "Hapus"
                isAllCaps = false
                textSize = 11f
                background = ContextCompat.getDrawable(context, R.drawable.bg_btn_secondary)
                setTextColor(ContextCompat.getColor(context, R.color.accent_danger))
                layoutParams = LinearLayout.LayoutParams(0, (36 * density).toInt(), 1f)
                setOnClickListener {
                    workingRules.removeAt(idx)
                    saveConfig(showToast = false)
                    renderRulesList()
                }
            }

            actionRow.addView(editBtn)
            actionRow.addView(delBtn)

            card.addView(topRow)
            card.addView(keysTv)
            card.addView(actionRow)
            llRulesContainer.addView(card, cardLp)
        }
    }

    private fun showRuleDialog(editIndex: Int?) {
        val existing = if (editIndex != null) workingRules[editIndex] else null
        val density = resources.displayMetrics.density
        val pad = (16 * density).toInt()

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
        }

        val etName = EditText(this).apply {
            hint = "Nama aturan (misal: Stok FF / Jasun)"
            setText(existing?.name ?: "")
            setSingleLine()
        }
        val etKeys = EditText(this).apply {
            hint = "Kata kunci pisah koma (mis: ff, akun, spek, -sold)"
            setText(existing?.contentKeys?.joinToString(", ") ?: "")
            minLines = 2
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
        val etMin = EditText(this).apply {
            hint = "Minimal kunci cocok (contoh: 2)"
            setText((existing?.requiredCount ?: 2).toString())
            inputType = InputType.TYPE_CLASS_NUMBER
        }

        box.addView(etName)
        box.addView(etKeys)
        box.addView(etMin)

        AlertDialog.Builder(this)
            .setTitle(if (existing == null) "Tambah Aturan JP" else "Ubah Aturan JP")
            .setView(box)
            .setPositiveButton("Simpan") { _, _ ->
                val name = etName.text.toString().trim().ifEmpty { "Aturan Baru" }
                val keys = ProductMatcher.parseKeyInput(etKeys.text.toString())
                val minReq = (etMin.text.toString().toIntOrNull() ?: 1).coerceAtLeast(1)
                if (keys.isEmpty()) {
                    toast("Kata kunci tidak boleh kosong.")
                    return@setPositiveButton
                }
                val newRule = (existing ?: JpRule(name = name, contentKeys = keys)).copy(
                    name = name,
                    contentKeys = keys,
                    requiredCount = minReq
                )
                if (editIndex != null) {
                    workingRules[editIndex] = newRule
                } else {
                    workingRules.add(newRule)
                }
                saveConfig(showToast = false)
                renderRulesList()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun renderSnapshot(snap: RuntimeSnapshot) {
        tvStatusBadge.text = snap.badgeText
        tvStatusDetail.text = snap.detailText
        tvStatChecked.text = snap.checkedCount.toString()
        tvStatMatched.text = snap.matchedCount.toString()
        tvStatForwarded.text = snap.forwardedCount.toString()
        tvStatCycle.text = snap.cycleCount.toString()

        if (snap.running) {
            btnToggleRun.text = "STOP OTOMATIS"
            btnToggleRun.background = ContextCompat.getDrawable(this, R.drawable.bg_btn_danger)
        } else {
            btnToggleRun.text = "MULAI OTOMATIS"
            btnToggleRun.background = ContextCompat.getDrawable(this, R.drawable.bg_btn_primary)
        }
        updatePermissionStatus()
    }

    private fun updatePermissionStatus() {
        val accOn = BotAccessibilityService.instance != null
        val ovOn = Settings.canDrawOverlays(this)
        val accLabel = if (accOn) "AKTIF" else "NONAKTIF"
        val ovLabel = if (ovOn) "AKTIF" else "NONAKTIF"
        tvPermStatus.text = "Aksesibilitas: $accLabel • Overlay: $ovLabel"
    }

    private fun openWhatsApp() {
        val cfg = ConfigStore.load(this)
        val candidates = if (cfg.supportBusinessWa) {
            listOf("com.whatsapp", "com.whatsapp.w4b")
        } else {
            listOf("com.whatsapp")
        }
        for (pkg in candidates) {
            val intent = packageManager.getLaunchIntentForPackage(pkg)
            if (intent != null) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(intent)
                return
            }
        }
        toast("WhatsApp tidak ditemukan di perangkat ini.")
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }
}
