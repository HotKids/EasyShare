package me.pipi.easyshare.utils

import android.content.Intent
import me.pipi.easyshare.BuildConfig

object ServiceState {
    const val ACTION_STOP_SERVICE = "${BuildConfig.APPLICATION_ID}.STOP_SERVICE"
    const val ACTION_BUSY_CHANGED = "${BuildConfig.APPLICATION_ID}.BUSY_CHANGED"

    fun getStopIntent() = Intent(ACTION_STOP_SERVICE).setPackage(BuildConfig.APPLICATION_ID)

    fun getBusyChangedIntent(busy: Boolean) = Intent(ACTION_BUSY_CHANGED).apply {
        setPackage(BuildConfig.APPLICATION_ID)
        putExtra("busy", busy)
    }
}
