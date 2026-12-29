package com.bondhu.assistant.overlay

import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import com.bondhu.assistant.BondhuApp
import com.bondhu.assistant.MainActivity
import com.bondhu.assistant.R
import com.bondhu.assistant.model.BondhuState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Lightweight draggable floating Bondhu character overlay.
 * Tap Bondhu on top of ANY app to talk with Smart Hybrid listening!
 */
class FloatingBondhuService : Service() {

    private lateinit var windowManager: WindowManager
    private lateinit var bubbleView: FloatingBondhuView
    private lateinit var bubbleParams: WindowManager.LayoutParams

    private var cardView: LinearLayout? = null
    private var cardStatusText: TextView? = null
    private var cardBodyText: TextView? = null
    private var cardDoneBtn: Button? = null
    private var cardYesBtn: Button? = null
    private var cardNoBtn: Button? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val app get() = application as BondhuApp
    private val engine get() = app.engine

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }

        startForegroundSafely()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        addBubble()
        engine.setFloatingActive(true)

        scope.launch {
            engine.ui.collectLatest { snap ->
                bubbleView.updateState(snap.state, snap.countdownProgress)
                if (snap.state == BondhuState.IDLE) {
                    removeCard()
                } else {
                    ensureCardVisible()
                    updateCard(
                        state = snap.state,
                        heard = snap.heardText,
                        reply = snap.replyText,
                        countdownSec = snap.countdownSecondsLeft,
                        hasConfirm = snap.pendingConfirmation != null
                    )
                }
            }
        }
    }

    private fun startForegroundSafely() {
        val openIntent = Intent(this, MainActivity::class.java)
        val pi = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif = NotificationCompat.Builder(this, BondhuApp.CHANNEL_ASSISTANT)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(getString(R.string.floating_notif_title))
            .setContentText(getString(R.string.floating_notif_text))
            .setContentIntent(pi)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIF_ID,
                notif,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    private fun addBubble() {
        val sizePx = dp(78)
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        bubbleParams = WindowManager.LayoutParams(
            sizePx,
            sizePx,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            val savedX = engine.prefs.bubbleX
            x = if (savedX < 0) resources.displayMetrics.widthPixels - sizePx - dp(10) else savedX
            y = engine.prefs.bubbleY
        }

        bubbleView = FloatingBondhuView(this)

        var startX = 0
        var startY = 0
        var touchX = 0f
        var touchY = 0f
        var moved = false

        bubbleView.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    startX = bubbleParams.x
                    startY = bubbleParams.y
                    touchX = event.rawX
                    touchY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    if (abs(dx) > 10 || abs(dy) > 10) {
                        moved = true
                        bubbleParams.x = startX + dx
                        bubbleParams.y = startY + dy
                        windowManager.updateViewLayout(bubbleView, bubbleParams)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        engine.onBondhuTapped()
                    } else {
                        // Gently snap to nearest screen edge so Bondhu stays out of the way
                        val screenW = resources.displayMetrics.widthPixels
                        bubbleParams.x = if (bubbleParams.x + sizePx / 2 < screenW / 2) dp(8) else screenW - sizePx - dp(8)
                        bubbleParams.y = bubbleParams.y.coerceIn(dp(60), resources.displayMetrics.heightPixels - sizePx - dp(120))
                        engine.prefs.bubbleX = bubbleParams.x
                        engine.prefs.bubbleY = bubbleParams.y
                        windowManager.updateViewLayout(bubbleView, bubbleParams)
                    }
                    true
                }
                else -> false
            }
        }

        windowManager.addView(bubbleView, bubbleParams)
    }

    private fun ensureCardVisible() {
        if (cardView != null) return
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(14))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#FFFDF8"))
                cornerRadius = dp(24).toFloat()
                setStroke(dp(2), Color.parseColor("#E9A04A"))
            }
            elevation = dp(10).toFloat()
        }

        val status = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#1F7A7A"))
        }
        val body = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            setTextColor(Color.parseColor("#2B211A"))
            setPadding(0, dp(6), 0, dp(12))
        }

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }

        val doneBtn = makePillButton("Done ✓", "#4F9A58") {
            engine.finishListeningNow()
        }
        val yesBtn = makePillButton("Yes", "#4F9A58") {
            engine.confirmPendingYes()
        }
        val noBtn = makePillButton("No", "#D65146") {
            engine.confirmPendingNo()
        }
        val stopBtn = makePillButton("Stop", "#D65146") {
            engine.stopAll()
        }

        row.addView(doneBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })
        row.addView(yesBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })
        row.addView(noBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })
        row.addView(stopBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        container.addView(status)
        container.addView(body)
        container.addView(row)

        val params = WindowManager.LayoutParams(
            resources.displayMetrics.widthPixels - dp(32),
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = dp(40)
        }

        cardStatusText = status
        cardBodyText = body
        cardDoneBtn = doneBtn
        cardYesBtn = yesBtn
        cardNoBtn = noBtn
        cardView = container

        windowManager.addView(container, params)
    }

    private fun updateCard(
        state: BondhuState,
        heard: String,
        reply: String,
        countdownSec: Int,
        hasConfirm: Boolean
    ) {
        val status = when (state) {
            BondhuState.LISTENING -> if (countdownSec > 0) "Listening… replying in ${countdownSec}s" else "Listening… speak naturally"
            BondhuState.THINKING -> "Thinking…"
            BondhuState.WORKING -> "Working…"
            BondhuState.SPEAKING -> "Bondhu says:"
            BondhuState.CONFIRMING -> "Please confirm — Yes or No?"
            BondhuState.ERROR -> "Oops"
            else -> "Bondhu"
        }
        cardStatusText?.text = status
        cardBodyText?.text = if (state == BondhuState.LISTENING) {
            heard.ifBlank { "আমি শুনছি… বলুন।" }
        } else {
            reply
        }
        cardDoneBtn?.visibility = if (state == BondhuState.LISTENING) View.VISIBLE else View.GONE
        cardYesBtn?.visibility = if (hasConfirm) View.VISIBLE else View.GONE
        cardNoBtn?.visibility = if (hasConfirm) View.VISIBLE else View.GONE
    }

    private fun removeCard() {
        cardView?.let {
            try {
                windowManager.removeView(it)
            } catch (_: Exception) {
            }
        }
        cardView = null
    }

    private fun makePillButton(text: String, hexColor: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            this.text = text
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            isAllCaps = false
            background = GradientDrawable().apply {
                setColor(Color.parseColor(hexColor))
                cornerRadius = dp(18).toFloat()
            }
            setOnClickListener { onClick() }
        }
    }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()

    override fun onDestroy() {
        scope.cancel()
        removeCard()
        if (::bubbleView.isInitialized) {
            try {
                windowManager.removeView(bubbleView)
            } catch (_: Exception) {
            }
        }
        engine.setFloatingActive(false)
        super.onDestroy()
    }

    companion object {
        private const val NOTIF_ID = 1001

        fun start(context: Context) {
            val intent = Intent(context, FloatingBondhuService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, FloatingBondhuService::class.java))
        }
    }
}
