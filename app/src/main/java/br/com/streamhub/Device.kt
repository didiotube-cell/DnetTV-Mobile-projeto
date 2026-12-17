package br.com.streamhub

import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration

/** Descobre se o aparelho é uma TV/box (interface com D-pad) ou um celular/tablet (interface por toque). */
object Device {
    fun isTv(c: Context): Boolean {
        val um = c.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
        if (um?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION) return true
        val pm = c.packageManager
        return pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK) ||
            pm.hasSystemFeature("android.software.leanback_only") ||
            pm.hasSystemFeature(PackageManager.FEATURE_TELEVISION)
    }
}
