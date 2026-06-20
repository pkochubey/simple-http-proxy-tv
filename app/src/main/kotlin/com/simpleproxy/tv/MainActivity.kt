package com.simpleproxy.tv

import android.app.Activity
import android.content.Context
import android.content.Intent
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
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.content.ContextCompat
import com.simpleproxy.tv.databinding.ActivityMainBinding
import com.simpleproxy.tv.databinding.ItemAppBinding
import java.util.Locale
import org.json.JSONArray

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val handler = Handler(Looper.getMainLooper())
    private val appList = mutableListOf<AppItem>()
    private val proxyProfiles by lazy(::loadProxyProfiles)
    private lateinit var appAdapter: AppAdapter

    private val vpnPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            ProxyVpnService.start(this)
        } else {
            Toast.makeText(
                this,
                R.string.vpn_permission_required,
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private val statusChecker = object : Runnable {
        override fun run() {
            updateUiState()
            handler.postDelayed(this, STATUS_UPDATE_INTERVAL_MS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.lvApps.itemsCanFocus = false

        loadSettings()
        setupProxyProfiles()
        loadInstalledApps()

        binding.btnToggleProxy.setOnClickListener {
            if (ProxyVpnService.isRunning) {
                stopProxyService()
            } else {
                startProxyServiceWithPermissionCheck()
            }
        }

        binding.switchAutostart.setOnCheckedChangeListener { _, isChecked ->
            preferences.edit()
                .putBoolean(ProxyVpnService.PREF_AUTOSTART, isChecked)
                .apply()
        }
    }

    override fun onResume() {
        super.onResume()
        handler.removeCallbacks(statusChecker)
        statusChecker.run()
    }

    override fun onPause() {
        handler.removeCallbacks(statusChecker)
        super.onPause()
    }

    override fun onStop() {
        saveSettings()
        super.onStop()
    }

    private val preferences
        get() = getSharedPreferences(ProxyVpnService.PREFS_NAME, Context.MODE_PRIVATE)

    private fun loadSettings() {
        with(binding) {
            etHost.setText(preferences.getString(PREF_HOST, ""))
            etPort.setText(preferences.getString(PREF_PORT, ""))
            etUsername.setText(preferences.getString(PREF_USERNAME, ""))
            etPassword.setText(preferences.getString(PREF_PASSWORD, ""))
            switchAutostart.isChecked = preferences.getBoolean(
                ProxyVpnService.PREF_AUTOSTART,
                true
            )
        }
    }

    private fun saveSettings() {
        val selectedPackages = appList
            .asSequence()
            .filter(AppItem::isChecked)
            .map(AppItem::packageName)
            .toSet()

        preferences.edit().apply {
            putString(PREF_HOST, binding.etHost.text?.toString().orEmpty().trim())
            putString(PREF_PORT, binding.etPort.text?.toString().orEmpty().trim())
            putString(PREF_USERNAME, binding.etUsername.text?.toString().orEmpty().trim())
            putString(PREF_PASSWORD, binding.etPassword.text?.toString().orEmpty().trim())
            putStringSet(PREF_SELECTED_APPS, selectedPackages)
            apply()
        }
    }

    private fun loadProxyProfiles(): List<ProxyProfile> = runCatching {
        val json = assets.open(PROXY_PROFILES_FILE)
            .bufferedReader()
            .use { it.readText() }
        val profilesJson = JSONArray(json)

        buildList {
            repeat(profilesJson.length()) { index ->
                val profileJson = profilesJson.getJSONObject(index)
                add(
                    ProxyProfile(
                        name = profileJson.getString("name"),
                        protocol = profileJson.optString("protocol", "http"),
                        host = profileJson.getString("host"),
                        port = profileJson.getString("port"),
                        username = profileJson.optString("username"),
                        password = profileJson.optString("password")
                    )
                )
            }
        }
    }.getOrElse { emptyList() }

    private fun setupProxyProfiles() {
        val profileLabels = buildList {
            add(getString(R.string.select_proxy_profile))
            addAll(
                proxyProfiles.map {
                    "${it.name} (${it.protocol.uppercase(Locale.ROOT)})"
                }
            )
        }

        binding.spinnerProxyProfile.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_item,
            profileLabels
        ).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }

        binding.spinnerProxyProfile.onItemSelectedListener =
            object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(
                    parent: AdapterView<*>?,
                    view: View?,
                    position: Int,
                    id: Long
                ) {
                    if (position > 0) {
                        applyProxyProfile(proxyProfiles[position - 1])
                    }
                }

                override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            }
    }

    private fun applyProxyProfile(profile: ProxyProfile) {
        with(binding) {
            etHost.setText(profile.host)
            etPort.setText(profile.port)
            etUsername.setText(profile.username)
            etPassword.setText(profile.password)
        }
        saveSettings()
    }

    private fun loadInstalledApps() {
        val savedSelectedApps = preferences
            .getStringSet(PREF_SELECTED_APPS, emptySet())
            .orEmpty()

        appList.clear()
        appList += packageManager
            .getInstalledApplications(PackageManager.GET_META_DATA)
            .asSequence()
            .filter { appInfo ->
                appInfo.packageName != packageName &&
                    packageManager.getLaunchIntentForPackage(appInfo.packageName) != null
            }
            .map { appInfo ->
                AppItem(
                    name = packageManager.getApplicationLabel(appInfo).toString(),
                    packageName = appInfo.packageName,
                    icon = packageManager.getApplicationIcon(appInfo),
                    isChecked = appInfo.packageName in savedSelectedApps
                )
            }
            .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER, AppItem::name))
            .toList()

        binding.tvNoApps.visibility = if (appList.isEmpty()) View.VISIBLE else View.GONE

        appAdapter = AppAdapter(this, appList)
        binding.lvApps.adapter = appAdapter
        binding.lvApps.onItemClickListener =
            AdapterView.OnItemClickListener { _, _, position, _ ->
                appList[position].isChecked = !appList[position].isChecked
                appAdapter.notifyDataSetChanged()
                saveSettings()
            }
    }

    private fun startProxyServiceWithPermissionCheck() {
        val host = binding.etHost.text?.toString().orEmpty().trim()
        val port = binding.etPort.text?.toString().orEmpty().trim().toIntOrNull()

        if (host.isEmpty() || port == null || port !in VALID_PORT_RANGE) {
            Toast.makeText(this, R.string.invalid_proxy_address, Toast.LENGTH_SHORT).show()
            return
        }

        saveSettings()

        val permissionIntent = VpnService.prepare(this)
        if (permissionIntent != null) {
            vpnPermissionLauncher.launch(permissionIntent)
        } else {
            ProxyVpnService.start(this)
        }
    }

    private fun stopProxyService() {
        startService(
            Intent(this, ProxyVpnService::class.java).apply {
                action = ProxyVpnService.ACTION_STOP
            }
        )
    }

    private fun updateUiState() {
        val isRunning = ProxyVpnService.isRunning
        val statusColor = if (isRunning) R.color.green else R.color.red
        val buttonColor = if (isRunning) R.color.red else R.color.accent

        binding.tvStatus.apply {
            setText(if (isRunning) R.string.status_connected else R.string.status_disconnected)
            setTextColor(ContextCompat.getColor(this@MainActivity, statusColor))
        }
        binding.btnToggleProxy.apply {
            setText(if (isRunning) R.string.stop_proxy else R.string.start_proxy)
            backgroundTintList = AppCompatResources.getColorStateList(
                this@MainActivity,
                buttonColor
            )
        }
    }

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

    private class AppAdapter(
        context: Context,
        private val items: List<AppItem>
    ) : BaseAdapter() {

        private val inflater = LayoutInflater.from(context)

        override fun getCount(): Int = items.size

        override fun getItem(position: Int): AppItem = items[position]

        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val itemBinding = if (convertView == null) {
                ItemAppBinding.inflate(inflater, parent, false).also {
                    it.root.tag = it
                }
            } else {
                convertView.tag as ItemAppBinding
            }

            getItem(position).let { app ->
                itemBinding.imgIcon.setImageDrawable(app.icon)
                itemBinding.tvAppName.text = app.name
                itemBinding.chkSelected.isChecked = app.isChecked
            }

            return itemBinding.root
        }
    }

    private companion object {
        const val PREF_HOST = "host"
        const val PREF_PORT = "port"
        const val PREF_USERNAME = "username"
        const val PREF_PASSWORD = "password"
        const val PREF_SELECTED_APPS = "selected_apps"
        const val PROXY_PROFILES_FILE = "proxy_profiles.json"
        const val STATUS_UPDATE_INTERVAL_MS = 1_000L
        val VALID_PORT_RANGE = 1..65_535
    }
}
