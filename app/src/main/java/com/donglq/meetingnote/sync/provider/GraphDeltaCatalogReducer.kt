package com.donglq.meetingnote.sync.provider

/**
 * Applies one already-decoded Graph Delta page to an in-memory catalog.
 *
 * This is deliberately a pure catalog transformation: checkpoint persistence,
 * page fetching, and expired-link recovery remain owned by GraphDeltaCatalogStore.
 */
internal object GraphDeltaCatalogReducer {
    fun applyPage(
        catalog: MutableMap<String, RemoteObject>,
        page: GraphDeltaPage
    ) {
        // Deleted facets are keyed by Graph driveItem ID and may omit filenames.
        if (page.deletedItemIds.isNotEmpty()) {
            val deleted = page.deletedItemIds.toSet()
            val iterator = catalog.iterator()
            while (iterator.hasNext()) {
                if (iterator.next().value.graphItemId in deleted) iterator.remove()
            }
        }

        // Replace by opaque object ID, or by stable Graph item ID when an object
        // was renamed/replaced while retaining the same driveItem identity.
        page.upserts.forEach { item ->
            val iterator = catalog.iterator()
            while (iterator.hasNext()) {
                val old = iterator.next().value
                if (old.objectId == item.objectId ||
                    (item.graphItemId != null && old.graphItemId == item.graphItemId)
                ) iterator.remove()
            }
            catalog[item.objectId] = item
        }
    }
}
