package com.galgame.portalvr.content

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalDensity
import com.pico.spatial.ui.platform.LocalPhysicalLengthConverter
import com.pico.spatial.ui.platform.LocalSpatialContainerStateManager
import com.pico.spatial.ui.platform.LocalSpatialContainerStateOwner
import com.pico.spatial.ui.platform.LengthUnit
import com.pico.spatial.core.container.SpatialContainerStateEvent
import com.pico.spatial.core.container.SpatialContainerStateObserver
import com.pico.spatial.core.container.SpatialContainerStateOwner
import kotlin.math.abs
import kotlin.math.min
import com.galgame.portalvr.depth.OnDeviceDepthEstimator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import android.util.Log
import androidx.compose.ui.platform.LocalContext
import com.galgame.portalvr.krkr.KrkrGameEntry
import com.galgame.portalvr.krkr.KrkrLibraryStore
import com.galgame.portalvr.krkr.KrkrNativeBridge
import com.galgame.portalvr.krkr.MoviePicture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.PortalComponent
import com.pico.spatial.core.ecs.PortalCrossableComponent
import com.pico.spatial.core.ecs.PortalWorldComponent
import com.pico.spatial.core.ecs.SortAsUIElementComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.PortalMaterial
import com.pico.spatial.core.ecs.resource.TextureColorSpace
import com.pico.spatial.core.ecs.resource.TextureCreateOption
import com.pico.spatial.core.ecs.resource.TextureEncoding
import com.pico.spatial.core.ecs.resource.TextureMipmapMode
import com.pico.spatial.core.ecs.resource.TextureResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.content.SpatialView
import kotlinx.coroutines.delay
import kotlin.math.cos
import kotlin.math.sin

private const val ATTACHMENT_PORTAL_INPUT = "galgame_portal_input"
private const val ATTACHMENT_HUD = "galgame_dialogue_hud"
private const val ATTACHMENT_LAYER_EDITOR = "galgame_layer_editor"

// Portal window aperture in meters (shifted slightly upward to stay completely clear of PICO's bottom control bar)
private const val PORTAL_WIDTH = PortalGeometry.OUTER_WIDTH
private const val PORTAL_HEIGHT = PortalGeometry.OUTER_HEIGHT
private const val CORE_WIDTH = PortalGeometry.CORE_WIDTH
private const val PORTAL_CORNER_RADIUS = PortalGeometry.CORNER_RADIUS
private const val PORTAL_CENTER_Y = 0.065f

// Overscan background dimensions so leaning sideways +/-35 deg or looking down never shows empty borders
private const val BG_WIDTH = PORTAL_WIDTH
private const val BG_HEIGHT = PORTAL_HEIGHT
private const val BG_BASE_Y = 0f

// Heroine sprite world dimensions (aspect ratio 781:1280 = 0.610)
private const val CHAR_HEIGHT = 1.06f
private const val CHAR_WIDTH = CHAR_HEIGHT * (781f / 1280f)
private const val CHAR_BASE_Y = -0.14f

internal data class SakuraParticle(
    val entity: Entity,
    val baseX: Float,
    val baseY: Float,
    val baseZ: Float,
    val speedY: Float,
    val swayAmp: Float,
    val phase: Float,
    val spinSpeed: Float,
)

internal class PortalSceneHolder {
    var rootEntity: Entity? = null
    var portalInputEntity: Entity? = null
    var portalInputBaseScale = 1f
    var portalInputZ = LayerProfile.DEFAULT.resolve(LayerCapabilities.PENDING).uiZ
    var portalEntity: Entity? = null
    var portalWorld: Entity? = null
    var bgEntity: ModelEntity? = null
    var charEntity: ModelEntity? = null

    var liveCharMeshFlat: MeshResource? = null
    private var liveBgTexture: TextureResource? = null
    private var liveCharTexture: TextureResource? = null
    var liveUi by mutableStateOf<LiveUiBands?>(null)
        private set
    var liveMovie by mutableStateOf<MoviePicture?>(null)
    private val noMipOption = TextureCreateOption().apply {
        name = "krkr_live_layer"
        textureEncoding = TextureEncoding.SRGB
        colorSpace = TextureColorSpace.SRGB
        mipmapMode = TextureMipmapMode.NONE
    }
    @Volatile var disposed = false
    var petalMesh: MeshResource? = null
    var petalTexture: TextureResource? = null
    // Keep a bounded previous generation alive across the renderer's asynchronous
    // submission; never destroy the resource that was sampled by the previous frame.
    private val retiredTextures = arrayOfNulls<TextureResource>(2)
    private var retiredBgMesh: MeshResource? = null
    private var retiredCharMesh: MeshResource? = null
    private var boundBgMesh: MeshResource? = null
    private var boundCharMesh: MeshResource? = null
    var layerProfile = LayerProfile.DEFAULT
        private set
    private var presentedLive = false
    private var presentedBgEligible = false
    private var configuredLive = false
    private var stateApplied = false
    private var configuredExpression = CharExpression.SMILE
    private var configuredCharOffsetX = 0f

    /** Published scene capabilities: never classify using an uncommitted native poll. */
    val capabilities: LayerCapabilities get() = capabilitiesFor(configuredLive)
    private fun capabilitiesFor(live: Boolean): LayerCapabilities = when {
            !live && !presentedLive -> LayerCapabilities(LayerMode.SEPARATED, aiBgMesh != null)
            !presentedLive -> LayerCapabilities.PENDING
            !presentedBgEligible -> LayerCapabilities.FLAT
            else -> LayerCapabilities(LayerMode.SEPARATED, aiBgMesh != null, aiCharMesh != null)
        }
    var resolvedLayers = layerProfile.resolve(LayerCapabilities.DEMO)
        private set

    fun setCharFlatMesh(live: Boolean) {
        selectCharMesh(if (live) liveCharMeshFlat else charMeshFlat)
    }

    private fun selectCharMesh(mesh: MeshResource?, relief: Float = resolvedLayers.charRelief) {
        if (mesh == null || mesh === boundCharMesh) return
        check(mesh.valid) { "Character mesh is no longer valid" }
        checkNotNull(charEntity?.components?.get<ModelComponent>()).let {
            if (mesh !== charMeshFlat && mesh !== liveCharMeshFlat) {
                // Never submit the normalized 1m depth mesh at the preceding
                // flat quad's unit Z scale, even if rendering consumes commands incrementally.
                charEntity?.components?.get<TransformComponent>()?.let { transform ->
                    val scale = transform.scaleVector
                    transform.setScaleVector(Vector3(scale.x, scale.y, relief))
                }
            }
            try {
                it.mesh = mesh
                boundCharMesh = mesh
            } catch (error: Exception) {
                boundCharMesh = null
                throw error
            }
        }
    }

    private fun replaceCharDepth(mesh: MeshResource?) {
        if (mesh === aiCharMesh) return
        runCatching { retiredCharMesh?.close() }.onFailure { Log.w("HomeStage", "Retired CHAR mesh release failed") }
        retiredCharMesh = aiCharMesh
        aiCharMesh = mesh
    }

    fun clearCharAiDepth(live: Boolean) {
        setCharFlatMesh(live)
        replaceCharDepth(null)
        resolvedLayers = layerProfile.resolve(capabilities)
    }

    private fun selectBgMesh(mesh: MeshResource?, relief: Float = resolvedLayers.bgRelief) {
        if (mesh == null || mesh === boundBgMesh) return
        check(mesh.valid) { "Background mesh is no longer valid" }
        checkNotNull(bgEntity?.components?.get<ModelComponent>()).let {
            // Do not attach a normalized 1m-relief mesh while the preceding
            // flat mesh still has unit Z scale. Even a renderer consuming the
            // commands individually never sees oversized relief.
            if (mesh !== bgMeshFlat) {
                bgEntity?.components?.get<TransformComponent>()?.let { transform ->
                    val scale = transform.scaleVector
                    transform.setScaleVector(Vector3(scale.x, scale.y, relief))
                }
            }
            try {
                it.mesh = mesh
                boundBgMesh = mesh
            } catch (error: Exception) {
                boundBgMesh = null
                throw error
            }
        }
    }

    private fun replaceBgDepth(mesh: MeshResource?) {
        if (mesh === aiBgMesh) return
        runCatching { retiredBgMesh?.close() }.onFailure { Log.w("HomeStage", "Retired BG mesh release failed") }
        retiredBgMesh = aiBgMesh
        aiBgMesh = mesh
    }

    fun clearBgAiDepth() {
        selectBgMesh(bgMeshFlat)
        replaceBgDepth(null)
        resolvedLayers = layerProfile.resolve(capabilities)
    }

    /** Used by the built-in demo only; live depth is installed with its frame. */
    fun bindDemoBg(mood: SceneMood, mesh: MeshResource?) {
        val texture = if (mood == SceneMood.SUNSET) bgSunsetTex else bgTwilightTex
        val resolved = layerProfile.resolve(LayerCapabilities(LayerMode.SEPARATED, mesh != null))
        selectBgMesh(if (resolved.bgRelief > 0f) mesh ?: bgMeshFlat else bgMeshFlat, resolved.bgRelief)
        texture?.let { bgMaterial?.setBaseColorTexture(it) }
        replaceBgDepth(mesh)
        applyState(configuredExpression, layerProfile, configuredCharOffsetX, live = false)
    }

    @Volatile
    private var noMipSupported = true

    /** Called on Dispatchers.Default so texture upload never blocks the UI/spatial main thread. */
    fun createLiveTexture(bitmap: Bitmap): TextureResource? {
        if (disposed) return null
        val tex = if (noMipSupported) {
            runCatching { TextureResource.create(bitmap, noMipOption) }.getOrElse { err ->
                Log.w("HomeStage", "TextureCreateOption(NONE) failed, falling back to default mipmaps")
                noMipSupported = false
                TextureResource.create(bitmap)
            }
        } else {
            TextureResource.create(bitmap)
        }
        try {
            tex.toGlobal()
            return tex
        } catch (e: Exception) {
            tex.close()
            throw e
        }
    }

    /**
     * Main-thread presentation transaction. All dirty resources have uploaded successfully
     * before any existing binding changes. Depth cannot independently mutate a displayed BG.
     */
    fun commitLiveFrame(
        frame: PreparedLiveFrame, replaceMesh: Boolean, replaceCharMesh: Boolean,
        eligible: Boolean, profile: LayerProfile,
    ) {
        check(!disposed)
        // Text reveal and cursor animation often change only the Android overlay.
        // Its immutable image has no binding to the two spatial mesh entities.
        if (presentedLive && configuredLive && stateApplied && presentedBgEligible == eligible && layerProfile == profile &&
            !replaceMesh && !replaceCharMesh && frame.textures.all { it == null }) {
            frame.ui?.let { liveUi = it }
            return
        }
        val flat = checkNotNull(bgMeshFlat)
        val charFlat = checkNotNull(liveCharMeshFlat)
        val oldBound = boundBgMesh ?: flat
        val oldCharBound = boundCharMesh ?: charFlat
        val nextProfile = profile.normalized()
        var nextDepth = if (replaceMesh) frame.bgMesh?.takeIf { eligible && nextProfile.wantsRelief } else aiBgMesh
        var nextCharDepth = if (replaceCharMesh) frame.charMesh?.takeIf { eligible && nextProfile.wantsCharRelief } else aiCharMesh
        val nextCapabilities = if (eligible) LayerCapabilities(
            LayerMode.SEPARATED, nextDepth != null, nextCharDepth != null,
        ) else LayerCapabilities.FLAT
        val nextResolved = nextProfile.resolve(nextCapabilities)
        val desired = if (nextResolved.bgRelief > 0f) nextDepth ?: flat else flat
        val desiredChar = if (nextResolved.charRelief > 0f) nextCharDepth ?: charFlat else charFlat
        var changed = 0
        try {
            try {
                selectBgMesh(desired, nextResolved.bgRelief)
            } catch (error: Exception) {
                if (!replaceMesh || desired === flat) throw error
                Log.w("HomeStage", "BG mesh bind failed; falling back to flat for this snapshot")
                nextDepth = null
                selectBgMesh(flat)
            }
            try {
                selectCharMesh(desiredChar, nextResolved.charRelief)
            } catch (error: Exception) {
                if (!replaceCharMesh || desiredChar === charFlat) throw error
                Log.w("HomeStage", "CHAR mesh bind failed; falling back to flat for this snapshot")
                nextCharDepth = null
                selectCharMesh(charFlat)
            }
            for (layer in retiredTextures.indices) {
                val texture = frame.textures[layer] ?: continue
                changed = changed or (1 shl layer)
                checkNotNull(layerMaterial(layer)).setBaseColorTexture(texture)
            }
        } catch (error: Exception) {
            // Keep the previous resources alive until every bind is successful.
            // Restore both geometry/texture pairs if any layer bind fails.
            for (layer in retiredTextures.indices) if (changed and (1 shl layer) != 0) {
                runCatching { previousLayerTexture(layer)?.let { layerMaterial(layer)?.setBaseColorTexture(it) } }
            }
            runCatching {
                selectBgMesh(oldBound, resolvedLayers.bgRelief)
                bgEntity?.components?.get<TransformComponent>()?.setScaleVector(Vector3(
                    resolvedLayers.bgScale, resolvedLayers.bgScale, if (oldBound === flat) 1f else resolvedLayers.bgRelief,
                ))
            }
            runCatching {
                selectCharMesh(oldCharBound, resolvedLayers.charRelief)
                charEntity?.components?.get<TransformComponent>()?.setScaleVector(Vector3(
                    resolvedLayers.charScale, resolvedLayers.charScale,
                    if (oldCharBound === charFlat) 1f else resolvedLayers.charRelief,
                ))
            }
            throw error
        }
        if (replaceMesh) {
            replaceBgDepth(nextDepth)
            if (nextDepth != null) frame.bgMesh = null
        }
        if (replaceCharMesh) {
            replaceCharDepth(nextCharDepth)
            if (nextCharDepth != null) frame.charMesh = null
        }
        for (layer in retiredTextures.indices) {
            val texture = frame.textures[layer] ?: continue
            runCatching { retiredTextures[layer]?.close() }.onFailure { Log.w("HomeStage", "Retired texture release failed") }
            retiredTextures[layer] = when (layer) {
                0 -> liveBgTexture
                else -> liveCharTexture
            }
            when (layer) {
                0 -> liveBgTexture = texture
                else -> liveCharTexture = texture
            }
            frame.textures[layer] = null
        }
        frame.ui?.let { liveUi = it }
        val configurationChanged = !presentedLive || presentedBgEligible != eligible || layerProfile != nextProfile || replaceMesh || replaceCharMesh
        presentedLive = true
        presentedBgEligible = eligible
        if (configurationChanged) {
            applyState(CharExpression.SMILE, nextProfile, 0f, live = true)
        }
        // Newly valid layers may appear after the first BG-only commit.
        if (!configurationChanged) {
            if (changed and 1 != 0 && retiredTextures[0] == null) bgEntity?.enabled = true
            if (changed and 2 != 0 && retiredTextures[1] == null) charEntity?.enabled = true
        }
    }

    private fun layerMaterial(layer: Int) = when (layer) {
        0 -> bgMaterial
        else -> charMaterial
    }

    private fun previousLayerTexture(layer: Int) = when (layer) {
        0 -> liveBgTexture ?: bgSunsetTex
        else -> liveCharTexture ?: charSmileTex
    }

    fun resetLiveLayers() {
        clearBgAiDepth()
        clearCharAiDepth(live = false)
        presentedLive = false
        presentedBgEligible = false
        resolvedLayers = layerProfile.resolve(capabilities)
        liveUi = null
        liveMovie = null
        bgSunsetTex?.let { bgMaterial?.setBaseColorTexture(it) }
        charSmileTex?.let { charMaterial?.setBaseColorTexture(it) }
        liveBgTexture?.close(); liveBgTexture = null
        liveCharTexture?.close(); liveCharTexture = null
        for (layer in retiredTextures.indices) { retiredTextures[layer]?.close(); retiredTextures[layer] = null }
        retiredBgMesh?.close(); retiredBgMesh = null
        retiredCharMesh?.close(); retiredCharMesh = null
    }

    var bgMaterial: UnlitMaterial? = null
    var charMaterial: UnlitMaterial? = null

    var bgSunsetTex: TextureResource? = null
    var bgTwilightTex: TextureResource? = null
    var charSmileTex: TextureResource? = null
    var charBlushTex: TextureResource? = null

    var aiBgMesh: MeshResource? = null
    var aiCharMesh: MeshResource? = null
        private set
    var bgMeshFlat: MeshResource? = null
    var charMeshFlat: MeshResource? = null

    val sakuraParticles = mutableListOf<SakuraParticle>()

    fun applyState(
        expression: CharExpression,
        profile: LayerProfile,
        charOffsetX: Float,
        live: Boolean,
        restoring: Boolean = false,
    ) {
        // Source-layer transforms are rendered by KRKR. When only these change,
        // do not rebind meshes or reposition the spatial input plane.
        if (live && !restoring && !disposed && rootEntity?.valid == true &&
            profile.originalTransforms != layerProfile.originalTransforms &&
            matchesState(expression, profile.copy(originalTransforms = layerProfile.originalTransforms), charOffsetX, live)) {
            layerProfile = profile.normalized()
            return
        }
        // Even a failed preflight invalidates the cached agreement with the
        // scene: a renderer may have released a resource before its next use.
        stateApplied = false
        // A SpatialView can invalidate its entities before the Compose disposal
        // callback runs. Don't submit any mutation to that stale scene.
        check(!disposed && rootEntity?.valid == true) {
            "Layer scene is no longer valid"
        }
        val nextProfile = profile.normalized()
        val geometry = nextProfile.resolve(capabilitiesFor(live))
        val useRelief = geometry.bgRelief > 0f
        val useCharRelief = live && geometry.charRelief > 0f
        val nextBg = if (useRelief) aiBgMesh else bgMeshFlat
        val nextChar = if (useCharRelief) aiCharMesh else if (live) liveCharMeshFlat else charMeshFlat
        // A geometry-only step does not revalidate every already bound resource.
        // The SDK validates a mesh on binding and its setters on actual use.
        checkNotNull(nextBg)
        checkNotNull(nextChar)
        if (restoring) {
            // Validate every resource on the exceptional recovery path only.
            // Never claim restored just because the original profile is cached.
            check(portalEntity?.valid == true && bgEntity?.valid == true && charEntity?.valid == true &&
                portalInputEntity?.valid == true && nextBg.valid && nextChar.valid &&
                bgMaterial?.valid == true && charMaterial?.valid == true) { "Previous layer scene is no longer valid" }
        }
        val bgTransform = checkNotNull(bgEntity?.components?.get<TransformComponent>())
        val charTransform = checkNotNull(charEntity?.components?.get<TransformComponent>())
        val inputTransform = checkNotNull(portalInputEntity?.components?.get<TransformComponent>())
        val portal = checkNotNull(portalEntity?.components?.get<PortalComponent>())
        val chTex = when (expression) {
            CharExpression.SMILE -> charSmileTex
            CharExpression.BLUSH -> charBlushTex
        }
        if (!live && chTex != null) {
            checkNotNull(charMaterial).setBaseColorTexture(chTex)
        }

        selectBgMesh(nextBg, geometry.bgRelief)
        selectCharMesh(nextChar, geometry.charRelief)
        sakuraParticles.forEach { it.entity.enabled = !live && nextProfile.wantsRelief }
        bgEntity?.enabled = !live || liveBgTexture != null
        charEntity?.enabled = !live || liveCharTexture != null

        // A single pure resolver drives render positions, editor effective values,
        // projection compensation, crossing and the native game input plane.
        bgTransform.apply {
            setPosition(Vector3(0f, BG_BASE_Y, geometry.bgZ))
            setScaleVector(Vector3(geometry.bgScale, geometry.bgScale, if (useRelief) geometry.bgRelief else 1f))
        }

        charTransform.apply {
            setPosition(Vector3(if (live) 0f else charOffsetX, if (live) 0f else CHAR_BASE_Y, geometry.charZ))
            // The native foreground has real transparent padding on all four sides.
            // Match the core projection, allowing the existing pixels into the aperture margin.
            setScaleVector(Vector3(
                geometry.charScale, geometry.charScale, if (useCharRelief) geometry.charRelief else geometry.charScale,
            ))
        }

        inputTransform.apply {
            setPosition(Vector3(0f, 0f, geometry.inputZ))
            setScaleVector(Vector3(portalInputBaseScale * geometry.inputScale))
        }

        // Toggle portal crossing when Pop-Out mode is active
        if (portal.allowEntityCrossing != geometry.allowCrossing) portal.allowEntityCrossing = geometry.allowCrossing

        // Publish only after every SDK call succeeded. A rejected preview can
        // use the previous configuration to restore the actual scene.
        configuredLive = live
        configuredExpression = expression
        configuredCharOffsetX = charOffsetX
        layerProfile = nextProfile
        resolvedLayers = geometry
        portalInputZ = geometry.inputZ
        stateApplied = true
    }

    fun matchesState(expression: CharExpression, profile: LayerProfile, offset: Float, live: Boolean): Boolean =
        stateApplied && configuredLive == live && configuredExpression == expression && configuredCharOffsetX == offset &&
            layerProfile == profile.normalized() && resolvedLayers == profile.resolve(capabilitiesFor(live))

    fun dispose() {
        if (disposed) return
        disposed = true
        sakuraParticles.clear()
        runCatching { rootEntity?.takeIf { it.valid }?.destroy(true) }
            .onFailure { Log.w("HomeStage", "Portal scene already invalid during disposal") }
        rootEntity = null
        portalInputEntity = null
        portalEntity = null
        portalWorld = null
        bgEntity = null
        charEntity = null

        fun release(resource: com.pico.spatial.core.ecs.resource.Resource?) {
            runCatching { resource?.takeIf { it.valid }?.close() }
                .onFailure { Log.w("HomeStage", "Portal resource release failed") }
        }
        release(liveBgTexture); liveBgTexture = null
        release(liveCharTexture); liveCharTexture = null
        liveUi = null
        liveMovie = null
        for (layer in retiredTextures.indices) { release(retiredTextures[layer]); retiredTextures[layer] = null }
        release(liveCharMeshFlat); liveCharMeshFlat = null

        // Close global-promoted reusable resources
        release(bgSunsetTex); bgSunsetTex = null
        release(bgTwilightTex); bgTwilightTex = null
        release(charSmileTex); charSmileTex = null
        release(charBlushTex); charBlushTex = null
        release(aiBgMesh); aiBgMesh = null
        release(retiredBgMesh); retiredBgMesh = null
        release(aiCharMesh); aiCharMesh = null
        release(retiredCharMesh); retiredCharMesh = null
        boundBgMesh = null
        boundCharMesh = null
        release(bgMeshFlat); bgMeshFlat = null
        release(charMeshFlat); charMeshFlat = null
        release(petalMesh); petalMesh = null
        release(petalTexture); petalTexture = null
    }
}

@Composable
fun HomeStage() {
    val context = LocalContext.current
    val store = remember(context) { KrkrLibraryStore(context) }
    var playing by remember { mutableStateOf(false) }
    var game by remember { mutableStateOf<KrkrGameEntry?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    if (playing) {
        PortalStage(game, onReturn = { result -> message = result; playing = false; game = null }, libraryStore = store)
    } else {
        GameLibraryScreen(store, message) { selected -> game = selected; message = null; playing = true }
    }
}

private val engineSessionMutex = Mutex()

@Composable
private fun PortalStage(game: KrkrGameEntry?, onReturn: (String?) -> Unit, libraryStore: KrkrLibraryStore) {
    var lineIndex by remember { mutableIntStateOf(0) }
    var currentMood by remember { mutableStateOf(SceneMood.SUNSET) }
    var currentExpression by remember { mutableStateOf(CharExpression.SMILE) }
    var sceneReady by remember { mutableStateOf(false) }

    val context = LocalContext.current
    val layerStore = remember(context) { LayerProfileStore(context) }
    var savedProfile by remember(layerStore, game?.id) {
        mutableStateOf(game?.let { layerStore.load(it.id) } ?: LayerProfile.DEFAULT)
    }
    var draft by remember(game?.id) { mutableStateOf<LayerProfile?>(null) }
    val editingLayers = draft != null
    // Renderer callbacks outlive a composition. Read the current draft at frame submission.
    val profile by rememberUpdatedState(draft ?: savedProfile)
    var editorEntity by remember { mutableStateOf<Entity?>(null) }
    var savePending by remember { mutableStateOf(false) }
    var saveError by remember { mutableStateOf(false) }
    var previewError by remember { mutableStateOf<String?>(null) }
    val holder = remember { PortalSceneHolder() }
    var layerCapabilities by remember(game?.id) {
        mutableStateOf(if (game == null) LayerCapabilities.DEMO else LayerCapabilities.PENDING)
    }
    val gazeController = remember { GazeTurnController() }
    val gazeStore = remember(context) { GazeTurnSettingsStore(context) }
    var gazeSettings by remember(gazeStore) { mutableStateOf(gazeStore.load()) }
    var hudBlocking by remember { mutableStateOf(true) }
    var nativeMenuRequested by remember { mutableStateOf(false) }
    val containerState = LocalSpatialContainerStateManager.current
    val containerStateOwner = LocalSpatialContainerStateOwner.current
    val sessionMutex = engineSessionMutex
    val depthEstimator = remember(context) { OnDeviceDepthEstimator(context) }
    val uiScope = rememberCoroutineScope()
    var inTransition by remember { mutableStateOf(game != null) }
    var liveRunning by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var badge by remember { mutableStateOf("") }

    var returnRequested by remember { mutableStateOf(false) }
    var originalLayers by remember(game?.id) { mutableStateOf(emptyList<OriginalGameLayer>()) }
    LaunchedEffect(game?.id, liveRunning, editingLayers, returnRequested) {
        originalLayers = emptyList()
        if (game != null && liveRunning && editingLayers && !returnRequested) {
            originalLayerTree().collect { originalLayers = it }
        }
    }
    var sessionActive by remember { mutableStateOf(false) }
    var returnMessage by remember { mutableStateOf<String?>(null) }
    var inputState by remember { mutableStateOf(GameplayInputGate.State()) }
    val inputGate = remember {
        GameplayInputGate(
            setControlHeld = { held -> KrkrNativeBridge.setKeyHeldSafe(0x11, held) },
            onChanged = { next -> inputState = next },
        )
    }
    // Latch loss events immediately; the manager's snapshot may update a little
    // later. Never re-enable a queued gesture using an outdated focus snapshot.
    var focusLost by remember(containerStateOwner) { mutableStateOf(false) }
    var sightLost by remember(containerStateOwner) { mutableStateOf(false) }
    fun gameplayAllowedNow(): Boolean =
        !holder.disposed && draft == null && !returnRequested && status.isEmpty() && !focusLost && !sightLost &&
            containerState.isFocused.value && containerState.isSighted.value &&
            if (game == null) sceneReady else liveRunning && !inTransition

    fun syncInputGate(): Boolean {
        val allowed = gameplayAllowedNow()
        inputGate.available(allowed, android.os.SystemClock.uptimeMillis())
        if (!allowed) gazeController.available(false)
        return allowed
    }

    DisposableEffect(containerStateOwner) {
        val observer = object : SpatialContainerStateObserver {
            override fun onStateChanged(source: SpatialContainerStateOwner, event: SpatialContainerStateEvent) {
                // The gate and its native key transition are main-thread confined.
                // Main.immediate keeps the loss edge synchronous for UI callbacks.
                uiScope.launch(Dispatchers.Main.immediate) {
                    when (event) {
                        SpatialContainerStateEvent.ON_UNFOCUSED -> focusLost = true
                        SpatialContainerStateEvent.ON_FOCUSED -> focusLost = false
                        SpatialContainerStateEvent.ON_UNSIGHTED -> sightLost = true
                        SpatialContainerStateEvent.ON_SIGHTED -> sightLost = false
                        else -> return@launch
                    }
                    syncInputGate()
                }
            }
        }
        containerStateOwner.stateObservable.addObserver(observer)
        onDispose {
            inputGate.available(false, android.os.SystemClock.uptimeMillis())
            gazeController.available(false)
            containerStateOwner.stateObservable.removeObserver(observer)
        }
    }
    LaunchedEffect(
        sceneReady, liveRunning, inTransition, returnRequested, status,
        containerState.isFocused.value, containerState.isSighted.value,
    ) { syncInputGate() }

    fun dispatchLive(
        epoch: Long? = null,
        gesture: Long? = null,
        eventUptimeMs: Long? = null,
        action: () -> Unit,
    ): Boolean = liveRunning && syncInputGate() && inputGate.dispatch(epoch, gesture, eventUptimeMs, action)

    fun clickLive(x: Float, y: Float, gesture: Long? = null): Boolean = dispatchLive(gesture = gesture) {
        // Preserve the explicit native menu guard until ordinary game input resumes.
        nativeMenuRequested = false
        gazeController.cancel()
        KrkrNativeBridge.injectClickSafe(x, y)
    }

    fun menuInput(epoch: Long? = null, gesture: Long? = null, action: () -> Unit): Boolean =
        dispatchLive(epoch = epoch, gesture = gesture) {
            nativeMenuRequested = true
            gazeController.available(false)
            action()
        }

    fun toggleSkip(held: Boolean, epoch: Long? = null) {
        if (liveRunning && syncInputGate() && inputGate.setSkipToggle(held, epoch) && held)
            gazeController.available(false)
    }

    val requestReturn: () -> Unit = {
        returnRequested = true
        status = "正在退出并保存游戏封面…"
        syncInputGate()
    }
    val latestReturn by rememberUpdatedState(onReturn)
    LaunchedEffect(returnRequested, sessionActive) {
        if (returnRequested && !sessionActive) latestReturn(returnMessage)
    }
    LaunchedEffect(sceneReady, game) {
        if (!sceneReady || game == null || returnRequested) return@LaunchedEffect
        if (!KrkrNativeBridge.isNativeAvailable) {
            returnMessage = "KRKR 引擎不可用，无法启动游戏"
            returnRequested = true
            return@LaunchedEffect
        }
        sessionActive = true
        sessionMutex.withLock {
            if (holder.disposed || returnRequested) { sessionActive = false; return@withLock }
            var session: java.nio.channels.FileChannel? = null
            try {
                session = com.galgame.portalvr.krkr.PlayerSessionLock.acquire(context.filesDir)
                status = "正在启动 KRKR…"
                inTransition = true
                syncInputGate()
                // Read the accepted draft directly. An upload may complete before
                // the composition containing rememberUpdatedState has refreshed.
                val pipeline = LiveFramePipeline.create(holder, depthEstimator) { draft ?: savedProfile }
                val started = runLiveSession(
                    context, game, libraryStore, pipeline,
                    shouldContinue = { !holder.disposed && !returnRequested },
                    isVisible = { !sightLost && containerState.isSighted.value },
                    onStarted = {
                        if (savedProfile.originalTransforms.isNotEmpty()) {
                            applyOriginalLayerTransforms(savedProfile.originalTransforms)
                        }
                        holder.clearBgAiDepth()
                        holder.clearCharAiDepth(live = true)
                        liveRunning = true
                        status = ""
                    },
                    onVisualState = { _, holding ->
                        layerCapabilities = holder.capabilities
                        inTransition = holding
                        // Called before a potentially suspending frame upload and
                        // after commit, including both edges within one UI frame.
                        syncInputGate()
                    },
                )
                if (!returnRequested) {
                    returnMessage = if (started) "KRKR 已停止，已安全返回游戏库"
                        else "KRKR 启动失败，请检查游戏目录或兼容性"
                    returnRequested = true
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                Log.e("HomeStage", "Game session failed")
                returnMessage = "游玩出错，请检查游戏文件或重新启动"
                returnRequested = true
            } finally {
                session?.close()
                inputGate.available(false, android.os.SystemClock.uptimeMillis())
                gazeController.available(false)
                if (!holder.disposed) {
                    runCatching { holder.resetLiveLayers() }.onFailure {
                        Log.e("HomeStage", "Layer scene reset failed during session teardown")
                    }
                    liveRunning = false
                    inTransition = true
                }
                sessionActive = false
            }
        }
    }
    val currentLine = GalgameScript.lines[lineIndex]

    fun applyPreview(requested: LayerProfile): Boolean {
        if (!sceneReady || holder.disposed || returnRequested) return false
        val previous = holder.layerProfile
        val updateOriginals = liveRunning && previous.originalTransforms != requested.originalTransforms
        val result = previewLayerProfile(previous, requested) { candidate, restoring ->
            if (updateOriginals) applyOriginalLayerTransforms(candidate.originalTransforms)
            if (restoring || !holder.matchesState(currentExpression, candidate, currentLine.charOffsetX, live = game != null) ||
                holder.rootEntity?.valid != true) {
                holder.applyState(currentExpression, candidate, currentLine.charOffsetX, live = game != null, restoring = restoring)
            }
        }
        return when (result) {
            LayerPreviewResult.Applied -> {
                previewError = null
                layerCapabilities = holder.capabilities
                true
            }
            is LayerPreviewResult.Restored -> {
                Log.w("LayerPreview", "Layer update rejected; previous profile restored")
                layerCapabilities = holder.capabilities
                previewError = "图层调整失败，已恢复上一次有效设置。请重试或取消。"
                false
            }
            is LayerPreviewResult.Unrecoverable -> {
                Log.e("LayerPreview", "Layer update rejected; previous profile also failed")
                Log.e("LayerPreview", "Scene restoration failed")
                previewError = "图层场景已失效，正在安全退出游戏。"
                returnMessage = "图层调整失败，已安全返回游戏库。未保存失败的设置。"
                requestReturn()
                false
            }
        }
    }

    // Initial and subsequent gameplay states use the same guarded route.
    // Interactive drafts are already applied synchronously in the editor callback.
    LaunchedEffect(sceneReady, currentExpression, profile, lineIndex, liveRunning) {
        if (sceneReady && !holder.disposed && !returnRequested) {
            val current = draft ?: savedProfile
            if (!holder.matchesState(currentExpression, current, currentLine.charOffsetX, live = game != null) &&
                !applyPreview(current) && !returnRequested) {
                if (draft != null) draft = holder.layerProfile
                else {
                    returnMessage = "图层场景配置失败，已安全返回游戏库。"
                    requestReturn()
                }
            }
        }
    }

    // Demo only. Native gameplay uses LiveFramePipeline; no independent late
    // mesh publication can overwrite a live scene.
    LaunchedEffect(sceneReady, game, currentMood, profile.wantsRelief) {
        if (!sceneReady || game != null || holder.disposed) return@LaunchedEffect
        val mood = currentMood
        var mesh: MeshResource? = null
        try {
            if (profile.wantsRelief) {
                val result = depthEstimator.estimateAsset(mood.assetPath)
                if (result != null) withContext(Dispatchers.Default) { mesh = createNormalizedBgMesh(result) }
            }
            coroutineContext.ensureActive()
            if (!holder.disposed && currentMood == mood) {
                holder.bindDemoBg(mood, mesh)
                layerCapabilities = holder.capabilities
                mesh = null
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            Log.e("HomeStage", "Demo depth failed")
            if (!holder.disposed && currentMood == mood) {
                holder.bindDemoBg(mood, null)
                layerCapabilities = holder.capabilities
            }
        } finally { mesh?.close() }
    }

    // Gentle 30Hz idle animation: heroine breathing + 3D drifting sakura petals inside the portal
    LaunchedEffect(sceneReady, liveRunning, game) {
        if (!sceneReady || liveRunning || game != null) return@LaunchedEffect
        var t = 0f
        while (true) {
            delay(33L)
            t += 0.033f

            // Subtle breathing & gentle sway on heroine
            holder.charEntity?.components?.get<TransformComponent>()?.let { tc ->
                val breathY = sin(t * 1.9f) * 0.006f
                val swayX = sin(t * 0.85f) * 0.004f
                val targetX = GalgameScript.lines[lineIndex].charOffsetX
                tc.setPosition(Vector3(targetX + swayX, CHAR_BASE_Y + breathY, holder.resolvedLayers.charZ))
            }

            // Drifting 3D sakura petals between heroine and classroom background
            for (p in holder.sakuraParticles) {
                if (!p.entity.enabled) continue
                val loopY = ((p.baseY - t * p.speedY + 0.70f) % 1.40f + 1.40f) % 1.40f - 0.70f
                val driftX = p.baseX + sin(t * 1.2f + p.phase) * p.swayAmp
                val driftZ = p.baseZ + cos(t * 0.9f + p.phase) * 0.04f
                p.entity.components.get<TransformComponent>()?.apply {
                    setPosition(Vector3(driftX, loopY, driftZ))
                    setEulerAngles(
                        EulerAngles(
                            sin(t * p.spinSpeed + p.phase) * 35f,
                            cos(t * p.spinSpeed * 0.7f + p.phase) * 50f,
                            (t * p.spinSpeed * 28f + p.phase * 40f) % 360f,
                        )
                    )
                }
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            holder.dispose()
            depthEstimator.close()
        }
    }

    var canvasSizePx by remember { mutableStateOf(IntSize.Zero) }
    var inputSizePx by remember { mutableStateOf(IntSize.Zero) }
    val density = LocalDensity.current
    val gamePanelWidth = if (game == null) 640.dp else with(density) { PortalGeometry.UI_WIDTH_PX.toDp() }
    val converter = LocalPhysicalLengthConverter.current
    val canvasWidthMeters = converter.dpToLength(with(density) { canvasSizePx.width.toDp() }, LengthUnit.Meters)
    val canvasHeightMeters = converter.dpToLength(with(density) { canvasSizePx.height.toDp() }, LengthUnit.Meters)
    val targetPortalW = min(canvasWidthMeters, canvasHeightMeters * 0.78f * PORTAL_WIDTH / PORTAL_HEIGHT) * 0.90f
    val scale = targetPortalW / PORTAL_WIDTH
    fun handleLayoutFailure(error: Exception) {
        Log.e("LayerPreview", "Layer attachment layout failed")
        if (!holder.disposed && !returnRequested) {
            returnMessage = "图层窗口布局失效，已安全返回游戏库。"
            requestReturn()
        }
    }
    LaunchedEffect(sceneReady, canvasSizePx, scale, editingLayers) {
        if (sceneReady && scale.isFinite() && scale > 0f && !holder.disposed && !returnRequested) try {
            // In the editor, the live stage occupies the left and the inspector the right.
            val stageScale = if (editingLayers) scale * .44f else scale
            val stageX = if (editingLayers) -targetPortalW * .28f else 0f
            holder.rootEntity?.components?.get<TransformComponent>()?.apply {
                setScaleVector(Vector3(stageScale))
                setPosition(Vector3(stageX, if (editingLayers) 0f else PORTAL_CENTER_Y * scale, 0f))
            }
            editorEntity?.let { editor ->
                if (editingLayers) editor.components.get<TransformComponent>()?.apply {
                    val widthMeters = converter.dpToLength(720.dp, LengthUnit.Meters)
                    if (widthMeters > 0f) setScaleVector(Vector3(targetPortalW * .54f / (stageScale * widthMeters)))
                    setPosition(Vector3((targetPortalW * .23f - stageX) / stageScale, 0f, .015f))
                }
                editor.enabled = editingLayers
            }
        } catch (error: CancellationException) { throw error }
        catch (error: Exception) { handleLayoutFailure(error) }
    }
    LaunchedEffect(sceneReady, inputSizePx) {
        if (sceneReady && inputSizePx.width > 0 && inputSizePx.height > 0 && !holder.disposed && !returnRequested) try {
            val actualW = converter.dpToLength(with(density) { inputSizePx.width.toDp() }, LengthUnit.Meters)
            val actualH = converter.dpToLength(with(density) { inputSizePx.height.toDp() }, LengthUnit.Meters)
            if (actualW > 0f && actualH > 0f) {
                holder.portalInputBaseScale = CORE_WIDTH / actualW
                holder.portalInputEntity?.components?.get<TransformComponent>()?.setScaleVector(
                    Vector3(holder.portalInputBaseScale * PortalGeometry.projectionScale(holder.portalInputZ))
                )
            }
        } catch (error: CancellationException) { throw error }
        catch (error: Exception) { handleLayoutFailure(error) }
    }
    // Flat CG/composited game frames can still advance dialogue; only actual
    // input guards (focus, presentation, menu, dwell, skip) decide permission.
    fun gazeAllowedNow(): Boolean = gameplayAllowedNow() && inputGate.state.allowsGaze(
        enabled = gazeSettings.enabled, live = liveRunning, hudBlocking = hudBlocking,
        nativeMenuRequested = nativeMenuRequested, hasBadge = badge.isNotEmpty(),
    )
    val gazeAllowed = gameplayAllowedNow() && inputState.allowsGaze(
        enabled = gazeSettings.enabled, live = liveRunning, hudBlocking = hudBlocking,
        nativeMenuRequested = nativeMenuRequested, hasBadge = badge.isNotEmpty(),
    )
    fun advanceDemo() {
        lineIndex = (lineIndex + 1) % GalgameScript.lines.size
        currentMood = GalgameScript.lines[lineIndex].mood
        currentExpression = GalgameScript.lines[lineIndex].expression
    }
    LaunchedEffect(badge) { if (badge.isNotEmpty()) { delay(1000); badge = "" } }
    Box(Modifier.fillMaxSize().onSizeChanged { canvasSizePx = it }) {
    SpatialView(
        modifier = Modifier.fillMaxSize(),
        attachments = {
            AttachmentPanel(id = ATTACHMENT_PORTAL_INPUT) {
                // Only the sharp 16:9 core accepts KRKR gaze/click input; ambient padding is visual only.
                Box(Modifier.width(gamePanelWidth).height(gamePanelWidth * (9f / 16f))
                    .onSizeChanged { inputSizePx = it }
                    .drawBehind {
                        holder.liveUi?.draw(this)
                        holder.liveMovie?.draw(this)
                    }) {
                    Box(Modifier.fillMaxSize().pointerInput(liveRunning) {
                        if (!liveRunning) return@pointerInput
                        var lastHoverMs = 0L
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                if (event.type == PointerEventType.Move || event.type == PointerEventType.Enter) {
                                    val change = event.changes.firstOrNull() ?: continue
                                    if (change.pressed || change.previousPressed) continue
                                    val now = android.os.SystemClock.elapsedRealtime()
                                    if (now - lastHoverMs < 33L) continue
                                    val w = size.width.toFloat()
                                    val h = size.height.toFloat()
                                    if (w <= 0f || h <= 0f || change.position.x < 0f || change.position.y < 0f || change.position.x >= w || change.position.y >= h) continue
                                    val nx = (change.position.x / w).coerceIn(0f, 1f)
                                    val ny = (change.position.y / h).coerceIn(0f, 1f)
                                    if (dispatchLive(eventUptimeMs = change.uptimeMillis) {
                                            KrkrNativeBridge.injectHoverSafe(nx, ny)
                                        }) lastHoverMs = now
                                }
                            }
                        }
                    }.pointerInput(liveRunning) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = true)
                            down.consume()
                            gazeController.cancel()
                            // awaitEachGesture drains the remaining pointer events
                            // even when the down began while input was blocked.
                            if (!syncInputGate()) return@awaitEachGesture
                            val gesture = inputGate.beginGesture(down.uptimeMillis) ?: return@awaitEachGesture
                            gazeController.available(false)
                            val origin = down.position
                            val tapLimit = size.width * (48f / 640f)
                            val swipeLimit = size.width * (72f / 640f)
                            var held = false
                            var moved = false
                            var last = origin
                            var released = false
                            val start = down.uptimeMillis
                            val job = uiScope.launch {
                                delay(450)
                                if (!moved && liveRunning && syncInputGate() && inputGate.startHold(gesture)) {
                                    held = true
                                    while (true) {
                                        delay(90)
                                        if (!syncInputGate() || !inputGate.isHolding(gesture)) break
                                        if (!dispatchLive(gesture = gesture) { KrkrNativeBridge.injectKeySafe(0x11) }) break
                                    }
                                }
                            }
                            try {
                                var elapsed = 0L
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    if (change.isConsumed || event.changes.any { it.id != down.id && it.pressed }) break
                                    if (!syncInputGate() || !inputGate.canDispatch(gesture = gesture)) break
                                    last = change.position
                                    elapsed = change.uptimeMillis - start
                                    if ((last-origin).getDistance() >= tapLimit) {
                                        moved = true
                                        job.cancel()
                                        inputGate.stopHold(gesture)
                                    }
                                    change.consume()
                                    if (!change.pressed) { released = true; break }
                                }
                                if (released && !held) {
                                    val dx = last.x-origin.x
                                    val dy = last.y-origin.y
                                    if (liveRunning && dx > swipeLimit && abs(dx)>abs(dy)*1.3f) {
                                        menuInput(gesture = gesture) {
                                            KrkrNativeBridge.injectRightClickSafe(.5f,.5f); badge = "右键菜单"
                                        }
                                    } else if (liveRunning && abs(dy)>swipeLimit && abs(dy)>abs(dx)*1.3f) {
                                        menuInput(gesture = gesture) {
                                            KrkrNativeBridge.injectWheelSafe(if (dy>0) 120 else -120,.5f,.5f); badge = if(dy>0) "回看历史" else "向前"
                                        }
                                    } else if (!moved && elapsed < 450) {
                                        if (liveRunning && size.width > 0 && size.height > 0) {
                                            val x = (origin.x / size.width).coerceIn(0f, 1f)
                                            val y = (origin.y / size.height).coerceIn(0f, 1f)
                                            clickLive(x, y, gesture)
                                        } else if (game == null && syncInputGate()) {
                                            inputGate.dispatch(gesture = gesture) { advanceDemo() }
                                        }
                                    }
                                }
                            } finally {
                                job.cancel()
                                // An obsolete token must not restore Ctrl or clear
                                // a new gesture's hold after the scene changes.
                                inputGate.finishGesture(gesture)
                            }
                        }
                    })
                    // Keep the demo's dialogue inside the sharp game core too. Unlike the
                    // settings capsule this text does not disappear when gaze moves away.
                    if (!liveRunning || status.isNotEmpty()) {
                        Box(
                            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color(0xB5121622))
                                .border(1.dp, Color(0x4DFFFFFF), RoundedCornerShape(12.dp))
                                .padding(horizontal = 14.dp, vertical = 10.dp)
                        ) {
                            Text(if (status.isNotEmpty()) status else currentLine.text,
                                color = Color.White, fontSize = 15.sp, maxLines = 2)
                        }
                    }
                }
            }
            // Both controls share one fixed-size attachment, outside the game core.
            // No separate gaze window, no material-driven opacity or animated hit geometry.
            AttachmentPanel(id = ATTACHMENT_HUD) {
                Box(Modifier.width(820.dp).height(70.dp)) {
                    if (editingLayers) return@Box
                    // Capture the epoch of this set of gameplay controls; a
                    // delayed onClick from an old rendered chip cannot act on
                    // a new scene, even before its Compose node is replaced.
                    val hudEpoch = inputState.epoch
                    PortalHud(
                        modifier = Modifier.align(Alignment.TopCenter),
                        live = liveRunning,
                        skipping = inputState.skipping,
                        gameplayInputAllowed = liveRunning && gameplayAllowedNow() && inputState.available,
                        gameplayInputEpoch = hudEpoch,
                        transientBadge = badge,
                        gazeSettings = gazeSettings,
                        onGazeSettings = { updated ->
                            gazeController.cancel()
                            gazeSettings = updated
                            if (!gazeStore.save(updated)) Log.w("GazeTurn", "Could not persist dwell settings")
                        },
                        onBlockingChanged = { blocking ->
                            hudBlocking = blocking
                            if (blocking) gazeController.available(false)
                        },
                        onReturn = { requestReturn() },
                        onOpenLayers = {
                            if (game != null && liveRunning && !holder.disposed && !returnRequested && draft == null) {
                                saveError = false
                                previewError = null
                                draft = savedProfile
                                syncInputGate()
                            }
                        },
                        onSkip = {
                            toggleSkip(!inputGate.state.skipToggle, hudEpoch)
                        },
                        onRightClick = {
                            menuInput(epoch = hudEpoch) {
                                KrkrNativeBridge.injectRightClickSafe(.5f, .5f); badge = "右键菜单"
                            }
                        },
                        onBacklog = {
                            menuInput(epoch = hudEpoch) {
                                KrkrNativeBridge.injectWheelSafe(120, .5f, .5f); badge = "回看历史"
                            }
                        },
                    )

                    if (gazeSettings.enabled && liveRunning && !returnRequested) {
                        GazeTurnTarget(
                            modifier = Modifier.align(Alignment.TopEnd).padding(top = 2.dp, end = 8.dp),
                            controller = gazeController,
                            settings = gazeSettings,
                            allowed = gazeAllowed,
                            allowedNow = { gazeAllowedNow() },
                            onAdvance = { if (gazeAllowedNow()) clickLive(.5f, .5f) },
                        )
                    }
                }
            }
            AttachmentPanel(id = ATTACHMENT_LAYER_EDITOR) {
                Box(Modifier.width(720.dp).height(400.dp)) {
                    val current = draft
                    if (current != null && game != null) {
                        LayerEditorPanel(
                            profile = current,
                            capabilities = layerCapabilities,
                            originalLayers = originalLayers,
                            onProfileChange = {
                                if (!savePending && draft != null && applyPreview(it)) {
                                    draft = it
                                    saveError = false
                                    true
                                } else false
                            },
                            onCancel = {
                                if (!savePending && applyPreview(savedProfile)) {
                                    draft = null
                                    saveError = false
                                    syncInputGate()
                                }
                            },
                            onDone = {
                                val selected = draft
                                if (!savePending && previewError == null && selected != null && applyPreview(selected)) {
                                    savePending = true
                                    uiScope.launch {
                                        try {
                                            val stored = withContext(Dispatchers.IO) {
                                                runCatching { layerStore.save(game.id, selected) }.getOrDefault(false)
                                            }
                                            if (stored) {
                                                savedProfile = selected
                                                draft = null
                                                syncInputGate()
                                            } else saveError = true
                                        } finally {
                                            savePending = false
                                        }
                                    }
                                }
                            },
                            previewError = previewError ?: if (saveError) "未能保存，请重试" else null,
                            doneEnabled = !savePending && previewError == null,
                        )
                    }
                }
            }
        },
        initial = { content, attachments ->
            val root = Entity().apply {
                setName("GalgamePortalRoot")
                components.set(
                    TransformComponent().apply {
                        setPosition(Vector3.ZERO)
                    }
                )
            }
            content.addEntity(root)
            holder.rootEntity = root
            attachments.entity(ATTACHMENT_LAYER_EDITOR)?.let { editor ->
                root.addChild(editor)
                editor.enabled = false
                editorEntity = editor
            }

            attachments.entity(ATTACHMENT_PORTAL_INPUT)?.let { input ->
                root.addChild(input)
                input.components.set(SortAsUIElementComponent(distanceBias = .035f))
                holder.portalInputEntity = input
                input.components.get<TransformComponent>()?.apply {
                    setPosition(Vector3(0f, 0f, holder.portalInputZ))
                    val inputW = converter.dpToLength(gamePanelWidth, LengthUnit.Meters)
                    if (inputW > 0f) {
                        holder.portalInputBaseScale = CORE_WIDTH / inputW
                        setScaleVector(Vector3(holder.portalInputBaseScale * PortalGeometry.projectionScale(holder.portalInputZ)))
                    }
                }
            }

            attachments.entity(ATTACHMENT_HUD)?.let { hud ->
                root.addChild(hud)
                hud.components.get<TransformComponent>()?.apply {
                    setPosition(Vector3(0f, PORTAL_HEIGHT * .5f + .062f, .055f))
                    val panelWidthMeters = converter.dpToLength(820.dp, LengthUnit.Meters)
                    if (panelWidthMeters > 0f) setScaleVector(Vector3(1.12f / panelWidthMeters))
                }
            }

            // Imported games stay blank until the first coherent native snapshot.
            if (game == null) {
                EdgeOutpaintBlur().use { outpaint ->
                    holder.bgSunsetTex = loadPaddedAsset(context, SceneMood.SUNSET.assetPath, outpaint, holder)
                    holder.bgTwilightTex = loadPaddedAsset(context, SceneMood.TWILIGHT.assetPath, outpaint, holder)
                }
                holder.charSmileTex = TextureResource.load(CharExpression.SMILE.assetPath).apply { toGlobal() }
                holder.charBlushTex = TextureResource.load(CharExpression.BLUSH.assetPath).apply { toGlobal() }
            }

            // 2. Flat geometry is immediately visible while real AI inference runs.
            val bgMeshFlat = DepthMeshFactory.createFlatBackgroundWithBleed(
                BG_WIDTH, BG_HEIGHT, bleed = .025f, name = "classroom_flat"
            ).apply { toGlobal() }
            val charMeshFlat = DepthMeshFactory.createFlatQuad(CHAR_WIDTH, CHAR_HEIGHT, "heroine_flat").apply { toGlobal() }
            holder.bgMeshFlat = bgMeshFlat
            holder.charMeshFlat = charMeshFlat
            holder.liveCharMeshFlat = DepthMeshFactory.createFlatQuad(
                PORTAL_WIDTH, PORTAL_HEIGHT, "krkr_character_overscan"
            ).apply { toGlobal() }

            // 3. Create PortalWorld (content inside is ONLY visible through the portal window!)
            val portalWorld = Entity().apply {
                setName("GalgamePortalWorld")
                components.set(TransformComponent())
                components.set(PortalWorldComponent())
            }
            root.addChild(portalWorld)
            holder.portalWorld = portalWorld

            // 4. Create the Portal opening surface at local Z = 0
            val portalEntity = Entity().apply {
                setName("GalgamePortalSurface")
                val portalMesh = MeshResource.createPlane(
                    width = PORTAL_WIDTH,
                    height = PORTAL_HEIGHT,
                    cornerRadius = PORTAL_CORNER_RADIUS,
                )
                components.set(ModelComponent(portalMesh, PortalMaterial()))
                components.set(
                    PortalComponent(
                        targetEntity = portalWorld,
                        enable = true,
                        doubleSide = false,
                        allowClipping = true,
                        allowEntityCrossing = false,
                    )
                )
                components.set(TransformComponent())
            }
            root.addChild(portalEntity)
            holder.portalEntity = portalEntity

            // 5. Build sleek 3D wooden/champagne window frame + windowsill around the portal opening


            // 6. Layer 1 inside PortalWorld: Classroom Background (AI depth once ready)
            val bgMat = UnlitMaterial.create(BlendingMode.OPAQUE).apply {
                holder.bgSunsetTex?.let { setBaseColorTexture(it) }
                setApplyToneMapping(false)
                setCullingMode(MaterialCullingMode.NONE)
            }
            holder.bgMaterial = bgMat

            val bgEntity = ModelEntity(bgMeshFlat, bgMat).apply {
                setName("ClassroomBackground")
                enabled = game == null
                components.get<TransformComponent>()?.setPosition(Vector3(0f, BG_BASE_Y, profile.bgZCm / 100f))
            }
            portalWorld.addChild(bgEntity)
            holder.bgEntity = bgEntity

            // 7. Layer 2 inside PortalWorld: 3D Floating Sakura Petals in mid-space
            if (game == null) {
                val sakuraTex = TextureResource.load("galgame/sakura_petal.png").apply { toGlobal() }
                holder.petalTexture = sakuraTex
                val petalMesh = DepthMeshFactory.createFlatQuad(0.036f, 0.036f, "sakura_petal").apply { toGlobal() }
                holder.petalMesh = petalMesh
                val petalMat = UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {
                    setBaseColorTexture(sakuraTex)
                    setApplyToneMapping(false)
                    setCullingMode(MaterialCullingMode.NONE)
                    setDepthWrite(false)
                    setOpacity(0.92f)
                }
                for (i in 0 until 16) {
                    val px = -0.78f + (i % 8) * 0.22f + ((i * 37) % 10) * 0.01f
                    val py = -0.55f + (i / 8) * 0.65f + ((i * 19) % 10) * 0.04f
                    val pz = -0.42f - (i % 5) * 0.18f
                    val scale = 0.75f + (i % 4) * 0.22f
                    val pEntity = ModelEntity(petalMesh, petalMat).apply {
                        setName("SakuraPetal_$i")
                        components.get<TransformComponent>()?.apply {
                            setPosition(Vector3(px, py, pz))
                            setScaleVector(Vector3(scale))
                        }
                    }
                    portalWorld.addChild(pEntity)
                    holder.sakuraParticles.add(
                        SakuraParticle(
                            entity = pEntity,
                            baseX = px,
                            baseY = py,
                            baseZ = pz,
                            speedY = 0.09f + (i % 4) * 0.025f,
                            swayAmp = 0.045f + (i % 3) * 0.02f,
                            phase = i * 0.85f,
                            spinSpeed = 1.1f + (i % 3) * 0.4f,
                        )
                    )
                }
            }

            // 8. Layer 3 inside PortalWorld: Heroine Flat Cutout Sprite (with PortalCrossableComponent for Pop-out!)
            val charMat = UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {
                holder.charSmileTex?.let { setBaseColorTexture(it) }
                setApplyToneMapping(false)
                setCullingMode(MaterialCullingMode.NONE)
                setDepthTest(true)
                setDepthWrite(false)
                setOpacity(1.0f)
            }
            holder.charMaterial = charMat

            val charEntity = ModelEntity(charMeshFlat, charMat).apply {
                setName("HeroineSprite")
                enabled = game == null
                components.get<TransformComponent>()?.setPosition(Vector3(0f, CHAR_BASE_Y, profile.charZCm / 100f))
                components.set(PortalCrossableComponent())
            }
            portalWorld.addChild(charEntity)
            holder.charEntity = charEntity

            sceneReady = true
        },
    )
    }
}

private fun loadPaddedAsset(context: Context, path: String, outpaint: EdgeOutpaintBlur, holder: PortalSceneHolder): TextureResource {
    val source = checkNotNull(context.assets.open(path).use { BitmapFactory.decodeStream(it) })
    val core = Bitmap.createScaledBitmap(source, PortalGeometry.CORE_WIDTH_PX, PortalGeometry.CORE_HEIGHT_PX, true)
    val padded = Bitmap.createBitmap(PortalGeometry.OUTER_WIDTH_PX, PortalGeometry.OUTER_HEIGHT_PX, Bitmap.Config.ARGB_8888)
    try {
        outpaint.render(core, padded)
        return checkNotNull(holder.createLiveTexture(padded))
    } finally {
        padded.recycle()
        if (core !== source) core.recycle()
        source.recycle()
    }
}

