package com.camperhub.app.ble

internal class StatusSnapshotSessions<K>(
    private val snapshot: () -> ByteArray,
    private val maxClients: Int = 8
) {
    private data class Session(val snapshot: ByteArray, val page: ByteArray)

    private val sessions = mutableMapOf<K, Session>()

    @Synchronized
    fun request(client: K, bytes: ByteArray) {
        val offset = StatusProtocol.parseRequest(bytes)
        val current = sessions[client]
        val data = if (offset == 0) {
            require(current != null || sessions.size < maxClients) { "Too many status clients" }
            snapshot()
        } else {
            requireNotNull(current) { "Start a snapshot at offset zero" }.snapshot
        }
        sessions[client] = Session(data, StatusProtocol.page(data, offset))
    }

    @Synchronized
    fun response(client: K): ByteArray =
        requireNotNull(sessions[client]) { "No status page requested" }.page.copyOf()

    @Synchronized
    fun remove(client: K) {
        sessions.remove(client)
    }

    @Synchronized
    fun clear() {
        sessions.clear()
    }
}
