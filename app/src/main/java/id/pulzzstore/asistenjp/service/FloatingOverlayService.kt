package id.pulzzstore.asistenjp.service

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import id.pulzzstore.asistenjp.MainActivity
import id.pulzzstore.asistenjp.R
import id.pulzzstore.asistenjp.core.Prefs
import id.pulzzstore.asistenjp.core.ServiceState

class FloatingOverlayService : Service() {

    companion object {
        const val CHANNEL_ID = "asistenjp_overlay_channel"
        const val NOTIF_ID = 3001
        const val ACTION_STOP = "id.pulzzstore.asistenjp.ACTION_STOP_OVERLAY"
    }

    private lateinit var prefs: Prefs
    private var windowManager: WindowManager? = null
    private var overlayView: View? = null
    private var params: WindowManager.LayoutParams? = null
    private val uiHandler = Handler(Looper.getMainLooper())

    private val stateListener: () -> Unit = {
        uiHandler.post { updateOverlayUi() }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        createNotificationChannel()
        startForegroundSafely()
        showOverlay()
        ServiceState.isOverlayVisible = true
        ServiceState.addListener(stateListener)
        ServiceState.notifyChanged()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        updateOverlayUi()
        return START_STICKY
    }

    override fun onDestroy() {
        ServiceState.removeListener(stateListener)
        ServiceState.isOverlayVisible = false
        overlayView?.let {
            runCatching { windowManager?.removeView(it) }
        }
        overlayView = null
        ServiceState.notifyChanged()
        super.onDestroy()
    }

    private fun startForegroundSafely() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceCompat.startForeground(
                this,
                NOTIF_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notif_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notif_channel_desc)
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm?.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, FloatingOverlayService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_jp)
            .setContentTitle(getString(R.string.notif_title))
            .setContentText(getString(R.string.notif_text_ready))
            .setContentIntent(openPending)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(0, getString(R.string.notif_action_stop), stopPending)
            .build()
    }

    @SuppressLint("InflateParams", "ClickableViewAccessibility")
    private fun showOverlay() {
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        val inflater = LayoutInflater.from(this)
        val view = inflater.inflate(R.layout.layout_floating_overlay, null)
        overlayView = view

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE
            },
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 24
            y = 220
        }
        params = lp

        var initX = 0
        var initY = 0
        var initTouchX = 0f
        var initTouchY = 0f

        view.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initX = lp.x
                    initY = lp.y
                    initTouchX = event.rawX
                    initTouchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    lp.x = initX + (event.rawX - initTouchX).toInt()
                    lp.y = initY + (event.rawY - initTouchY).toInt()
                    runCatching { windowManager?.updateViewLayout(view, lp) }
                    true
                }
                else -> false
            }
        }

        view.findViewById<TextView>(R.id.btnOverlayToggle).setOnClickListener {
            prefs.isRunning = !prefs.isRunning
            if (prefs.isRunning) {
                ServiceState.sessionStartedAtMs = System.currentTimeMillis()
                ServiceState.isResting = false
                prefs.appendLog("Dimulai dari overlay (${if (prefs.simulationMode) "Simulasi" else "Aktif"}).")
            } else {
                prefs.appendLog("Dijeda dari overlay.")
            }
            JpAccessibilityService.instance?.resetSession()
            ServiceState.notifyChanged()
        }

        view.findViewById<TextView>(R.id.btnOverlayClose).setOnClickListener {
            stopSelf()
        }

        runCatching { windowManager?.addView(view, lp) }
        updateOverlayUi()
    }

    private fun updateOverlayUi() {
        val view = overlayView ?: return
        val dot = view.findViewById<View>(R.id.overlayDot)
        val title = view.findViewById<TextView>(R.id.tvOverlayTitle)
        val count = view.findViewById<TextView>(R.id.tvOverlayCount)
        val toggle = view.findViewById<TextView>(R.id.btnOverlayToggle)

        val running = prefs.isRunning
        val resting = ServiceState.isResting

        when {
            !running -> {
                dot.setBackgroundResource(R.drawable.bg_dot_slate)
                title.text = "JP · Siaga"
                toggle.text = "Mulai"
            }
            resting -> {
                dot.setBackgroundResource(R.drawable.bg_dot_amber)
                title.text = "JP · Istirahat"
                toggle.text = "Jeda"
            }
            prefs.simulationMode -> {
                dot.setBackgroundResource(R.drawable.bg_dot_amber)
                title.text = "JP · Simulasi"
                toggle.text = "Jeda"
            }
            else -> {
                dot.setBackgroundResource(R.drawable.bg_dot_emerald)
                title.text = "JP · Aktif"
                toggle.text = "Jeda"
            }
        }
        count.text = "${prefs.getTodayCount()}/${prefs.maxDailyActions}"
    }
}
