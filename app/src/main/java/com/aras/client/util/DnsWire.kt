package com.aras.client.util

import java.io.ByteArrayOutputStream
import java.net.IDN
import java.net.InetAddress
import java.util.Locale

/**
 * Minimal DNS wire codec for the pre-tunnel bootstrap resolver ([DnsBootstrap]).
 *
 * Only what a DoH address lookup needs is implemented: one-question A/AAAA queries
 * (RFC 8484 POST body) and strict validation of the returned response. Responses are
 * checked against the query they answer (QR, TC, RCODE, ID, question name/type/class,
 * answer owner and record type) so an HTTP 2xx carrying anything else is rejected
 * instead of being turned into an address.
 */
object DnsWire {
    const val TYPE_A = 1
    const val TYPE_CNAME = 5
    const val TYPE_AAAA = 28
    const val CLASS_IN = 1
    const val MAX_MESSAGE_BYTES = 65535

    private const val HEADER_BYTES = 12
    private const val MAX_NAME_BYTES = 255
    private const val MAX_LABEL_BYTES = 63
    private const val MAX_POINTER_JUMPS = 32
    private const val MAX_CNAME_CHAIN = 8

    class InvalidMessageException(message: String) : Exception(message)

    data class DnsAnswer(val addresses: List<String>, val ttlSeconds: Long)

    /**
     * Builds a recursive (RD=1) query for [hostname] with DNS ID 0, as RFC 8484
     * section 4.1 recommends for ID-bearing media types so requests stay cache friendly.
     */
    fun buildQuery(hostname: String, type: Int): ByteArray {
        require(type == TYPE_A || type == TYPE_AAAA) { "unsupported query type $type" }
        val name = toAsciiHost(hostname)
        val out = ByteArrayOutputStream()
        writeU16(out, 0) // ID
        writeU16(out, 0x0100) // RD
        writeU16(out, 1) // QDCOUNT
        writeU16(out, 0) // ANCOUNT
        writeU16(out, 0) // NSCOUNT
        writeU16(out, 0) // ARCOUNT
        for (label in name.split('.')) {
            val bytes = label.toByteArray(Charsets.US_ASCII)
            require(bytes.isNotEmpty() && bytes.size <= MAX_LABEL_BYTES) { "invalid DNS label in $hostname" }
            out.write(bytes.size)
            out.write(bytes)
        }
        out.write(0)
        writeU16(out, type)
        writeU16(out, CLASS_IN)
        return out.toByteArray()
    }

    /**
     * Parses and validates a DNS response for a query built by [buildQuery].
     *
     * @throws InvalidMessageException if the message is malformed, is not a response to
     * [expectedHost]/[expectedType], carries a non-zero RCODE, is truncated, or contains
     * no usable address record owned by the queried name (or its CNAME chain).
     */
    fun parseAddressResponse(message: ByteArray, expectedHost: String, expectedType: Int): DnsAnswer {
        if (message.size < HEADER_BYTES) {
            throw InvalidMessageException("short DNS message (${message.size} bytes)")
        }
        if (message.size > MAX_MESSAGE_BYTES) {
            throw InvalidMessageException("DNS message too large (${message.size} bytes)")
        }
        val reader = Reader(message)
        val id = reader.u16()
        val flags = reader.u16()
        val questionCount = reader.u16()
        val answerCount = reader.u16()
        reader.u16() // NSCOUNT
        reader.u16() // ARCOUNT

        if (id != 0) throw InvalidMessageException("unexpected DNS response ID $id")
        if (flags and 0x8000 == 0) throw InvalidMessageException("message is not a DNS response (QR=0)")
        if (flags and 0x0200 != 0) throw InvalidMessageException("truncated DNS response (TC=1)")
        val rcode = flags and 0x000F
        if (rcode != 0) throw InvalidMessageException("DNS RCODE $rcode")
        if (questionCount != 1) throw InvalidMessageException("expected 1 question, got $questionCount")

        val expected = normalizeName(expectedHost)
        val questionName = reader.readName()
        val questionType = reader.u16()
        val questionClass = reader.u16()
        if (!questionName.equals(expected, ignoreCase = true)) {
            throw InvalidMessageException("question name $questionName does not match $expected")
        }
        if (questionType != expectedType) {
            throw InvalidMessageException("question type $questionType does not match $expectedType")
        }
        if (questionClass != CLASS_IN) {
            throw InvalidMessageException("question class $questionClass is not IN")
        }

        data class Record(
            val owner: String,
            val type: Int,
            val recordClass: Int,
            val ttl: Long,
            val rdataStart: Int,
            val rdLength: Int,
            val rdataEnd: Int,
        )

        val records = ArrayList<Record>(answerCount)
        repeat(answerCount) {
            val owner = reader.readName()
            val type = reader.u16()
            val recordClass = reader.u16()
            val ttl = reader.u32()
            val rdLength = reader.u16()
            val rdataStart = reader.pos
            val rdataEnd = rdataStart + rdLength
            if (rdataEnd > message.size) {
                throw InvalidMessageException("answer RDATA runs past end of message")
            }
            records.add(Record(owner, type, recordClass, ttl, rdataStart, rdLength, rdataEnd))
            reader.pos = rdataEnd
        }

        // Follow any CNAME chain first so the answer section may list the address record
        // before the CNAME that points to it, not only in CNAME-first order.
        var target = expected
        val visitedNames = HashSet<String>()
        visitedNames.add(target)
        var cnameHops = 0
        while (true) {
            val cname = records.firstOrNull { record ->
                record.recordClass == CLASS_IN &&
                    record.type == TYPE_CNAME &&
                    record.owner.equals(target, ignoreCase = true)
            } ?: break
            cnameHops++
            if (cnameHops > MAX_CNAME_CHAIN) {
                throw InvalidMessageException("CNAME chain too long")
            }
            val next = normalizeName(reader.readNameAt(cname.rdataStart, cname.rdataEnd))
            if (next.isEmpty()) throw InvalidMessageException("empty CNAME target")
            if (!visitedNames.add(next)) throw InvalidMessageException("CNAME loop at $next")
            target = next
        }

        var minTtl = Long.MAX_VALUE
        val addresses = LinkedHashSet<String>()
        for (record in records) {
            if (record.recordClass != CLASS_IN ||
                record.type != expectedType ||
                !record.owner.equals(target, ignoreCase = true)
            ) {
                continue
            }
            val expectedLength = if (expectedType == TYPE_A) 4 else 16
            if (record.rdLength != expectedLength) {
                throw InvalidMessageException("invalid RDATA length ${record.rdLength} for type $expectedType")
            }
            val raw = message.copyOfRange(record.rdataStart, record.rdataEnd)
            val address = InetAddress.getByAddress(raw)
            val hostAddress = address.hostAddress
            if (isUsableUnicast(address) && hostAddress != null) {
                addresses.add(hostAddress)
                if (record.ttl < minTtl) minTtl = record.ttl
            }
        }

        if (addresses.isEmpty()) {
            throw InvalidMessageException("no matching $expectedType records for $expected")
        }
        return DnsAnswer(addresses.toList(), if (minTtl == Long.MAX_VALUE) 0 else minTtl)
    }

    internal fun normalizeName(host: String): String {
        return host.trim().trimEnd('.').lowercase(Locale.US)
    }

    internal fun toAsciiHost(host: String): String {
        val trimmed = host.trim().trimEnd('.')
        require(trimmed.isNotEmpty()) { "empty hostname" }
        val ascii = if (trimmed.all { it.code < 128 }) trimmed else IDN.toASCII(trimmed, IDN.ALLOW_UNASSIGNED)
        val normalized = ascii.lowercase(Locale.US)
        require(normalized.split('.').all { it.isNotEmpty() }) { "invalid hostname $host" }
        return normalized
    }

    internal fun isUsableUnicast(address: InetAddress): Boolean {
        return !address.isAnyLocalAddress &&
            !address.isLoopbackAddress &&
            !address.isLinkLocalAddress &&
            !address.isMulticastAddress
    }

    private fun writeU16(out: ByteArrayOutputStream, value: Int) {
        out.write((value ushr 8) and 0xFF)
        out.write(value and 0xFF)
    }

    private class Reader(private val message: ByteArray) {
        var pos: Int = 0

        fun u8(): Int {
            if (pos < 0 || pos >= message.size) throw InvalidMessageException("unexpected end of DNS message")
            return message[pos++].toInt() and 0xFF
        }

        fun u16(): Int = (u8() shl 8) or u8()

        fun u32(): Long = (u16().toLong() shl 16) or u16().toLong()

        fun readName(): String {
            val start = pos
            val name = readNameAt(start, message.size)
            pos = nameEnd
            return name
        }

        /** Position just after the name consumed by the last [readNameAt] call. */
        private var nameEnd: Int = 0

        /**
         * Reads a possibly compressed name starting at [start]. [end] bounds the
         * inline bytes of the name (the whole message for the question section, the
         * RDATA window for CNAME records).
         */
        fun readNameAt(start: Int, end: Int): String {
            val labels = ArrayList<String>()
            var cursor = start
            var endOfInlineName = -1
            var jumps = 0
            var totalBytes = 0
            while (true) {
                if (cursor < 0 || cursor >= end || cursor >= message.size) {
                    throw InvalidMessageException("DNS name runs past its section")
                }
                val length = message[cursor].toInt() and 0xFF
                when {
                    length == 0 -> {
                        if (endOfInlineName < 0) endOfInlineName = cursor + 1
                        break
                    }
                    length and 0xC0 == 0xC0 -> {
                        if (cursor + 1 >= end || cursor + 1 >= message.size) {
                            throw InvalidMessageException("truncated DNS compression pointer")
                        }
                        val pointer = ((length and 0x3F) shl 8) or (message[cursor + 1].toInt() and 0xFF)
                        if (pointer < HEADER_BYTES || pointer >= message.size) {
                            throw InvalidMessageException("DNS compression pointer out of range")
                        }
                        if (endOfInlineName < 0) endOfInlineName = cursor + 2
                        jumps++
                        if (jumps > MAX_POINTER_JUMPS) throw InvalidMessageException("DNS compression pointer loop")
                        cursor = pointer
                    }
                    length and 0xC0 != 0 -> throw InvalidMessageException("reserved DNS label type")
                    else -> {
                        if (length > MAX_LABEL_BYTES) throw InvalidMessageException("DNS label too long")
                        if (cursor + 1 + length > end || cursor + 1 + length > message.size) {
                            throw InvalidMessageException("DNS label runs past its section")
                        }
                        totalBytes += length + 1
                        if (totalBytes > MAX_NAME_BYTES) throw InvalidMessageException("DNS name too long")
                        labels.add(String(message, cursor + 1, length, Charsets.US_ASCII))
                        cursor += 1 + length
                    }
                }
            }
            nameEnd = endOfInlineName
            return labels.joinToString(".")
        }
    }
}
