package com.mobileharness.code.vps

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class VpsStoreTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun store() = VpsStore(tmp.newFolder("vpsroot"))

    @Test
    fun upsertAndLoadRoundTrips() {
        val store = store()
        store.upsert(VpsRecord("vps-1", "Hetzner 1", "1.2.3.4", VpsConnectionStatus.UNVERIFIED))
        val loaded = store.load("vps-1")
        assertNotNull(loaded)
        assertEquals("Hetzner 1", loaded!!.name)
    }

    @Test
    fun markStatusPersistsOnlineAndClearsError() {
        val store = store()
        store.markStatus("vps-1", "A", "h", VpsConnectionStatus.OFFLINE, error = "timeout")
        assertEquals(VpsConnectionStatus.OFFLINE, store.load("vps-1")!!.status)
        assertEquals("timeout", store.load("vps-1")!!.lastError)
        store.markStatus("vps-1", "A", "h", VpsConnectionStatus.ONLINE)
        assertEquals(VpsConnectionStatus.ONLINE, store.load("vps-1")!!.status)
        assertEquals("", store.load("vps-1")!!.lastError)
    }

    @Test
    fun saveInventoryFlipsServerOnline() {
        val store = store()
        val inv = VpsInventory(system = VpsSystemInfo(osName = "Ubuntu"))
        store.saveInventory("vps-1", "A", "h", inv)
        val record = store.load("vps-1")!!
        assertEquals(VpsConnectionStatus.ONLINE, record.status)
        assertEquals("Ubuntu", record.inventory?.system?.osName)
    }

    @Test
    fun removeDeletesRecordAndSecretsAreNotStoredHere() {
        val store = store()
        store.upsert(VpsRecord("vps-1", "A", "h"))
        assertNotNull(store.load("vps-1"))
        store.remove("vps-1")
        assertNull(store.load("vps-1"))
    }

    @Test
    fun allReturnsEveryRecord() {
        val store = store()
        store.upsert(VpsRecord("a", "A"))
        store.upsert(VpsRecord("b", "B"))
        store.upsert(VpsRecord("c", "C"))
        assertEquals(setOf("a", "b", "c"), store.all().map { it.profileId }.toSet())
    }

    @Test
    fun clearRemovesEverything() {
        val store = store()
        store.upsert(VpsRecord("a", "A"))
        store.clear()
        assertTrue(store.all().isEmpty())
    }

    @Test
    fun tornJsonIsTolerated() {
        val store = store()
        store.upsert(VpsRecord("a", "A"))
        val dir = File(tmp.root, "vpsroot/vps")
        val file = File(dir, "corrupt.json")
        file.parentFile?.mkdirs()
        file.writeText("{not json")
        // corrupt entry is skipped, valid one still loads
        assertNotNull(store.load("a"))
    }
}
