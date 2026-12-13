package com.camperhub.app.server

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.ConnectivityManager
import android.os.Binder
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.camperhub.app.R
import com.camperhub.app.ble.StatusGattServer
import com.camperhub.app.ble.LevelProtocol
import com.camperhub.app.propane.PropaneModule
import com.camperhub.app.propane.PropaneTankState
import com.camperhub.app.solar.SolarDevice
import com.camperhub.app.solar.SolarModule
import com.camperhub.app.state.LevellingEngine
import com.camperhub.app.state.LevellingModule
import com.camperhub.app.state.TelemetryHub
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.application.install
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.netty.NettyApplicationEngine
import io.ktor.server.response.respondText
import io.ktor.server.response.respondBytes
import io.ktor.server.response.header
import io.ktor.server.request.contentType
import io.ktor.server.request.receiveChannel
import io.ktor.server.request.receiveText
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.send
import io.ktor.utils.io.readRemaining
import io.ktor.utils.io.core.readBytes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.util.Locale

class CamperHubService : Service() {
    inner class LocalBinder : Binder() {
        val service: CamperHubService get() = this@CamperHubService
    }

    @Serializable
    data class SolarResponse(
        val status: String,
        val detail: String?,
        val solarWatts: Int?,
        val chargingAmps: Double?,
        val batteryVolts: Double?,
        val batteryPercent: Int?
    )

    @Serializable
    data class TankResponse(
        val id: Long,
        val status: String,
        val levelPercent: Int?,
        val batteryPercent: Int?,
        val temperatureC: Int?,
        val quality: Int?,
        val ageSeconds: Long?
    )

    @Serializable
    data class PropaneResponse(
        val scanStatus: String,
        val detail: String?,
        val tanks: List<TankResponse>
    )

    @Serializable
    data class StatusResponse(
        val state: String,
        val pitch: Double?,
        val roll: Double?,
        val perfectThreshold: Double,
        val network: String,
        val address: String?,
        val mdnsAddress: String?,
        val discovery: String,
        val solar: SolarResponse,
        val propane: PropaneResponse,
        val hasSolar: Boolean,
        val hasPropane: Boolean,
        val imageVersion: Long
    )

    @Serializable
    data class DeviceResponse(val name: String, val address: String)

    @Serializable
    data class TankSettings(val id: Long, val address: String?)

    @Serializable
    data class SettingsResponse(
        val hasSolar: Boolean,
        val hasPropane: Boolean,
        val perfectThreshold: Double,
        val acceptableThreshold: Double,
        val nearbyPermission: Boolean,
        val solarDevice: DeviceResponse?,
        val solarScanning: Boolean,
        val solarScanError: String?,
        val solarDevices: List<DeviceResponse>,
        val tanks: List<TankSettings>,
        val propaneScanStatus: String,
        val propaneScanError: String?,
        val propaneDevices: List<String>,
        val network: String,
        val address: String?,
        val mdnsAddress: String?,
        val discovery: String,
        val imageVersion: Long
    )

    @Serializable
    data class SettingsCommand(
        val action: String,
        val enabled: Boolean? = null,
        val perfect: Double? = null,
        val acceptable: Double? = null,
        val address: String? = null,
        val tankId: Long? = null
    )

    lateinit var levellingEngine: LevellingEngine
        private set
    lateinit var telemetry: TelemetryHub
        private set
    lateinit var solar: SolarModule
        private set
    lateinit var propane: PropaneModule
        private set
    private var server: EmbeddedServer<NettyApplicationEngine, NettyApplicationEngine.Configuration>? = null
    private lateinit var discovery: LocalDiscovery
    private lateinit var camperImage: CamperImageStore
    private lateinit var statusGatt: StatusGattServer
    @Volatile var bluetoothSharingStatus: String = "Bluetooth sharing off"
        private set
    @Volatile var bluetoothSharingEnabled: Boolean = false
        private set
    private val binder = LocalBinder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val port = 8080
    private val features by lazy { getSharedPreferences("telemetry_features", MODE_PRIVATE) }
    private var solarScanning = false
    private var solarScanError: String? = null
    private var solarDevices: List<SolarDevice> = emptyList()

    override fun onCreate() {
        super.onCreate()
        val channelId = "camperhub_server"
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(channelId, getString(R.string.server_notification_channel), NotificationManager.IMPORTANCE_LOW)
        )
        val notification = NotificationCompat.Builder(this, channelId)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(R.string.server_notification_text))
            .setOngoing(true)
            .build()
        startForeground(1, notification)

        levellingEngine = LevellingEngine(this)
        telemetry = TelemetryHub(LevellingModule(levellingEngine, scope))
        solar = SolarModule(this)
        telemetry.register(SolarModule.KEY, solar)
        propane = PropaneModule(this)
        telemetry.register(PropaneModule.KEY, propane)
        solar.setEnabled(features.getBoolean("solar", true))
        propane.setEnabled(features.getBoolean("propane", true))
        telemetry.start()
        discovery = LocalDiscovery(this, port)
        camperImage = CamperImageStore(this)
        statusGatt = StatusGattServer(this, ::statusJson, {
            val reading = levellingEngine.reading.value
            LevelProtocol.Reading(reading.state, reading.pitch, reading.roll, levellingEngine.configuredThresholds.perfect)
        }) {
            bluetoothSharingStatus = it
            if (it != "Starting Bluetooth sharing" && it != "Bluetooth sharing active") {
                bluetoothSharingEnabled = false
            }
        }
        startWebServer()
        discovery.start()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    fun setBluetoothSharing(enabled: Boolean) {
        bluetoothSharingEnabled = enabled
        if (enabled) statusGatt.start()
        else {
            statusGatt.stop()
            bluetoothSharingStatus = "Bluetooth sharing off"
        }
    }

    private fun startWebServer() {
        val dashboard = assets.open("dashboard.html").bufferedReader().use { it.readText() }
        val settingsPage = assets.open("settings.html").bufferedReader().use { it.readText() }
        val overlayScript = assets.open("overlay.js").bufferedReader().use { it.readText() }
        val qrPage = assets.open("qr.html").bufferedReader().use { it.readText() }
        server = embeddedServer(Netty, port = port) {
            install(WebSockets)
            routing {
                get("/") { call.respondText(dashboard, ContentType.Text.Html) }
                get("/level") { call.respondText(dashboard, ContentType.Text.Html) }
                get("/settings") { call.respondText(settingsPage, ContentType.Text.Html) }
                get("/qr") { call.respondText(qrPage, ContentType.Text.Html) }
                get("/qr.png") {
                    call.response.header(HttpHeaders.CacheControl, "no-store")
                    val address = localLink()?.address
                    if (address == null) {
                        call.respondText("Local Wi-Fi or hotspot address unavailable", status = HttpStatusCode.ServiceUnavailable)
                    } else if (call.request.queryParameters["address"] != "http://${address.hostAddress}:$port") {
                        call.respondText("Local address changed", status = HttpStatusCode.Conflict)
                    } else {
                        val matrix = createQrCode("http://${address.hostAddress}:$port/")
                        val pixels = IntArray(matrix.width * matrix.height) { index ->
                            if (matrix[index % matrix.width, index / matrix.width]) Color.BLACK else Color.WHITE
                        }
                        val bitmap = Bitmap.createBitmap(pixels, matrix.width, matrix.height, Bitmap.Config.ARGB_8888)
                        val bytes = ByteArrayOutputStream().use { output ->
                            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) { "QR image encoding failed" }
                            output.toByteArray()
                        }
                        bitmap.recycle()
                        call.respondBytes(bytes, ContentType.Image.PNG)
                    }
                }
                get("/overlay.js") { call.respondText(overlayScript, ContentType.parse("text/javascript")) }
                get("/Camper.png") {
                    call.response.header(HttpHeaders.CacheControl, "no-store")
                    val (bytes, type) = withContext(Dispatchers.IO) { camperImage.read() }
                    call.respondBytes(bytes, ContentType.parse(type))
                }
                get("/health") { call.respondText("ok") }
                get("/api/status") { call.respondText(statusJson(), ContentType.Application.Json) }
                get("/api/settings") {
                    val settings = withContext(Dispatchers.Main) { settingsResponse() }
                    call.respondText(Json.encodeToString(SettingsResponse.serializer(), settings), ContentType.Application.Json)
                }
                post("/api/command") {
                    val origin = call.request.headers[HttpHeaders.Origin]
                    val host = call.request.headers[HttpHeaders.Host]
                    val length = call.request.headers[HttpHeaders.ContentLength]?.toLongOrNull()
                    if ((origin != null && !origin.equals("http://$host", ignoreCase = true)) ||
                        !call.request.contentType().match(ContentType.Application.Json) ||
                        length == null || length !in 2L..4096L) {
                        call.respondText("Invalid command request", status = HttpStatusCode.BadRequest)
                        return@post
                    }
                    val command = try {
                        Json.decodeFromString(SettingsCommand.serializer(), call.receiveText())
                    } catch (error: SerializationException) {
                        call.respondText("Invalid command JSON", status = HttpStatusCode.BadRequest)
                        return@post
                    }
                    try {
                        withContext(Dispatchers.Main) { executeCommand(command) }
                        call.respondText("ok")
                    } catch (error: IllegalArgumentException) {
                        call.respondText(error.message ?: "Invalid command", status = HttpStatusCode.BadRequest)
                    } catch (error: IllegalStateException) {
                        call.respondText(error.message ?: "Command failed", status = HttpStatusCode.Conflict)
                    }
                }
                post("/api/camper-image") {
                    val origin = call.request.headers[HttpHeaders.Origin]
                    val host = call.request.headers[HttpHeaders.Host]
                    val length = call.request.headers[HttpHeaders.ContentLength]?.toLongOrNull()
                    val type = call.request.contentType().withoutParameters().toString()
                    if ((origin != null && !origin.equals("http://$host", ignoreCase = true)) ||
                        type !in setOf("image/png", "image/jpeg") ||
                        length == null || length !in 1L..CamperImageStore.MAX_BYTES.toLong()) {
                        call.respondText("Choose a PNG or JPEG up to 8 MB", status = HttpStatusCode.BadRequest)
                        return@post
                    }
                    val bytes = call.receiveChannel().readRemaining(CamperImageStore.MAX_BYTES.toLong() + 1).readBytes()
                    if (bytes.size.toLong() != length) {
                        call.respondText("Invalid image length", status = HttpStatusCode.BadRequest)
                        return@post
                    }
                    try {
                        withContext(Dispatchers.IO) { camperImage.save(bytes, type) }
                        call.respondText("ok")
                    } catch (error: IllegalArgumentException) {
                        call.respondText(error.message ?: "Invalid image", status = HttpStatusCode.BadRequest)
                    }
                }
                webSocket("/ws") {
                    val updates = launch {
                        while (isActive) {
                            send(Frame.Text(statusJson()))
                            delay(250)
                        }
                    }
                    try {
                        for (frame in incoming) {
                            // Read until the client disconnects.
                        }
                    } finally {
                        updates.cancelAndJoin()
                    }
                }
            }
        }.start(wait = false)
    }

    private fun localLink() = localLink(getSystemService(ConnectivityManager::class.java))

    private fun networkStatus(link: LocalLink?) = when (link?.kind) {
        LinkKind.WIFI -> "Wi-Fi connected"
        LinkKind.HOTSPOT -> "Pixel hotspot active"
        null -> "Wi-Fi or hotspot address not detected"
    }

    private fun statusJson(): String {
        val snapshot = telemetry.snapshot()
        val reading = checkNotNull(snapshot[TelemetryHub.LEVELLING]) { "Levelling telemetry missing" }
        val solarState = checkNotNull(snapshot[SolarModule.KEY]) { "Solar telemetry missing" }
        val propaneState = checkNotNull(snapshot[PropaneModule.KEY]) { "Propane telemetry missing" }
        val solarReading = solarState.reading
        val link = localLink()
        val address = link?.address
        val hostname = discovery.hostnameFor(link)
        return Json.encodeToString(
            StatusResponse.serializer(),
            StatusResponse(
                reading.state.name.lowercase(Locale.ROOT),
                reading.pitch,
                reading.roll,
                levellingEngine.configuredThresholds.perfect,
                networkStatus(link),
                address?.let { "http://${it.hostAddress}:$port" },
                hostname?.let { "http://$it:$port" },
                discovery.status,
                SolarResponse(
                    solarState.status,
                    solarState.detail,
                    solarReading?.solarWatts,
                    solarReading?.chargingAmps,
                    solarReading?.batteryVolts,
                    solarReading?.batteryPercent
                ),
                PropaneResponse(
                    propaneState.scanStatus,
                    propaneState.detail,
                    propaneState.tanks.map(::tankResponse)
                ),
                features.getBoolean("solar", true),
                features.getBoolean("propane", true),
                camperImage.version
            )
        )
    }

    private fun tankResponse(tank: PropaneTankState) = TankResponse(
        tank.id, tank.reading.status, tank.reading.levelPercent, tank.reading.batteryPercent,
        tank.reading.temperatureC, tank.reading.quality,
        tank.reading.receivedAtElapsed?.let { ((android.os.SystemClock.elapsedRealtime() - it).coerceAtLeast(0)) / 1_000 }
    )

    private fun settingsResponse(): SettingsResponse {
        val thresholds = levellingEngine.configuredThresholds
        val propaneState = propane.state.value
        val link = localLink()
        return SettingsResponse(
            features.getBoolean("solar", true), features.getBoolean("propane", true),
            thresholds.perfect, thresholds.acceptable, propane.hasPermissions(),
            solar.selectedDevice()?.let { DeviceResponse(it.name, it.address) },
            solarScanning, solarScanError, solarDevices.map { DeviceResponse(it.name, it.address) },
            propane.tanks().map { TankSettings(it.id, it.address) },
            propaneState.scanStatus, propaneState.detail, propane.devices.value.map { it.address },
            networkStatus(link), link?.address?.let { "http://${it.hostAddress}:$port" },
            discovery.hostnameFor(link)?.let { "http://$it:$port" }, discovery.status, camperImage.version
        )
    }

    private fun executeCommand(command: SettingsCommand) {
        when (command.action) {
            "set_solar", "set_propane" -> {
                val value = requireNotNull(command.enabled) { "Enabled value is required" }
                val key = if (command.action == "set_solar") "solar" else "propane"
                check(features.edit().putBoolean(key, value).commit()) { "Could not save feature setting" }
                if (key == "solar") {
                    solar.setEnabled(value)
                    if (!value) {
                        solarScanning = false
                        solarDevices = emptyList()
                        solarScanError = null
                    }
                } else propane.setEnabled(value)
            }
            "set_thresholds" -> levellingEngine.setThresholds(
                requireNotNull(command.perfect) { "Perfect threshold is required" },
                requireNotNull(command.acceptable) { "Acceptable threshold is required" }
            )
            "scan_solar" -> {
                check(!solarScanning) { "A solar scan is already running" }
                solarScanning = true
                solarDevices = emptyList()
                solarScanError = null
                solar.discover { devices, error ->
                    solarScanning = false
                    solarDevices = devices
                    solarScanError = error
                }
            }
            "select_solar" -> {
                check(features.getBoolean("solar", true)) { "Solar monitoring is disabled" }
                if (command.address == null) solar.clearSelection()
                else {
                    val device = requireNotNull(solarDevices.find { it.address == command.address }) {
                        "Select a device from the current scan"
                    }
                    solar.select(device)
                }
            }
            "scan_propane" -> propane.requestScan()
            "reset_camper_image" -> camperImage.reset()
            "add_tank" -> {
                check(features.getBoolean("propane", true)) { "Propane monitoring is disabled" }
                propane.addTank()
            }
            "remove_tank" -> {
                check(features.getBoolean("propane", true)) { "Propane monitoring is disabled" }
                propane.removeTank(requireNotNull(command.tankId) { "Tank ID is required" })
            }
            "assign_tank" -> {
                check(features.getBoolean("propane", true)) { "Propane monitoring is disabled" }
                val tankId = requireNotNull(command.tankId) { "Tank ID is required" }
                if (command.address != null) {
                    require(propane.devices.value.any { it.address == command.address }) {
                        "Select a sensor from the current scan"
                    }
                }
                propane.assign(tankId, command.address)
            }
            else -> throw IllegalArgumentException("Unknown command")
        }
    }

    override fun onDestroy() {
        try {
            statusGatt.stop()
            discovery.stop()
            telemetry.stop()
        } finally {
            scope.cancel()
            server?.stop(1000, 2000)
            super.onDestroy()
        }
    }

    override fun onBind(intent: Intent?): IBinder = binder
}
