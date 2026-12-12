package com.galgame.portalvr

import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.galgame.portalvr.krkr.KrkrLibraryStore
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class KrkrLibraryStoreTest {
    @Test fun addDeduplicateRenamePlayCoverRestartAndRemove() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val sandbox = File(base.cacheDir, "library-test-${UUID.randomUUID()}").apply { mkdirs() }
        val isolated = object : ContextWrapper(base) {
            override fun getFilesDir(): File = sandbox
            override fun getApplicationContext(): Context = this
        }
        try {
            val dir = File(sandbox, "games/Novel").apply { mkdirs() }
            assertFalse(KrkrLibraryStore.inspect(dir).valid)
            File(dir, "Data.XP3").writeText("fixture")
            val store = KrkrLibraryStore(isolated)
            val first = store.add(dir)
            assertEquals(1, first.xp3Count)
            assertEquals(first.id, store.add(File(dir, ".")).id)
            assertEquals(1, store.refresh(false).size)
            store.rename(first.id, "Renamed novel")
            store.markPlayed(first.id)
            val bitmap = Bitmap.createBitmap(480, 270, Bitmap.Config.ARGB_8888)
            try { store.saveCover(first.id, bitmap) } finally { bitmap.recycle() }
            val reopened = KrkrLibraryStore(isolated)
            assertEquals("Renamed novel", reopened.findEntry(first.id)?.title)
            assertNull(reopened.findEntry("missing"))
            val record = reopened.refresh(false).single()
            val small = checkNotNull(reopened.decodeCover(checkNotNull(record.coverPath), 160))
            try { assertTrue(small.width in 1..160) } finally { small.recycle() }
            assertEquals(first.id, record.id)
            assertEquals("Renamed novel", record.title)
            assertTrue(record.lastPlayedAt > 0)
            assertTrue(File(record.coverPath!!).isFile)
            val artwork = File(dir, "cover.png")
            val newFrame = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
            try {
                artwork.outputStream().use { newFrame.compress(Bitmap.CompressFormat.PNG, 100, it) }
                reopened.saveCover(record.id, newFrame)
                val restoredCover = KrkrLibraryStore(isolated).refresh(false).single().coverPath
                assertEquals(artwork.canonicalFile, File(requireNotNull(restoredCover)).canonicalFile)
            } finally { newFrame.recycle() }
            reopened.remove(record.id)
            assertTrue(File(dir, "Data.XP3").isFile)
            assertFalse(KrkrLibraryStore(isolated).refresh(true).any { it.id == first.id })
            val readded = KrkrLibraryStore(isolated).add(dir)
            assertEquals(first.id, readded.id)
            File(dir, "Data.XP3").delete()
            assertFalse(KrkrLibraryStore(isolated).refresh(false).first { it.id == first.id }.available)
        } finally { sandbox.deleteRecursively() }
    }

    @Test fun validatesLooseTjsAndRejectsEmptyDirectories() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = File(base.cacheDir, "check-test-${UUID.randomUUID()}").apply { mkdirs() }
        try {
            assertFalse(KrkrLibraryStore.inspect(dir).valid)
            File(dir, "startup.tjs").writeText("fixture")
            assertTrue(KrkrLibraryStore.inspect(dir).hasStartup)
            assertTrue(KrkrLibraryStore.inspect(dir).valid)
            assertEquals(0, KrkrLibraryStore.inspect(dir).xp3Count)
        } finally { dir.deleteRecursively() }
    }

    @Test fun repairPreservesIdentityHistoryAndCoverAndDoesNotDeleteSourceFiles() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val sandbox = File(base.cacheDir, "relink-test-${UUID.randomUUID()}").apply { mkdirs() }
        val isolated = object : ContextWrapper(base) {
            override fun getFilesDir(): File = sandbox
            override fun getApplicationContext(): Context = this
        }
        try {
            val original = File(sandbox, "games/Original").apply { mkdirs() }
            File(original, "startup.tjs").writeText("fixture")
            val store = KrkrLibraryStore(isolated)
            val record = store.add(original)
            store.rename(record.id, "My Novel")
            store.markPlayed(record.id)
            val bitmap = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
            try { store.saveCover(record.id, bitmap) } finally { bitmap.recycle() }
            val before = store.refresh(false).single()
            val moved = File(sandbox, "Moved")
            assertTrue(original.renameTo(moved))
            assertFalse(store.refresh(false).single().available)
            val invalid = File(sandbox, "Empty").apply { mkdirs() }
            assertThrows(IllegalArgumentException::class.java) { store.relink(record.id, invalid) }
            val existing = File(sandbox, "Other").apply { mkdirs() }
            File(existing, "data.xp3").writeText("fixture")
            val other = store.add(existing)
            assertThrows(IllegalArgumentException::class.java) { store.relink(record.id, existing) }
            val repaired = store.relink(record.id, moved)
            assertEquals(before.id, repaired.id)
            assertEquals(before.title, repaired.title)
            assertEquals(before.addedAt, repaired.addedAt)
            assertEquals(before.lastPlayedAt, repaired.lastPlayedAt)
            assertEquals(before.coverPath, repaired.coverPath)
            assertTrue(repaired.available)
            assertTrue(File(moved, "startup.tjs").isFile)
            assertTrue(File(existing, "data.xp3").isFile)
            original.mkdirs()
            File(original, "startup.tjs").writeText("restored source")
            val reopened = KrkrLibraryStore(isolated)
            assertEquals(moved.canonicalPath, reopened.refresh(false).single { it.id == record.id }.path)
            assertFalse(reopened.refresh(true).any { it.path == original.canonicalPath })
            val restored = reopened.add(original)
            assertNotEquals(record.id, restored.id)
            assertNotEquals(other.id, restored.id)
            val isolatedRecords = reopened.refresh(false).filter { it.path.startsWith(sandbox.canonicalPath + "/") }
            assertEquals(3, isolatedRecords.size)
            assertEquals(3, isolatedRecords.map { it.id }.toSet().size)
        } finally { sandbox.deleteRecursively() }
    }
}
