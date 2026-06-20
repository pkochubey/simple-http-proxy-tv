package com.simpleproxy.tv

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.net.VpnService
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.ListView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.Collections
import org.json.JSONArray
import org.json.JSONObject

class MainActivity : AppCompatActivity() {

    private lateinit var etHost: EditText
    private lateinit var etPort: EditText
    private lateinit var etUsername: EditText
    private lateinit var etPassword: EditText
    private lateinit var spinnerProxyProfile: Spinner
    private lateinit var switchAutostart: SwitchCompat
    private lateinit var btnToggleProxy: Button
    private lateinit var tvStatus: TextView
    private lateinit var lvApps: ListView
    private lateinit var tvNoApps: TextView

    private val vpnPrepareRequestCode = 2002
    private val handler = Handler(Looper.getMainLooper())
    private var statusChecker: Runnable? = null

    private data class AppItem(
        val name: String,
        val packageName: String,
        val icon: Drawable,
        var isChecked: Boolean
    )

    private data class ProxyProfile(
        val name: String,
        val protocol: String,
        val host: String,
        val port: String,
        val username: String,
        val password: String
    )

    private val proxyProfiles: List<ProxyProfile> by lazy { loadProxyProfiles() }

    private fun loadProxyProfiles(): List<ProxyProfile> {
        return try {
            val json = BufferedReader(InputStreamReader(assets.open("proxy_profiles.json"))).use { it.readText() }
            val array = JSONArray(json)
            val profiles = mutableListOf<ProxyProfile>()
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                profiles.add(ProxyProfile(
                    name = obj.getString("name"),
                    protocol = obj.optString("protocol", "http"),
                    host = obj.getString("host"),
                    port = obj.getString("port"),
                    username = obj.optString("username", ""),
                    password = obj.optString("password", "")
                ))
            }
            profiles
        } catch (e: Exception) {
            emptyList()
        }
    }

    private var appList = ArrayList<AppItem>()
    private lateinit var appAdapter: AppAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        etHost = findViewById(R.id.etHost)
        etPort = findViewById(R.id.etPort)
        etUsername = findViewById(R.id.etUsername)
        etPassword = findViewById(R.id.etPassword)
        spinnerProxyProfile = findViewById(R.id.spinnerProxyProfile)
        switchAutostart = findViewById(R.id.switchAutostart)
        btnToggleProxy = findViewById(R.id.btnToggleProxy)
        tvStatus = findViewById(R.id.tvStatus)
        lvApps = findViewById(R.id.lvApps)
        lvApps.itemsCanFocus = false
        tvNoApps = findViewById(R.id.tvNoApps)

        loadSettings()
        setupProxyProfiles()
        loadInstalledApps()

        btnToggleProxy.setOnClickListener {
            if (ProxyVpnService.isRunning) {
                stopProxyService()
            } else {
                startProxyServiceWithPermissionCheck()
            }
        }

        switchAutostart.setOnCheckedChangeListener { _, isChecked ->
            val prefs = getSharedPreferences(ProxyVpnService.PREFS_NAME, Context.MODE_PRIVATE)
            prefs.edit().putBoolean(ProxyVpnService.PREF_AUTOSTART, isChecked).apply()
        }

        statusChecker = object : Runnable {
            override fun run() {
                updateUiState()
                handler.postDelayed(this, 1000)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        statusChecker?.run()
    }

    override fun onPause() {
        super.onPause()
        statusChecker?.let { handler.removeCallbacks(it) }
    }

    override fun onStop() {
        saveSettings()
        super.onStop()
    }

    private fun loadSettings() {
        val prefs = getSharedPreferences(ProxyVpnService.PREFS_NAME, Context.MODE_PRIVATE)
        etHost.setText(prefs.getString("host", ""))
        etPort.setText(prefs.getString("port", ""))
        etUsername.setText(prefs.getString("username", ""))
        etPassword.setText(prefs.getString("password", ""))
        switchAutostart.isChecked = prefs.getBoolean(ProxyVpnService.PREF_AUTOSTART, true)
    }

    private fun saveSettings() {
        val prefs = getSharedPreferences(ProxyVpnService.PREFS_NAME, Context.MODE_PRIVATE)
        val selectedPackages = appList.filter { it.isChecked }.map { it.packageName }.toSet()
        
        prefs.edit().apply {
            putString("host", etHost.text.toString().trim())
            putString("port", etPort.text.toString().trim())
            putString("username", etUsername.text.toString().trim())
            putString("password", etPassword.text.toString().trim())
            putStringSet("selected_apps", selectedPackages)
            apply()
        }
    }

    private fun setupProxyProfiles() {
        val profileLabels = listOf(getString(R.string.select_proxy_profile)) +
            proxyProfiles.map { "${it.name} (${it.protocol.uppercase()})" }
        val adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_item,
            profileLabels
        ).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }

        spinnerProxyProfile.adapter = adapter
        spinnerProxyProfile.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(
                parent: AdapterView<*>?,
                view: View?,
                position: Int,
                id: Long
            ) {
                if (position == 0) {
                    return
                }

                applyProxyProfile(proxyProfiles[position - 1])
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
    }

    private fun applyProxyProfile(profile: ProxyProfile) {
        etHost.setText(profile.host)
        etPort.setText(profile.port)
        etUsername.setText(profile.username)
        etPassword.setText(profile.password)
        saveSettings()
    }

    private fun loadInstalledApps() {
        appList.clear()
        val pm = packageManager
        val packages = pm.getInstalledApplications(PackageManager.GET_META_DATA)
        val prefs = getSharedPreferences(ProxyVpnService.PREFS_NAME, Context.MODE_PRIVATE)
        val savedSelectedApps = prefs.getStringSet("selected_apps", emptySet()) ?: emptySet()

        for (appInfo in packages) {
            // Include system apps that have launcher capability or user-installed apps
            val isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            val launchIntent = pm.getLaunchIntentForPackage(appInfo.packageName)
            
            // Only list apps that can be launched by the user (makes it cleaner on Android TV)
            if (launchIntent != null && appInfo.packageName != packageName) {
                val label = pm.getApplicationLabel(appInfo).toString()
                val icon = pm.getApplicationIcon(appInfo)
                val isChecked = savedSelectedApps.contains(appInfo.packageName)
                appList.add(AppItem(label, appInfo.packageName, icon, isChecked))
            }
        }

        // Sort applications alphabetically
        Collections.sort(appList) { a, b -> a.name.compareTo(b.name, ignoreCase = true) }

        if (appList.isEmpty()) {
            tvNoApps.visibility = View.VISIBLE
        } else {
            tvNoApps.visibility = View.GONE
        }

        appAdapter = AppAdapter(this, appList)
        lvApps.adapter = appAdapter
        lvApps.onItemClickListener = AdapterView.OnItemClickListener { _, _, position, _ ->
            appList[position].isChecked = !appList[position].isChecked
            appAdapter.notifyDataSetChanged()
            saveSettings()
        }
    }

    private fun startProxyServiceWithPermissionCheck() {
        val host = etHost.text.toString().trim()
        val port = etPort.text.toString().trim()

        val portNumber = port.toIntOrNull()
        if (host.isEmpty() || portNumber == null || portNumber !in 1..65535) {
            Toast.makeText(this, "Please enter proxy host and port", Toast.LENGTH_SHORT).show()
            return
        }

        saveSettings()

        val vpnIntent = VpnService.prepare(this)
        if (vpnIntent != null) {
            startActivityForResult(vpnIntent, vpnPrepareRequestCode)
        } else {
            onActivityResult(vpnPrepareRequestCode, Activity.RESULT_OK, null)
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == vpnPrepareRequestCode && resultCode == Activity.RESULT_OK) {
            ProxyVpnService.start(this)
        } else if (requestCode == vpnPrepareRequestCode) {
            Toast.makeText(this, getString(R.string.vpn_permission_required), Toast.LENGTH_LONG).show()
        }
    }

    private fun stopProxyService() {
        val serviceIntent = Intent(this, ProxyVpnService::class.java).apply {
            action = ProxyVpnService.ACTION_STOP
        }
        startService(serviceIntent)
    }

    private fun updateUiState() {
        if (ProxyVpnService.isRunning) {
            tvStatus.text = getString(R.string.status_connected)
            tvStatus.setTextColor(resources.getColor(R.color.green))
            btnToggleProxy.text = getString(R.string.stop_proxy)
            btnToggleProxy.backgroundTintList = resources.getColorStateList(R.color.red)
        } else {
            tvStatus.text = getString(R.string.status_disconnected)
            tvStatus.setTextColor(resources.getColor(R.color.red))
            btnToggleProxy.text = getString(R.string.start_proxy)
            btnToggleProxy.backgroundTintList = resources.getColorStateList(R.color.accent)
        }
    }

    private class AppAdapter(
        private val context: Context,
        private val items: List<AppItem>
    ) : BaseAdapter() {

        override fun getCount(): Int = items.size
        override fun getItem(position: Int): Any = items[position]
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val view = convertView ?: LayoutInflater.from(context).inflate(R.layout.item_app, parent, false)
            val app = items[position]

            val imgIcon = view.findViewById<ImageView>(R.id.imgIcon)
            val tvAppName = view.findViewById<TextView>(R.id.tvAppName)
            val chkSelected = view.findViewById<CheckBox>(R.id.chkSelected)

            imgIcon.setImageDrawable(app.icon)
            tvAppName.text = app.name
            chkSelected.isChecked = app.isChecked

            return view
        }
    }
}
