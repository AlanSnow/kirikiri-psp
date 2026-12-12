package com.galgame.portalvr

import com.galgame.portalvr.krkr.BundledDemo
import com.galgame.portalvr.krkr.ClassicStartup
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class BundledDemoTest {
    @get:Rule val folder = TemporaryFolder()
    private val asset = File("src/main/assets", BundledDemo.ASSET)

    @Test fun installsVerifiedArchiveAndReusesItOffline() {
        val directory = File(folder.root, BundledDemo.DIRECTORY)
        BundledDemo.install(directory, asset::inputStream)
        val archive = File(directory, "data.xp3")
        assertEquals(listOf(archive), ClassicStartup.candidates(directory))
        assertArrayEquals(asset.readBytes(), archive.readBytes())
        BundledDemo.install(directory) { error("A valid installed copy must be reused") }
    }

    @Test fun failedUpdatePreservesPreviousFilesAndRetryRepairsSameLengthCorruption() {
        val dir = folder.newFolder("example")
        val archive = File(dir, "data.xp3")
        val damaged = asset.readBytes().also { it[0] = 0 }
        archive.writeBytes(damaged)
        val save = File(dir, "savedata").apply { mkdir() }.resolve("slot.ksd")
        save.writeText("progress")
        assertThrows(IllegalStateException::class.java) {
            BundledDemo.install(dir) { byteArrayOf(1, 2).inputStream() }
        }
        assertArrayEquals(damaged, archive.readBytes())
        assertEquals(setOf("data.xp3", "savedata"), dir.list()!!.toSet())
        BundledDemo.install(dir, asset::inputStream)
        assertArrayEquals(asset.readBytes(), archive.readBytes())
        assertEquals("progress", save.readText())
    }
}
