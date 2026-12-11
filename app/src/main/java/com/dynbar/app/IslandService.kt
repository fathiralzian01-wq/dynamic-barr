package com.dynbar.app

import android.animation.ValueAnimator
import android.app.Notification
import android.app.PendingIntent
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.view.animation.OvershootInterpolator
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.sin

// ------------------------------------------------------------------ model & indikator

private object Mode {
    const val NONE = 0
    const val WAVE = 1   // gelombang suara hijau (panggilan berlangsung)
    const val LEVEL = 2  // bar level (volume)
    const val DOT = 3    // titik merah berdenyut
}

private class Spec(
    val tag: String,
    val title: String,
    val sub: String = "",
    val icon: Drawable? = null,
    val glyph: String? = null,
    val glyphBg: Int? = null,
    val badge: Drawable? = null,
    val subAbove: Boolean = false,
    val titleColor: Int = Color.WHITE,
    val mode: Int = Mode.NONE,
    val level: Float = 0f,
    val call: Boolean = false,
    val compact: Boolean = false,
    val idle: Boolean = false,
    val onAccept: (() -> Unit)? = null,
    val onDecline: (() -> Unit)? = null,
    val onTap: (() -> Unit)? = null,
    val actions: List<ActionBtn> = emptyList()
)

private class ActionBtn(val label: String, val action: Notification.Action)

private class Indicator(ctx: Context) : View(ctx) {
    private var mode = Mode.NONE
    private var level = 0f
    private var t = 0f
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val dens = resources.displayMetrics.density

    private val ticker = object : Runnable {
        override fun run() {
            t += 0.35f
            invalidate()
            postDelayed(this, if (eco) 140L else 70L)
        }
    }

    // mode hemat: animasi gelombang lebih jarang digambar
    var eco = true

    fun set(m: Int, l: Float) {
        mode = m
        level = l
        removeCallbacks(ticker)
        if (m == Mode.WAVE || m == Mode.DOT) post(ticker)
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        removeCallbacks(ticker)
        if (mode == Mode.WAVE || mode == Mode.DOT) post(ticker)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(ticker)
        super.onDetachedFromWindow()
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        when (mode) {
            Mode.WAVE -> {
                paint.color = Color.parseColor("#34C759")
                val n = 5
                val bw = w / (n * 2 - 1)
                for (i in 0 until n) {
                    val f = 0.3f + 0.7f * abs(sin(t + i * 0.9f))
                    val bh = h * f
                    val x = i * bw * 2
                    rect.set(x, (h - bh) / 2, x + bw, (h + bh) / 2)
                    c.drawRoundRect(rect, bw / 2, bw / 2, paint)
                }
            }
            Mode.LEVEL -> {
                val th = (h / 3).coerceIn(3 * dens, 6 * dens)
                val top = (h - th) / 2
                paint.color = Color.parseColor("#55FFFFFF")
                rect.set(0f, top, w, top + th)
                c.drawRoundRect(rect, th / 2, th / 2, paint)
                paint.color = Color.WHITE
                rect.set(0f, top, w * level.coerceIn(0f, 1f), top + th)
                c.drawRoundRect(rect, th / 2, th / 2, paint)
            }
            Mode.DOT -> {
                paint.color = Color.parseColor("#FF3B30")
                val r = minOf(w, h) / 2 * (0.7f + 0.3f * abs(sin(t / 2)))
                c.drawCircle(w / 2, h / 2, r, paint)
            }
        }
    }
}

// ------------------------------------------------------------------ service

class IslandService : NotificationListenerService() {

    companion object {
        @Volatile
        var instance: IslandService? = null
    }

    private lateinit var wm: WindowManager
    private lateinit var curWm: WindowManager
    private lateinit var params: WindowManager.LayoutParams
    private lateinit var pill: FrameLayout
    private lateinit var content: LinearLayout
    private lateinit var body: LinearLayout
    private lateinit var actionsRow: LinearLayout
    private lateinit var replyRow: LinearLayout
    private lateinit var replyField: EditText
    private var replyAction: Notification.Action? = null
    private var windowFocusable = false
    private lateinit var icon: ImageView
    private lateinit var glyph: TextView
    private lateinit var avatarBox: FrameLayout
    private lateinit var badge: ImageView
    private lateinit var column: LinearLayout
    private lateinit var title: TextView
    private lateinit var sub: TextView
    private lateinit var indicator: Indicator
    private lateinit var btnDecline: TextView
    private lateinit var btnAccept: TextView
    private lateinit var bg: GradientDrawable
    private lateinit var cover: View
    private lateinit var coverParams: WindowManager.LayoutParams
    private var coverAdded = false

    private val prefs by lazy { getSharedPreferences("cfg", Context.MODE_PRIVATE) }
    private val handler = Handler(Looper.getMainLooper())

    private var added = false
    private var anim: ValueAnimator? = null
    private var shownTag: String? = null
    private var tapAction: (() -> Unit)? = null

    private var incomingSpec: Spec? = null
    private var callActive = false
    private var callKey: String? = null
    private var callStart = 0L
    private var activeTap: PendingIntent? = null

    private var registered = false
    private var screenOn = true

    // Layar mati -> lepas semua tampilan & timer (hemat baterai). Layar nyala -> pasang lagi.
    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    screenOn = false
                    handler.removeCallbacks(backRunnable)
                    handler.removeCallbacks(removeRunnable)
                    handler.removeCallbacks(tick)
                    indicator.set(Mode.NONE, 0f)
                    removeWindow()
                }
                Intent.ACTION_SCREEN_ON -> {
                    screenOn = true
                    if (callActive) {
                        handler.removeCallbacks(tick)
                        handler.post(tick)
                    }
                    handler.post { showBase() }
                }
            }
        }
    }
    private var lastTrack: String? = null
    private val callbacks = HashMap<MediaController, MediaController.Callback>()

    private val answerRe = Regex("answer|accept|jawab|terima|angkat", RegexOption.IGNORE_CASE)
    private val declineRe = Regex("decline|reject|tolak|dismiss|tutup", RegexOption.IGNORE_CASE)

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun perm() = prefs.getBoolean("perm", true)
    private fun feat(k: String) = prefs.getBoolean("f_$k", true)

    private val backRunnable = Runnable { showBase() }
    private val removeRunnable = Runnable {
        if (!perm() && incomingSpec == null && !callActive) removeWindow()
    }
    private val tick = object : Runnable {
        override fun run() {
            if (!callActive) return
            if (shownTag == "active") title.text = fmtTime()
            handler.postDelayed(this, 1000)
        }
    }

    // ---------------------------------------------------------------- lifecycle

    override fun onCreate() {
        super.onCreate()
        instance = this
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        curWm = wm
        buildPill()
    }

    override fun onDestroy() {
        instance = null
        unregisterAll()
        handler.removeCallbacksAndMessages(null)
        removeWindow()
        super.onDestroy()
    }

    override fun onListenerConnected() {
        registerAll()
        handler.post { showBase() }
    }

    override fun onListenerDisconnected() {
        unregisterAll()
        handler.removeCallbacksAndMessages(null)
        removeWindow()
    }

    // ---------------------------------------------------------------- membangun tampilan

    private fun circle(label: String, color: String) = TextView(this).apply {
        text = label
        setTextColor(Color.WHITE)
        gravity = Gravity.CENTER
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor(color))
        }
        visibility = View.GONE
    }

    private fun buildPill() {
        bg = GradientDrawable().apply {
            setColor(Color.BLACK)
            cornerRadius = dp(28).toFloat()
        }

        icon = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setOval(0, 0, view.width, view.height)
                }
            }
            clipToOutline = true
            visibility = View.GONE
        }
        glyph = TextView(this).apply {
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            visibility = View.GONE
        }
        badge = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setOval(0, 0, view.width, view.height)
                }
            }
            clipToOutline = true
            visibility = View.GONE
        }
        avatarBox = FrameLayout(this).apply {
            visibility = View.GONE
            addView(
                icon,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
                )
            )
            addView(
                glyph,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
                )
            )
            addView(badge, FrameLayout.LayoutParams(dp(12), dp(12)).apply {
                gravity = Gravity.BOTTOM or Gravity.END
            })
        }
        title = TextView(this).apply {
            setTextColor(Color.WHITE)
            setTypeface(null, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        sub = TextView(this).apply {
            setTextColor(Color.LTGRAY)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            ).apply { marginStart = dp(10) }
            addView(title)
            addView(sub)
        }
        indicator = Indicator(this).apply { visibility = View.GONE }
        btnDecline = circle("✕", "#FF3B30")
        btnAccept = circle("✓", "#0A84FF")

        content = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), 0, dp(14), 0)
            addView(avatarBox)
            addView(column)
            addView(indicator)
            addView(btnDecline)
            addView(btnAccept)
        }
        actionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(10), 0, dp(10), dp(6))
            visibility = View.GONE
        }
        replyField = EditText(this).apply {
            hint = "Ketik balasan"
            setHintTextColor(Color.GRAY)
            setTextColor(Color.WHITE)
            textSize = 14f
            maxLines = 1
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = EditorInfo.IME_ACTION_SEND
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#2C2C2E"))
                cornerRadius = dp(18).toFloat()
            }
            setPadding(dp(14), dp(4), dp(14), dp(4))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEND) {
                    sendReply()
                    true
                } else false
            }
        }
        val replySend = TextView(this).apply {
            text = "Kirim"
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#F8B89C"))
            gravity = Gravity.CENTER
            setPadding(dp(12), 0, dp(8), 0)
            setOnClickListener { sendReply() }
        }
        val replyCancel = TextView(this).apply {
            text = "✕"
            textSize = 15f
            setTextColor(Color.LTGRAY)
            gravity = Gravity.CENTER
            setPadding(dp(8), 0, dp(4), 0)
            setOnClickListener { endReply() }
        }
        replyRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), 0, dp(10), dp(6))
            visibility = View.GONE
            addView(replyField)
            addView(replySend)
            addView(replyCancel)
        }
        body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(
                content,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            )
            addView(
                actionsRow,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44))
            )
            addView(
                replyRow,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44))
            )
        }
        pill = FrameLayout(this).apply {
            background = bg
            addView(
                body,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
                )
            )
            setOnClickListener { tapAction?.invoke() }
        }

        params = WindowManager.LayoutParams(
            dp(120),
            dp(34),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(6)
            if (Build.VERSION.SDK_INT >= 30) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else if (Build.VERSION.SDK_INT >= 28) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        // lapisan hitam selebar layar untuk menutup jam & baterai saat bar melebar
        cover = View(this).apply {
            setBackgroundColor(Color.BLACK)
            alpha = 0f
        }
        val sbId = resources.getIdentifier("status_bar_height", "dimen", "android")
        val sbH = if (sbId > 0) resources.getDimensionPixelSize(sbId) else dp(28)
        coverParams = WindowManager.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            sbH,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP
            if (Build.VERSION.SDK_INT >= 30) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else if (Build.VERSION.SDK_INT >= 28) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
    }

    // ---------------------------------------------------------------- ukuran & animasi

    private fun screenW() = resources.displayMetrics.widthPixels

    private fun ensureAdded(): Boolean {
        if (added) return true
        // Dengan layanan Aksesibilitas aktif, overlay digambar di ATAS status bar
        // (jam & baterai bisa ditutup). Tanpa itu, pakai overlay biasa (di bawah ikon status bar).
        val a11y = BarAccessibilityService.instance
        if (a11y == null && !Settings.canDrawOverlays(this)) return false
        curWm = a11y?.windowManager() ?: wm
        val type = if (a11y != null) WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        else WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        params.type = type
        coverParams.type = type
        params.width = minOf(dp(prefs.getInt("iw", 120)), screenW() - dp(8))
        params.height = dp(prefs.getInt("ih", 34))
        params.y = dp(prefs.getInt("y", 6))
        pill.alpha = 0f
        try {
            if (!coverAdded && prefs.getBoolean("strip", false)) {
                curWm.addView(cover, coverParams)
                coverAdded = true
            }
        } catch (e: Exception) {
        }
        return try {
            curWm.addView(pill, params)
            added = true
            true
        } catch (e: Exception) {
            false
        }
    }

    private fun removeWindow() {
        anim?.cancel()
        if (coverAdded) {
            try { curWm.removeView(cover) } catch (e: Exception) {}
            coverAdded = false
        }
        if (added) {
            try { curWm.removeView(pill) } catch (e: Exception) {}
            added = false
        }
    }

    private fun animateTo(wPx: Int, hPx: Int) {
        anim?.cancel()
        val w0 = params.width
        val h0 = params.height
        val a = ValueAnimator.ofFloat(0f, 1f)
        if (prefs.getBoolean("eco", true)) {
            a.duration = 240
            a.interpolator = android.view.animation.DecelerateInterpolator()
        } else {
            a.duration = 420
            a.interpolator = OvershootInterpolator(1.1f)
        }
        a.addUpdateListener {
            val f = it.animatedValue as Float
            params.width = (w0 + (wPx - w0) * f).toInt()
            params.height = (h0 + (hPx - h0) * f).toInt()
            try { curWm.updateViewLayout(pill, params) } catch (e: Exception) {}
        }
        a.start()
        anim = a
    }

    private fun render(s: Spec) {
        shownTag = s.tag
        tapAction = s.onTap

        val iw = prefs.getInt("iw", 120)
        val ih = prefs.getInt("ih", 34)
        val ew = prefs.getInt("w", 280)
        val eh = prefs.getInt("h", 56)
        val wDp: Int
        val hDp: Int
        when {
            s.idle -> { wDp = iw; hDp = ih }
            s.compact -> {
                wDp = (iw + ((ew - iw).coerceAtLeast(0) * 0.45f).toInt()).coerceAtLeast(150)
                hDp = ih.coerceAtLeast(26)
            }
            else -> {
                val wide = prefs.getBoolean("cover", true) &&
                    (s.tag == "incoming" || s.tag == "vol" || s.tag == "ring")
                wDp = if (wide) (screenW() / resources.displayMetrics.density).toInt() - 16 else if (s.actions.isNotEmpty()) maxOf(ew, 330) else ew
                // tinggi dibedakan: telepon masuk, volume/hening, dan lainnya
                hDp = when (s.tag) {
                    "incoming" -> if (prefs.contains("hc")) prefs.getInt("hc", eh) else eh
                    "vol", "ring" -> if (prefs.contains("hv")) prefs.getInt("hv", eh) else eh
                    else -> if (s.actions.isNotEmpty()) eh + 44 else eh
                }
            }
        }
        val wPx = minOf(dp(wDp), screenW() - dp(8))
        val hPx = dp(hDp)

        params.y = dp(prefs.getInt("y", 6))
        bg.cornerRadius = dp(prefs.getInt("r", 28)).toFloat()

        body.animate().cancel()
        if (windowFocusable) setWindowFocusable(false)
        if (s.idle) {
            for (i in 0 until content.childCount) content.getChildAt(i).visibility = View.GONE
            actionsRow.visibility = View.GONE
            replyRow.visibility = View.GONE
            indicator.set(Mode.NONE, 0f)
            body.alpha = 0f
        } else {
            indicator.eco = prefs.getBoolean("eco", true)
            bind(s, if (s.actions.isNotEmpty()) hDp - 44 else hDp)
            body.alpha = 0f
            body.animate().setStartDelay(120).setDuration(220).alpha(1f).start()
        }

        pill.animate().cancel()
        pill.animate().setStartDelay(0).setDuration(250)
            .alpha(if (s.idle && !perm()) 0f else 1f).start()

        val wantCover = prefs.getBoolean("strip", false) &&
            (s.tag == "incoming" || s.tag == "vol" || s.tag == "ring")
        cover.animate().setStartDelay(0).setDuration(200).alpha(if (wantCover) 1f else 0f).start()

        animateTo(wPx, hPx)
    }

    private fun bind(s: Spec, hDp: Int) {
        val d = resources.displayMetrics.density
        val two = hDp >= 46 && s.sub.isNotBlank()

        column.visibility = View.VISIBLE
        column.removeAllViews()
        if (s.subAbove) {
            column.addView(sub)
            column.addView(title)
        } else {
            column.addView(title)
            column.addView(sub)
        }
        title.text = if (!two && s.sub.isNotBlank()) "${s.title} · ${s.sub}" else s.title
        title.setTextColor(s.titleColor)
        val ts = if (hDp >= 46) (hDp * 0.26f).coerceIn(12f, 18f) else (hDp * 0.38f).coerceIn(10f, 16f)
        title.textSize = ts
        sub.textSize = ts - 2
        sub.text = s.sub
        sub.visibility = if (two) View.VISIBLE else View.GONE

        val box = (dp(hDp) - dp(12)).coerceIn(dp(14), dp(64))
        if (s.icon != null) {
            icon.setImageDrawable(s.icon)
            icon.visibility = View.VISIBLE
            glyph.visibility = View.GONE
            avatarBox.visibility = View.VISIBLE
        } else if (s.glyph != null) {
            glyph.text = s.glyph
            glyph.textSize = (box / d * 0.55f).coerceIn(9f, 26f)
            glyph.background = if (s.glyphBg != null) {
                GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(s.glyphBg)
                }
            } else null
            glyph.visibility = View.VISIBLE
            icon.visibility = View.GONE
            avatarBox.visibility = View.VISIBLE
        } else {
            icon.visibility = View.GONE
            glyph.visibility = View.GONE
            avatarBox.visibility = View.GONE
        }
        avatarBox.layoutParams = LinearLayout.LayoutParams(box, box)
        if (s.badge != null && avatarBox.visibility == View.VISIBLE) {
            val bs = (box * 0.42f).toInt().coerceAtLeast(dp(10))
            badge.setImageDrawable(s.badge)
            badge.layoutParams = FrameLayout.LayoutParams(bs, bs).apply {
                gravity = Gravity.BOTTOM or Gravity.END
            }
            badge.visibility = View.VISIBLE
        } else {
            badge.visibility = View.GONE
        }

        if (s.mode != Mode.NONE) {
            val iwid = when (s.mode) {
                Mode.WAVE -> dp(26)
                Mode.LEVEL -> dp(64)
                else -> dp(14)
            }
            val ihei = (dp(hDp) - dp(14)).coerceIn(dp(10), dp(30))
            indicator.layoutParams = LinearLayout.LayoutParams(iwid, ihei).apply { marginStart = dp(8) }
            indicator.visibility = View.VISIBLE
        } else {
            indicator.visibility = View.GONE
        }
        indicator.set(s.mode, s.level)

        val vis = if (s.call) View.VISIBLE else View.GONE
        val b = (dp(hDp) - dp(14)).coerceIn(dp(20), dp(44))
        for (v in listOf(btnDecline, btnAccept)) {
            v.visibility = vis
            v.layoutParams = LinearLayout.LayoutParams(b, b).apply { marginStart = dp(8) }
            v.textSize = (b / d * 0.42f).coerceIn(9f, 18f)
        }
        btnAccept.setOnClickListener { s.onAccept?.invoke(); callHandled() }
        btnDecline.setOnClickListener { s.onDecline?.invoke(); callHandled() }

        // tombol aksi notifikasi (Balas, Tandai sudah dibaca, Senyapkan, dll)
        actionsRow.removeAllViews()
        replyRow.visibility = View.GONE
        if (s.actions.isEmpty()) {
            actionsRow.visibility = View.GONE
        } else {
            for (b in s.actions) {
                actionsRow.addView(TextView(this).apply {
                    text = b.label
                    textSize = 12.5f
                    setTextColor(Color.parseColor("#F8B89C"))
                    gravity = Gravity.CENTER
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
                    setOnClickListener { onAction(b) }
                })
            }
            actionsRow.visibility = View.VISIBLE
        }
    }

    private fun setWindowFocusable(on: Boolean) {
        windowFocusable = on
        params.flags = if (on) {
            params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
        } else {
            params.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        }
        if (added) {
            try { curWm.updateViewLayout(pill, params) } catch (e: Exception) {}
        }
    }

    private fun onAction(b: ActionBtn) {
        val act = b.action
        val inputs = act.remoteInputs
        if (inputs != null && inputs.isNotEmpty()) {
            startReply(act)
            return
        }
        try { act.actionIntent?.send() } catch (e: Exception) {}
        handler.postDelayed({ showBase() }, 120)
    }

    private fun startReply(act: Notification.Action) {
        handler.removeCallbacks(backRunnable)
        replyAction = act
        actionsRow.visibility = View.GONE
        replyRow.visibility = View.VISIBLE
        replyField.setText("")
        setWindowFocusable(true)
        replyField.requestFocus()
        replyField.postDelayed({
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            if (!imm.showSoftInput(replyField, 0)) {
                // keyboard tidak bisa muncul di overlay ini: buka percakapannya saja
                val tap = tapAction
                endReply()
                tap?.invoke()
            }
        }, 300)
    }

    private fun endReply() {
        try {
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.hideSoftInputFromWindow(replyField.windowToken, 0)
        } catch (e: Exception) {}
        replyAction = null
        replyRow.visibility = View.GONE
        setWindowFocusable(false)
        showBase()
    }

    private fun sendReply() {
        val text = replyField.text.toString().trim()
        val act = replyAction
        val inputs = act?.remoteInputs
        if (text.isNotEmpty() && act != null && inputs != null) {
            try {
                val intent = Intent()
                val results = Bundle()
                for (r in inputs) results.putCharSequence(r.resultKey, text)
                android.app.RemoteInput.addResultsToIntent(inputs, intent, results)
                act.actionIntent?.send(this, 0, intent)
            } catch (e: Exception) {}
        }
        endReply()
    }

    private fun callHandled() {
        incomingSpec = null
        handler.postDelayed({ showBase() }, 400)
    }

    // ---------------------------------------------------------------- state: idle / panggilan / sementara

    private fun idleSpec() = Spec(tag = "idle", title = "", idle = true)

    private fun fmtTime(): String {
        val sec = ((System.currentTimeMillis() - callStart) / 1000).coerceAtLeast(0)
        val h = sec / 3600
        val m = (sec % 3600) / 60
        val s = sec % 60
        return if (h > 0) String.format("%d:%02d:%02d", h, m, s) else String.format("%02d:%02d", m, s)
    }

    private fun activeSpec() = Spec(
        tag = "active",
        title = fmtTime(),
        glyph = "📞",
        titleColor = Color.parseColor("#34C759"),
        mode = Mode.WAVE,
        compact = true,
        onTap = { try { activeTap?.send() } catch (e: Exception) {} }
    )

    private fun callSpec(
        name: String, label: String, avatar: Drawable?, appBadge: Drawable?,
        onAccept: (() -> Unit)?, onDecline: (() -> Unit)?
    ): Spec {
        val initial = name.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "?"
        return Spec(
            tag = "incoming",
            title = name,
            sub = label,
            subAbove = true,
            icon = avatar,
            glyph = if (avatar == null) initial else null,
            glyphBg = Color.parseColor("#636366"),
            badge = appBadge,
            call = true,
            onAccept = onAccept,
            onDecline = onDecline
        )
    }

    private fun showBase() {
        handler.removeCallbacks(backRunnable)
        if (!screenOn) return
        if (!ensureAdded()) return
        val inc = incomingSpec
        when {
            inc != null -> render(inc)
            callActive -> render(activeSpec())
            else -> {
                render(idleSpec())
                if (!perm()) handler.postDelayed(removeRunnable, 500)
            }
        }
    }

    private fun present(spec: Spec, durationMs: Long) {
        handler.post {
            if (!screenOn) return@post
            if (incomingSpec != null && spec !== incomingSpec) return@post
            handler.removeCallbacks(backRunnable)
            handler.removeCallbacks(removeRunnable)
            if (!ensureAdded()) return@post
            render(spec)
            if (durationMs > 0) handler.postDelayed(backRunnable, durationMs)
        }
    }

    // ---------------------------------------------------------------- API untuk MainActivity

    fun show(
        t: String,
        s: String,
        d: Drawable?,
        call: Boolean = false,
        durationMs: Long = 3500,
        onAccept: (() -> Unit)? = null,
        onDecline: (() -> Unit)? = null
    ) {
        val spec = if (call) callSpec(t, s, d, null, onAccept, onDecline)
        else Spec(tag = "evt", title = t, sub = s, icon = d)
        present(spec, durationMs)
    }

    fun preview(kind: String = "pre") {
        when (kind) {
            "vol" -> demoVolume()
            "call" -> show("Budi", "Panggilan masuk", null, call = true, durationMs = 3000)
            else -> present(Spec(tag = "pre", title = "Pratinjau", sub = "Ukuran Dynamic Bar", glyph = "✨"), 2500)
        }
    }

    fun refresh() {
        handler.post {
            handler.removeCallbacks(removeRunnable)
            showBase()
        }
    }

    // dipanggil saat layanan Aksesibilitas aktif / nonaktif: pasang ulang jendela
    fun rebuild() {
        handler.post {
            removeWindow()
            showBase()
        }
    }

    fun demoVolume() {
        present(Spec(tag = "vol", title = "Volume", glyph = "🔉", mode = Mode.LEVEL, level = 0.6f), 2500)
    }

    fun demoRinger() {
        present(Spec(tag = "ring", title = "Ringer", glyph = "🔕", mode = Mode.LEVEL, level = 0f), 2500)
    }

    fun demoCall() {
        handler.post {
            if (incomingSpec != null) return@post
            callActive = true
            callKey = null
            activeTap = null
            callStart = System.currentTimeMillis()
            handler.removeCallbacks(tick)
            handler.post(tick)
            showBase()
            handler.postDelayed({
                if (callKey == null) {
                    callActive = false
                    handler.removeCallbacks(tick)
                    showBase()
                }
            }, 8000)
        }
    }

    // ---------------------------------------------------------------- notifikasi & telepon

    private fun iconFor(sbn: StatusBarNotification): Drawable? = try {
        sbn.notification.getLargeIcon()?.loadDrawable(this)
            ?: packageManager.getApplicationIcon(sbn.packageName)
    } catch (e: Exception) {
        null
    }

    private fun avatarFor(sbn: StatusBarNotification): Drawable? = try {
        sbn.notification.getLargeIcon()?.loadDrawable(this)
    } catch (e: Exception) {
        null
    }

    private fun send(a: Notification.Action?) {
        try { a?.actionIntent?.send() } catch (e: Exception) {}
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName) return
        val n = sbn.notification
        val ex = n.extras
        val t = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = ex.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val acts: Array<Notification.Action> = n.actions ?: emptyArray()

        if (n.category == Notification.CATEGORY_CALL) {
            val fallback = n.fullScreenIntent != null && acts.size >= 2
            val answer = acts.firstOrNull { answerRe.containsMatchIn(it.title ?: "") }
                ?: if (fallback) acts[1] else null
            val decline = acts.firstOrNull { declineRe.containsMatchIn(it.title ?: "") }
                ?: if (fallback) acts[0] else null

            if (answer != null) {
                if (!feat("call")) return
                // telepon masuk
                callKey = sbn.key
                callActive = false
                handler.removeCallbacks(tick)
                val appName = try {
                    packageManager.getApplicationLabel(
                        packageManager.getApplicationInfo(sbn.packageName, 0)
                    ).toString()
                } catch (e: Exception) { "" }
                val kind = when {
                    Regex("video", RegexOption.IGNORE_CASE).containsMatchIn(text) -> " Video"
                    Regex("voice|suara|audio", RegexOption.IGNORE_CASE).containsMatchIn(text) -> " Audio"
                    else -> ""
                }
                val appIcon = try { packageManager.getApplicationIcon(sbn.packageName) } catch (e: Exception) { null }
                val spec = callSpec(
                    t.ifBlank { "Panggilan" },
                    appName.ifBlank { text.ifBlank { "Panggilan masuk" } } + kind,
                    avatarFor(sbn),
                    appIcon,
                    { send(answer) },
                    { send(decline) }
                )
                incomingSpec = spec
                present(spec, 0)
            } else if ((n.flags and Notification.FLAG_ONGOING_EVENT) != 0) {
                if (!feat("active")) return
                // panggilan berlangsung
                val wasActive = callActive && callKey == sbn.key
                callKey = sbn.key
                incomingSpec = null
                activeTap = n.contentIntent
                if (!wasActive) {
                    callActive = true
                    val w = n.`when`
                    val now = System.currentTimeMillis()
                    callStart = if (w in 1L..now) w else now
                    handler.removeCallbacks(tick)
                    handler.post(tick)
                    handler.post { showBase() }
                }
            }
            return
        }

        if ((n.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return
        if ((n.flags and Notification.FLAG_ONGOING_EVENT) != 0) return
        if (n.category == Notification.CATEGORY_TRANSPORT ||
            n.category == Notification.CATEGORY_PROGRESS ||
            n.category == Notification.CATEGORY_SERVICE
        ) return
        if (t.isBlank() && text.isBlank()) return

        if (!feat("notif")) return
        val ci = n.contentIntent
        val btns: List<ActionBtn> = if (feat("actions")) {
            acts.filter { !it.title.isNullOrBlank() }
                .take(3)
                .map { ActionBtn(it.title.toString(), it) }
        } else emptyList()
        present(
            Spec(
                tag = "notif",
                title = t.ifBlank { "Notifikasi" },
                sub = text,
                icon = iconFor(sbn),
                onTap = { try { ci?.send() } catch (e: Exception) {} },
                actions = btns
            ),
            if (btns.isNotEmpty()) 8000 else 4000
        )

        // Opsional: hapus notifikasi aslinya supaya popup bawaan HP tidak muncul ganda
        if (prefs.getBoolean("autoclear", false)) {
            val key = sbn.key
            handler.postDelayed({
                try { cancelNotification(key) } catch (e: Exception) {}
            }, 150)
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        if (sbn.key == callKey) {
            callKey = null
            incomingSpec = null
            callActive = false
            handler.removeCallbacks(tick)
            handler.post { showBase() }
        }
    }

    // ---------------------------------------------------------------- volume, hening, bluetooth

    private val volumeReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (!feat("vol")) return
            if (i.getIntExtra("android.media.EXTRA_VOLUME_STREAM_TYPE", -1) != AudioManager.STREAM_MUSIC) return
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            val v = i.getIntExtra("android.media.EXTRA_VOLUME_STREAM_VALUE", 0)
            val frac = (v.toFloat() / max).coerceIn(0f, 1f)
            val g = when {
                v == 0 -> "🔇"
                frac < 0.34f -> "🔈"
                frac < 0.67f -> "🔉"
                else -> "🔊"
            }
            present(
                Spec(tag = "vol", title = "Volume", glyph = g,
                    mode = Mode.LEVEL, level = frac),
                1800
            )
        }
    }

    private val ringerReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (!feat("ring")) return
            val mode = i.getIntExtra(AudioManager.EXTRA_RINGER_MODE, -1)
            val (g, lvl) = when (mode) {
                AudioManager.RINGER_MODE_SILENT -> Pair("🔕", 0f)
                AudioManager.RINGER_MODE_VIBRATE -> Pair("📳", 0.4f)
                AudioManager.RINGER_MODE_NORMAL -> Pair("🔔", 1f)
                else -> return
            }
            present(
                Spec(tag = "ring", title = "Ringer", glyph = g,
                    mode = Mode.LEVEL, level = lvl),
                1800
            )
        }
    }

    private val btReceiver = object : BroadcastReceiver() {
        @Suppress("DEPRECATION")
        override fun onReceive(c: Context, i: Intent) {
            if (!feat("bt")) return
            val dev: BluetoothDevice? = if (Build.VERSION.SDK_INT >= 33)
                i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
            else
                i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
            val name = try { dev?.name } catch (e: SecurityException) { null } ?: "Perangkat Bluetooth"
            when (i.action) {
                BluetoothDevice.ACTION_ACL_CONNECTED ->
                    present(Spec(tag = "bt", title = "Terhubung", sub = name, glyph = "🎧"), 3000)
                BluetoothDevice.ACTION_ACL_DISCONNECTED ->
                    present(Spec(tag = "bt", title = "Terputus", sub = name, glyph = "🎧"), 3000)
            }
        }
    }

    // ---------------------------------------------------------------- musik

    private val sessionListener = MediaSessionManager.OnActiveSessionsChangedListener { list ->
        bindControllers(list ?: emptyList())
    }

    private fun bindControllers(list: List<MediaController>) {
        for (c in list) {
            if (callbacks.containsKey(c)) continue
            val cb = object : MediaController.Callback() {
                override fun onMetadataChanged(metadata: MediaMetadata?) {
                    showTrack(metadata)
                }
            }
            c.registerCallback(cb, handler)
            callbacks[c] = cb
        }
    }

    private fun showTrack(m: MediaMetadata?) {
        if (m == null || !feat("music")) return
        val song = m.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty()
        val artist = m.getString(MediaMetadata.METADATA_KEY_ARTIST).orEmpty()
        if (song.isBlank()) return
        val key = "$song|$artist"
        if (key == lastTrack) return
        lastTrack = key
        val bmp = m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: m.getBitmap(MediaMetadata.METADATA_KEY_ART)
        val art: Drawable? = bmp?.let { BitmapDrawable(resources, it) }
        present(
            Spec(tag = "music", title = song, sub = artist, icon = art,
                glyph = if (art == null) "♪" else null),
            4000
        )
    }

    // ---------------------------------------------------------------- register / unregister

    private fun registerAll() {
        if (registered) return
        registered = true

        screenOn = (getSystemService(Context.POWER_SERVICE) as android.os.PowerManager).isInteractive
        val sf = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        val vf = IntentFilter("android.media.VOLUME_CHANGED_ACTION")
        val rf = IntentFilter(AudioManager.RINGER_MODE_CHANGED_ACTION)
        val bf = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(screenReceiver, sf, Context.RECEIVER_EXPORTED)
            registerReceiver(volumeReceiver, vf, Context.RECEIVER_EXPORTED)
            registerReceiver(ringerReceiver, rf, Context.RECEIVER_EXPORTED)
            registerReceiver(btReceiver, bf, Context.RECEIVER_EXPORTED)
        } else {
            registerReceiver(screenReceiver, sf)
            registerReceiver(volumeReceiver, vf)
            registerReceiver(ringerReceiver, rf)
            registerReceiver(btReceiver, bf)
        }

        try {
            val msm = getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
            val cn = ComponentName(this, IslandService::class.java)
            msm.addOnActiveSessionsChangedListener(sessionListener, cn)
            bindControllers(msm.getActiveSessions(cn))
        } catch (e: Exception) {
        }
    }

    private fun unregisterAll() {
        if (!registered) return
        registered = false
        try { unregisterReceiver(screenReceiver) } catch (e: Exception) {}
        try { unregisterReceiver(volumeReceiver) } catch (e: Exception) {}
        try { unregisterReceiver(ringerReceiver) } catch (e: Exception) {}
        try { unregisterReceiver(btReceiver) } catch (e: Exception) {}
        try {
            val msm = getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
            msm.removeOnActiveSessionsChangedListener(sessionListener)
        } catch (e: Exception) {}
        for ((c, cb) in callbacks) {
            try { c.unregisterCallback(cb) } catch (e: Exception) {}
        }
        callbacks.clear()
    }
}
