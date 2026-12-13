package com.camperhub.app

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.provider.Settings
import android.util.Log
import android.view.View
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.camperhub.app.server.CamperHubService
import com.camperhub.app.state.LevellingEngine
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {
    private lateinit var webView: WebView
    private lateinit var mountButton: Button
    private lateinit var levelButton: Button
    private lateinit var cancelMountButton: Button
    private lateinit var controls: LinearLayout
    private var serviceBound = false
    private var serviceStarted = false
    private var localNetworkSettingsOpen = false
    private var server: CamperHubService? = null
    private var stateJob: Job? = null
    private var imageCallback: ValueCallback<Array<Uri>>? = null
    private var currentPage: String? = null
    private val webBack = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            val history = webView.copyBackForwardList()
            val destinations = if (currentPage == "/qr") setOf("/", "/settings") else setOf("/")
            val previous = (history.currentIndex - 1 downTo 0).firstOrNull { index ->
                localPath(history.getItemAtIndex(index).url) in destinations
            }
            isEnabled = false
            if (previous != null) webView.goBackOrForward(previous - history.currentIndex)
            else webView.loadUrl("http://localhost:8080/")
        }
    }
    private val chooseImage = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        imageCallback?.onReceiveValue(uri?.let { arrayOf(it) })
        imageCallback = null
    }
    private val localNetworkPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startCamperHubService()
        else showLocalNetworkPermissionRequired()
    }
    private val nearbyPermissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (server?.propane?.hasPermissions() == true) webView.reload()
        else AlertDialog.Builder(this).setMessage(R.string.propane_permission_required)
            .setPositiveButton(android.R.string.ok, null).show()
    }
    private val sharingPermissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result.values.all { it } && result.size == 2) {
            server?.setBluetoothSharing(true)
        } else {
            AlertDialog.Builder(this).setMessage(R.string.ble_sharing_permission_required)
                .setPositiveButton(android.R.string.ok, null).show()
        }
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            if (AppMode.isCompanion(this@MainActivity) || isFinishing) return
            val service = (binder as CamperHubService.LocalBinder).service
            server = service
            stateJob = lifecycleScope.launch {
                service.telemetry.levelling.map { it.state }.distinctUntilChanged().collect { state ->
                    updateControls(state)
                }
            }
            webView.loadUrl("http://localhost:8080/")
        }

        override fun onServiceDisconnected(name: ComponentName) {
            Log.e(TAG, "CamperHub service disconnected")
            server = null
            stateJob?.cancel()
            updateControls(null)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (AppMode.isCompanion(this)) {
            stopService(Intent(this, CamperHubService::class.java))
            startActivity(Intent(this, CompanionActivity::class.java))
            finish()
            return
        }
        WindowCompat.setDecorFitsSystemWindows(window, false)
        webView = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.useWideViewPort = true
            webChromeClient = object : WebChromeClient() {
                override fun onShowFileChooser(
                    view: WebView, filePathCallback: ValueCallback<Array<Uri>>,
                    fileChooserParams: FileChooserParams
                ): Boolean {
                    val current = view.url?.let(Uri::parse)
                    if (current?.scheme != "http" || current.host != "localhost" ||
                        current.port != 8080 || current.path != "/settings") return false
                    imageCallback?.onReceiveValue(null)
                    imageCallback = filePathCallback
                    chooseImage.launch("image/*")
                    return true
                }
            }
            webViewClient = object : WebViewClient() {
                override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                    currentPage = localPath(url)
                    webBack.isEnabled = currentPage in setOf("/settings", "/level", "/qr")
                }

                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val current = view.url?.let(Uri::parse)
                    val target = request.url
                    if (target.scheme == "http" && target.host == "localhost" && target.port == 8080 &&
                        target.path == "/settings" && target.getQueryParameter("host") != "1") {
                        view.loadUrl("http://localhost:8080/settings?host=1")
                        return true
                    }
                    if (current?.scheme == "http" && current.host == "localhost" && current.port == 8080 &&
                        current.path == "/settings" && request.url.toString() == "camperhub://nearby") {
                        nearbyPermissions.launch(arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT))
                        return true
                    }
                    if (current?.scheme == "http" && current.host == "localhost" && current.port == 8080 &&
                        current.path == "/settings" && request.url.toString() == "camperhub://sharing") {
                        showBluetoothSharing()
                        return true
                    }
                    if (current?.scheme == "http" && current.host == "localhost" && current.port == 8080 &&
                        current.path == "/settings" && request.url.toString() == "camperhub://companion") {
                        showCompanionModeConfirmation()
                        return true
                    }
                    return false
                }

                override fun onPageFinished(view: WebView, url: String) {
                    val page = Uri.parse(url)
                    controls.visibility = if (page.scheme == "http" && page.host == "localhost" &&
                        page.port == 8080 && page.path == "/settings") View.VISIBLE else View.GONE
                }
            }
        }
        onBackPressedDispatcher.addCallback(this, webBack)
        mountButton = Button(this).apply { setOnClickListener { onMountClick() } }
        levelButton = Button(this).apply {
            setText(R.string.calibrate_level)
            setOnClickListener { confirmLevel() }
        }
        cancelMountButton = Button(this).apply {
            setText(R.string.cancel_mount)
            setOnClickListener {
                server?.levellingEngine?.let { engine -> performSensorAction { engine.cancelMountSetup() } }
            }
        }
        controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            visibility = View.GONE
            listOf(mountButton, levelButton, cancelMountButton).forEach {
                addView(it, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            }
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(controls)
            addView(webView, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
            ViewCompat.setOnApplyWindowInsetsListener(this) { view, insets ->
                val safeArea = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or
                        WindowInsetsCompat.Type.ime()
                )
                view.setPadding(safeArea.left, safeArea.top, safeArea.right, safeArea.bottom)
                WindowInsetsCompat.CONSUMED
            }
        })
        updateControls(null)
        if (hasLocalNetworkPermission()) startCamperHubService()
        else showLocalNetworkPermissionRationale()
    }

    private fun localPath(url: String): String? {
        val page = Uri.parse(url)
        return if (page.scheme == "http" && page.host == "localhost" && page.port == 8080) page.path else null
    }

    private fun showBluetoothSharing() {
        val service = server
        if (service == null) {
            AlertDialog.Builder(this).setMessage(R.string.solar_service_unavailable)
                .setPositiveButton(android.R.string.ok, null).show()
            return
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.ble_sharing_title)
            .setMessage("${service.bluetoothSharingStatus}\n\n${getString(R.string.ble_sharing_description)}")
            .setNegativeButton(android.R.string.cancel, null)
        if (service.bluetoothSharingEnabled) {
            dialog.setPositiveButton(R.string.ble_sharing_stop) { _, _ -> service.setBluetoothSharing(false) }
        } else {
            dialog.setPositiveButton(R.string.ble_sharing_start) { _, _ ->
                sharingPermissions.launch(arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_ADVERTISE))
            }
        }
        dialog.show()
    }

    private fun showCompanionModeConfirmation() {
        AlertDialog.Builder(this)
            .setTitle(R.string.companion_mode)
            .setMessage(R.string.companion_mode_description)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.companion_mode) { _, _ ->
                try {
                    AppMode.setCompanion(this, true)
                    stateJob?.cancel()
                    if (serviceBound) {
                        unbindService(serviceConnection)
                        serviceBound = false
                    }
                    stopService(Intent(this, CamperHubService::class.java))
                    serviceStarted = false
                    startActivity(Intent(this, CompanionActivity::class.java))
                    finish()
                } catch (error: IllegalStateException) {
                    Log.e(TAG, "Could not switch app mode", error)
                    AlertDialog.Builder(this).setMessage(error.message)
                        .setPositiveButton(android.R.string.ok, null).show()
                }
            }.show()
    }

    private fun startCamperHubService() {
        if (serviceStarted) return
        val intent = Intent(this, CamperHubService::class.java)
        startForegroundService(intent)
        serviceStarted = true
        serviceBound = bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
        if (!serviceBound) {
            Log.e(TAG, "Could not bind to CamperHub service")
            webView.loadData("Could not connect to the CamperHub service.", "text/plain", "UTF-8")
        }
    }

    private fun hasLocalNetworkPermission(): Boolean =
        Build.VERSION.SDK_INT < LOCAL_NETWORK_PERMISSION_API ||
            checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED

    private fun showLocalNetworkPermissionRationale() {
        AlertDialog.Builder(this)
            .setTitle(R.string.local_network_permission_title)
            .setMessage(R.string.local_network_permission_rationale)
            .setPositiveButton(R.string.continue_local_access) { _, _ ->
                localNetworkPermission.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
            }
            .setNegativeButton(android.R.string.cancel) { _, _ ->
                showLocalNetworkPermissionRequired()
            }
            .show()
    }

    private fun showLocalNetworkPermissionRequired() {
        AlertDialog.Builder(this)
            .setTitle(R.string.local_network_permission_title)
            .setMessage(R.string.local_network_permission_required)
            .setPositiveButton(R.string.try_again) { _, _ ->
                localNetworkPermission.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
            }
            .setNegativeButton(R.string.open_app_settings) { _, _ ->
                localNetworkSettingsOpen = true
                startActivity(
                    Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:$packageName")
                    )
                )
            }
            .setNeutralButton(android.R.string.cancel, null)
            .show()
    }

    private fun updateControls(state: LevellingEngine.LevelState?) {
        val setup = state == LevellingEngine.LevelState.MOUNT_SETUP_IN_PROGRESS
        val interrupted = state == LevellingEngine.LevelState.MOUNT_SETUP_INTERRUPTED
        mountButton.setText(if (setup) R.string.finish_mount else R.string.setup_mount)
        cancelMountButton.visibility = if (setup || interrupted) View.VISIBLE else View.GONE
        mountButton.isEnabled = state != null && state != LevellingEngine.LevelState.CALCULATING &&
            state != LevellingEngine.LevelState.SENSOR_UNAVAILABLE && state != LevellingEngine.LevelState.SENSOR_ERROR
        levelButton.isEnabled = state == LevellingEngine.LevelState.NEEDS_LEVEL_CALIBRATION ||
            state == LevellingEngine.LevelState.PERFECT || state == LevellingEngine.LevelState.ACCEPTABLE ||
            state == LevellingEngine.LevelState.OUT_OF_LEVEL
        cancelMountButton.isEnabled = state != null
    }

    private fun onMountClick() {
        val engine = server?.levellingEngine ?: return
        if (engine.reading.value.state == LevellingEngine.LevelState.MOUNT_SETUP_IN_PROGRESS) {
            performSensorAction { engine.finishMountSetup() }
        } else {
            AlertDialog.Builder(this)
                .setTitle(R.string.setup_mount)
                .setMessage(R.string.mount_instructions)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.start_tracking) { _, _ ->
                    performSensorAction { engine.beginMountSetup() }
                }
                .show()
        }
    }

    private fun confirmLevel() {
        val engine = server?.levellingEngine ?: return
        AlertDialog.Builder(this)
            .setTitle(R.string.calibrate_level)
            .setMessage(R.string.level_instructions)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.confirm_level) { _, _ ->
                performSensorAction { engine.calibrateToLevel() }
            }
            .show()
    }

    private fun performSensorAction(action: () -> Unit): Boolean {
        return try {
            action()
            true
        } catch (error: IllegalStateException) {
            Log.e(TAG, "Sensor action failed", error)
            AlertDialog.Builder(this)
                .setMessage(getString(R.string.sensor_action_error, error.message))
                .setPositiveButton(android.R.string.ok, null)
                .show()
            false
        }
    }

    override fun onDestroy() {
        imageCallback?.onReceiveValue(null)
        imageCallback = null
        stateJob?.cancel()
        if (serviceBound) unbindService(serviceConnection)
        if (::webView.isInitialized) webView.destroy()
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        if (!::webView.isInitialized || AppMode.isCompanion(this)) return
        window.decorView.keepScreenOn = true
        if (localNetworkSettingsOpen) {
            localNetworkSettingsOpen = false
            if (hasLocalNetworkPermission()) {
                if (serviceStarted) webView.reload() else startCamperHubService()
            } else {
                showLocalNetworkPermissionRequired()
            }
        } else if (serviceStarted && !hasLocalNetworkPermission()) {
            showLocalNetworkPermissionRequired()
        } else if (!serviceStarted && hasLocalNetworkPermission()) {
            startCamperHubService()
        }
    }

    override fun onPause() {
        super.onPause()
        window.decorView.keepScreenOn = false
    }

    companion object {
        private const val LOCAL_NETWORK_PERMISSION_API = 37
        private const val TAG = "MainActivity"
    }
}
