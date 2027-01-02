package com.donglq.meetingnote.sync.provider

import org.json.JSONArray
import org.json.JSONObject

/** Versioned JSON codec for the app-private, per-drive/per-folder Delta snapshot. */
internal object GraphDeltaCatalogStateCodec {
    private const val STATE_VERSION = 1

    fun decode(json: String, expectedScope: String): GraphDeltaCatalogState? = runCatching {
        val root = JSONObject(json)
        if (root.optInt("version") != STATE_VERSION || root.optString("scope") != expectedScope) {
            return@runCatching null
        }
        val deltaLink = root.optString("deltaLink").takeIf { it.isNotBlank() && it != "null" }
            ?: return@runCatching null
        val array = root.optJSONArray("objects") ?: JSONArray()
        val objects = buildList {
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val objectId = item.optString("objectId")
                if (objectId.isBlank()) continue
                add(
                    RemoteObject(
                        objectId = objectId,
                        revision = item.optString("revision").takeIf { it.isNotBlank() && it != "null" },
                        sizeBytes = item.optLong("sizeBytes"),
                        modifiedAtEpochMillis = if (item.isNull("modifiedAt")) null else item.optLong("modifiedAt"),
                        graphItemId = item.optString("graphItemId").takeIf { it.isNotBlank() && it != "null" }
                    )
                )
            }
        }
        GraphDeltaCatalogState(deltaLink, objects)
    }.getOrNull()

    fun encode(
        scope: String,
        deltaLink: String,
        objects: Collection<RemoteObject>
    ): String = JSONObject()
        .put("version", STATE_VERSION)
        .put("scope", scope)
        .put("deltaLink", deltaLink)
        .put("objects", JSONArray().apply {
            objects.sortedBy { it.objectId }.forEach { item ->
                put(
                    JSONObject()
                        .put("objectId", item.objectId)
                        .put("revision", item.revision ?: JSONObject.NULL)
                        .put("sizeBytes", item.sizeBytes)
                        .put("modifiedAt", item.modifiedAtEpochMillis ?: JSONObject.NULL)
                        .put("graphItemId", item.graphItemId ?: JSONObject.NULL)
                )
            }
        })
        .toString()
}

internal data class GraphDeltaCatalogState(
    val deltaLink: String,
    val objects: List<RemoteObject>
)
