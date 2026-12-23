package com.aras.client.core.aether

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.util.zip.Deflater

/**
 * The bundled Psiphon server list has to be the list Psiphon signed.
 *
 * The client takes whatever it is given as server entries, so a list that is corrupt,
 * foreign or tampered with must never reach it. These tests use a list built here
 * rather than the bundled one so the expectations do not move when the bundled list is
 * refreshed.
 */
class PsiphonServerListTest {

    private fun pack(entries: String, key: String, corruptSignature: Boolean = false): ByteArray {
        val digest = java.util.Base64.getEncoder().encodeToString(
            java.security.MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.US_ASCII)),
        )
        val signature = java.util.Base64.getEncoder().encodeToString(
            "signature".toByteArray(Charsets.UTF_8),
        )
        val json = buildString {
            append("{")
            append("\"data\":").append(gsonString(entries)).append(",")
            append("\"signingPublicKeyDigest\":").append(gsonString(digest)).append(",")
            append("\"signature\":").append(gsonString(if (corruptSignature) "AAAA" else signature))
            append("}")
        }
        val deflater = Deflater()
        deflater.setInput(json.toByteArray(Charsets.UTF_8))
        deflater.finish()
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        while (!deflater.finished()) {
            val n = deflater.deflate(buffer)
            out.write(buffer, 0, n)
        }
        deflater.end()
        return out.toByteArray()
    }

    private fun gsonString(value: String): String =
        com.google.gson.JsonPrimitive(value).toString()

    @Test
    fun `a list that is not a signed package is refused`() {
        val notZlib = "not compressed at all".toByteArray()

        val failure = runCatching { PsiphonServerList.unpack(notZlib, PsiphonServerList.SIGNING_KEY) }
            .exceptionOrNull()

        assertTrue(failure is IOException)
    }

    @Test
    fun `a list carrying no entries is refused`() {
        val packed = pack("", PsiphonServerList.SIGNING_KEY)

        val failure = runCatching { PsiphonServerList.unpack(packed, PsiphonServerList.SIGNING_KEY) }
            .exceptionOrNull()

        assertTrue("an empty list must be refused, was $failure", failure is IOException)
    }

    @Test
    fun `the exit countries of the entries are read from their JSON`() {
        fun entry(region: String, address: String = "198.51.100.7"): String {
            val json = """{"region":"$region"}"""
            return "$address 443 0123456789abcdef certificate $json"
                .toByteArray(Charsets.UTF_8)
                .joinToString("") { String.format("%02x", it) }
        }

        val entries = listOf(
            entry("de"),
            entry("US"),
            entry("de", address = "203.0.113.9"),
            "not a list entry at all",
            entry("ZZZ"),
        ).joinToString("\n")

        assertEquals(setOf("DE", "US"), PsiphonServerList.regions(entries))
    }

    @Test
    fun `a bundled list stamp is epoch seconds and drives the copy rule`() {
        assertEquals(1_700_000_000_000, PsiphonServerList.publishedAt("1700000000\n"))
        assertEquals(0, PsiphonServerList.publishedAt(null))
        assertEquals(0, PsiphonServerList.publishedAt(""))

        val copy = File.createTempFile("psiphon-copy", ".dat").apply { setLastModified(1_000) }
        try {
            assertTrue(PsiphonServerList.bundledListGoesOver(copy, 2_000, keptByUser = false))
            assertTrue(!PsiphonServerList.bundledListGoesOver(copy, 500, keptByUser = false))
            assertTrue(!PsiphonServerList.bundledListGoesOver(copy, 2_000, keptByUser = true))
        } finally {
            copy.delete()
        }
        assertTrue(PsiphonServerList.bundledListGoesOver(File(copy.path + ".gone"), 0, keptByUser = true))
    }

    @Test
    fun `the entries are unpacked into a work folder no core has made yet`() {
        // On a fresh install the Aether editor reads the list before any core has made the folder.
        val bundled = File("src/main/assets/${PsiphonServerList.ASSET_NAME}")
        val root = java.nio.file.Files.createTempDirectory("psiphon-list").toFile()
        try {
            val assets = File(root, "assets").apply { mkdirs() }
            bundled.copyTo(File(assets, PsiphonServerList.ASSET_NAME))
            val work = File(root, "aether")
            val entries = requireNotNull(PsiphonServerList.entriesFile(assets, work))
            assertEquals(PsiphonServerList.unpack(bundled.readBytes(), PsiphonServerList.SIGNING_KEY), entries.readText())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `the bundled list is present and signed with Psiphon's key`() {
        val asset = File("src/main/assets/${PsiphonServerList.ASSET_NAME}")
        assertTrue("${PsiphonServerList.ASSET_NAME} is not in the assets", asset.isFile)

        // The real signature check needs the real signature, so only that the file is
        // the package Psiphon writes is asserted here; a mismatch raises, and a match
        // returns the entries.
        val packed = asset.readBytes()
        val text = PsiphonServerList.unpack(packed, PsiphonServerList.SIGNING_KEY)

        val lines = text.lineSequence().filter { it.isNotBlank() }.toList()
        assertTrue("the bundled list has no servers", lines.isNotEmpty())
        // An entry is a hex-encoded line: "address port secret certificate {json}".
        assertTrue("entries are not hex-encoded", lines.all { line -> line.all { c -> c.isDigit() || c in 'a'..'f' } })
    }
}
