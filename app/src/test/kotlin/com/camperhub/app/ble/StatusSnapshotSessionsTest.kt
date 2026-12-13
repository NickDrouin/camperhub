package com.camperhub.app.ble

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class StatusSnapshotSessionsTest {
    @Test
    fun `snapshots remain consistent and independent for multiple clients`() {
        var value = "first long enough snapshot"
        val sessions = StatusSnapshotSessions<String>({ value.toByteArray() })
        sessions.request("a", StatusProtocol.request(0))
        val receiver = StatusProtocol.Receiver()
        receiver.accept(sessions.response("a"))
        value = "another different snapshot"
        sessions.request("b", StatusProtocol.request(0))
        var result: String? = null
        while (result == null) {
            sessions.request("a", StatusProtocol.request(receiver.nextOffset()))
            result = receiver.accept(sessions.response("a"))
        }
        assertEquals("first long enough snapshot", result)
        val firstPage = sessions.response("b")
        sessions.request("b", StatusProtocol.request(0))
        assertArrayEquals(firstPage, sessions.response("b"))
    }

    @Test
    fun `invalid requests and disconnected clients cannot read pages`() {
        val sessions = StatusSnapshotSessions<String>({ "snapshot".toByteArray() }, maxClients = 1)
        assertThrows(IllegalArgumentException::class.java) {
            sessions.request("a", StatusProtocol.request(1))
        }
        sessions.request("a", StatusProtocol.request(0))
        assertThrows(IllegalArgumentException::class.java) {
            sessions.request("b", StatusProtocol.request(0))
        }
        assertThrows(IllegalArgumentException::class.java) {
            sessions.request("a", StatusProtocol.request(100))
        }
        sessions.remove("a")
        assertThrows(IllegalArgumentException::class.java) { sessions.response("a") }
        sessions.request("b", StatusProtocol.request(0))
    }
}
