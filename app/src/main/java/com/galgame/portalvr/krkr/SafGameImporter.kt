package com.galgame.portalvr.krkr

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File

/** KRKR needs ordinary filesystem paths; raw paths are preferred, SAF-only trees are copied privately. */
object SafGameImporter {
    private data class Document(val id: String, val name: String, val mime: String) {
        val directory get() = mime == DocumentsContract.Document.MIME_TYPE_DIR
    }

    suspend fun import(context: Context, store: KrkrLibraryStore, tree: Uri, repairId: String? = null): LibraryGame {
        val treeId = DocumentsContract.getTreeDocumentId(tree)
        val root = DocumentsContract.buildDocumentUriUsingTree(tree, treeId)
        val resolver = context.contentResolver
        val title = resolver.query(root, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: treeId.substringAfterLast('/')
        fun register(directory: File): LibraryGame = if (repairId == null) {
            store.add(directory, tree.toString(), title)
        } else {
            store.relink(repairId, directory, tree.toString())
        }
        resolveExternalPath(tree, treeId)?.let { file ->
            if (KrkrLibraryStore.inspect(file).valid) return register(file)
        }
        val columns = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE)
        fun children(parent: String): List<Document> = resolver.query(
            DocumentsContract.buildChildDocumentsUriUsingTree(tree, parent), columns, null, null, null
        )?.use { cursor ->
            buildList { while (cursor.moveToNext()) add(Document(cursor.getString(0), cursor.getString(1), cursor.getString(2))) }
        } ?: error("无法读取系统目录")
        val top = children(treeId)
        require(top.any { !it.directory && (it.name.equals("startup.tjs", true) || it.name.endsWith(".xp3", true)) }) {
            "此目录未找到 startup.tjs 或 XP3 游戏封包"
        }
        val parent = File(context.filesDir, "saf_games").apply { mkdirs() }
        val key = KrkrLibraryStore.stableId(tree.toString())
        val target = File(parent, key)
        if (KrkrLibraryStore.inspect(target).valid) return register(target)
        val staging = File.createTempFile("import-", ".tmp", parent).apply { delete(); check(mkdir()) }
        val visited = hashSetOf(treeId)
        val bytes = ByteArray(128 * 1024)
        suspend fun copy(items: List<Document>, destination: File) {
            for (doc in items) {
                currentCoroutineContext().ensureActive()
                require(doc.name.isNotBlank() && doc.name != "." && doc.name != ".." &&
                    '/' !in doc.name && '\\' !in doc.name && '\u0000' !in doc.name) { "目录包含不支持的文件名称" }
                val output = File(destination, doc.name)
                check(!output.exists()) { "系统目录包含重复名称：${doc.name}" }
                if (doc.directory) {
                    check(visited.add(doc.id)) { "系统目录包含循环引用" }
                    check(output.mkdir())
                    copy(children(doc.id), output)
                } else {
                    val uri = DocumentsContract.buildDocumentUriUsingTree(tree, doc.id)
                    resolver.openInputStream(uri)?.use { input ->
                        output.outputStream().use { out ->
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val read = input.read(bytes)
                                if (read < 0) break
                                out.write(bytes, 0, read)
                            }
                        }
                    } ?: error("无法读取 ${doc.name}")
                }
            }
        }
        try {
            copy(top, staging)
            check(KrkrLibraryStore.inspect(staging).valid) { "目录校验失败" }
            val finalTarget = if (target.exists()) File(parent, "$key-${System.currentTimeMillis()}") else target
            check(staging.renameTo(finalTarget)) { "无法保存导入目录" }
            return register(finalTarget)
        } finally {
            // Only our temporary import is ever removed, never the user's original tree.
            if (staging.exists()) staging.deleteRecursively()
        }
    }

    private fun resolveExternalPath(tree: Uri, treeId: String): File? {
        if (tree.authority != "com.android.externalstorage.documents") return null
        val volume = treeId.substringBefore(':')
        val relative = treeId.substringAfter(':', "")
        val base = if (volume.equals("primary", true)) Environment.getExternalStorageDirectory() else File("/storage", volume)
        val dir = File(base, relative)
        val basePath = KrkrLibraryStore.canonical(base)
        val path = KrkrLibraryStore.canonical(dir)
        return dir.takeIf { path == basePath || path.startsWith("$basePath/") }
    }
}
