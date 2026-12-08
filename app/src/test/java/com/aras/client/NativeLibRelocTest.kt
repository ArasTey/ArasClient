package com.aras.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The hev tunnel ships as a prebuilt binary, so a bad rebuild is not caught by the
 * compiler. On 32-bit ARM, `__thread` in hev-task-system used to emit
 * `R_ARM_TLS_DTPMOD32` (type 17): older Android linkers do not know it and `dlopen`
 * fails with "unknown reloc type 17", which ended the daemon while the VPN interface
 * was already up — the user saw a tunnel that never connected and a spinner that never
 * stopped. The binaries are now built with `-femulated-tls`, which removes those
 * relocations. This test keeps a future rebuild from reintroducing them.
 *
 * It reads the shipped files from `app/libs`; the machine-dependent part is pure ELF,
 * so it runs on any host.
 */
class NativeLibRelocTest {

    private val armTls = mapOf(
        17 to "R_ARM_TLS_DTPMOD32",
        18 to "R_ARM_TLS_DTPOFF32",
        19 to "R_ARM_TLS_TPOFF32",
    )

    @Test
    fun `the 32-bit arm tunnel binaries carry no TLS relocations old linkers reject`() {
        val dir = File(findLibsDir(), "armeabi-v7a")
        assertTrue("${dir.absolutePath} is missing", dir.isDirectory)
        val libs = dir.listFiles { file -> file.name.endsWith(".so") }.orEmpty()
            .filter { it.name == "libhev-socks5-tunnel.so" || it.name == "libhevsockstun.so" }
        assertEquals(
            "expected both hev binaries under ${dir.absolutePath}",
            listOf("libhev-socks5-tunnel.so", "libhevsockstun.so"),
            libs.map { it.name }.sorted(),
        )

        for (lib in libs) {
            val data = lib.readBytes()
            val bad = unsupportedArmTlsRelocations(data)
            assertEquals(
                "${lib.name} uses ${bad.joinToString { "${it.first} (${it.second})" }}; " +
                    "rebuild hev with -femulated-tls, or old 32-bit devices fail at dlopen " +
                    "with \"unknown reloc type 17\"",
                emptyList<Pair<Int, String>>(),
                bad,
            )
        }
    }

    private fun findLibsDir(): File {
        // Unit tests normally run with app/ as the working directory; an IDE may run
        // them from the repository root. Walk up until one of the two layouts exists.
        var current: File? = System.getProperty("user.dir")?.let { File(it).absoluteFile }
        while (current != null) {
            File(current, "libs/armeabi-v7a").takeIf { it.isDirectory }?.let { return File(current, "libs") }
            File(current, "app/libs/armeabi-v7a").takeIf { it.isDirectory }?.let { return File(current, "app/libs") }
            current = current.parentFile
        }
        return File("libs")
    }

    /** ELF32 little-endian ARM relocations whose type an old Bionic linker refuses. */
    private fun unsupportedArmTlsRelocations(data: ByteArray): List<Pair<Int, String>> {
        if (data.size < 52) return emptyList()
        if (data[0] != 0x7F.toByte() || data[1] != 'E'.code.toByte() ||
            data[2] != 'L'.code.toByte() || data[3] != 'F'.code.toByte()
        ) {
            return emptyList()
        }
        val elfClass = data[4].toInt() and 0xFF
        val littleEndian = data[5].toInt() == 1
        val machine = u16(data, 18)
        // Only 32-bit ARM has the linker gap this guards against.
        if (elfClass != 1 || !littleEndian || machine != 40) return emptyList()

        val sectionOffset = u32(data, 0x20)
        val sectionEntrySize = u16(data, 0x2E)
        val sectionCount = u16(data, 0x30)
        if (sectionEntrySize < 40 || sectionCount == 0) return emptyList()

        val found = linkedMapOf<Int, String>()
        for (index in 0 until sectionCount) {
            val header = sectionOffset + index * sectionEntrySize
            if (header + 40 > data.size) break
            val type = u32(data, header + 4)
            // SHT_RELA = 4, SHT_REL = 9.
            if (type != 4 && type != 9) continue
            val offset = u32(data, header + 16)
            val size = u32(data, header + 20)
            val entrySize = if (type == 4) 12 else 8
            if (entrySize == 0) continue
            var cursor = 0
            while (cursor + entrySize <= size && offset + cursor + entrySize <= data.size) {
                val relocType = u32(data, offset + cursor + 4) and 0xFF
                armTls[relocType]?.let { found[relocType] = it }
                cursor += entrySize
            }
        }
        return found.map { it.key to it.value }
    }

    private fun u16(data: ByteArray, offset: Int): Int =
        (data[offset].toInt() and 0xFF) or ((data[offset + 1].toInt() and 0xFF) shl 8)

    private fun u32(data: ByteArray, offset: Int): Int =
        (data[offset].toInt() and 0xFF) or
            ((data[offset + 1].toInt() and 0xFF) shl 8) or
            ((data[offset + 2].toInt() and 0xFF) shl 16) or
            ((data[offset + 3].toInt() and 0xFF) shl 24)
}
