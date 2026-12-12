package com.galgame.portalvr.platform

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow

/** A conventional Android Activity bridges the system SAF picker into the spatial composition. */
class GameFolderPickerActivity : Activity() {
    data class Result(val requestId: String, val repairId: String?, val uri: Uri?, val error: String?)
    companion object {
        private const val REQUEST_ID = "picker_request_id"
        private const val REPAIR_ID = "repair_game_id"
        private val completions = Channel<Result>(Channel.UNLIMITED)
        val results = completions.receiveAsFlow()
        fun open(context: Context, requestId: String, repairId: String?) {
            context.startActivity(Intent(context, GameFolderPickerActivity::class.java)
                .putExtra(REQUEST_ID, requestId)
                .putExtra(REPAIR_ID, repairId)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
        }
    }

    private fun complete(uri: Uri? = null, error: String? = null) {
        intent.getStringExtra(REQUEST_ID)?.let { id ->
            completions.trySend(Result(id, intent.getStringExtra(REPAIR_ID), uri, error))
        }
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return
        try {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION)
            }, 41)
        } catch (e: Exception) {
            complete(error = "系统目录选择器不可用，请使用内置目录浏览器")
        }
    }

    @Deprecated("Android Activity result bridge")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != 41) return
        val uri = data?.data
        if (resultCode == RESULT_OK && uri != null) {
            val flags = data.flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            try { contentResolver.takePersistableUriPermission(uri, flags) }
            catch (_: Exception) { /* a transient grant may still allow importing a copy */ }
            complete(uri)
        } else complete()
    }
}
