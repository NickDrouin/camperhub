package com.camperhub.app.solar

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class RoverProtocolTest {
    private fun hex(value: String): ByteArray =
        value.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private val sample = hex("ff0344005300860102000000000000000000000000015900000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000cf")

    @Test
    fun `request and split response decode expected readings`() {
        assertArrayEquals(hex("ff0301000022d1f1"), RoverProtocol.readRequest)
        val assembler = RoverResponseAssembler()
        assertNull(assembler.append(sample.copyOfRange(0, 1)))
        assertNull(assembler.append(sample.copyOfRange(1, 20)))
        assertNull(assembler.append(sample.copyOfRange(20, 53)))
        assertEquals(SolarReading(345, 2.58, 13.4, 83), assembler.append(sample.copyOfRange(53, 73)))
    }

    @Test
    fun `invalid and missing values do not become zero`() {
        val missing = hex("ff0344ffffffffffff000000000000000000000000ffff000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000a16d")
        assertEquals(SolarReading(null, null, null, null), RoverProtocol.decode(missing))
        val outOfRange = hex("ff034400650082000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000001034")
        assertEquals(SolarReading(0, 0.0, 13.0, null), RoverProtocol.decode(outOfRange))
    }

    @Test
    fun `rejects corrupted malformed and exception responses`() {
        val corrupt = sample.copyOf().apply { this[6] = 0 }
        assertThrows(IllegalArgumentException::class.java) { RoverProtocol.decode(corrupt) }
        assertThrows(IllegalArgumentException::class.java) { RoverResponseAssembler().append(hex("fe03")) }
        assertThrows(IllegalArgumentException::class.java) { RoverResponseAssembler().append(hex("ff0343")) }
        assertThrows(IllegalArgumentException::class.java) { RoverResponseAssembler().append(sample + 0) }
        val error = assertThrows(IllegalArgumentException::class.java) { RoverResponseAssembler().append(hex("ff8302a101")) }
        assertEquals("Rover exception 2", error.message)
    }
}
