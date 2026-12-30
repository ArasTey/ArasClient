package com.aras.client.ui.main

import com.aras.client.dto.entities.ProfileItem
import com.aras.client.dto.entities.ServersCache
import com.aras.client.enums.EConfigType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GroupSelectionTest {
    private fun server(guid: String) =
        ServersCache(guid = guid, profile = ProfileItem(configType = EConfigType.VMESS))

    private val group = listOf(server("a"), server("b"))

    @Test
    fun selectionOutsideVisibleGroupMovesToFirstServer() {
        assertEquals("a", selectionForVisibleGroup("other-group", group, isRunning = false, isConnecting = false))
        assertEquals("a", selectionForVisibleGroup(null, group, isRunning = false, isConnecting = false))
    }

    @Test
    fun selectionInsideVisibleGroupIsKept() {
        assertNull(selectionForVisibleGroup("b", group, isRunning = false, isConnecting = false))
    }

    @Test
    fun activeOrStartingSessionKeepsItsSelection() {
        assertNull(selectionForVisibleGroup("other-group", group, isRunning = true, isConnecting = false))
        assertNull(selectionForVisibleGroup("other-group", group, isRunning = false, isConnecting = true))
    }

    @Test
    fun emptyGroupLeavesSelectionUntouched() {
        assertNull(selectionForVisibleGroup("other-group", emptyList(), isRunning = false, isConnecting = false))
    }
}
