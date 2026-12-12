package com.galgame.portalvr.content

import android.content.Context
import java.util.Base64

/** Only saved/apply-confirmed profiles reach disk. ID is LibraryGame.id (not path/title),
 * so rename/relink and temporary unavailability never erase the user's layer tuning. */
class LayerProfileStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("layer_profiles", Context.MODE_PRIVATE)

    fun load(gameId: String): LayerProfile = runCatching {
        LayerProfileCodec.decode(prefs.getString(key(gameId), null))
    }.getOrDefault(LayerProfile.DEFAULT)

    fun save(gameId: String, profile: LayerProfile): Boolean = prefs.edit()
        .putString(key(gameId), LayerProfileCodec.encode(profile)).commit()

    fun clear(gameId: String): Boolean = prefs.edit().remove(key(gameId)).commit()

    private fun key(gameId: String): String {
        require(gameId.isNotBlank()) { "Layer profile requires a stable library game ID" }
        return "game:$gameId"
    }
}

/** Small versioned disk format. Keeping the codec independent of Android allows local tests. */
internal object LayerProfileCodec {
    // URL-safe Base64 keeps IDs opaque and lossless (including tree-path punctuation and
    // Chinese/Japanese names) without colliding with the v1–4 field delimiters.
    private val encoder = Base64.getUrlEncoder().withoutPadding()
    private val decoder = Base64.getUrlDecoder()

    private fun encodeTransforms(transforms: Map<String, OriginalLayerTransform>): String =
        transforms.toSortedMap().entries.joinToString(";") { (id, transform) ->
            "${encoder.encodeToString(id.toByteArray(Charsets.UTF_8))},${transform.scale},${transform.offsetX}"
        }

    private fun decodeTransforms(value: String): Map<String, OriginalLayerTransform> = buildMap {
        if (value.isNotEmpty()) for (entry in value.split(';')) {
            val fields = entry.split(',')
            if (fields.size != 3) continue
            val id = runCatching { decoder.decode(fields[0]).toString(Charsets.UTF_8) }.getOrNull() ?: continue
            val scale = fields[1].toFloatOrNull()?.takeIf(Float::isFinite) ?: continue
            val offsetX = fields[2].toFloatOrNull()?.takeIf(Float::isFinite) ?: continue
            put(id, OriginalLayerTransform(scale, offsetX))
        }
    }

    fun encode(profile: LayerProfile): String = profile.normalized().let {
        listOf(
            "5", it.preset?.name ?: "custom", it.bgZCm, it.bgReliefCm, it.charZCm, it.uiZCm,
            it.flatBgZCm ?: "auto", it.bgModelEnabled, it.charModelEnabled, it.charReliefCm,
            encodeTransforms(it.originalTransforms),
        ).joinToString("|")
    }

    fun decode(value: String?): LayerProfile {
        val parts = value?.split('|') ?: return LayerProfile.DEFAULT
        val version = parts[0]
        val hasOriginalTransforms = version == "5"
        val hasModelSettings = version == "3" || version == "4" || hasOriginalTransforms
        if (!(parts.size == 6 && version == "1" ||
                parts.size == 7 && version == "2" ||
                parts.size == 10 && hasModelSettings && !hasOriginalTransforms ||
                parts.size == 11 && hasOriginalTransforms)) return LayerProfile.DEFAULT
        val preset = if (parts[1] == "custom") null else
            DepthLevel.entries.firstOrNull { it.name == parts[1] } ?: return LayerProfile.DEFAULT
        val numbers = parts.subList(2, 6).map { it.toFloatOrNull()?.takeIf(Float::isFinite) ?: return LayerProfile.DEFAULT }
        val flat = parts.getOrNull(6)?.takeUnless { it == "auto" }?.let {
            it.toFloatOrNull()?.takeIf(Float::isFinite) ?: return LayerProfile.DEFAULT
        }
        val bgModel = if (hasModelSettings) parts[7].toBooleanStrictOrNull() ?: return LayerProfile.DEFAULT
            else preset != DepthLevel.L0
        val charModel = if (hasModelSettings) parts[8].toBooleanStrictOrNull() ?: return LayerProfile.DEFAULT
            else false
        val charRelief = if (hasModelSettings) parts[9].toFloatOrNull()?.takeIf(Float::isFinite) ?: return LayerProfile.DEFAULT
            else LayerProfile.DEFAULT_CHAR_RELIEF_CM
        val originalTransforms = if (hasOriginalTransforms) decodeTransforms(parts[10]) else emptyMap()
        // Named presets follow the current defaults. Explicit changes have no preset name.
        if (preset != null && flat == null)
            return LayerProfile.fromPreset(preset).copy(originalTransforms = originalTransforms).normalized()
        return LayerProfile(
            numbers[0], numbers[1], numbers[2], numbers[3], preset, flat,
            bgModelEnabled = bgModel, charModelEnabled = charModel, charReliefCm = charRelief,
            originalTransforms = originalTransforms,
        ).normalized()
    }
}
