package com.dynbar.app

import android.app.Notification
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.Outline
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.view.animation.OvershootInterpolator
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

class IslandService : NotificationListenerService() {

    companion object {
        @Volatile
        var instance: IslandService? = null
    }

    private lateinit var wm: WindowManager
    private lateinit var params: WindowManager.LayoutParams
    private lateinit var pill: LinearLayout
    private lateinit var icon: ImageView
    private lateinit var title: TextView
    private lateinit var sub: TextView
    private lateinit var btnDecline: TextView
    private lateinit var btnAccept: TextView
    private lateinit var bg: GradientDrawable
    private val prefs by lazy { getSharedPreferences("cfg", Context.MODE_PRIVATE) }

    private val handler = Handler(Looper.getMainLooper())
    private val hideRunnable = Runnable { hide() }
    private var added = false
    private var hiding = false
    private var registered = false
    private var callKey: String? = null
    private var lastTrack: String? = null
    private val callbacks = HashMap<MediaController, MediaController.Callback>()

    private val answerRe = Regex("answer|accept|jawab|terima|angkat", RegexOption.IGNORE_CASE)
    private val declineRe = Regex("decline|reject|tolak|dismiss|tutup", RegexOption.IGNORE_CASE)

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    // ---------------------------------------------------------------- lifecycle

    override fun onCreate() {
        super.onCreate()
        instance = this
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        buildPill()
    }

    override fun onDestroy() {
        instance = null
        unregisterAll()
        hideNow()
        super.onDestroy()
    }

    override fun onListenerConnected() {
        registerAll()
    }

    override fun onListenerDisconnected() {
        unregisterAll()
    }

    // ---------------------------------------------------------------- pill UI

    private fun circle(label: String, color: Int) = TextView(this).apply {
        text = label
        setTextColor(Color.WHITE)
        textSize = 16f
        gravity = Gravity.CENTER
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
        }
        layoutParams = LinearLayout.LayoutParams(dp(36), dp(36)).apply { marginStart = dp(8) }
        visibility = View.GONE
    }

    private fun buildPill() {
        bg = GradientDrawable().apply { setColor(Color.BLACK) }
        pill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(8))
            elevation = dp(6).toFloat()
            background = bg
            setOnClickListener { hide() }
        }

        icon = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setOval(0, 0, view.width, view.height)
                }
            }
            clipToOutline = true
        }

        title = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        sub = TextView(this).apply {
            setTextColor(Color.LTGRAY)
            textSize = 12f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            ).apply { marginStart = dp(10) }
            addView(title)
            addView(sub)
        }

        btnDecline = circle("✕", Color.parseColor("#E53935"))
        btnAccept = circle("✓", Color.parseColor("#1E88E5"))

        pill.addView(icon)
        pill.addView(column)
        pill.addView(btnDecline)
        pill.addView(btnAccept)

        params = WindowManager.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(6)
            // supaya bar bisa menutupi area kamera/status bar paling atas
            if (Build.VERSION.SDK_INT >= 30) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else if (Build.VERSION.SDK_INT >= 28) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        applyConfig()
    }

    // Ukuran dibaca dari pengaturan di MainActivity (dalam dp)
    private fun applyConfig() {
        val screenW = resources.displayMetrics.widthPixels
        val w = dp(prefs.getInt("w", 280)).coerceAtMost(screenW - dp(16))
        val h = dp(prefs.getInt("h", 56))
        params.width = w
        params.y = dp(prefs.getInt("y", 6))
        pill.minimumHeight = h
        bg.cornerRadius = dp(prefs.getInt("r", 28)).toFloat()
        val ic = (h - dp(16)).coerceIn(dp(24), dp(72))
        icon.layoutParams = LinearLayout.LayoutParams(ic, ic)
        val ts = (14 + (prefs.getInt("h", 56) - 56) / 10f).coerceIn(12f, 20f)
        title.textSize = ts
        sub.textSize = ts - 2
    }

    fun show(
        t: String,
        s: String,
        d: Drawable?,
        call: Boolean = false,
        durationMs: Long = 3500,
        onAccept: (() -> Unit)? = null,
        onDecline: (() -> Unit)? = null
    ) {
        handler.post {
            handler.removeCallbacks(hideRunnable)
            hiding = false
            pill.animate().cancel()
            applyConfig()

            title.text = t
            sub.text = s
            sub.visibility = if (s.isBlank()) View.GONE else View.VISIBLE
            if (d != null) {
                icon.setImageDrawable(d)
                icon.visibility = View.VISIBLE
            } else {
                icon.visibility = View.GONE
            }
            val vis = if (call) View.VISIBLE else View.GONE
            btnAccept.visibility = vis
            btnDecline.visibility = vis
            btnAccept.setOnClickListener { onAccept?.invoke(); hide() }
            btnDecline.setOnClickListener { onDecline?.invoke(); hide() }

            if (!added) {
                try {
                    pill.alpha = 0f
                    pill.scaleX = 0.4f
                    pill.scaleY = 0.6f
                    wm.addView(pill, params)
                    added = true
                } catch (e: Exception) {
                    return@post // izin overlay belum diberikan
                }
                pill.post {
                    pill.pivotX = pill.width / 2f
                    pill.pivotY = 0f
                    pill.animate().alpha(1f).scaleX(1f).scaleY(1f)
                        .setDuration(350).setInterpolator(OvershootInterpolator(1.2f)).start()
                }
            } else {
                pill.alpha = 1f
                pill.scaleX = 1f
                pill.scaleY = 1f
                try { wm.updateViewLayout(pill, params) } catch (e: Exception) {}
            }

            if (durationMs > 0) handler.postDelayed(hideRunnable, durationMs)
        }
    }

    private fun hide() {
        handler.removeCallbacks(hideRunnable)
        if (!added) return
        hiding = true
        pill.animate().alpha(0f).scaleX(0.4f).scaleY(0.6f).setDuration(200)
            .withEndAction { if (hiding) hideNow() }.start()
    }

    private fun hideNow() {
        if (added) {
            try { wm.removeView(pill) } catch (e: Exception) {}
            added = false
        }
        hiding = false
    }

    // ---------------------------------------------------------------- notifikasi & telepon

    private fun iconFor(sbn: StatusBarNotification): Drawable? = try {
        sbn.notification.getLargeIcon()?.loadDrawable(this)
            ?: packageManager.getApplicationIcon(sbn.packageName)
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
        val isCall = n.category == Notification.CATEGORY_CALL

        if (isCall) {
            val fallback = n.fullScreenIntent != null && acts.size >= 2
            val answer = acts.firstOrNull { answerRe.containsMatchIn(it.title ?: "") }
                ?: if (fallback) acts[1] else null
            val decline = acts.firstOrNull { declineRe.containsMatchIn(it.title ?: "") }
                ?: if (fallback) acts[0] else null
            if (answer != null) {
                callKey = sbn.key
                show(
                    t.ifBlank { "Panggilan" },
                    text.ifBlank { "Panggilan masuk" },
                    iconFor(sbn),
                    call = true,
                    durationMs = 0,
                    onAccept = { send(answer) },
                    onDecline = { send(decline) }
                )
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

        show(t.ifBlank { "Notifikasi" }, text, iconFor(sbn))
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        if (sbn.key == callKey) {
            callKey = null
            handler.post { hide() }
        }
    }

    // ---------------------------------------------------------------- volume, bluetooth

    private val volumeReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (i.getIntExtra("android.media.EXTRA_VOLUME_STREAM_TYPE", -1) != AudioManager.STREAM_MUSIC) return
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            val v = i.getIntExtra("android.media.EXTRA_VOLUME_STREAM_VALUE", 0)
            val bars = (v * 10 / max).coerceIn(0, 10)
            show("Volume ${v * 100 / max}%", "█".repeat(bars) + "░".repeat(10 - bars), null, durationMs = 1500)
        }
    }

    private val btReceiver = object : BroadcastReceiver() {
        @Suppress("DEPRECATION")
        override fun onReceive(c: Context, i: Intent) {
            val dev: BluetoothDevice? = if (Build.VERSION.SDK_INT >= 33)
                i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
            else
                i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
            val name = try { dev?.name } catch (e: SecurityException) { null } ?: "Perangkat Bluetooth"
            when (i.action) {
                BluetoothDevice.ACTION_ACL_CONNECTED -> show("Bluetooth terhubung", name, null)
                BluetoothDevice.ACTION_ACL_DISCONNECTED -> show("Bluetooth terputus", name, null)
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
        if (m == null) return
        val song = m.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty()
        val artist = m.getString(MediaMetadata.METADATA_KEY_ARTIST).orEmpty()
        if (song.isBlank()) return
        val key = "$song|$artist"
        if (key == lastTrack) return
        lastTrack = key
        val bmp = m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: m.getBitmap(MediaMetadata.METADATA_KEY_ART)
        show("♪ $song", artist, bmp?.let { BitmapDrawable(resources, it) }, durationMs = 4000)
    }

    // ---------------------------------------------------------------- register / unregister

    private fun registerAll() {
        if (registered) return
        registered = true

        val vf = IntentFilter("android.media.VOLUME_CHANGED_ACTION")
        val bf = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(volumeReceiver, vf, Context.RECEIVER_EXPORTED)
            registerReceiver(btReceiver, bf, Context.RECEIVER_EXPORTED)
        } else {
            registerReceiver(volumeReceiver, vf)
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
        try { unregisterReceiver(volumeReceiver) } catch (e: Exception) {}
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
