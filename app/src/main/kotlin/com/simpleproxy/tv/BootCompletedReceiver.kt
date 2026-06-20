package com.simpleproxy.tv

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.util.Log

class BootCompletedReceiver : BroadcastReceiver() {

    companion object {
        private const val TAG = "BootCompletedReceiver"
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) {
            return
        }

        val prefs = context.getSharedPreferences(ProxyVpnService.PREFS_NAME, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(ProxyVpnService.PREF_AUTOSTART, true)) {
            Log.d(TAG, "Autostart is disabled")
            return
        }

        if (!ProxyVpnService.hasCompleteConfiguration(context)) {
            Log.w(TAG, "Proxy configuration is incomplete; boot start skipped")
            return
        }

        if (VpnService.prepare(context) != null) {
            Log.w(TAG, "VPN permission is not granted; open the app to grant it")
            return
        }

        try {
            ProxyVpnService.start(context)
            Log.d(TAG, "Proxy tunnel start requested after boot")
        } catch (e: Exception) {
            Log.e(TAG, "Unable to start proxy tunnel after boot", e)
        }
    }

}
