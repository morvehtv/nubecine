package com.nubecine.tv

import android.app.Activity
import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import android.view.View

/** Utilidades comunes de la app */
object App {
    fun prefs(c: Context) = c.getSharedPreferences("nubecine", Context.MODE_PRIVATE)

    fun isTv(c: Context): Boolean =
        (c.getSystemService(Context.UI_MODE_SERVICE) as UiModeManager).currentModeType == Configuration.UI_MODE_TYPE_TELEVISION ||
            c.packageManager.hasSystemFeature("android.software.leanback") ||
            c.packageManager.hasSystemFeature("amazon.hardware.fire_tv")

    /** Pantalla completa, sin barras del sistema */
    fun immersive(a: Activity) {
        try {
            val decor = a.window.decorView // crea la ventana si aún no existe (si no, Android 11+ falla)
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                decor.windowInsetsController?.let {
                    it.hide(android.view.WindowInsets.Type.statusBars() or android.view.WindowInsets.Type.navigationBars())
                    it.systemBarsBehavior = android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                }
            } else {
                @Suppress("DEPRECATION")
                decor.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            }
        } catch (_: Exception) { /* no es imprescindible */ }
    }
}
