package id.pulzzstore.asistenjp

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import java.util.Locale
import kotlin.math.abs

class OverlayController(
    private val context: Context,
    private val onToggleRun: () -> Unit
) {
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var rootView: LinearLayout? = null
    private var statusText: TextView? = null
    private var actionButton: TextView? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var isShowing = false

    @SuppressLint("ClickableViewAccessibility")
    fun show() {
        if (isShowing) return
        if (!Settings.canDrawOverlays(context)) return

        val density = context.resources.displayMetrics.density
        val padH = (12 * density).toInt()
        val padV = (8 * density).toInt()
        val gap = (10 * density).toInt()

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ContextCompat.getDrawable(context, R.drawable.bg_fab_overlay)
            setPadding(padH, padV, padH, padV)
            elevation = 8 * density
        }

        val tvStatus = TextView(context).apply {
            text = "SIAP"
            setTextColor(ContextCompat.getColor(context, R.color.white))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
        }

        val tvBtn = TextView(context).apply {
            text = "MULAI"
            setTextColor(ContextCompat.getColor(context, R.color.white))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            background = ContextCompat.getDrawable(context, R.drawable.bg_btn_primary)
            setPadding((10 * density).toInt(), (5 * density).toInt(), (10 * density).toInt(), (5 * density).toInt())
            setOnClickListener {
                onToggleRun()
            }
        }

        val statusLp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            marginEnd = gap
        }
        container.addView(tvStatus, statusLp)
        container.addView(tvBtn)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (14 * density).toInt()
            y = (120 * density).toInt()
        }

        var initialX = 0
        var initialY = 0
        var touchX = 0f
        var touchY = 0f
        var moved = false

        tvStatus.setOnTouchListener { _: View, event: MotionEvent ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    if (abs(dx) > 6 || abs(dy) > 6) moved = true
                    params.x = initialX + dx
                    params.y = initialY + dy
                    try {
                        windowManager.updateViewLayout(container, params)
                    } catch (_: Exception) {
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        val intent = Intent(context, MainActivity::class.java).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        }
                        try {
                            context.startActivity(intent)
                        } catch (_: Exception) {
                        }
                    }
                    true
                }
                else -> false
            }
        }

        try {
            windowManager.addView(container, params)
            rootView = container
            statusText = tvStatus
            actionButton = tvBtn
            layoutParams = params
            isShowing = true
        } catch (_: Exception) {
            isShowing = false
        }
    }

    fun hide() {
        val view = rootView ?: return
        try {
            if (isShowing) {
                windowManager.removeView(view)
            }
        } catch (_: Exception) {
        } finally {
            isShowing = false
            rootView = null
            statusText = null
            actionButton = null
            layoutParams = null
        }
    }

    fun update(snapshot: RuntimeSnapshot) {
        val tvS = statusText ?: return
        val tvB = actionButton ?: return
        tvS.post {
            if (snapshot.running) {
                tvS.text = if (snapshot.restRemainingSec > 0) {
                    val m = snapshot.restRemainingSec / 60
                    val s = snapshot.restRemainingSec % 60
                    String.format(Locale.US, "ISTIRAHAT %02d:%02d", m, s)
                } else {
                    "${snapshot.badgeText} • ${snapshot.checkedCount}"
                }
                tvB.text = "STOP"
                tvB.background = ContextCompat.getDrawable(context, R.drawable.bg_btn_danger)
            } else {
                tvS.text = "SIAP • ${snapshot.forwardedCount} JP"
                tvB.text = "MULAI"
                tvB.background = ContextCompat.getDrawable(context, R.drawable.bg_btn_primary)
            }
        }
    }
}
