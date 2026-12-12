package com.galgame.portalvr.content

import android.util.Log
import com.galgame.portalvr.krkr.KrkrNativeBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import org.json.JSONArray
import org.json.JSONException

/** Only poll the native tree while its inspector is open. Animated frames usually share a tree. */
internal fun originalLayerTree(): Flow<List<OriginalGameLayer>> = flow {
    var previous: String? = null
    while (true) {
        val snapshot = KrkrNativeBridge.getOriginalLayersSafe()
        if (snapshot != previous) {
            previous = snapshot
            val rows = try {
                val array = JSONArray(snapshot.ifBlank { "[]" })
                List(array.length()) { index ->
                    val row = array.getJSONObject(index)
                    OriginalGameLayer(
                        id = row.getString("id"), name = row.getString("name"),
                        depth = row.getInt("depth"), editable = row.getBoolean("editable"),
                    )
                }
            } catch (error: JSONException) {
                Log.w("LayerPreview", "Could not read the KRKR layer tree")
                emptyList()
            }
            emit(rows)
        }
        delay(350)
    }
}.flowOn(Dispatchers.Default)

internal fun applyOriginalLayerTransforms(transforms: Map<String, OriginalLayerTransform>) {
    val entries = transforms.entries.toList()
    check(KrkrNativeBridge.setOriginalLayerTransformsSafe(
        Array(entries.size) { entries[it].key },
        FloatArray(entries.size) { entries[it].value.scale },
        FloatArray(entries.size) { entries[it].value.offsetX },
    )) { "KRKR could not apply original layer transforms" }
}
