package com.camperhub.app.ble

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.nio.ByteBuffer

class StatusProtocolTest {
    @Test
    fun reconstructsUtf8AcrossPages() {
        val text = """{"state":"perfect","pitch":0,"note":"Température","tanks":[]}"""
        val bytes = text.toByteArray(Charsets.UTF_8)
        val receiver = StatusProtocol.Receiver()
        var result: String? = null
        while (result == null) {
            val offset = receiver.nextOffset()
            assertEquals(offset, StatusProtocol.parseRequest(StatusProtocol.request(offset)))
            result = receiver.accept(StatusProtocol.page(bytes, offset))
        }
        assertEquals(text, result)
    }

    @Test
    fun rejectsMissingPagesAndChangedSnapshots() {
        val bytes = ByteArray(30) { it.toByte() }
        val receiver = StatusProtocol.Receiver()
        assertNull(receiver.accept(StatusProtocol.page(bytes, 0)))
        assertThrows(IllegalArgumentException::class.java) {
            receiver.accept(StatusProtocol.page(bytes, 22))
        }
        assertThrows(IllegalArgumentException::class.java) {
            receiver.accept(StatusProtocol.page(ByteArray(31), 11))
        }
        assertArrayEquals(StatusProtocol.request(11), ByteBuffer.allocate(4).putInt(11).array())
    }

    @Test
    fun rejectsMalformedRequestsAndPages() {
        assertThrows(IllegalArgumentException::class.java) { StatusProtocol.parseRequest(byteArrayOf(1)) }
        assertThrows(IllegalArgumentException::class.java) { StatusProtocol.request(-1) }
        assertThrows(IllegalArgumentException::class.java) { StatusProtocol.page(byteArrayOf(1), 1) }
        val page = StatusProtocol.page(byteArrayOf(1), 0).apply { this[0] = 2 }
        assertThrows(IllegalArgumentException::class.java) { StatusProtocol.Receiver().accept(page) }
    }
}
