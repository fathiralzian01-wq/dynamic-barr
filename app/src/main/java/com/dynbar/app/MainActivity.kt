package com.dynbar.app

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 96, 48, 48)
        }
        root.addView(TextView(this).apply {
            text = "Dynamic Bar\n\nLangkah 0: kalau tombol izin abu-abu, buka Info aplikasi → titik tiga kanan atas → Izinkan setelan terbatas. Lalu lakukan langkah 1-4."
            textSize = 16f
            setPadding(0, 0, 0, 32)
        })

        fun btn(label: String, action: () -> Unit) {
            root.addView(Button(this).apply {
                text = label
                setOnClickListener { action() }
            })
        }

        btn("0. Buka info aplikasi (Izinkan setelan terbatas)") {
            startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
            )
        }
        btn("1. Izin tampil di atas aplikasi lain") {
            startActivity(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            )
        }
        btn("2. Izin akses notifikasi") {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        btn("3. Izin Bluetooth & notifikasi") {
            val list = mutableListOf<String>()
            if (Build.VERSION.SDK_INT >= 31) list.add(Manifest.permission.BLUETOOTH_CONNECT)
            if (Build.VERSION.SDK_INT >= 33) list.add(Manifest.permission.POST_NOTIFICATIONS)
            if (list.isNotEmpty()) requestPermissions(list.toTypedArray(), 1)
        }
        btn("4. Baterai tanpa batasan") {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
        btn("Tes notifikasi") {
            val s = IslandService.instance
            if (s == null) toast("Aktifkan akses notifikasi dulu (langkah 2)")
            else s.show("Dynamic Bar", "Tes berhasil", null)
        }
        btn("Tes telepon masuk") {
            val s = IslandService.instance
            if (s == null) toast("Aktifkan akses notifikasi dulu (langkah 2)")
            else s.show("Budi", "Panggilan masuk", null, call = true, durationMs = 6000)
        }

        root.addView(TextView(this).apply {
            text = "\nUkuran Dynamic Bar (geser, hasilnya langsung terlihat)"
            textSize = 16f
        })
        slider(root, "Panjang (lebar bar)", "w", 120, 400, 280)
        slider(root, "Tinggi", "h", 48, 120, 56)
        slider(root, "Lengkungan sudut", "r", 0, 60, 28)
        slider(root, "Jarak dari atas layar", "y", 0, 80, 8)
        btn("Reset ukuran ke awal") {
            getSharedPreferences("cfg", Context.MODE_PRIVATE).edit().clear().apply()
            recreate()
        }

        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun slider(root: LinearLayout, label: String, key: String, lo: Int, hi: Int, def: Int) {
        val prefs = getSharedPreferences("cfg", Context.MODE_PRIVATE)
        val cur = prefs.getInt(key, def).coerceIn(lo, hi)
        val tv = TextView(this).apply {
            text = "$label: $cur dp"
            setPadding(0, 32, 0, 0)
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
