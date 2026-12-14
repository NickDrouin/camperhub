package com.camperhub.app

import android.Manifest
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.camperhub.app.ble.StatusReceiver
import com.camperhub.app.ble.StatusFreshness
import com.camperhub.app.ble.CompanionConnection
import com.camperhub.app.server.CamperHubService
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.util.Locale

class CompanionActivity : AppCompatActivity(), StatusReceiver.Listener {
    private lateinit var receiver: StatusReceiver
    private lateinit var webView: WebView
    private val handler = Handler(Looper.getMainLooper())
    private var state = StatusReceiver.State()
    private var devices: List<StatusReceiver.Device> = emptyList()
    private var deviceAdapter: ArrayAdapter<String>? = null
    private var scanDialog: AlertDialog? = null
    private var scanStatus: TextView? = null
    private var pageLoaded = false
    private var destroyed = false

    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result.size == 2 && result.values.all { it }) showScan()
        else AlertDialog.Builder(this).setMessage(R.string.companion_permission_required)
            .setPositiveButton(android.R.string.ok, null).show()
    }

    private val refresh = object : Runnable {
        override fun run() {
            render()
            handler.postDelayed(this, 1_000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!AppMode.isCompanion(this)) {
            startActivity(Intent(this, MainActivity::class.java))
            finish()
            return
        }
        WindowCompat.setDecorFitsSystemWindows(window, false)
        receiver = CompanionConnection.acquire(this, this)
        webView = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.useWideViewPort = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            webViewClient = object : WebViewClient() {
                override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                    pageLoaded = false
                }

                override fun onPageFinished(view: WebView, url: String) {
                    if (isAssetPage(Uri.parse(url))) {
                        pageLoaded = true
                        render()
                    }
                }

                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val target = request.url
                    if (target.toString() == "camperhub://companion-settings") {
                        showSettings()
                        return true
                    }
                    return !isAssetPage(target)
                }

                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
                    val uri = request.url
                    val asset = if (request.method == "GET" && uri.scheme == "https" && uri.host == ASSET_HOST &&
                        uri.port == -1) when (uri.path) {
                        "/", "/level" -> "dashboard.html" to "text/html"
                        "/overlay.js" -> "overlay.js" to "text/javascript"
                        "/Camper.png" -> "Camper.png" to "image/png"
                        else -> null
                    } else null
                    return if (asset != null) {
                        WebResourceResponse(asset.second, if (asset.second == "image/png") null else "UTF-8",
                            assets.open(asset.first))
                    } else {
                        WebResourceResponse("text/plain", "UTF-8", 403, "Forbidden", emptyMap(),
                            ByteArrayInputStream(ByteArray(0)))
                    }
                }
            }
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(webView, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
            ViewCompat.setOnApplyWindowInsetsListener(this) { view, insets ->
                val safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() or
                    WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime())
                view.setPadding(safe.left, safe.top, safe.right, safe.bottom)
                WindowInsetsCompat.CONSUMED
            }
        })
        webView.loadUrl("$ASSET_ORIGIN/level")
    }

    private fun isAssetPage(uri: Uri): Boolean =
        uri.scheme == "https" && uri.host == ASSET_HOST && uri.port == -1 && uri.path == "/level"

    private fun showScan() {
        if (scanDialog?.isShowing == true) return
        val adapter = ArrayAdapter<String>(this, android.R.layout.simple_list_item_1)
        deviceAdapter = adapter
        val list = ListView(this).apply {
            this.adapter = adapter
            setOnItemClickListener { _, _, position, _ ->
                val selected = devices.getOrNull(position) ?: return@setOnItemClickListener
                scanDialog?.dismiss()
                CompanionConnection.selectDevice(selected.address)
            }
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(this@CompanionActivity).apply {
                setText(R.string.companion_scan_message)
                setPadding(20, 12, 20, 12)
            })
            addView(TextView(this@CompanionActivity).also {
                it.setPadding(20, 0, 20, 12)
                it.text = "Starting scan..."
                scanStatus = it
            })
            addView(list)
        }
        scanDialog = AlertDialog.Builder(this).setTitle(R.string.companion_scan_title)
            .setView(content).setNegativeButton(android.R.string.cancel, null)
            .setOnDismissListener {
                receiver.stopScan()
                deviceAdapter = null
                scanStatus = null
                scanDialog = null
            }.create().also { it.show() }
        receiver.startScan()
    }

    private fun showSettings() {
        val hasDevice = state.device != null
        val reconnect = hasDevice && state.connection == StatusReceiver.Connection.DISCONNECTED
        val options = listOf(
            getString(R.string.companion_find),
            getString(if (reconnect) R.string.companion_reconnect else R.string.companion_disconnect),
            getString(R.string.companion_host_mode)
        )
        val adapter = object : ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, options) {
            override fun areAllItemsEnabled(): Boolean = false
            override fun isEnabled(position: Int): Boolean = position != 1 || hasDevice
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
                super.getView(position, convertView, parent).apply { isEnabled = position != 1 || hasDevice }
        }
        AlertDialog.Builder(this).setTitle(R.string.app_settings)
            .setAdapter(adapter) { _, selected ->
                when (selected) {
                    0 -> permissions.launch(arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT))
                    1 -> if (reconnect) CompanionConnection.reconnect() else CompanionConnection.disconnect()
                    2 -> confirmHostMode()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun confirmHostMode() {
        AlertDialog.Builder(this).setMessage(R.string.companion_host_description)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.companion_host_mode) { _, _ -> switchToHost() }.show()
    }

    private fun switchToHost() {
        try {
            AppMode.setCompanion(this, false)
            CompanionConnection.disconnect()
            startActivity(Intent(this, MainActivity::class.java))
            finish()
        } catch (error: IllegalStateException) {
            Log.e(TAG, "Could not switch app mode", error)
            AlertDialog.Builder(this).setMessage(error.message)
                .setPositiveButton(android.R.string.ok, null).show()
        }
    }

    override fun onDevicesChanged(devices: List<StatusReceiver.Device>) {
        if (destroyed) return
        this.devices = devices
        deviceAdapter?.let { adapter ->
            adapter.clear()
            adapter.addAll(devices.map { "${it.name ?: "CamperHub"} (${it.address}, ${it.rssi} dBm)" })
        }
    }

    override fun onStateChanged(state: StatusReceiver.State) {
        if (destroyed) return
        this.state = state
        scanStatus?.text = when {
            state.detail != null -> state.detail
            state.scanning -> "Scanning..."
            devices.isEmpty() -> "No CamperHub found. Check that sharing is active and try again."
            else -> "Select a host."
        }
        render()
    }

    private fun render() {
        if (destroyed || !::webView.isInitialized) return
        val now = SystemClock.elapsedRealtime()
        val fresh = state.connection == StatusReceiver.Connection.CONNECTED &&
            state.freshness == StatusReceiver.Freshness.FRESH &&
            StatusFreshness.isFresh(state.snapshotStartedAtElapsedMillis, now) && state.reading != null
        val message = when {
            state.detail != null -> state.detail!!
            state.scanning -> "Scanning for a host..."
            state.connection == StatusReceiver.Connection.CONNECTING -> "Connecting to host..."
            state.connection == StatusReceiver.Connection.RETRYING -> "Disconnected; retrying..."
            state.connection == StatusReceiver.Connection.DISCONNECTED -> "Disconnected. Open Settings to find a host."
            fresh -> "Connected to ${state.device?.name ?: "CamperHub"}"
            state.reading != null -> "Status is stale; waiting for a fresh reading."
            else -> "Connected; waiting for status..."
        }
        if (!pageLoaded) return
        val reading = state.reading
        val data = if (reading != null) JSONObject()
            .put("state", reading.state.name.lowercase(Locale.ROOT))
            .put("pitch", reading.pitch ?: JSONObject.NULL)
            .put("roll", reading.roll ?: JSONObject.NULL)
            .put("perfectThreshold", reading.perfectThreshold)
            .toString() else null
        val argument = if (data == null) "null" else "JSON.parse(${JSONObject.quote(data)})"
        webView.evaluateJavascript(
            "window.companionUpdate($argument, $fresh, ${JSONObject.quote(message)});",
            null
        )
    }

    override fun onResume() {
        super.onResume()
        if (::receiver.isInitialized) {
            window.decorView.keepScreenOn = true
            receiver.checkFreshness()
            handler.post(refresh)
        }
    }

    override fun onPause() {
        handler.removeCallbacks(refresh)
        window.decorView.keepScreenOn = false
        super.onPause()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        render()
    }

    override fun onDestroy() {
        destroyed = true
        handler.removeCallbacks(refresh)
        scanDialog?.dismiss()
        if (::receiver.isInitialized) CompanionConnection.release(this)
        if (::webView.isInitialized) webView.destroy()
        super.onDestroy()
    }

    private companion object {
        const val TAG = "CompanionActivity"
        const val ASSET_HOST = "appassets.androidplatform.net"
        const val ASSET_ORIGIN = "https://$ASSET_HOST"
    }
}
