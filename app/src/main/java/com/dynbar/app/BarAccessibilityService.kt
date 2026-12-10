package com.dynbar.app

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent

/**
 * Layanan ini hanya dipakai agar overlay bisa digambar DI ATAS status bar
 * (jenis jendela TYPE_ACCESSIBILITY_OVERLAY). Tidak membaca isi layar.
 */
class BarAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: BarAccessibilityService? = null
    }

    fun windowManager(): WindowManager =
        getSystemService(Context.WINDOW_SERVICE) as WindowManager

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        IslandService.instance?.rebuild()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        IslandService.instance?.rebuild()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }
}
