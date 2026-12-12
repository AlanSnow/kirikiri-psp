package com.galgame.portalvr.content

/** Legacy one-tap presets. All world-space positions are relative to the aperture. */
enum class DepthLevel(val level: Int, val bgZ: Float, val charZ: Float, val bgRelief: Float, val charScale: Float, val allowCrossing: Boolean) {
    L0(0, -.015f, -.008f, 0f, 1f, false),
    L1(1, -.22f, -.05f, .14f, .99f, false),
    L2(2, -.44f, -.10f, .28f, .98f, false),
    L3(3, -.70f, -.15f, .44f, .97f, false),
    L4(4, -.96f, .025f, .60f, .95f, true)
}

enum class LayerKind { BACKGROUND, CHARACTER, UI }

/** A node in the game's own layer tree, in the native tree's original order. */
data class OriginalGameLayer(val id: String, val name: String, val depth: Int, val editable: Boolean)

/** Scale relative to the original layer, and horizontal offset as a fraction of stage width. */
data class OriginalLayerTransform(val scale: Float = 1f, val offsetX: Float = 0f) {
    fun normalized(): OriginalLayerTransform {
        val boundedScale = (if (scale.isFinite()) scale else 1f).coerceIn(SCALE_RANGE)
        val boundedOffset = (if (offsetX.isFinite() && offsetX != 0f) offsetX else 0f).coerceIn(OFFSET_X_RANGE)
        return if (boundedScale == scale && boundedOffset.toBits() == offsetX.toBits()) this
            else OriginalLayerTransform(boundedScale, boundedOffset)
    }

    companion object {
        val SCALE_RANGE = .5f..2f
        val OFFSET_X_RANGE = -1f..1f
        val DEFAULT = OriginalLayerTransform()
    }
}

/** FLAT means the native scene does not guarantee independent BG/CHAR/UI depth. */
enum class LayerMode { PENDING, SEPARATED, FLAT }

data class LayerCapabilities(
    val mode: LayerMode,
    val reliefAvailable: Boolean = false,
    val charReliefAvailable: Boolean = false,
) {
    val canEditBackgroundDepth: Boolean get() = mode != LayerMode.PENDING
    // Keep the requested strength editable while inference is pending or unavailable.
    val canEditRelief: Boolean get() = mode == LayerMode.SEPARATED
    val canEditCharRelief: Boolean get() = mode == LayerMode.SEPARATED
    val canEditCharacter: Boolean get() = mode == LayerMode.SEPARATED
    val canEditUi: Boolean get() = mode == LayerMode.SEPARATED

    companion object {
        val PENDING = LayerCapabilities(LayerMode.PENDING)
        val FLAT = LayerCapabilities(LayerMode.FLAT)
        val DEMO = LayerCapabilities(LayerMode.SEPARATED)
    }
}

/** Requested per-game geometry, in centimeters. 0 is the portal; +Z faces the viewer.
 *  [bgReliefCm] is the maximum forward displacement of the normalized AI mesh, not
 *  an arbitrary intensity percentage. A null [preset] identifies a custom profile.
 */
data class LayerProfile(
    val bgZCm: Float,
    val bgReliefCm: Float,
    val charZCm: Float,
    val uiZCm: Float,
    val preset: DepthLevel? = null,
    /** Optional shallow composition override; never modifies separated layer geometry. */
    val flatBgZCm: Float? = null,
    val bgModelEnabled: Boolean = true,
    val charModelEnabled: Boolean = false,
    /** Forward displacement from the character plane; the UI always stays in front. */
    val charReliefCm: Float = DEFAULT_CHAR_RELIEF_CM,
    /** Sparse overrides; absence means the native layer's unmodified transform. */
    val originalTransforms: Map<String, OriginalLayerTransform> = emptyMap(),
) {
    // Keep the legacy background-only contract for pipeline callers.
    val wantsRelief: Boolean get() = bgModelEnabled && constrainGroup(this).bgReliefCm > 0f
    val wantsCharRelief: Boolean get() = charModelEnabled && constrainGroup(this).charReliefCm > 0f

    /** The editor edits the requested geometry; unavailable layers are never lost. */
    fun customized(
        bgZCm: Float = this.bgZCm,
        bgReliefCm: Float = this.bgReliefCm,
        charZCm: Float = this.charZCm,
        uiZCm: Float = this.uiZCm,
        flatBgZCm: Float? = this.flatBgZCm,
        bgModelEnabled: Boolean = this.bgModelEnabled,
        charModelEnabled: Boolean = this.charModelEnabled,
        charReliefCm: Float = this.charReliefCm,
    ): LayerProfile = LayerProfile(
        bgZCm, bgReliefCm, charZCm, uiZCm, flatBgZCm = flatBgZCm,
        bgModelEnabled = bgModelEnabled, charModelEnabled = charModelEnabled, charReliefCm = charReliefCm,
        originalTransforms = originalTransforms,
    ).normalized()

    fun originalTransform(id: String): OriginalLayerTransform =
        originalTransforms[id]?.normalized() ?: OriginalLayerTransform.DEFAULT

    /** Original-layer edits are orthogonal to the requested group geometry, including its preset. */
    fun withOriginalTransform(id: String, transform: OriginalLayerTransform): LayerProfile {
        val normalized = transform.normalized()
        val overrides = if (normalized == OriginalLayerTransform.DEFAULT)
            originalTransforms - id else originalTransforms + (id to normalized)
        return copy(originalTransforms = overrides).normalized()
    }

    /** The depth preset changes only the group geometry, not the game's own layer transforms. */
    fun withPreset(level: DepthLevel): LayerProfile =
        fromPreset(level).copy(originalTransforms = originalTransforms).normalized()

    fun normalized(): LayerProfile {
        val clamped = constrainGroup(this)
        val transforms = normalizeTransforms(clamped.originalTransforms)
        val matchingPreset = preset?.takeIf {
            clamped.copy(preset = null, originalTransforms = emptyMap()) == fromPreset(it).copy(preset = null)
        }
        return if (transforms === clamped.originalTransforms && matchingPreset == clamped.preset) clamped
            else clamped.copy(preset = matchingPreset, originalTransforms = transforms)
    }

    /** Resolve only what's actually supported for the committed scene. A title, event CG,
     *  or compositor fallback must not inherit deep character/UI offsets from gameplay.
     *  Native layers still retain their original compositor ownership and sort order.
     */
    fun resolve(capabilities: LayerCapabilities): ResolvedLayerProfile {
        // Rendering resolves only the group geometry; sparse native-layer overrides
        // are independently normalized when edited or decoded, never scanned per frame.
        val requested = constrainGroup(this)
        val separated = capabilities.mode == LayerMode.SEPARATED
        val bg = if (separated) requested.bgZCm else requested.flatBgZCm ?: requested.bgZCm.coerceIn(FLAT_BG_Z_RANGE)
        val relief = if (separated && capabilities.reliefAvailable && requested.bgModelEnabled) requested.bgReliefCm else 0f
        val character = if (separated) requested.charZCm else bg + LAYER_GAP_CM
        val charRelief = if (separated && capabilities.charReliefAvailable && requested.charModelEnabled) requested.charReliefCm else 0f
        val ui = if (separated) requested.uiZCm else maxOf(UI_Z_RANGE.start, character + LAYER_GAP_CM)
        // Maintain the legacy 3D overscan for deep BGs, even during a temporary mesh
        // fallback. In shallow flat CG mode use exact projection (no extra zoom).
        val overscan = if (separated && ((requested.bgModelEnabled && requested.bgReliefCm > 0f) ||
                bg < FLAT_BG_Z_RANGE.start)) 1.18f else 1f
        return ResolvedLayerProfile(bg, relief, character, ui, overscan, charRelief)
    }

    companion object {
        val BG_Z_RANGE = -100f..-1.5f
        val BG_RELIEF_RANGE = 0f..60f
        val CHAR_Z_RANGE = -60f..8f
        val CHAR_RELIEF_RANGE = 0f..20f
        val UI_Z_RANGE = .8f..15f
        val FLAT_BG_Z_RANGE = -5.5f..-1.5f
        const val LAYER_GAP_CM = 1.2f
        const val DEFAULT_CHAR_RELIEF_CM = 2f

        val DEFAULT: LayerProfile get() = fromPreset(DepthLevel.L2)

        fun fromPreset(level: DepthLevel): LayerProfile {
            val spatial = level != DepthLevel.L0
            val character = level.charZ * 100f
            val relief = if (spatial) DEFAULT_CHAR_RELIEF_CM else 0f
            return constrainGroup(LayerProfile(
                bgZCm = level.bgZ * 100f,
                bgReliefCm = level.bgRelief * 100f,
                charZCm = character,
                uiZCm = maxOf(UI_Z_RANGE.start, character + relief + LAYER_GAP_CM),
                preset = level,
                bgModelEnabled = spatial,
                charReliefCm = relief,
            ))
        }

        private fun bounded(value: Float, range: ClosedFloatingPointRange<Float>, fallback: Float): Float =
            (if (value.isFinite()) value else fallback).coerceIn(range)

        private fun normalizeTransforms(overrides: Map<String, OriginalLayerTransform>): Map<String, OriginalLayerTransform> {
            if (overrides.isEmpty()) return overrides
            var changed: MutableMap<String, OriginalLayerTransform>? = null
            for ((id, transform) in overrides) {
                val normalized = transform.normalized()
                if (normalized != OriginalLayerTransform.DEFAULT && transform === normalized) continue
                val target = changed ?: overrides.toMutableMap().also { changed = it }
                if (normalized == OriginalLayerTransform.DEFAULT) target.remove(id)
                else target[id] = normalized
            }
            return changed ?: overrides
        }

        private fun constrainGroup(profile: LayerProfile): LayerProfile {
            val bg = bounded(profile.bgZCm, BG_Z_RANGE, -44f)
            val character = maxOf(bounded(profile.charZCm, CHAR_Z_RANGE, -10f), bg + LAYER_GAP_CM)
            // Preserve the requested character plane; stop raising relief once its nearest
            // possible vertex would violate the gap. This also keeps BG behind the portal.
            val maxRelief = minOf(-bg - LAYER_GAP_CM, character - bg - LAYER_GAP_CM).coerceAtLeast(0f)
            val relief = bounded(profile.bgReliefCm, BG_RELIEF_RANGE, 28f).coerceAtMost(maxRelief)
            val ui = maxOf(bounded(profile.uiZCm, UI_Z_RANGE, .8f), character + LAYER_GAP_CM)
            // Treat the nearest vertex (not the base character plane) as the foreground
            // boundary. Never raise UI/input distance on account of relief strength.
            val maxCharRelief = (minOf(ui - LAYER_GAP_CM, CHAR_Z_RANGE.endInclusive) - character).coerceAtLeast(0f)
            val charRelief = bounded(profile.charReliefCm, CHAR_RELIEF_RANGE, DEFAULT_CHAR_RELIEF_CM).coerceAtMost(maxCharRelief)
            val flat = profile.flatBgZCm?.takeIf { it.isFinite() }?.coerceIn(FLAT_BG_Z_RANGE)
            if (bg == profile.bgZCm && relief == profile.bgReliefCm && character == profile.charZCm &&
                ui == profile.uiZCm && flat == profile.flatBgZCm && charRelief == profile.charReliefCm) return profile
            return profile.copy(bgZCm = bg, bgReliefCm = relief, charZCm = character,
                uiZCm = ui, flatBgZCm = flat, charReliefCm = charRelief)
        }
    }
}

/** Effective geometry for the renderer. Meter aliases avoid units mixing in ECS calls. */
@ConsistentCopyVisibility
data class ResolvedLayerProfile internal constructor(
    val bgZCm: Float,
    val bgReliefCm: Float,
    val charZCm: Float,
    val uiZCm: Float,
    private val bgOverscan: Float,
    val charReliefCm: Float,
) {
    val bgZ: Float get() = bgZCm / 100f
    val bgRelief: Float get() = bgReliefCm / 100f
    val charZ: Float get() = charZCm / 100f
    val charRelief: Float get() = charReliefCm / 100f
    val uiZ: Float get() = uiZCm / 100f
    // The same spatial attachment displays the native UI and receives its input.
    val inputZCm: Float get() = uiZCm
    val inputZ: Float get() = uiZ
    val bgScale: Float get() = PortalGeometry.projectionScale(bgZ) * bgOverscan
    val charScale: Float get() = PortalGeometry.projectionScale(charZ)
    val uiScale: Float get() = PortalGeometry.projectionScale(uiZ)
    val inputScale: Float get() = PortalGeometry.projectionScale(inputZ)
    val allowCrossing: Boolean get() = charZCm + charReliefCm > 0f
    val crossing: Boolean get() = allowCrossing
}
