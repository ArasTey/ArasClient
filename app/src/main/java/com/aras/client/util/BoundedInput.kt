package com.aras.client.util

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream

/**
 * Reads user-supplied files with a hard size cap. A picked or opened file is
 * external input: without a cap, one oversized file can exhaust the heap.
 */
internal object BoundedInput {

    private const val BUFFER_SIZE = 8 * 1024

    /** Returns the stream's bytes, or null when it holds more than [maxBytes]. */
    fun readBytes(input: InputStream, maxBytes: Int): ByteArray? {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(BUFFER_SIZE)
        while (true) {
            val read = input.read(buffer)
            if (read == -1) return out.toByteArray()
            if (read == 0) continue
            if (out.size() + read > maxBytes) return null
            out.write(buffer, 0, read)
        }
    }

    /** Returns the stream's UTF-8 text, or null when it holds more than [maxBytes]. */
    fun readText(input: InputStream, maxBytes: Int): String? =
        readBytes(input, maxBytes)?.toString(Charsets.UTF_8)

    /** Copies the stream into [output]; returns false when it exceeds [maxBytes]. */
    fun copyTo(input: InputStream, output: OutputStream, maxBytes: Long): Boolean {
        val buffer = ByteArray(BUFFER_SIZE)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read == -1) return true
            if (read == 0) continue
            total += read
            if (total > maxBytes) return false
            output.write(buffer, 0, read)
        }
    }
}
