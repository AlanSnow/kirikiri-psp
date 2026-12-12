package com.galgame.portalvr

import com.galgame.portalvr.krkr.ClassicStartup
import com.galgame.portalvr.krkr.PlayerSessionLock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

class ClassicStartupTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun commonEntranceWinsOverPatchArchives() {
        folder.newFile("patch.xp3")
        val startup = folder.newFile("Startup.XP3")
        assertEquals(listOf(startup), ClassicStartup.candidates(folder.root))
        val data = folder.newFile("Data.xp3")
        assertEquals(listOf(data), ClassicStartup.candidates(folder.root))
        folder.newFile("startup.tjs")
        assertEquals(listOf(folder.root), ClassicStartup.candidates(folder.root))
    }

    @Test fun nonstandardArchivesRemainSelectableAndOrdered() {
        val sound = folder.newFile("sound.xp3")
        val novel = folder.newFile("Novel.XP3")
        folder.newFile("notes.txt")
        assertEquals(listOf(novel, sound), ClassicStartup.candidates(folder.root))
    }

    @Test fun runningEngineExcludesAnotherUntilExit() {
        PlayerSessionLock.acquire(folder.root).use {
            assertThrows(IOException::class.java) { PlayerSessionLock.acquire(folder.root) }
        }
        PlayerSessionLock.acquire(folder.root).close()
    }
}
