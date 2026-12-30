package com.aras.client.ui.server

import androidx.compose.runtime.saveable.SaverScope
import com.aras.client.dto.entities.ProfileItem
import com.aras.client.enums.AetherPsiphon
import com.aras.client.enums.AetherPsiphonCdnSet
import com.aras.client.enums.AetherTor
import com.aras.client.enums.EConfigType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class ServerUiStateTest {

    @Test
    fun vlessBlankEncryptionDisplayedAndSavedAsNone() {
        val blankProfile = ProfileItem.create(EConfigType.VLESS).apply {
            method = ""
        }
        val state = ServerUiState.from(blankProfile)
        val saved = state.toProfileItem(blankProfile)

        assertEquals("none", state.encryption)
        assertEquals(EConfigType.VLESS, saved.configType)
        assertEquals("none", saved.method)

        state.encryption = "  "
        assertEquals("none", state.toProfileItem(blankProfile).method)
        state.encryption = " mlkem768x25519plus "
        assertEquals("mlkem768x25519plus", state.toProfileItem(blankProfile).method)
    }

    @Test
    fun aRotationKeepsPsiphonAndTorOptionsSwitchedOff() {
        val profile = ProfileItem.create(EConfigType.AETHER)
        val state = ServerUiState.from(profile).apply {
            aetherPsiphon = AetherPsiphon.CHAIN.type
            aetherPsiphonMode = "cdn"
            aetherPsiphonCdnIps = "104.16.0.0/13"
            aetherPsiphonCdnSni = "x.com"
            aetherPsiphonCdnSets = AetherPsiphonCdnSet.entries.first().type
            aetherPsiphonRegion = "DE"
            aetherPsiphonBundledList = false
            aetherTor = AetherTor.CHAIN.type
            aetherTorBridges = "own"
            aetherTorBridgeLines = "obfs4 192.0.2.1:443 cert=x"
            aetherTorRelays = "only"
            // Switched off for the moment: a save stores none of their options.
            aetherPsiphon = AetherPsiphon.OFF.type
            aetherTor = AetherTor.OFF.type
        }

        val storedBefore = state.toProfileItem(profile)
        val saved = with(ServerUiState.Saver) { SaverScope { true }.save(state) }
        val restored = requireNotNull(ServerUiState.Saver.restore(requireNotNull(saved)))

        assertEquals("cdn", restored.aetherPsiphonMode)
        assertEquals("104.16.0.0/13", restored.aetherPsiphonCdnIps)
        assertEquals("x.com", restored.aetherPsiphonCdnSni)
        assertEquals(AetherPsiphonCdnSet.entries.first().type, restored.aetherPsiphonCdnSets)
        assertEquals("DE", restored.aetherPsiphonRegion)
        assertFalse(restored.aetherPsiphonBundledList)
        assertEquals("own", restored.aetherTorBridges)
        assertEquals("obfs4 192.0.2.1:443 cert=x", restored.aetherTorBridgeLines)
        assertEquals("only", restored.aetherTorRelays)
        assertEquals(AetherPsiphon.OFF.type, restored.aetherPsiphon)
        assertEquals(AetherTor.OFF.type, restored.aetherTor)
        // What a save writes is unchanged: options switched off stay hidden.
        val stored = restored.toProfileItem(profile)
        assertEquals(storedBefore, stored)
        assertNull(stored.aetherPsiphon)
        assertNull(stored.aetherPsiphonMode)
        assertNull(stored.aetherTor)
        assertNull(stored.aetherTorBridges)
        assertNull(stored.aetherTorRelays)
    }
}
