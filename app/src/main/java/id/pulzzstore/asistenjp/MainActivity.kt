package id.pulzzstore.asistenjp

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.TextUtils
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import id.pulzzstore.asistenjp.core.Prefs
import id.pulzzstore.asistenjp.core.ProductMatcher
import id.pulzzstore.asistenjp.core.ServiceState
import id.pulzzstore.asistenjp.service.FloatingOverlayService
import id.pulzzstore.asistenjp.service.JpAccessibilityService

class MainActivity : AppCompatActivity() {

    private lateinit var prefs: Prefs

    private lateinit var badgeAccessibility: TextView
    private lateinit var badgeOverlay: TextView
    private lateinit var badgeNotif: TextView
    private lateinit var tvLiveStatus: TextView
    private lateinit var cbSimulationMode: CheckBox
    private lateinit var btnToggleRun: Button
    private lateinit var btnToggleOverlay: Button

    private lateinit var etSampleMessage: EditText
    private lateinit var tvMatchResult: TextView

    private lateinit var etCycleSec: EditText
    private lateinit var etMaxDaily: EditText
    private lateinit var etMinDelay: EditText
    private lateinit var etMaxDelay: EditText
    private lateinit var etRestInterval: EditText
    private lateinit var etRestDuration: EditText
    private lateinit var etTargetAdmins: EditText
    private lateinit var etProductKeywords: EditText
    private lateinit var etBlockedKeywords: EditText
    private lateinit var tvLogs: TextView

    private val stateListener: () -> Unit = {
        runOnUiThread { refreshUi() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        prefs = Prefs(this)

        bindViews()
        loadSettingsIntoFields()
        setupActions()
        refreshUi()
    }

    override fun onResume() {
        super.onResume()
        ServiceState.addListener(stateListener)
        refreshUi()
    }

    override fun onPause() {
        ServiceState.removeListener(stateListener)
        super.onPause()
    }

    private fun bindViews() {
        badgeAccessibility = findViewById(R.id.badgeAccessibility)
        badgeOverlay = findViewById(R.id.badgeOverlay)
        badgeNotif = findViewById(R.id.badgeNotif)
        tvLiveStatus = findViewById(R.id.tvLiveStatus)
        cbSimulationMode = findViewById(R.id.cbSimulationMode)
        btnToggleRun = findViewById(R.id.btnToggleRun)
        btnToggleOverlay = findViewById(R.id.btnToggleOverlay)

        etSampleMessage = findViewById(R.id.etSampleMessage)
        tvMatchResult = findViewById(R.id.tvMatchResult)

        etCycleSec = findViewById(R.id.etCycleSec)
        etMaxDaily = findViewById(R.id.etMaxDaily)
        etMinDelay = findViewById(R.id.etMinDelay)
        etMaxDelay = findViewById(R.id.etMaxDelay)
        etRestInterval = findViewById(R.id.etRestInterval)
        etRestDuration = findViewById(R.id.etRestDuration)
        etTargetAdmins = findViewById(R.id.etTargetAdmins)
        etProductKeywords = findViewById(R.id.etProductKeywords)
        etBlockedKeywords = findViewById(R.id.etBlockedKeywords)
        tvLogs = findViewById(R.id.tvLogs)
    }

    private fun loadSettingsIntoFields() {
        cbSimulationMode.isChecked = prefs.simulationMode
        etCycleSec.setText(prefs.cycleSeconds.toString())
        etMaxDaily.setText(prefs.maxDailyActions.toString())
        etMinDelay.setText(prefs.minDelaySec.toString())
        etMaxDelay.setText(prefs.maxDelaySec.toString())
        etRestInterval.setText(prefs.restIntervalMinutes.toString())
        etRestDuration.setText(prefs.restDurationMinutes.toString())
        etTargetAdmins.setText(prefs.targetAdminsCsv)
        etProductKeywords.setText(prefs.productKeywordsCsv)
        etBlockedKeywords.setText(prefs.blockedKeywordsCsv)
    }

    private fun setupActions() {
        findViewById<Button>(R.id.btnOpenAccessibility).setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        findViewById<Button>(R.id.btnOpenOverlay).setOnClickListener {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
        }

        findViewById<Button>(R.id.btnRequestNotif).setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED
                ) {
                    ActivityCompat.requestPermissions(
                        this,
                        arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                        101
                    )
                }
            }
            refreshUi()
            Toast.makeText(this, "Status izin diperbarui.", Toast.LENGTH_SHORT).show()
        }

        cbSimulationMode.setOnCheckedChangeListener { _, checked ->
            prefs.simulationMode = checked
            prefs.appendLog("Mode diubah ke: ${if (checked) "Simulasi (aman)" else "Aktif"}.")
            refreshUi()
        }

        btnToggleRun.setOnClickListener {
            if (!isAccessibilityEnabled()) {
                Toast.makeText(this, "Aktifkan Izin Aksesibilitas dulu.", Toast.LENGTH_SHORT).show()
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                return@setOnClickListener
            }
            prefs.isRunning = !prefs.isRunning
            if (prefs.isRunning) {
                ServiceState.sessionStartedAtMs = System.currentTimeMillis()
                ServiceState.isResting = false
                prefs.appendLog("Asisten dimulai (${if (prefs.simulationMode) "Simulasi" else "Aktif"}).")
            } else {
                prefs.appendLog("Asisten dijeda.")
            }
            JpAccessibilityService.instance?.resetSession()
            ServiceState.notifyChanged()
            refreshUi()
        }

        btnToggleOverlay.setOnClickListener {
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "Aktifkan izin Tampil di Atas Aplikasi dulu.", Toast.LENGTH_SHORT).show()
                startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")
                    )
                )
                return@setOnClickListener
            }
            val serviceIntent = Intent(this, FloatingOverlayService::class.java)
            if (ServiceState.isOverlayVisible) {
                stopService(serviceIntent)
            } else {
                ContextCompat.startForegroundService(this, serviceIntent)
            }
        }

        findViewById<Button>(R.id.btnResetCounter).setOnClickListener {
            prefs.resetTodayCount()
            prefs.appendLog("Hitungan harian & cache duplikat direset.")
            ServiceState.notifyChanged()
            refreshUi()
        }

        findViewById<Button>(R.id.btnSampleValid).setOnClickListener {
            etSampleMessage.setText(
                "LIST JASUN SERBA 3K PULZZ STORE\nKategori: Suntik Sosmed IG / TikTok\nHarga: Rp 3.000\nBayar via: QRIS / DANA"
            )
            runMatcherTest()
        }

        findViewById<Button>(R.id.btnSampleBlocked).setOnClickListener {
            etSampleMessage.setText(
                "Bang mau tanya akun FF ready? Berapa harga rekber HP second?"
            )
            runMatcherTest()
        }

        findViewById<Button>(R.id.btnTestMatch).setOnClickListener {
            runMatcherTest()
        }

        findViewById<Button>(R.id.btnSaveSettings).setOnClickListener {
            saveSettings()
        }

        findViewById<TextView>(R.id.btnClearLogs).setOnClickListener {
            prefs.clearLogs()
            refreshUi()
        }
    }

    private fun runMatcherTest() {
        val sample = etSampleMessage.text?.toString() ?: ""
        val result = ProductMatcher.evaluate(
            rawText = sample,
            productKeywords = prefs.csvToList(etProductKeywords.text?.toString() ?: prefs.productKeywordsCsv),
            blockedKeywords = prefs.csvToList(etBlockedKeywords.text?.toString() ?: prefs.blockedKeywordsCsv),
            minScore = 2
        )
        val badge = if (result.matched) "COCOK" else "DITOLAK"
        tvMatchResult.text =
            "Hasil: $badge\nAlasan: ${result.reason}\nKunci konten: ${result.contentKey}\nHash: ${result.fingerprint.ifBlank { "-" }}"
    }

    private fun saveSettings() {
        prefs.cycleSeconds = etCycleSec.text.toString().toIntOrNull() ?: 10
        prefs.maxDailyActions = etMaxDaily.text.toString().toIntOrNull() ?: 60
        prefs.minDelaySec = etMinDelay.text.toString().toIntOrNull() ?: 8
        prefs.maxDelaySec = etMaxDelay.text.toString().toIntOrNull() ?: 15
        prefs.restIntervalMinutes = etRestInterval.text.toString().toIntOrNull() ?: 10
        prefs.restDurationMinutes = etRestDuration.text.toString().toIntOrNull() ?: 3
        prefs.targetAdminsCsv = etTargetAdmins.text.toString()
        prefs.productKeywordsCsv = etProductKeywords.text.toString().ifBlank { Prefs.DEFAULT_PRODUCTS }
        prefs.blockedKeywordsCsv = etBlockedKeywords.text.toString().ifBlank { Prefs.DEFAULT_BLOCKED }

        loadSettingsIntoFields()
        prefs.appendLog("Pengaturan disimpan (siklus ${prefs.cycleSeconds}d, jeda ${prefs.minDelaySec}-${prefs.maxDelaySec}d, istirahat ${prefs.restDurationMinutes}m/${prefs.restIntervalMinutes}m).")
        Toast.makeText(this, "Pengaturan disimpan.", Toast.LENGTH_SHORT).show()
        refreshUi()
    }

    private fun refreshUi() {
        val a11yOk = isAccessibilityEnabled()
        val overlayOk = Settings.canDrawOverlays(this)
        val notifOk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

        updateBadge(badgeAccessibility, a11yOk, "AKTIF", "NONAKTIF")
        updateBadge(badgeOverlay, overlayOk, "AKTIF", "NONAKTIF")
        updateBadge(badgeNotif, notifOk, "AKTIF", "BELUM")

        val modeLabel = if (prefs.simulationMode) "Simulasi" else "Aktif"
        tvLiveStatus.text =
            "Status: ${ServiceState.statusText} ($modeLabel)\nHari ini: ${prefs.getTodayCount()}/${prefs.maxDailyActions} · Kunci terakhir: ${ServiceState.lastDetectedKey}"

        btnToggleRun.text = if (prefs.isRunning) "Jeda" else "Mulai"
        btnToggleOverlay.text = if (ServiceState.isOverlayVisible) "Tutup Overlay" else "Buka Overlay"
        tvLogs.text = prefs.getLogsText()
    }

    private fun updateBadge(view: TextView, ok: Boolean, okText: String, failText: String) {
        view.text = if (ok) okText else failText
        view.setBackgroundResource(if (ok) R.drawable.bg_badge_ok else R.drawable.bg_badge_off)
        view.setTextColor(ContextCompat.getColor(this, if (ok) R.color.accent_emerald else R.color.accent_red))
    }

    private fun isAccessibilityEnabled(): Boolean {
        val expected = "$packageName/${JpAccessibilityService::class.java.canonicalName}"
        val enabledServices = Settings.Secure.getString(
            contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        val splitter = TextUtils.SimpleStringSplitter(':')
        splitter.setString(enabledServices)
        while (splitter.hasNext()) {
            if (splitter.next().equals(expected, ignoreCase = true)) {
                return true
            }
        }
        return false
    }
}
