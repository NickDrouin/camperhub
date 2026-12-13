package com.camperhub.app.ble

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.util.UUID

internal object StatusProtocol {
    val SERVICE_UUID: UUID = UUID.fromString("b56f3d71-e3f1-47ac-9255-6dca5d8a5470")
    val REQUEST_UUID: UUID = UUID.fromString("b56f3d72-e3f1-47ac-9255-6dca5d8a5470")
    val RESPONSE_UUID: UUID = UUID.fromString("b56f3d73-e3f1-47ac-9255-6dca5d8a5470")

    const val VERSION = 1
    const val MAX_STATUS_BYTES = 1_048_576
    const val PAGE_DATA_BYTES = 11
    private const val HEADER_BYTES = 9

    fun request(offset: Int): ByteArray {
        require(offset >= 0) { "Invalid status offset" }
        return ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(offset).array()
    }

    fun parseRequest(bytes: ByteArray): Int {
        require(bytes.size == 4) { "Invalid status request" }
        return ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN).int.also {
            require(it >= 0) { "Invalid status offset" }
        }
    }

    fun page(snapshot: ByteArray, offset: Int): ByteArray {
        require(snapshot.size in 1..MAX_STATUS_BYTES) { "Invalid status size" }
        require(offset in 0 until snapshot.size) { "Invalid status offset" }
        val count = minOf(PAGE_DATA_BYTES, snapshot.size - offset)
        return ByteBuffer.allocate(HEADER_BYTES + count).order(ByteOrder.BIG_ENDIAN)
            .put(VERSION.toByte()).putInt(snapshot.size).putInt(offset)
            .put(snapshot, offset, count).array()
    }

    class Receiver {
        private var size = -1
        private val buffer = java.io.ByteArrayOutputStream()

        fun accept(page: ByteArray): String? {
            require(page.size in (HEADER_BYTES + 1)..(HEADER_BYTES + PAGE_DATA_BYTES)) { "Invalid status page" }
            val input = ByteBuffer.wrap(page).order(ByteOrder.BIG_ENDIAN)
            require(input.get().toInt() == VERSION) { "Unsupported status protocol" }
            val total = input.int
            val offset = input.int
            require(total in 1..MAX_STATUS_BYTES) { "Invalid status size" }
            require(offset == buffer.size()) { "Unexpected status offset" }
            require(size == -1 || size == total) { "Status size changed" }
            require(input.remaining() <= total - offset) { "Status page exceeds snapshot" }
            size = total
            val data = ByteArray(input.remaining())
            input.get(data)
            buffer.write(data)
            if (buffer.size() < size) return null
            return StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(buffer.toByteArray())).toString()
        }

        fun nextOffset(): Int = buffer.size()
    }
}
