package com.dynbar.app

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private val refreshers = mutableListOf<() -> Unit>()

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun rounded(color: Int, r: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(r).toFloat()
    }

    private fun rowParams() = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
    ).apply { topMargin = dp(10) }

    // ------------------------------------------------------------ status izin

    private fun overlayOk() = Settings.canDrawOverlays(this)

    private fun listenerOk(): Boolean {
        val flat = Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: ""
        return flat.contains(packageName)
    }

    private fun runtimePerms(): List<String> {
        val l = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= 31) l.add(Manifest.permission.BLUETOOTH_CONNECT)
        if (Build.VERSION.SDK_INT >= 33) l.add(Manifest.permission.POST_NOTIFICATIONS)
        return l
    }

    private fun runtimeOk() = runtimePerms().all {
        checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
    }

    private fun batteryOk() =
        (getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(packageName)

    // ------------------------------------------------------------ UI

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(48), dp(20), dp(32))
            setBackgroundColor(Color.parseColor("#F2F2F7"))
        }

        root.addView(TextView(this).apply {
            text = "Dynamic Bar"
            textSize = 30f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.BLACK)
        })
        root.addView(TextView(this).apply {
            text = "Berikan semua izin di bawah sampai bertanda ✓ hijau."
            textSize = 14f
            setTextColor(Color.DKGRAY)
            setPadding(0, dp(4), 0, dp(8))
        })

        permRow(root, "Tampil di atas aplikasi lain", "Agar bar bisa muncul di atas layar", { overlayOk() }) {
            startActivity(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            )
        }
        permRow(root, "Akses notifikasi", "Untuk notifikasi, telepon, dan musik", { listenerOk() }) {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        permRow(root, "Bluetooth & notifikasi", "Untuk nama perangkat Bluetooth", { runtimeOk() }) {
            val l = runtimePerms()
            if (l.isEmpty()) toast("Izin ini tidak diperlukan di versi Android Anda")
            else requestPermissions(l.toTypedArray(), 1)
        }
        permRow(root, "Baterai tanpa batasan", "Agar tidak dimatikan sistem", { batteryOk() }) {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }

        root.addView(TextView(this).apply {
            text = "Izin abu-abu / tidak bisa digeser?"
            textSize = 13f
            setTextColor(Color.parseColor("#0A84FF"))
            setPadding(dp(4), dp(12), 0, 0)
            setOnClickListener {
                startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
                )
                toast("Titik tiga kanan atas → Izinkan setelan terbatas")
            }
        })

        sectionTitle(root, "Coba")
        button(root, "Tes notifikasi") {
            val s = IslandService.instance
            if (s == null) toast("Aktifkan akses notifikasi dulu")
            else s.show("Dynamic Bar", "Tes berhasil", null)
        }
        button(root, "Tes telepon masuk") {
            val s = IslandService.instance
            if (s == null) toast("Aktifkan akses notifikasi dulu")
            else s.show("Budi", "Panggilan masuk", null, call = true, durationMs = 6000)
        }

        sectionTitle(root, "Ukuran (geser, langsung terlihat)")
        slider(root, "Panjang", "w", 120, 400, 280)
        slider(root, "Tinggi", "h", 48, 120, 56)
        slider(root, "Lengkungan sudut", "r", 0, 60, 28)
        slider(root, "Jarak dari atas layar", "y", 0, 80, 6)
        button(root, "Reset ukuran") {
            getSharedPreferences("cfg", Context.MODE_PRIVATE).edit().clear().apply()
            recreate()
        }

        setContentView(ScrollView(this).apply { addView(root) })
    }

    override fun onResume() {
        super.onResume()
        refreshers.forEach { it() }
    }

    private fun sectionTitle(root: LinearLayout, label: String) {
        root.addView(TextView(this).apply {
            text = label
            textSize = 18f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.BLACK)
            setPadding(dp(4), dp(28), 0, dp(2))
        })
    }

    private fun button(root: LinearLayout, label: String, action: () -> Unit) {
        root.addView(TextView(this).apply {
            text = label
            textSize = 15f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = rounded(Color.parseColor("#1C1C1E"), 24)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48)
            ).apply { topMargin = dp(10) }
            setOnClickListener { action() }
        })
    }

    private fun permRow(
        root: LinearLayout, label: String, desc: String,
        granted: () -> Boolean, action: () -> Unit
    ) {
        val badge = TextView(this).apply {
            gravity = Gravity.CENTER
            textSize = 16f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(dp(32), dp(32))
        }
        val t = TextView(this).apply {
            text = label
            textSize = 16f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.BLACK)
        }
        val d = TextView(this).apply {
            text = desc
            textSize = 13f
            setTextColor(Color.GRAY)
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            ).apply { marginStart = dp(14) }
            addView(t)
            addView(d)
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = rounded(Color.WHITE, 16)
            layoutParams = rowParams()
            setOnClickListener { action() }
            addView(badge)
            addView(col)
        }
        val refresh = {
            val ok = granted()
            badge.text = if (ok) "✓" else "!"
            badge.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor(if (ok) "#34C759" else "#FF9500"))
            }
        }
        refreshers.add(refresh)
        refresh()
        root.addView(row)
    }

    private fun slider(root: LinearLayout, label: String, key: String, lo: Int, hi: Int, def: Int) {
        val prefs = getSharedPreferences("cfg", Context.MODE_PRIVATE)
        val cur = prefs.getInt(key, def).coerceIn(lo, hi)
        val tv = TextView(this).apply {
            text = "$label: $cur dp"
            textSize = 14f
            setTextColor(Color.DKGRAY)
            setPadding(dp(4), dp(16), 0, 0)
        }
        val sb = SeekBar(this).apply {
            this.max = hi - lo
            progress = cur - lo
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                    val v = p + lo
                    tv.text = "$label: $v dp"
                    if (fromUser) {
                        prefs.edit().putInt(key, v).apply()
                        IslandService.instance?.show("Pratinjau", "$label $v dp", null, durationMs = 2500)
                    }
                }
                override fun onStartTrackingTouch(s: SeekBar) {}
                override fun onStopTrackingTouch(s: SeekBar) {}
            })
        }
        root.addView(tv)
        root.addView(sb)
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
}
