package com.camperhub.app.propane

data class MopekaReading(
    val levelPercent: Int?,
    val batteryPercent: Int,
    val temperatureC: Int,
    val quality: Int
)

object MopekaProtocol {
    const val MANUFACTURER_ID = 0x0059
    private val propaneModels = setOf(0x03, 0x06, 0x08, 0x0c)

    fun decode(data: ByteArray): MopekaReading? {
        if (data.size != 10 || (data[0].toInt() and 0xff) !in propaneModels) return null
        val battery = (data[1].toInt() and 0x7f) / 32.0
        val temperatureRaw = data[2].toInt() and 0x7f
        val levelRaw = (data[3].toInt() and 0xff) or ((data[4].toInt() and 0x3f) shl 8)
        val quality = (data[4].toInt() and 0xff) shr 6
        val distanceMm = (levelRaw * (0.573045 - 0.002822 * temperatureRaw -
            0.00000535 * temperatureRaw * temperatureRaw)).toInt()
        val percent = if (quality >= 2 && levelRaw != 0) {
            ((distanceMm - 38) * 100.0 / (254 - 38)).toInt().coerceIn(0, 100)
        } else null
        return MopekaReading(
            levelPercent = percent,
            batteryPercent = (((battery - 2.2) / 0.65) * 100).toInt().coerceIn(0, 100),
            temperatureC = temperatureRaw - 40,
            quality = quality
        )
    }
}
