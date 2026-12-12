package com.galgame.portalvr.krkr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/** Game data stays in its original directory. Only records and generated covers are owned here. */
data class LibraryGame(
    val id: String, val title: String, val path: String,
    val addedAt: Long, val lastPlayedAt: Long = 0L,
    val coverPath: String? = null, val treeUri: String? = null,
    val xp3Count: Int = 0, val hasStartup: Boolean = false, val available: Boolean = true,
) {
    fun entry() = KrkrGameEntry(id, title, path)
    val packageLabel: String get() = if (xp3Count > 0) "$xp3Count XP3" else if (hasStartup) "TJS" else "KRKR"
}

data class GameDirectoryCheck(val exists: Boolean, val readable: Boolean, val xp3Count: Int, val hasStartup: Boolean) {
    val valid: Boolean get() = readable && (hasStartup || xp3Count > 0)
    val message: String get() = when {
        !exists -> "目录缺失"
        !readable -> "目录不可访问，请检查存储权限"
        !valid -> "此目录未找到 startup.tjs 或 XP3 游戏封包"
        xp3Count > 0 -> "✓ 可运行 KRKR 游戏（含 $xp3Count 个 XP3 文件）"
        else -> "✓ 可运行 KRKR 游戏（startup.tjs）"
    }
}

class KrkrLibraryStore(context: Context) {
    private val app = context.applicationContext
    private val recordsFile = AtomicFile(File(app.filesDir, "game_library.json"))
    private val coverDir = File(app.filesDir, "game_covers")
    private val demoDir = File(app.filesDir, BundledDemo.DIRECTORY)
    private val demoPath = canonical(demoDir)
    private val entries = linkedMapOf<String, LibraryGame>()
    private val excluded = linkedSetOf<String>()
    private var loaded = false

    companion object {
        fun canonical(file: File): String = runCatching { file.canonicalPath }.getOrDefault(file.absolutePath)
        fun stableId(value: String): String = MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8)).take(16).joinToString("") { "%02x".format(it) }
        private val coverNames = listOf("cover", "folder", "title", "thumbnail", "preview", "icon")
        private val coverTypes = setOf("png", "jpg", "jpeg", "webp")

        fun inspect(directory: File): GameDirectoryCheck = inspect(directory, childrenOf(directory))

        private fun childrenOf(dir: File) = runCatching { dir.listFiles() }.getOrNull()

        private fun inspect(directory: File, children: Array<File>?): GameDirectoryCheck {
            if (children == null) return GameDirectoryCheck(directory.isDirectory, false, 0, false)
            var archives = 0
            var startup = false
            for (file in children) {
                if (file.name.equals("startup.tjs", true)) {
                    if (!startup) startup = file.isFile && file.canRead()
                } else if (file.name.endsWith(".xp3", true) && file.isFile && file.canRead()) archives++
            }
            return GameDirectoryCheck(true, true, archives, startup)
        }

        fun defaultRoots(context: Context): List<File> = listOfNotNull(
            File("/sdcard/Galgame"), File("/sdcard/Download/Galgame"), File("/sdcard/Documents/Galgame"),
            context.getExternalFilesDir("games"), File(context.filesDir, "games"),
        )
    }

    private fun ensureLoaded() {
        if (loaded) return
        if (recordsFile.baseFile.exists()) {
            // Fail visibly instead of replacing a damaged library with an empty one.
            val json = JSONObject(recordsFile.openRead().bufferedReader().use { it.readText() })
            val games = json.optJSONArray("games") ?: JSONArray()
            for (i in 0 until games.length()) {
                val row = games.getJSONObject(i)
                val path = canonical(File(row.getString("path")))
                val entry = LibraryGame(row.optString("id").ifEmpty { stableId(path) }, row.getString("title"), path,
                    row.optLong("addedAt"), row.optLong("lastPlayedAt"),
                    row.optString("coverPath").takeIf { it.isNotBlank() && it != "null" },
                    row.optString("treeUri").takeIf { it.isNotBlank() && it != "null" })
                entries[path] = entry
            }
            val removed = json.optJSONArray("excluded") ?: JSONArray()
            for (i in 0 until removed.length()) excluded += canonical(File(removed.getString(i)))
        }
        loaded = true
    }

    private fun persist() {
        val rows = JSONArray()
        entries.values.forEach { game -> rows.put(JSONObject().apply {
            put("id", game.id); put("title", game.title); put("path", game.path)
            put("addedAt", game.addedAt); put("lastPlayedAt", game.lastPlayedAt)
            put("coverPath", game.coverPath ?: JSONObject.NULL); put("treeUri", game.treeUri ?: JSONObject.NULL)
        }) }
        val data = JSONObject().put("version", 1).put("games", rows).put("excluded", JSONArray(excluded.toList()))
        val out = recordsFile.startWrite()
        try { out.write(data.toString(2).toByteArray(Charsets.UTF_8)); recordsFile.finishWrite(out) }
        catch (e: Exception) { recordsFile.failWrite(out); throw e }
    }

    private fun localCover(children: Array<File>?): String? {
        var best: File? = null
        var priority = coverNames.size
        for (file in children.orEmpty()) {
            if (file.extension.lowercase() !in coverTypes) continue
            val index = coverNames.indexOf(file.nameWithoutExtension.lowercase())
            if (index in 0 until priority && file.isFile) {
                best = file
                priority = index
                if (index == 0) break
            }
        }
        return best?.absolutePath
    }

    // A relink keeps the record ID even though its original path may be imported again.
    private fun newId(path: String): String {
        var id = stableId(path)
        var suffix = 0
        while (entries.values.any { it.id == id }) id = stableId("$path#${++suffix}")
        return id
    }

    @Synchronized
    fun findEntry(id: String): KrkrGameEntry? {
        if (loaded) return entries.values.firstOrNull { it.id == id }?.entry()
        // The separate SDL process only needs one record. Do not resolve
        // every game's path or the exclusion list on its startup thread.
        if (!recordsFile.baseFile.exists()) return null
        val games = JSONObject(recordsFile.openRead().bufferedReader().use { it.readText() })
            .optJSONArray("games") ?: return null
        for (i in 0 until games.length()) {
            val row = games.getJSONObject(i)
            val savedId = row.optString("id")
            if (savedId.isNotEmpty() && savedId != id) continue
            val path = canonical(File(row.getString("path")))
            if (savedId.ifEmpty { stableId(path) } == id) return KrkrGameEntry(id, row.getString("title"), path)
        }
        return null
    }

    @Synchronized
    fun refresh(scan: Boolean = true): List<LibraryGame> {
        ensureLoaded()
        var changed = false
        val discovered = hashSetOf<String>()
        if (scan) for (root in defaultRoots(app)) {
            val files = childrenOf(root) ?: continue
            fun discover(dir: File, children: Array<File>? = null) {
                val path = canonical(dir)
                if (path in entries || path in excluded) return
                val contents = children ?: childrenOf(dir)
                val check = inspect(dir, contents)
                if (!check.valid) return
                entries[path] = LibraryGame(newId(path), dir.name, path, System.currentTimeMillis(),
                    coverPath = localCover(contents), xp3Count = check.xp3Count, hasStartup = check.hasStartup)
                discovered += path
                changed = true
            }
            discover(root, files)
            for (file in files) if (file.isDirectory) discover(file)
        }
        val verified = entries.values.map { game ->
            if (game.path in discovered) return@map game
            val dir = File(game.path)
            val children = childrenOf(dir)
            val check = inspect(dir, children)
            val cover = localCover(children) ?: game.coverPath?.takeIf { File(it).isFile }
            if (cover != game.coverPath) changed = true
            game.copy(coverPath = cover, xp3Count = check.xp3Count, hasStartup = check.hasStartup, available = check.valid)
        }
        verified.forEach { entries[it.path] = it }
        if (changed) persist()
        return verified.sortedWith(compareByDescending<LibraryGame> { it.lastPlayedAt }.thenByDescending { it.addedAt }.thenBy { it.title })
    }

    fun isDemo(game: LibraryGame): Boolean = game.path == demoPath

    /** Called on demand on the IO dispatcher. Persist the entry for the separate 2D process. */
    @Synchronized
    fun prepareDemo(): LibraryGame {
        BundledDemo.install(demoDir) { app.assets.open(BundledDemo.ASSET) }
        ensureLoaded()
        return entries[demoPath]?.takeIf { it.available && it.xp3Count == 1 }
            ?: add(demoDir, title = BundledDemo.TITLE)
    }

    @Synchronized
    fun add(directory: File, treeUri: String? = null, title: String? = null): LibraryGame {
        ensureLoaded()
        val children = childrenOf(directory)
        val check = inspect(directory, children)
        require(check.valid) { check.message }
        val path = canonical(directory)
        val game = entries[path]?.copy(treeUri = treeUri ?: entries[path]?.treeUri) ?: LibraryGame(
            newId(path), title?.takeIf { it.isNotBlank() } ?: directory.name, path,
            System.currentTimeMillis(), coverPath = localCover(children), treeUri = treeUri)
        excluded.remove(path)
        entries[path] = game.copy(xp3Count = check.xp3Count, hasStartup = check.hasStartup, available = true)
        persist()
        return entries.getValue(path)
    }

    /** Reconnect an unavailable entry without losing its name, play history or generated cover. */
    @Synchronized
    fun relink(id: String, directory: File, treeUri: String? = null): LibraryGame {
        ensureLoaded()
        val previous = entries.values.firstOrNull { it.id == id } ?: error("游戏记录已不存在")
        val children = childrenOf(directory)
        val check = inspect(directory, children)
        require(check.valid) { check.message }
        val path = canonical(directory)
        require(entries[path]?.id.let { it == null || it == id }) {
            "该目录已在游戏库中。请先移除重复记录，或选择其他目录"
        }
        val savedCover = previous.coverPath?.takeIf {
            File(it).parentFile == coverDir && File(it).isFile
        }
        val repaired = previous.copy(path = path, treeUri = treeUri ?: previous.treeUri.takeIf { previous.path == path },
            coverPath = localCover(children) ?: savedCover, xp3Count = check.xp3Count,
            hasStartup = check.hasStartup, available = true)
        if (previous.path != path) {
            entries.remove(previous.path)
            excluded.add(previous.path)
        }
        excluded.remove(path)
        entries[path] = repaired
        persist()
        return repaired
    }

    @Synchronized
    fun rename(id: String, title: String) {
        ensureLoaded()
        val game = entries.values.firstOrNull { it.id == id } ?: return
        require(title.isNotBlank()) { "请输入游戏名称" }
        entries[game.path] = game.copy(title = title.trim().take(100))
        persist()
    }

    @Synchronized
    fun remove(id: String) {
        ensureLoaded()
        val game = entries.values.firstOrNull { it.id == id } ?: return
        entries.remove(game.path)
        excluded.add(game.path) // a scan must not resurrect records the user deliberately removed
        persist()
    }

    @Synchronized
    fun markPlayed(id: String) {
        ensureLoaded()
        val game = entries.values.firstOrNull { it.id == id } ?: return
        entries[game.path] = game.copy(lastPlayedAt = System.currentTimeMillis())
        persist()
    }

    @Synchronized
    fun saveCover(id: String, frame: Bitmap) {
        ensureLoaded()
        val game = entries.values.firstOrNull { it.id == id } ?: return
        val artwork = localCover(childrenOf(File(game.path)))
        if (artwork != null) {
            if (game.coverPath != artwork) {
                entries[game.path] = game.copy(coverPath = artwork)
                persist()
            }
            return
        }
        coverDir.mkdirs()
        val file = File(coverDir, "$id.jpg")
        val atomic = AtomicFile(file)
        val out = atomic.startWrite()
        try {
            check(frame.compress(Bitmap.CompressFormat.JPEG, 86, out))
            atomic.finishWrite(out)
        } catch (e: Exception) { atomic.failWrite(out); throw e }
        entries[game.path] = game.copy(coverPath = file.absolutePath)
        persist()
    }

    fun decodeCover(path: String, maxEdge: Int = 1024): Bitmap? = runCatching {
        require(maxEdge > 0)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        val options = BitmapFactory.Options().apply {
            inSampleSize = 1
            while (bounds.outWidth / inSampleSize > maxEdge || bounds.outHeight / inSampleSize > maxEdge) inSampleSize *= 2
        }
        BitmapFactory.decodeFile(path, options)
    }.getOrNull()
}
