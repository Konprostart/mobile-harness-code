package com.mobileharness.code.vps

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RemoteWorkspaceTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun opener(): RemoteFsOpener = RemoteFsOpener { profileId, remoteRoot ->
        val session = FakeSftpSession()
        session.addDirectory(remoteRoot)
        session.addFile("$remoteRoot/main.py", "print('hi')".toByteArray())
        RemoteFsSession(RemoteFileSystemHandle(session, remoteRoot, profileId))
    }

    @Test
    fun storePersistsAndReloads() {
        val store = RemoteWorkspaceStore(temp.root)
        store.upsert(RemoteWorkspaceRef(profileId = "p1", name = "app", remoteRoot = "/srv/app"))
        store.upsert(RemoteWorkspaceRef(profileId = "p2", name = "api", remoteRoot = "/srv/api"))

        val reloaded = RemoteWorkspaceStore(temp.root).load()
        assertEquals(2, reloaded.size)
        assertEquals(setOf("app", "api"), reloaded.map { it.name }.toSet())
        assertTrue(reloaded.all { it.isRemote })
    }

    @Test
    fun addValidatesAndNormalisesTheRoot() {
        val manager = RemoteWorkspaceManager(RemoteWorkspaceStore(temp.root), opener())
        val created = manager.add(profileId = "p1", name = "app", remoteRoot = "/srv//app/")
        assertTrue(created.isSuccess)
        assertEquals("/srv/app", created.getOrThrow().remoteRoot)

        assertTrue(manager.add("", "x", "/srv/x").isFailure)
        assertTrue(manager.add("p1", "", "/srv/x").isFailure)
        assertTrue(manager.add("p1", "x", "relative").isFailure)
        assertTrue(manager.add("p1", "x", "/").isFailure)
        // duplicate (same server + root)
        assertTrue(manager.add("p1", "app again", "/srv/app").isFailure)
    }

    @Test
    fun openConfinesAndReportsContents() {
        val manager = RemoteWorkspaceManager(RemoteWorkspaceStore(temp.root), opener())
        val ref = manager.add("p1", "app", "/srv/app").getOrThrow()

        when (val opened = manager.open(ref.id, "sidekick")) {
            is RemoteWorkspaceOpen.Failed -> throw AssertionError(opened.reason)
            is RemoteWorkspaceOpen.Opened -> {
                assertEquals("print('hi')", opened.session.handle.readText("main.py"))
                assertEquals("/srv/app", opened.session.handle.root)
                opened.session.close()
            }
        }
        assertFalse(manager.isLocked(ref.id))
    }

    @Test
    fun secondOwnerCannotOpenALockedWorkspace() {
        val manager = RemoteWorkspaceManager(RemoteWorkspaceStore(temp.root), opener())
        val ref = manager.add("p1", "app", "/srv/app").getOrThrow()

        val first = manager.open(ref.id, "agent-a")
        assertTrue(first is RemoteWorkspaceOpen.Opened)
        assertTrue(manager.isLocked(ref.id))

        val second = manager.open(ref.id, "agent-b")
        assertTrue(second is RemoteWorkspaceOpen.Failed)
        assertEquals("agent-a", manager.lockOwner(ref.id))

        (first as RemoteWorkspaceOpen.Opened).session.close()
        manager.release(ref.id, "agent-a")
        assertTrue(manager.open(ref.id, "agent-b") is RemoteWorkspaceOpen.Opened)
    }

    @Test
    fun openUnknownWorkspaceFailsClosed() {
        val manager = RemoteWorkspaceManager(RemoteWorkspaceStore(temp.root), opener())
        val result = manager.open("nope", "agent")
        assertTrue(result is RemoteWorkspaceOpen.Failed)
    }

    @Test
    fun openFailureBecauseServerUnreachableIsReportedNotCrashed() {
        val failing = RemoteFsOpener { _, _ -> throw FsException("Server not verified.") }
        val manager = RemoteWorkspaceManager(RemoteWorkspaceStore(temp.root), failing)
        val ref = manager.add("p1", "app", "/srv/app").getOrThrow()
        val result = manager.open(ref.id, "agent")
        assertTrue(result is RemoteWorkspaceOpen.Failed)
        assertEquals("Server not verified.", (result as RemoteWorkspaceOpen.Failed).reason)
        assertFalse("a failed open must not leave a lock behind", manager.isLocked(ref.id))
    }

    @Test
    fun removeRefusesWhileLocked() {
        val manager = RemoteWorkspaceManager(RemoteWorkspaceStore(temp.root), opener())
        val ref = manager.add("p1", "app", "/srv/app").getOrThrow()
        val session = manager.open(ref.id, "agent")
        assertTrue(session is RemoteWorkspaceOpen.Opened)
        assertFalse(manager.remove(ref.id))
        (session as RemoteWorkspaceOpen.Opened).session.close()
        manager.release(ref.id, "agent")
        assertTrue(manager.remove(ref.id))
        assertNull(manager.get(ref.id))
    }

    @Test
    fun auditRecordsOpenAndRelease() {
        val manager = RemoteWorkspaceManager(RemoteWorkspaceStore(temp.root), opener())
        val ref = manager.add("p1", "app", "/srv/app").getOrThrow()
        val session = manager.open(ref.id, "agent") as RemoteWorkspaceOpen.Opened
        manager.release(ref.id, "agent")
        session.session.close()

        val entries = manager.auditSnapshot()
        assertTrue(entries.size >= 2)
        assertTrue(entries.any { it.detail.contains("opened remote workspace") && it.allowed })
        assertTrue(entries.any { it.detail.contains("released") })
    }

    @Test
    fun identityKeyNeverCollidesWithALocalPath() {
        val ref = RemoteWorkspaceRef(profileId = "p1", name = "app", remoteRoot = "/srv/app")
        assertTrue(ref.identityKey.startsWith("remote:"))
        assertFalse(ref.identityKey.startsWith("/"))
    }

    @Test
    fun jsonRoundTripKeepsAllFields() {
        val ref = RemoteWorkspaceRef(
            profileId = "p1",
            name = "app",
            serverLabel = "root@host:22",
            remoteRoot = "/srv/app",
            createdAtMillis = 42L,
        )
        val restored = RemoteWorkspaceRef.fromJson(ref.toJson())
        assertEquals(ref.id, restored.id)
        assertEquals(ref.profileId, restored.profileId)
        assertEquals(ref.name, restored.name)
        assertEquals(ref.serverLabel, restored.serverLabel)
        assertEquals(ref.remoteRoot, restored.remoteRoot)
        assertEquals(42L, restored.createdAtMillis)
    }

    @Test
    fun storeFileIsRemovedByClear() {
        val store = RemoteWorkspaceStore(temp.root)
        store.upsert(RemoteWorkspaceRef(profileId = "p1", name = "app", remoteRoot = "/srv/app"))
        assertEquals(1, store.load().size)
        store.clear()
        assertTrue(store.load().isEmpty())
        assertFalse(File(temp.root, "vps/workspaces.json").exists())
    }
}
