package com.aras.client.util

import java.io.ByteArrayOutputStream

/** Builders for DNS wire messages used by the bootstrap resolver tests. */
internal object DnsTestMessages {
    private const val HEADER_BYTES = 12

    fun name(name: String): ByteArray {
        val out = ByteArrayOutputStream()
        val trimmed = name.trimEnd('.')
        if (trimmed.isNotEmpty()) {
            for (label in trimmed.split('.')) {
                val bytes = label.toByteArray(Charsets.US_ASCII)
                out.write(bytes.size)
                out.write(bytes)
            }
        }
        out.write(0)
        return out.toByteArray()
    }

    fun question(name: String, type: Int, cls: Int = 1): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(name(name))
        writeU16(out, type)
        writeU16(out, cls)
        return out.toByteArray()
    }

    fun rr(
        name: String,
        type: Int,
        ttl: Long,
        rdata: ByteArray,
        cls: Int = 1,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(name(name))
        writeU16(out, type)
        writeU16(out, cls)
        writeU32(out, ttl)
        writeU16(out, rdata.size)
        out.write(rdata)
        return out.toByteArray()
    }

    fun rrWithPointerName(pointerOffset: Int, type: Int, ttl: Long, rdata: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        writeU16(out, 0xC000 or pointerOffset)
        writeU16(out, type)
        writeU16(out, 1)
        writeU32(out, ttl)
        writeU16(out, rdata.size)
        out.write(rdata)
        return out.toByteArray()
    }

    fun aRecord(ipv4: String, ttl: Long = 60, name: String = "example.com", cls: Int = 1): ByteArray {
        val parts = ipv4.split('.').map { it.toInt() }
        val rdata = byteArrayOf(
            parts[0].toByte(), parts[1].toByte(), parts[2].toByte(), parts[3].toByte()
        )
        return rr(name, DnsWire.TYPE_A, ttl, rdata, cls)
    }

    fun aaaaRecord(ipv6Bytes: ByteArray, ttl: Long = 60, name: String = "example.com", cls: Int = 1): ByteArray {
        return rr(name, DnsWire.TYPE_AAAA, ttl, ipv6Bytes, cls)
    }

    fun cnameRecord(owner: String, target: String, ttl: Long = 60): ByteArray {
        return rr(owner, DnsWire.TYPE_CNAME, ttl, name(target))
    }

    fun response(
        id: Int = 0,
        flags: Int = 0x8180,
        questions: List<ByteArray> = listOf(question("example.com", DnsWire.TYPE_A)),
        answers: List<ByteArray> = emptyList(),
        authorities: List<ByteArray> = emptyList(),
        additionals: List<ByteArray> = emptyList(),
        overrideAnswerCount: Int? = null,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        writeU16(out, id)
        writeU16(out, flags)
        writeU16(out, questions.size)
        writeU16(out, overrideAnswerCount ?: answers.size)
        writeU16(out, authorities.size)
        writeU16(out, additionals.size)
        questions.forEach { out.write(it) }
        answers.forEach { out.write(it) }
        authorities.forEach { out.write(it) }
        additionals.forEach { out.write(it) }
        return out.toByteArray()
    }

    /** Offset of the question name when a single question starts right after the header. */
    const val QUESTION_NAME_OFFSET = HEADER_BYTES

    private fun writeU16(out: ByteArrayOutputStream, value: Int) {
        out.write((value ushr 8) and 0xFF)
        out.write(value and 0xFF)
    }

    private fun writeU32(out: ByteArrayOutputStream, value: Long) {
        out.write(((value ushr 24) and 0xFF).toInt())
        out.write(((value ushr 16) and 0xFF).toInt())
        out.write(((value ushr 8) and 0xFF).toInt())
        out.write((value and 0xFF).toInt())
    }
}
