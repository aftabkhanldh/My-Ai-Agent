package me.rerere.rikkahub.overlay

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import kotlin.math.abs
import kotlin.math.hypot

private const val GOLD = 0xFFE0A526.toInt()
private const val OBSIDIAN = 0xF2101014.toInt()

/** What the overlay needs from the app. Implemented on top of the existing ChatService. */
interface OverlayHost {
    fun statusLine(): String
    fun send(text: String)
    fun sendWithScreenContext(text: String)
    fun startDictation()
    fun toggleLive()
    fun openApp()
}

object OverlayHostProvider {
    @Volatile
    var host: OverlayHost? = null
}

/** Plain Views on purpose: no ComposeView in a service, roughly 2-4 MB instead of a second UI tree. */
private class OrbView(context: Context) : View(context) {
    var active = false
        set(value) {
            if (field == value) return
            field = value
            rebuildShaders(width, height)
            invalidate()
        }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringRect = RectF()
    private var auraShader: RadialGradient? = null
    private var sphereShader: RadialGradient? = null
    private var coreShader: RadialGradient? = null
    private var glintShader: RadialGradient? = null

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuildShaders(w, h)
    }

    private fun rebuildShaders(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        val cx = w / 2f
        val cy = h / 2f
        val bodyR = minOf(w, h) * 0.38f
        auraShader = RadialGradient(
            cx,
            cy,
            minOf(w, h) * 0.50f,
            intArrayOf(
                if (active) 0x99F5BA3D.toInt() else 0x59E0A526,
                0x22E0A526,
                0x00000000,
            ),
            floatArrayOf(0.35f, 0.72f, 1f),
            Shader.TileMode.CLAMP,
        )
        sphereShader = RadialGradient(
            cx - bodyR * 0.32f,
            cy - bodyR * 0.34f,
            bodyR * 1.45f,
            intArrayOf(
                if (active) 0xFFFFE59A.toInt() else 0xFF4A3D22.toInt(),
                if (active) 0xFFC78A1C.toInt() else 0xFF1A1B24.toInt(),
                0xFF0A0C12.toInt(),
            ),
            floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP,
        )
        coreShader = RadialGradient(
            cx,
            cy,
            bodyR * 0.62f,
            intArrayOf(
                if (active) 0xFFFFFFFF.toInt() else 0xCCFFD978.toInt(),
                if (active) 0xB3F5BA3D.toInt() else 0x55E0A526,
                0x00000000,
            ),
            floatArrayOf(0f, 0.42f, 1f),
            Shader.TileMode.CLAMP,
        )
        glintShader = RadialGradient(
            cx - bodyR * 0.34f,
            cy - bodyR * 0.36f,
            bodyR * 0.40f,
            intArrayOf(0xAAFFFFFF.toInt(), 0x00FFFFFF),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP,
        )
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val bodyR = minOf(width, height) * 0.38f

        // Outer soft gold ambient glow
        paint.style = Paint.Style.FILL
        paint.shader = auraShader
        canvas.drawCircle(cx, cy, minOf(width, height) * 0.50f, paint)

        // Deep 3D-shaded obsidian-gold sphere
        paint.shader = sphereShader
        canvas.drawCircle(cx, cy, bodyR, paint)

        // Inner luminous gold core
        paint.shader = coreShader
        canvas.drawCircle(cx, cy, bodyR * 0.62f, paint)

        // Thin tilted orbital arc
        paint.shader = null
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeWidth = bodyR * 0.085f
        paint.color = if (active) 0xE6FFE08A.toInt() else 0xB3E0A526.toInt()
        canvas.save()
        canvas.rotate(-22f, cx, cy)
        ringRect.set(cx - bodyR * 1.18f, cy - bodyR * 0.38f, cx + bodyR * 1.18f, cy + bodyR * 0.38f)
        canvas.drawArc(ringRect, 15f, 150f, false, paint)
        canvas.restore()

        // Crisp rim highlight
        paint.strokeWidth = bodyR * 0.065f
        paint.color = if (active) 0xFFFFE59A.toInt() else 0xB3E0A526.toInt()
        canvas.drawCircle(cx, cy, bodyR - paint.strokeWidth * 0.5f, paint)

        // Upper-left specular glass glint
        paint.style = Paint.Style.FILL
        paint.shader = glintShader
        canvas.drawCircle(cx - bodyR * 0.34f, cy - bodyR * 0.36f, bodyR * 0.40f, paint)
        paint.shader = null
    }
}

/**
 * Window management shared by both hosts:
 *  - FloatingAgentOverlayService (TYPE_APPLICATION_OVERLAY, needs "Display over other apps")
 *  - RuakAccessibilityService   (TYPE_ACCESSIBILITY_OVERLAY, works on low-RAM builds that block overlays)
 */
class OverlayController(
    private val context: Context,
    private val windowType: Int,
    private val onHidden: () -> Unit,
) {
    private val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val density = context.resources.displayMetrics.density
    private fun dp(v: Int) = (v * density).toInt()
    private var orb: OrbView? = null
    private var dock: View? = null
    private var sheet: View? = null
    private val prefs = context.getSharedPreferences("ruak_overlay", Context.MODE_PRIVATE)

    private fun params(w: Int, h: Int, flags: Int) =
        WindowManager.LayoutParams(w, h, windowType, flags, PixelFormat.TRANSLUCENT)

    @SuppressLint("ClickableViewAccessibility")
    fun show() {
        if (orb != null) return
        val view = OrbView(context)
        val lp = params(dp(52), dp(52), WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE).apply {
            gravity = Gravity.TOP or Gravity.START
            x = prefs.getInt("x", 0)
            y = prefs.getInt("y", dp(180))
        }
        val slop = ViewConfiguration.get(context).scaledTouchSlop
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var dragging = false
        val longPress = Runnable {
            dragging = true
            showDock()
        }
        view.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX
                    downY = e.rawY
                    startX = lp.x
                    startY = lp.y
                    dragging = false
                    v.postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!dragging && (abs(e.rawX - downX) > slop || abs(e.rawY - downY) > slop)) {
                        v.removeCallbacks(longPress)
                        dragging = true
                        showDock()
                    }
                    if (dragging) {
                        lp.x = startX + (e.rawX - downX).toInt()
                        lp.y = startY + (e.rawY - downY).toInt()
                        runCatching { wm.updateViewLayout(v, lp) }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.removeCallbacks(longPress)
                    val overDock = dragging && isOverDock(e.rawX, e.rawY)
                    hideDock()
                    when {
                        overDock -> {
                            hide()
                            onHidden()
                        }
                        dragging -> prefs.edit().putInt("x", lp.x).putInt("y", lp.y).apply()
                        e.actionMasked == MotionEvent.ACTION_UP -> openSheet()
                    }
                }
            }
            true
        }
        if (runCatching { wm.addView(view, lp) }.isSuccess) orb = view else onHidden()
    }

    private fun showDock() {
        if (dock != null) return
        val view = TextView(context).apply {
            text = "\u2715"
            textSize = 22f
            setTextColor(GOLD)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(OBSIDIAN)
                setStroke(dp(2), GOLD)
            }
        }
        val lp = params(
            dp(64),
            dp(64),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = dp(32)
        }
        if (runCatching { wm.addView(view, lp) }.isSuccess) dock = view
    }

    private fun isOverDock(x: Float, y: Float): Boolean {
        val view = dock ?: return false
        val pos = IntArray(2)
        view.getLocationOnScreen(pos)
        return hypot(x - (pos[0] + view.width / 2f), y - (pos[1] + view.height / 2f)) < dp(64)
    }

    private fun hideDock() {
        dock?.let { runCatching { wm.removeView(it) } }
        dock = null
    }

    private fun openSheet() {
        if (sheet != null) return closeSheet()
        val host = OverlayHostProvider.host ?: return
        val root = object : LinearLayout(context) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean =
                if (event.keyCode == KeyEvent.KEYCODE_BACK) {
                    closeSheet()
                    true
                } else {
                    super.dispatchKeyEvent(event)
                }
        }.apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(14))
            background = GradientDrawable().apply {
                setColor(OBSIDIAN)
                cornerRadius = dp(18).toFloat()
                setStroke(dp(1), GOLD)
            }
        }
        root.addView(TextView(context).apply {
            text = host.statusLine()
            setTextColor(GOLD)
            textSize = 12f
        })
        val input = EditText(context).apply {
            hint = "Ask RUAK..."
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            maxLines = 4
            imeOptions = EditorInfo.IME_ACTION_SEND
        }
        root.addView(input)
        fun button(label: String, action: () -> Unit) = Button(context).apply {
            text = label
            isAllCaps = false
            textSize = 12f
            setOnClickListener { action() }
        }
        fun submit(withScreen: Boolean) {
            val text = input.text.toString().trim()
            if (text.isEmpty() && !withScreen) return
            if (withScreen) host.sendWithScreenContext(text.ifEmpty { "Explain what is on my screen." })
            else host.send(text)
            closeSheet()
        }
        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        listOf(
            button("Send") { submit(false) },
            button("Mic") { host.startDictation(); closeSheet() },
            button("Live") { host.toggleLive(); closeSheet() },
            button("Screen") {
                closeSheet()
                Handler(Looper.getMainLooper()).postDelayed({ submit(true) }, 250)
            },
        ).forEach { row.addView(it, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)) }
        root.addView(row)
        root.addView(button("Open full chat") { host.openApp(); closeSheet() })
        root.setOnTouchListener { _, e ->
            if (e.actionMasked == MotionEvent.ACTION_OUTSIDE) closeSheet()
            false
        }

        val lp = params(
            context.resources.displayMetrics.widthPixels - dp(24),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(80)
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        }
        if (runCatching { wm.addView(root, lp) }.isSuccess) sheet = root
    }

    private fun closeSheet() {
        sheet?.let { runCatching { wm.removeView(it) } }
        sheet = null
    }

    fun setActive(active: Boolean) {
        orb?.post { orb?.active = active }
    }

    fun hide() {
        closeSheet()
        hideDock()
        orb?.let { runCatching { wm.removeView(it) } }
        orb = null
    }
}

class FloatingAgentOverlayService : Service() {
    private var controller: OverlayController? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        val started = runCatching {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                notification(visible = true),
                if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0,
            )
        }.isSuccess
        if (!started || !Settings.canDrawOverlays(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        val active = controller ?: OverlayController(this, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY) {
            getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(visible = false))
        }.also { controller = it }
        active.show()
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(visible = true))
        return START_STICKY
    }

    private fun notification(visible: Boolean): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "Floating agent", NotificationManager.IMPORTANCE_LOW)
            )
        }
        fun pending(action: String, code: Int) = PendingIntent.getService(
            this,
            code,
            Intent(this, FloatingAgentOverlayService::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("RUAK AGENT")
            .setContentText(if (visible) "Floating agent is on" else "Bubble hidden - tap to restore")
            .setContentIntent(pending(ACTION_SHOW, 1))
            .addAction(0, "Turn off", pending(ACTION_STOP, 2))
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        controller?.hide()
        controller = null
        super.onDestroy()
    }

    companion object {
        const val ACTION_SHOW = "ruak.overlay.SHOW"
        const val ACTION_STOP = "ruak.overlay.STOP"
        private const val CHANNEL = "ruak_overlay"
        private const val NOTIFICATION_ID = 4101

        fun start(context: Context) = runCatching {
            val intent = Intent(context, FloatingAgentOverlayService::class.java).setAction(ACTION_SHOW)
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent) else context.startService(intent)
        }.isSuccess
    }
}
