package com.galgame.portalvr.content

import kotlinx.coroutines.CancellationException

/** The draft is only editable/persistable after its complete renderer update succeeds. */
internal sealed interface LayerPreviewResult {
    data object Applied : LayerPreviewResult
    data class Restored(val error: Exception) : LayerPreviewResult
    data class Unrecoverable(val error: Exception, val restoreError: Exception) : LayerPreviewResult
}

/** SDK setters can throw after changing some components. Reapply the last accepted
 * profile, rather than merely reverting Compose state and leaving a mixed scene.
 * Both calls must run synchronously on the presentation thread. */
internal fun previewLayerProfile(
    previous: LayerProfile,
    requested: LayerProfile,
    apply: (profile: LayerProfile, restoring: Boolean) -> Unit,
): LayerPreviewResult = try {
    apply(requested, false)
    LayerPreviewResult.Applied
} catch (error: CancellationException) {
    throw error
} catch (error: Exception) {
    try {
        // The restore is never eligible for a cached/no-op application.
        apply(previous, true)
        LayerPreviewResult.Restored(error)
    } catch (restore: CancellationException) {
        throw restore
    } catch (restore: Exception) {
        LayerPreviewResult.Unrecoverable(error, restore)
    }
}
