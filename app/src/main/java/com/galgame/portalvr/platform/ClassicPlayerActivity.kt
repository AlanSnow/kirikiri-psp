package com.galgame.portalvr.platform

import android.app.Application
import android.content.res.AssetManager
import android.os.Bundle
import android.os.Process
import android.view.KeyEvent
import android.view.ViewGroup
import androidx.compose.runtime.Composable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.pico.spatial.ui.foundation.dsl.Form
import com.pico.spatial.ui.foundation.dsl.SpatialAppScope
import com.pico.spatial.ui.foundation.dsl.WindowContainer
import com.pico.spatial.ui.foundation.geometry.DpOffset3D
import com.pico.spatial.ui.foundation.geometry.NormalizedPoint3D
import com.pico.spatial.ui.foundation.window.Augment
import com.pico.spatial.ui.foundation.window.AugmentContentAlignment
import com.pico.spatial.ui.platform.stub.delegate.SpatialActivityDelegate
import com.galgame.portalvr.krkr.KrkrLibraryStore
import com.galgame.portalvr.krkr.ClassicStartup
import com.galgame.portalvr.krkr.PlayerSessionLock
import org.libsdl.app.SDLActivity
import org.tvp.krkrsdl3.KRKRCall
import java.io.File

internal fun classicWindow(scope: SpatialAppScope) = with(scope) {
    WindowContainer("ClassicPlayerWindow", form = Form.Planar, targetActivity = ClassicPlayerActivity::class.java) {
        // SDL binds the owner before installing the spatial content in the player process.
        (SDLActivity.getContext() as ClassicPlayerActivity).PlayerWindow()
    }
}

/**
 * Standard upstream krkrsdl3 Android player. SDL owns the surface, renderer,
 * audio, input and native loop; the portal only resolves a saved game entry.
 *
 * Must run in :classic, since the embedded VR engine and upstream SDL player
 * both own process-global TJS and SDL state.
 */
class ClassicPlayerActivity : SDLActivity() {
    companion object {
        const val EXTRA_GAME_ID = "game_id"
        const val EXTRA_ARCHIVE = "archive_name"
    }

    private var gameArguments = emptyArray<String>()
    private var launchError: Throwable? = null
    private var session: java.nio.channels.FileChannel? = null
    private var controls: ClassicPlayerControls? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        // SDL's thread may start as soon as super.onCreate initializes the
        // SurfaceView. Resolve argv before that, not in onResume.
        runCatching {
            check(Application.getProcessName() == "$packageName:classic") {
                "2D 播放器进程配置错误"
            }
            val id = requireNotNull(intent.getStringExtra(EXTRA_GAME_ID)) { "缺少游戏记录" }
            val game = KrkrLibraryStore(this).findEntry(id)
                ?: error("此游戏已不在书库中")
            val dir = File(game.path)
            val candidates = ClassicStartup.candidates(dir)
            val selected = intent.getStringExtra(EXTRA_ARCHIVE)
            val startup = if (selected == null) candidates.singleOrNull() else
                candidates.firstOrNull { it.isFile && it.name == selected }
            requireNotNull(startup) { "无法读取启动文件，请返回书库重新选择" }
            session = PlayerSessionLock.acquire(filesDir)
            // SDL adds argv[0]. The upstream engine normalizes argv[1],
            // derives the actual game directory, and keeps savedata there.
            gameArguments = arrayOf(startup.absolutePath, "-stretch=0", "-vsync=1")
        }.onFailure { launchError = it }
        super.onCreate(savedInstanceState)
    }

    override fun installSDLContent(layout: ViewGroup) {
        controls = ClassicPlayerControls(this, mSurface,
            onGameKey = { code -> onNativeKeyDown(code); onNativeKeyUp(code) },
            onFinish = { finishAndRemoveTask() })
        SpatialActivityDelegate.newInstance(this).setSpatialContent()
    }

    @Composable
    internal fun PlayerWindow() {
        AndroidView(factory = { mLayout }, modifier = Modifier.fillMaxSize())
        Augment(
            anchor = NormalizedPoint3D.Top,
            alignment = AugmentContentAlignment.BottomCenter,
            offset = DpOffset3D(0.dp, (-12).dp, 0.dp),
            enableMaterialBackground = false,
            focusable = false,
        ) {
            controls?.let { palette -> AndroidView(factory = { palette.view }) }
        }
    }

    override fun getLibraries(): Array<String> = arrayOf("SDL3", "krkrsdl3_classic")

    override fun createSDLSurface(context: android.content.Context): org.libsdl.app.SDLSurface =
        super.createSDLSurface(context).also { ClassicRefreshRate.attach(this, it) }

    override fun loadLibraries() {
        launchError?.let { throw IllegalArgumentException(it.message ?: "无法启动游戏", it) }
        super.loadLibraries()
        // Upstream font/resource loader uses AAssetManager. Bind it before
        // SDL creates the native main thread, eliminating the startup race.
        setNativeAssetManager(assets)
        volumeControlStream = android.media.AudioManager.STREAM_MUSIC
    }

    override fun getArguments(): Array<String> = gameArguments

    private external fun setNativeAssetManager(assetManager: AssetManager)

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (isFinishing) return
        if (launchError != null || SDLActivity.mBrokenLibraries) {
            finish()
            return
        }
        controls?.back()
    }

    override fun dispatchTouchEvent(event: android.view.MotionEvent): Boolean =
        controls?.dismissOnGameTouch(event) == true || super.dispatchTouchEvent(event)

    // Android Back is navigation, not a game Escape key. All other keys
    // (including Enter, Space, Escape, Ctrl and Shift) stay in SDL's normal path.
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) onBackPressed()
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onDestroy() {
        KRKRCall.cancelPendingDialogs()
        super.onDestroy() // signals SDL quit and joins its native thread
        session?.close()
        // Do not reuse an ended KRKR runtime: TJS and native plugins have
        // process-lifetime globals. The private process starts clean next time.
        if (isFinishing && Application.getProcessName() == "$packageName:classic") {
            Process.killProcess(Process.myPid())
        }
    }
}
