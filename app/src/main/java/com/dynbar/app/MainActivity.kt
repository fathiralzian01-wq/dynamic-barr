package com.dynbar.app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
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
            text = "Dynamic Bar\n\nBerikan semua izin di bawah (urut 1-4), lalu coba tombol tes."
            textSize = 16f
            setPadding(0, 0, 0, 32)
        })

        fun btn(label: String, action: () -> Unit) {
            root.addView(Button(this).apply {
                text = label
                setOnClickListener { action() }
            })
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

        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
}
