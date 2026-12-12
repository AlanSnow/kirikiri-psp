package com.galgame.portalvr.krkr

import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/** Both engines open real files. Only replace the archive, never the game's savedata. */
internal object BundledDemo {
    const val TITLE = "KRKR XR DEMO"
    const val DIRECTORY = "demos/krkr-xr"
    const val ASSET = "$DIRECTORY/data.xp3"
    private const val SHA256 = "936982e8663eaedf3f887bcb28040dbe231979a0a638d1b5423e2bf491c95ac4"

    private fun valid(file: File): Boolean {
        if (!file.isFile) return false
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(32 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) } == SHA256
    }

    fun install(directory: File, openAsset: () -> InputStream) {
        val target = File(directory, "data.xp3")
        if (valid(target)) return
        check(directory.isDirectory || directory.mkdirs()) { "无法创建示例目录" }
        val pending = File.createTempFile("demo-", ".tmp", directory)
        try {
            openAsset().use { input -> pending.outputStream().use { input.copyTo(it) } }
            check(valid(pending)) { "内置示例校验失败，请检查安装包" }
            Files.move(pending.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING)
        } finally {
            pending.delete()
        }
    }
}
