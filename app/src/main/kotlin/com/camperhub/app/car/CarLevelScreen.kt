package com.camperhub.app.car

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.SpannableString
import android.text.Spanned
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.CarColor
import androidx.car.app.model.ForegroundCarColorSpan
import androidx.car.app.model.Pane
import androidx.car.app.model.PaneTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.camperhub.app.AppMode
import com.camperhub.app.R
import com.camperhub.app.ble.CompanionConnection
import com.camperhub.app.ble.StatusReceiver
import com.camperhub.app.state.LevellingEngine.LevelState

internal class CarLevelScreen(carContext: CarContext) : Screen(carContext), StatusReceiver.Listener {
    private val handler = Handler(Looper.getMainLooper())
    private var state = StatusReceiver.State()
    private var attached = false
    private val camperImage by lazy { CarCamperImage(carContext) }
    private val refresh = object : Runnable {
        override fun run() {
            invalidate()
            handler.postDelayed(this, 1_000)
        }
    }

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                CompanionConnection.acquire(carContext, this@CarLevelScreen)
                attached = true
                handler.post(refresh)
            }

            override fun onStop(owner: LifecycleOwner) {
                handler.removeCallbacks(refresh)
                if (attached) {
                    CompanionConnection.release(this@CarLevelScreen)
                    attached = false
                }
            }
        })
    }

    override fun onStateChanged(state: StatusReceiver.State) {
        this.state = state
    }

    override fun onDevicesChanged(devices: List<StatusReceiver.Device>) = Unit

    @Suppress("DEPRECATION")
    override fun onGetTemplate(): Template {
        val display = CarLevelPresentation.from(AppMode.isCompanion(carContext), state, SystemClock.elapsedRealtime())
        val pane = Pane.Builder()
            .addRow(row(R.string.car_pitch, value(display.pitch, display.outdated)))
            .addRow(row(R.string.car_roll, value(display.roll, display.outdated)))
            .addRow(levelRow(display))
            .addRow(connectionRow(display))
        if (carContext.carAppApiLevel >= 4) {
            pane.setImage(camperImage.icon(display.overlay))
        }
        return PaneTemplate.Builder(pane.build())
            .setTitle(carContext.getString(R.string.car_title))
            .setHeaderAction(Action.APP_ICON)
            .build()
    }

    private fun row(title: Int, text: CharSequence): Row =
        Row.Builder().setTitle(carContext.getString(title)).addText(text).build()

    private fun levelRow(display: CarLevelPresentation): Row {
        val builder = Row.Builder().setTitle(carContext.getString(R.string.car_level))
            .addText(carContext.getString(levelText(display)))
        val overlay = display.overlay
        if (overlay != null && overlay.severity != LevelState.PERFECT) {
            val high = overlay.position(CarLevelOverlay.Height.HIGH)
            val low = overlay.position(CarLevelOverlay.Height.LOW)
            if (high != null && low != null) {
                builder.addText(carContext.getString(R.string.car_height_guidance,
                    carContext.getString(positionText(high)), carContext.getString(positionText(low))))
            }
        }
        return builder.build()
    }

    private fun connectionRow(display: CarLevelPresentation): Row {
        val builder = Row.Builder().setTitle(carContext.getString(R.string.car_connection))
            .addText(carContext.getString(connectionText(display.connection)))
        if (display.overlay != null && display.overlay.severity != LevelState.PERFECT &&
            carContext.carAppApiLevel >= 4) {
            builder.addText(carContext.getString(R.string.car_image_legend))
        }
        return builder.build()
    }

    private fun positionText(position: CarLevelOverlay.Position): Int = when (position) {
        CarLevelOverlay.Position.FRONT -> R.string.car_front
        CarLevelOverlay.Position.REAR -> R.string.car_rear
        CarLevelOverlay.Position.LEFT -> R.string.car_left
        CarLevelOverlay.Position.RIGHT -> R.string.car_right
        CarLevelOverlay.Position.FRONT_LEFT -> R.string.car_front_left
        CarLevelOverlay.Position.FRONT_RIGHT -> R.string.car_front_right
        CarLevelOverlay.Position.REAR_LEFT -> R.string.car_rear_left
        CarLevelOverlay.Position.REAR_RIGHT -> R.string.car_rear_right
    }

    private fun value(text: String, outdated: Boolean): CharSequence {
        if (!outdated || text == "--") return text
        return SpannableString(text).apply {
            setSpan(ForegroundCarColorSpan.create(CarColor.YELLOW), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    private fun levelText(display: CarLevelPresentation): Int = when {
        display.outdated -> R.string.car_outdated
        else -> when (display.level) {
            LevelState.SENSOR_UNAVAILABLE -> R.string.car_sensor_unavailable
            LevelState.SENSOR_ERROR -> R.string.car_sensor_error
            LevelState.CALCULATING -> R.string.car_calculating
            LevelState.NEEDS_MOUNT_SETUP -> R.string.car_needs_mount
            LevelState.MOUNT_SETUP_IN_PROGRESS -> R.string.car_mount_in_progress
            LevelState.MOUNT_SETUP_INTERRUPTED -> R.string.car_mount_interrupted
            LevelState.NEEDS_LEVEL_CALIBRATION -> R.string.car_needs_level
            LevelState.PERFECT -> R.string.level_state_perfect
            LevelState.ACCEPTABLE -> R.string.level_state_acceptable
            LevelState.OUT_OF_LEVEL -> R.string.level_state_out_of_level
            null -> R.string.car_unavailable
        }
    }

    private fun connectionText(connection: CarLevelPresentation.Connection): Int = when (connection) {
        CarLevelPresentation.Connection.HOST_MODE -> R.string.car_host_mode
        CarLevelPresentation.Connection.SELECT_HOST -> R.string.car_select_host
        CarLevelPresentation.Connection.CONNECTING -> R.string.car_connecting
        CarLevelPresentation.Connection.CONNECTED -> R.string.car_connected
        CarLevelPresentation.Connection.DISCONNECTED -> R.string.car_disconnected
        CarLevelPresentation.Connection.STALE -> R.string.car_stale
        CarLevelPresentation.Connection.PERMISSION -> R.string.car_permission
        CarLevelPresentation.Connection.BLUETOOTH_UNAVAILABLE -> R.string.car_bluetooth_unavailable
    }
}
