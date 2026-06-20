package com.simpleproxy.tv

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.core.app.NotificationCompat
import java.net.URLEncoder
import kotlin.concurrent.thread

class ProxyVpnService : VpnService() {

    companion object {
        const val ACTION_START = "com.simpleproxy.tv.START"
        const val ACTION_STOP = "com.simpleproxy.tv.STOP"
        const val PREFS_NAME = "proxy_settings"
        const val PREF_AUTOSTART = "autostart"
        private const val NOTIFICATION_ID = 1001
        private const val CHANNEL_ID = "proxy_vpn_service"
        private const val TAG = "ProxyVpnService"
        
        @Volatile
        var isRunning = false
            private set

        fun hasCompleteConfiguration(context: Context): Boolean {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val host = prefs.getString("host", "").orEmpty().trim()
            val port = prefs.getString("port", "").orEmpty().toIntOrNull()
            return host.isNotEmpty() && port != null && port in 1..65535
        }

        fun start(context: Context) {
            val intent = Intent(context, ProxyVpnService::class.java).apply {
                action = ACTION_START
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }

    private var tunInterface: ParcelFileDescriptor? = null
    private var engineThread: Thread? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        Log.d(TAG, "onStartCommand action: $action")
        
        when (action) {
            ACTION_START -> startVpn()
            ACTION_STOP -> stopVpn()
            null -> {
                val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                if (prefs.getBoolean("enabled", false)) {
                    startVpn()
                }
            }
        }
        
        return START_STICKY
    }

    override fun onDestroy() {
        stopVpn()
        super.onDestroy()
    }

    private fun startVpn() {
        if (isRunning) {
            Log.d(TAG, "Service is already running")
            return
        }

        Log.d(TAG, "Starting VPN...")
        createNotificationChannel()
        startForeground(NOTIFICATION_ID, buildNotification())

        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val host = prefs.getString("host", "") ?: ""
        val port = prefs.getString("port", "") ?: ""
        val username = prefs.getString("username", "") ?: ""
        val password = prefs.getString("password", "") ?: ""
        val selectedApps = prefs.getStringSet("selected_apps", emptySet()) ?: emptySet()

        val portNumber = port.toIntOrNull()
        if (host.isEmpty() || portNumber == null || portNumber !in 1..65535) {
            Log.e(TAG, "Proxy configuration is incomplete")
            stopSelf()
            return
        }

        try {
            val builder = Builder()
                .setSession("SimpleProxy")
                .addAddress("10.0.0.1", 32)
                .addRoute("0.0.0.0", 0) // Route all IPv4 traffic (filtered by app limits)

            // Limit VPN to selected applications
            if (selectedApps.isNotEmpty()) {
                var addedAny = false
                for (packageName in selectedApps) {
                    try {
                        builder.addAllowedApplication(packageName)
                        addedAny = true
                        Log.d(TAG, "Routing app: $packageName")
                    } catch (e: Exception) {
                        Log.w(TAG, "Failed to allow app $packageName: ${e.message}")
                    }
                }
                // If the list was not empty but all apps failed, fallback to all (or stop)
                if (!addedAny) {
                    Log.e(TAG, "No valid apps allowed")
                    stopSelf()
                    return
                }
            } else {
                Log.d(TAG, "No apps selected. Routing all applications.")
            }

            tunInterface = builder.establish()
            if (tunInterface == null) {
                Log.e(TAG, "Failed to establish TUN interface")
                stopSelf()
                return
            }

            isRunning = true

            // Format proxy connection string
            // Scheme is http://[user:pass@]host:port
            val proxyUrl = StringBuilder("http://")
            if (username.isNotEmpty()) {
                val encodedUser = URLEncoder.encode(username, "UTF-8")
                proxyUrl.append(encodedUser)
                if (password.isNotEmpty()) {
                    val encodedPass = URLEncoder.encode(password, "UTF-8")
                    proxyUrl.append(":").append(encodedPass)
                }
                proxyUrl.append("@")
            }
            proxyUrl.append(host).append(":").append(port)

            val fd = tunInterface!!.fd
            Log.d(TAG, "TUN FD: $fd, Proxy: http://[redacted]@$host:$port")

            engineThread = thread(start = true, name = "Tun2SocksEngine") {
                try {
                    val key = engine.Key().apply {
                        setMark(0)
                        setMTU(1500)
                        setDevice("fd://$fd")
                        setInterface("")
                        setLogLevel("debug")
                        setProxy(proxyUrl.toString())
                    }
                    
                    engine.Engine.insert(key)
                    Log.d(TAG, "Starting native tun2socks engine...")
                    engine.Engine.start()
                } catch (e: Exception) {
                    Log.e(TAG, "Error in native engine thread", e)
                    stopSelf()
                }
            }

            // Save active running state in preferences
            prefs.edit().putBoolean("enabled", true).apply()

        } catch (e: Exception) {
            Log.e(TAG, "Error establishing VPN service", e)
            stopSelf()
        }
    }

    private fun stopVpn() {
        if (isRunning) {
            Log.d(TAG, "Stopping VPN...")

            try {
                engine.Engine.stop()
            } catch (e: Exception) {
                Log.e(TAG, "Error stopping native engine", e)
            }
        }

        try {
            tunInterface?.close()
        } catch (e: Exception) {
            Log.e(TAG, "Error closing TUN interface", e)
        }
        tunInterface = null

        isRunning = false
        stopForeground(true)
        stopSelf()

        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean("enabled", false).apply()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val serviceChannel = NotificationChannel(
                CHANNEL_ID,
                "Simple Proxy VPN Status Channel",
                NotificationManager.IMPORTANCE_DEFAULT
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(serviceChannel)
        }
    }

    private fun buildNotification(): Notification {
        val notificationIntent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this, 0, notificationIntent,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Proxy Tunnel Active")
            .setContentText("Routing selected apps to HTTP proxy")
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentIntent(pendingIntent)
            .build()
    }
}
