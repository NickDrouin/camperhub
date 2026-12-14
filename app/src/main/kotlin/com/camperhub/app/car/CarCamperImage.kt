package com.camperhub.app.car

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import androidx.car.app.model.CarIcon
import androidx.core.graphics.drawable.IconCompat
import com.camperhub.app.state.LevellingEngine.LevelState

internal class CarCamperImage(context: Context) {
    private val source: Bitmap = context.assets.open("Camper.png").use {
        val original = checkNotNull(BitmapFactory.decodeStream(it)) { "Could not decode bundled camper image" }
        Bitmap.createScaledBitmap(original, 160, 400, true).also { scaled ->
            if (scaled !== original) original.recycle()
        }
    }
    private var lastOverlay: CarLevelOverlay? = null
    private var lastIcon: CarIcon? = null

    fun icon(overlay: CarLevelOverlay?): CarIcon {
        if (lastIcon != null && overlay == lastOverlay) return checkNotNull(lastIcon)

        val bitmap = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawBitmap(source, 0f, 0f, null)
        val alpha = when (overlay?.severity) {
            LevelState.ACCEPTABLE -> 89
            LevelState.OUT_OF_LEVEL -> 179
            else -> 0
        }
        if (overlay != null && alpha != 0) {
            val save = canvas.saveLayer(0f, 0f, source.width.toFloat(), source.height.toFloat(), null)
            val paint = Paint()
            val halfWidth = source.width / 2f
            val halfHeight = source.height / 2f
            fun corner(height: CarLevelOverlay.Height, left: Float, top: Float, right: Float, bottom: Float) {
                paint.color = when (height) {
                    CarLevelOverlay.Height.HIGH -> Color.argb(alpha, 255, 157, 69)
                    CarLevelOverlay.Height.LOW -> Color.argb(alpha, 37, 156, 255)
                    CarLevelOverlay.Height.NEUTRAL -> Color.TRANSPARENT
                }
                canvas.drawRect(left, top, right, bottom, paint)
            }
            corner(overlay.frontLeft, 0f, 0f, halfWidth, halfHeight)
            corner(overlay.frontRight, halfWidth, 0f, source.width.toFloat(), halfHeight)
            corner(overlay.rearLeft, 0f, halfHeight, halfWidth, source.height.toFloat())
            corner(overlay.rearRight, halfWidth, halfHeight, source.width.toFloat(), source.height.toFloat())
            paint.color = Color.WHITE
            paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
            canvas.drawBitmap(source, 0f, 0f, paint)
            canvas.restoreToCount(save)
        }
        return CarIcon.Builder(IconCompat.createWithBitmap(bitmap)).build().also {
            lastOverlay = overlay
            lastIcon = it
        }
    }
}
