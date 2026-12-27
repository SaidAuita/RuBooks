package com.rubooks.app.torrent

import android.content.Context

object BatteryOptimizationHelper {
    fun isIgnoringBatteryOptimizations(context: Context): Boolean = true
    fun requestIgnoreBatteryOptimizations(context: Context) {}
}
