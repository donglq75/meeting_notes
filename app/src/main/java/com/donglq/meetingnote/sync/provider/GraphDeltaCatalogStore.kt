package com.donglq.meetingnote.sync.provider

import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Durable per-OneDrive-drive/per-Vault-folder Graph Delta catalog.
 *
 * The opaque deltaLink and encrypted-object metadata are stored app-privately.
 * A checkpoint is committed only after every page has been fetched and applied.
 * No meeting plaintext, access token, or Vault key is stored here.
 */
internal class GraphDeltaCatalogStore(private val filesDir: File) {

    // Several parallel manifest workers can discover stale objects at once.
    // Serialize catalog read-modify-write so they never share the same .tmp file.
    private val mutationMutex = Mutex()

    suspend fun refresh(provider: OneDriveGraphStorageProvider): List<RemoteObject> {
        val scope = provider.deltaScope()
        val stateFile = stateFile(scope)
        val previous = readState(stateFile, scope)
        val catalog = linkedMapOf<String, RemoteObject>()
        var checkpoint: String? = previous?.deltaLink

        if (previous != null) {
            previous.objects.forEach { catalog[it.objectId] = it }
            try {
                val finalLink = consumePages(provider, checkpoint, catalog)
                writeState(stateFile, scope, finalLink, catalog.values)
                return catalog.values.sortedBy { it.objectId }
            } catch (_: GraphDeltaLinkExpiredException) {
                // Discard the old in-memory snapshot and rebuild from a fresh
                // initial Delta enumeration. Never expose a partially applied state.
                catalog.clear()
                checkpoint = null
            }
        }

        val finalLink = consumePages(provider, checkpoint, catalog)
        writeState(stateFile, scope, finalLink, catalog.values)
        return catalog.values.sortedBy { it.objectId }
    }

    /**
     * Removes a catalog entry only after Graph has independently confirmed HTTP 404
     * for that exact object ID. This repairs stale legacy Delta snapshots without
     * treating a missing object as a user deletion or touching local tombstones.
     */
    suspend fun removeConfirmedMissingObject(
        provider: OneDriveGraphStorageProvider,
        objectId: String
    ): Boolean {
        require(objectId.matches(Regex("[A-Za-z0-9_-]{16,128}"))) {
            "Object ID phải là mã opaque an toàn."
        }
        return mutationMutex.withLock {
            val scope = provider.deltaScope()
            val file = stateFile(scope)
            val state = readState(file, scope) ?: return@withLock false
            val remaining = state.objects.filterNot { it.objectId == objectId }
            if (remaining.size == state.objects.size) return@withLock false
            writeState(file, scope, state.deltaLink, remaining)
            true
        }
    }

    private suspend fun consumePages(
        provider: OneDriveGraphStorageProvider,
        startingLink: String?,
        catalog: MutableMap<String, RemoteObject>
    ): String {
        var link = startingLink
        while (true) {
            val page = provider.listDeltaPage(link)
            GraphDeltaCatalogReducer.applyPage(catalog, page)
            if (page.nextLink != null) {
                link = page.nextLink
                continue
            }
            return page.deltaLink
                ?: error("Graph Delta kết thúc mà không trả deltaLink; không lưu checkpoint.")
        }
    }

    private fun stateFile(scope: String): File {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(scope.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        val directory = File(filesDir, "onedrive_delta").apply {
            if (!exists() && !mkdirs()) error("Không tạo được vùng lưu checkpoint OneDrive.")
        }
        return File(directory, "catalog_$digest.json")
    }

    private fun readState(file: File, expectedScope: String): GraphDeltaCatalogState? {
        return runCatching {
            if (!file.isFile) return@runCatching null
            GraphDeltaCatalogStateCodec.decode(file.readText(Charsets.UTF_8), expectedScope)
        }.getOrNull()
    }

    private fun writeState(
        file: File,
        scope: String,
        deltaLink: String,
        objects: Collection<RemoteObject>
    ) {
        val encoded = GraphDeltaCatalogStateCodec.encode(scope, deltaLink, objects)
        val temporary = File(file.parentFile, "${file.name}.tmp")
        try {
            FileOutputStream(temporary).use { stream ->
                stream.write(encoded.toByteArray(Charsets.UTF_8))
                stream.fd.sync()
            }
            try {
                Files.move(
                    temporary.toPath(),
                    file.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING
                )
            } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
                Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            temporary.delete()
        }
    }

}
