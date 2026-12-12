package com.galgame.portalvr.krkr

import java.io.File
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.channels.OverlappingFileLockException
import java.nio.file.StandardOpenOption

/** PICO can keep both windows open. Only one engine may own the game's save files. */
internal object PlayerSessionLock {
    fun acquire(appDirectory: File): FileChannel {
        val channel = FileChannel.open(File(appDirectory, "player-session.lock").toPath(),
            StandardOpenOption.CREATE, StandardOpenOption.WRITE)
        try {
            val lock = try { channel.tryLock() } catch (_: OverlappingFileLockException) { null }
            if (lock == null) throw IOException("请先结束正在运行的游戏，再切换启动模式")
            return channel
        } catch (e: Exception) {
            channel.close()
            throw e
        }
    }
}
