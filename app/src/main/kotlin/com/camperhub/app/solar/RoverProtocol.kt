package com.camperhub.app.solar

data class SolarReading(
    val solarWatts: Int?,
    val chargingAmps: Double?,
    val batteryVolts: Double?,
    val batteryPercent: Int?
)

object RoverProtocol {
    val readRequest: ByteArray
        get() = withCrc(byteArrayOf(0xff.toByte(), 0x03, 0x01, 0x00, 0x00, 0x22))

    fun decode(frame: ByteArray): SolarReading {
        require(frame.size >= 5) { "Incomplete Rover response" }
        val checksum = crc(frame, frame.size - 2)
        require((frame[frame.size - 2].toInt() and 0xff) == (checksum and 0xff) &&
            (frame.last().toInt() and 0xff) == (checksum shr 8)) { "Invalid Rover response checksum" }
        require(frame[0].toInt() and 0xff == 0xff) { "Unexpected Rover response address" }
        if (frame[1].toInt() and 0xff == 0x83) {
            require(frame.size == 5) { "Invalid Rover exception" }
            throw IllegalArgumentException("Rover exception ${frame[2].toInt() and 0xff}")
        }
        require(frame.size == 73 && frame[1].toInt() and 0xff == 3 &&
            frame[2].toInt() and 0xff == 68) { "Unexpected Rover response header or length" }
        fun word(offset: Int): Int? {
            val value = ((frame[offset].toInt() and 0xff) shl 8) or (frame[offset + 1].toInt() and 0xff)
            return value.takeUnless { it == 0xffff }
        }
        return SolarReading(
            solarWatts = word(21),
            chargingAmps = word(7)?.div(100.0),
            batteryVolts = word(5)?.div(10.0),
            batteryPercent = word(3)?.takeIf { it <= 100 }
        )
    }

    private fun withCrc(data: ByteArray): ByteArray {
        val checksum = crc(data, data.size)
        return data + byteArrayOf(checksum.toByte(), (checksum shr 8).toByte())
    }

    private fun crc(bytes: ByteArray, length: Int): Int {
        var result = 0xffff
        for (index in 0 until length) {
            result = result xor (bytes[index].toInt() and 0xff)
            repeat(8) {
                result = if (result and 1 != 0) (result shr 1) xor 0xa001 else result shr 1
            }
        }

        return result
    }
}

class RoverResponseAssembler {
    private var bytes = ByteArray(0)

    fun append(fragment: ByteArray): SolarReading? {
        require(fragment.isNotEmpty()) { "Empty Rover response fragment" }
        bytes += fragment
        require(bytes.size <= 73) { "Rover response too long" }
        require(bytes[0].toInt() and 0xff == 0xff) { "Unexpected Rover response address" }
        if (bytes.size < 2) return null
        val function = bytes[1].toInt() and 0xff
        require(function == 3 || function == 0x83) { "Unexpected Rover response function" }
        val expected = if (function == 0x83) 5 else 73
        require(bytes.size <= expected) { "Unexpected extra Rover response bytes" }
        if (function == 3 && bytes.size >= 3) {
            require(bytes[2].toInt() and 0xff == 68) { "Unexpected Rover data length" }
        }
        return if (bytes.size == expected) RoverProtocol.decode(bytes) else null
    }
}
