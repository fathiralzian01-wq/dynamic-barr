package com.dynbar.app

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.telecom.TelecomManager
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private val refreshers = mutableListOf<() -> Unit>()

    // palet warna (diisi di onCreate sesuai tema)
    private var dark = false
    private var cBg = 0
    private var cCard = 0
    private var cText = 0
    private var cSub = 0
    private var cBtn = 0
    private val cAccent = Color.parseColor("#0A84FF")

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

    private fun a11yOk(): Boolean {
        val flat = Settings.Secure.getString(
            contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: ""
        return flat.contains("$packageName/") && flat.contains("BarAccessibilityService")
    }

    private fun batteryOk() =
        (getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(packageName)

    // ------------------------------------------------------------ UI

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // tema: 0 = ikut sistem, 1 = terang, 2 = gelap
        val mode = getSharedPreferences("ui", Context.MODE_PRIVATE).getInt("theme", 0)
        val systemDark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        dark = when (mode) { 1 -> false; 2 -> true; else -> systemDark }
        if (dark) {
            cBg = Color.parseColor("#000000"); cCard = Color.parseColor("#1C1C1E")
            cText = Color.WHITE; cSub = Color.parseColor("#8E8E93"); cBtn = Color.parseColor("#3A3A3C")
        } else {
            cBg = Color.parseColor("#F2F2F7"); cCard = Color.WHITE
            cText = Color.BLACK; cSub = Color.parseColor("#6D6D72"); cBtn = Color.parseColor("#1C1C1E")
        }
        window.statusBarColor = cBg
        window.navigationBarColor = cBg
        var flags = window.decorView.systemUiVisibility
        val light = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        flags = if (dark) flags and light.inv() else flags or light
        window.decorView.systemUiVisibility = flags

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(48), dp(20), dp(32))
            setBackgroundColor(cBg)
        }

        root.addView(TextView(this).apply {
            text = "Dynamic Bar"
            textSize = 30f
            setTypeface(null, Typeface.BOLD)
            setTextColor(cText)
        })
        root.addView(TextView(this).apply {
            text = "Berikan semua izin di bawah sampai bertanda ✓ hijau."
            textSize = 14f
            setTextColor(cSub)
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
        permRow(root, "Aksesibilitas (untuk menutup jam & baterai)",
            "Agar bar tampil di atas status bar. Aktifkan Dynamic Bar di daftar layanan.", { a11yOk() }) {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        root.addView(TextView(this).apply {
            text = "Izin abu-abu / tidak bisa digeser?"
            textSize = 13f
            setTextColor(cAccent)
            setPadding(dp(4), dp(12), 0, 0)
            setOnClickListener {
                startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
                )
                toast("Titik tiga kanan atas → Izinkan setelan terbatas")
            }
        })

        sectionTitle(root, "Tema")
        themeSelector(root, mode)

        sectionTitle(root, "Coba")
        button(root, "Tes notifikasi") {
            val s = IslandService.instance
            if (s == null) toast("Aktifkan akses notifikasi dulu")
            else s.show("Dynamic Bar", "Tes berhasil", null)
        }
        button(root, "Tes panggilan berlangsung") {
            val s = IslandService.instance
            if (s == null) toast("Aktifkan akses notifikasi dulu")
            else s.demoCall()
        }
        button(root, "Tes volume") {
            val s = IslandService.instance
            if (s == null) toast("Aktifkan akses notifikasi dulu")
            else s.demoVolume()
        }
        button(root, "Tes mode hening") {
            val s = IslandService.instance
            if (s == null) toast("Aktifkan akses notifikasi dulu")
            else s.demoRinger()
        }
        button(root, "Tes telepon masuk") {
            val s = IslandService.instance
            if (s == null) toast("Aktifkan akses notifikasi dulu")
            else s.show("Budi", "WhatsApp Audio", null, call = true, durationMs = 6000)
        }

        sectionTitle(root, "Fitur (aktif / nonaktif)")
        toggleRow(root, "Notifikasi masuk", "Pesan dan notifikasi aplikasi", "f_notif", true)
        toggleRow(root, "Tombol aksi di notifikasi", "Balas, Tandai sudah dibaca, Senyapkan, dll tampil di kartu bar. Balas butuh keyboard di overlay, bisa tidak berfungsi di sebagian HP.", "f_actions", true)
        toggleRow(root, "Hapus popup bawaan HP", "Notifikasi asli dihapus setelah tampil di bar, jadi tidak ganda. Tapi pesannya juga hilang dari bar notifikasi.", "autoclear", false)
        toggleRow(root, "Telepon masuk", "Banner dengan tombol tolak dan terima", "f_call", true)
        toggleRow(root, "Panggilan berlangsung", "Durasi dan gelombang suara", "f_active", true)
        toggleRow(root, "Volume", "Indikator saat volume diubah", "f_vol", true)
        toggleRow(root, "Ringer (hening / getar)", "Saat mode dering diganti", "f_ring", true)
        toggleRow(root, "Bluetooth", "Saat perangkat terhubung atau terputus", "f_bt", true)
        toggleRow(root, "Musik", "Judul lagu saat berganti", "f_music", true)
        toggleRow(root, "Lebarkan penuh saat telepon / volume / hening", "Bar melebar hampir selebar layar sehingga jam & baterai tertutup (tanpa strip hitam). Butuh izin Aksesibilitas.", "cover", true)

        sectionTitle(root, "Tampilan ganda (bawaan HP)")
        root.addView(TextView(this).apply {
            text = "Android tidak mengizinkan aplikasi memblokir banner bawaan HP. Matikan banner bawaannya lewat setelan notifikasi:"
            textSize = 13f
            setTextColor(cSub)
            setPadding(dp(4), dp(8), dp(4), 0)
        })
        button(root, "Matikan banner bawaan panggilan") {
            val pkg = try {
                (getSystemService(Context.TELECOM_SERVICE) as TelecomManager).defaultDialerPackage
            } catch (e: Exception) { null }
            if (pkg == null) toast("Aplikasi Telepon tidak ditemukan")
            else startActivity(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, pkg)
            )
        }
        root.addView(TextView(this).apply {
            text = "Di halaman itu pilih kategori \"Panggilan masuk\" lalu matikan opsi muncul di layar / pop-up (bukan mematikan seluruh notifikasi). Untuk notifikasi aplikasi lain (WhatsApp dll): Pengaturan → Notifikasi → pilih aplikasi → matikan notifikasi mengambang / pop-up."
            textSize = 13f
            setTextColor(cSub)
            setPadding(dp(4), dp(8), dp(4), 0)
        })

        sectionTitle(root, "Tampilan bar")
        toggleRow(root, "Selalu tampil", "Bar kecil tetap ada di layar, melebar saat ada kejadian. Matikan untuk lebih hemat baterai.", "perm", true)
        toggleRow(root, "Mode hemat baterai", "Animasi lebih sederhana dan gelombang suara lebih jarang digambar. Bar otomatis dimatikan saat layar mati.", "eco", true)
        slider(root, "Panjang bar diam", "iw", 60, 200, 120)
        slider(root, "Tinggi bar diam", "ih", 12, 60, 34)
        slider(root, "Panjang saat melebar", "w", 120, 400, 280)
        slider(root, "Tinggi: notifikasi, musik, Bluetooth", "h", 28, 120, 56)
        slider(root, "Tinggi: volume & hening", "hv", 28, 120, 56, "vol")
        slider(root, "Tinggi: telepon masuk", "hc", 28, 120, 64, "call")
        slider(root, "Lengkungan sudut", "r", 0, 60, 28)
        slider(root, "Jarak dari atas layar", "y", 0, 80, 6)
        button(root, "Reset ukuran & fitur") {
            getSharedPreferences("cfg", Context.MODE_PRIVATE).edit().clear().apply()
            recreate()
        }

        setContentView(ScrollView(this).apply { addView(root) })
    }

    override fun onResume() {
        super.onResume()
        refreshers.forEach { it() }
        IslandService.instance?.refresh()
    }

    private fun themeSelector(root: LinearLayout, current: Int) {
        val ui = getSharedPreferences("ui", Context.MODE_PRIVATE)
        val labels = listOf("Otomatis", "Terang", "Gelap")
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
            background = rounded(cCard, 14)
            layoutParams = rowParams()
        }
        labels.forEachIndexed { i, l ->
            row.addView(TextView(this).apply {
                text = l
                textSize = 14f
                gravity = Gravity.CENTER
                setTextColor(if (i == current) Color.WHITE else cText)
                if (i == current) background = rounded(cAccent, 10)
                layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f)
                setOnClickListener {
                    ui.edit().putInt("theme", i).apply()
                    recreate()
                }
            })
        }
        root.addView(row)
    }

    private fun sectionTitle(root: LinearLayout, label: String) {
        root.addView(TextView(this).apply {
            text = label
            textSize = 18f
            setTypeface(null, Typeface.BOLD)
            setTextColor(cText)
            setPadding(dp(4), dp(28), 0, dp(2))
        })
    }

    private fun button(root: LinearLayout, label: String, action: () -> Unit) {
        root.addView(TextView(this).apply {
            text = label
            textSize = 15f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = rounded(cBtn, 24)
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
            setTextColor(cText)
        }
        val d = TextView(this).apply {
            text = desc
            textSize = 13f
            setTextColor(cSub)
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
            background = rounded(cCard, 16)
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

    private fun toggleRow(root: LinearLayout, label: String, desc: String, key: String, def: Boolean) {
        val prefs = getSharedPreferences("cfg", Context.MODE_PRIVATE)
        val t = TextView(this).apply {
            text = label
            textSize = 16f
            setTypeface(null, Typeface.BOLD)
            setTextColor(cText)
        }
        val d = TextView(this).apply {
            text = desc
            textSize = 13f
            setTextColor(cSub)
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            addView(t)
            addView(d)
        }
        val sw = Switch(this).apply {
            isChecked = prefs.getBoolean(key, def)
            setOnCheckedChangeListener { _, c ->
                prefs.edit().putBoolean(key, c).apply()
                IslandService.instance?.refresh()
            }
        }
        root.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = rounded(cCard, 16)
            layoutParams = rowParams()
            addView(col)
            addView(sw)
        })
    }

    private fun slider(root: LinearLayout, label: String, key: String, lo: Int, hi: Int, def: Int, kind: String = "pre") {
        val prefs = getSharedPreferences("cfg", Context.MODE_PRIVATE)
        val cur = prefs.getInt(key, def).coerceIn(lo, hi)
        val tv = TextView(this).apply {
            text = "$label: $cur dp"
            textSize = 14f
            setTextColor(cSub)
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
                        IslandService.instance?.preview(kind)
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
