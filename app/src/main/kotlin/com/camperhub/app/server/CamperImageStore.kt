package com.camperhub.app.server

import android.content.Context
import android.graphics.BitmapFactory
import android.util.AtomicFile
import java.io.File
import java.util.concurrent.atomic.AtomicLong

class CamperImageStore(context: Context) {
    private val file = AtomicFile(File(context.filesDir, "camper-image"))
    private val pendingFile = File(file.baseFile.path + ".new")
    private val backupFile = File(file.baseFile.path + ".bak")
    private val defaultImage = context.assets.open("Camper.png").use { it.readBytes() }
    private val revision = AtomicLong(file.lastModifiedTime)

    val version: Long get() = revision.get()

    @Synchronized
    fun read(): Pair<ByteArray, String> {
        if (!file.baseFile.exists() && !backupFile.exists()) return defaultImage to "image/png"
        val bytes = file.openRead().use { it.readBytes() }
        return bytes to imageType(bytes)
    }

    @Synchronized
    fun save(bytes: ByteArray, contentType: String) {
        require(bytes.isNotEmpty() && bytes.size <= MAX_BYTES) { "Image must be at most 8 MB" }
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        require(options.outMimeType == contentType && contentType in setOf("image/png", "image/jpeg")) {
            "Choose a valid PNG or JPEG image"
        }
        require(options.outWidth in 1..4096 && options.outHeight in 1..4096 &&
            options.outWidth.toLong() * options.outHeight <= 16_000_000L) {
            "Image must be no larger than 4096 pixels per side and 16 megapixels"
        }
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply {
            inSampleSize = 4
        })
        requireNotNull(bitmap) { "Could not decode image" }.recycle()
        val output = file.startWrite()
        try {
            output.write(bytes)
        } catch (error: Exception) {
            file.failWrite(output)
            throw error
        }
        file.finishWrite(output)
        check(!pendingFile.exists() && file.openRead().use { it.readBytes().contentEquals(bytes) }) {
            "Could not save camper image"
        }
        revision.updateAndGet { maxOf(System.currentTimeMillis(), it + 1) }
    }

    @Synchronized
    fun reset() {
        file.delete()
        check(!file.baseFile.exists() && !pendingFile.exists() && !backupFile.exists()) {
            "Could not remove custom image"
        }
        revision.updateAndGet { maxOf(System.currentTimeMillis(), it + 1) }
    }

    private fun imageType(bytes: ByteArray): String = when {
        bytes.size >= 8 && bytes.sliceArray(0..7).contentEquals(
            byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a)
        ) -> "image/png"
        bytes.size >= 3 && bytes[0] == 0xff.toByte() && bytes[1] == 0xd8.toByte() &&
            bytes[2] == 0xff.toByte() -> "image/jpeg"
        else -> throw IllegalStateException("Saved camper image has an invalid format")
    }

    companion object {
        const val MAX_BYTES = 8 * 1024 * 1024
    }
}
