package dev.home.kefedition

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.provider.Settings
import android.util.Log
import android.view.KeyEvent

// TCL's codes for the app buttons on the remote.
private val APPS = mapOf(
    4062 to "com.netflix.ninja",
    4065 to "com.google.android.youtube.tv",
    4099 to "com.amazon.amazonvideo.livingroom",
    4159 to "com.tcl.browser",
    4182 to "com.coupang.mobile.play",
)

private const val ANTENNA = "com.tcl.tvinput/.TDTVInputService/HW1413742848" // the id TCL's own TV app has written in

private fun target(c: Context, key: Int): Intent? = when (key) {
    // The TV button sends TCL's 4001, which TCL's TV app always turns into this one.
    KeyEvent.KEYCODE_GUIDE -> Intent("tcl.sys.intent.action.TV").setClassName("com.tcl.tv", "com.tcl.tv.TVActivity").putExtra("inputId", ANTENNA)
    4077 -> Intent(Settings.ACTION_SETTINGS)
    else -> APPS[key]?.let { c.packageManager.getLeanbackLaunchIntentForPackage(it) }
}

/**
 * Does what the remote's app, TV and settings buttons should do. The TV leaves them to Google's home app, which is
 * turned off, but it also announces every button that is pressed.
 */
class AppButtons : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val key = i.getIntExtra("keycode", 0)
        try {
            c.startActivity((target(c, key) ?: return).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) { // app removed or disabled
            Log.w("KefEdition", "open failed: $key", e)
        }
    }

    /** Listens to the TV itself only: other apps do not have the permission named here. */
    fun listen(c: Context) = c.registerReceiver(this, IntentFilter("tcl.sys.intent.action.USERSTATE_KEYDOWN"), "android.permission.DEVICE_POWER", null)
}
