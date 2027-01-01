package com.donglq.meetingnote.sync

import android.content.Context
import android.net.Uri
import com.donglq.meetingnote.MeetingWorkspace
import com.donglq.meetingnote.WorkspaceMutationLedger
import com.donglq.meetingnote.DeletedSessionStore
import com.donglq.meetingnote.LocalTombstoneAction
import com.donglq.meetingnote.classifyLocalTombstoneMatch
import com.donglq.meetingnote.isSessionCoveredByDeletionTombstone
import com.donglq.meetingnote.PersonalReviewNote
import com.donglq.meetingnote.SegmentAnnotation
import com.donglq.meetingnote.TimedMeetingNote
import com.donglq.meetingnote.TranscriptHighlight
import com.donglq.meetingnote.legacyNoteItemId
import com.donglq.meetingnote.readAtomicText
import com.donglq.meetingnote.writeAtomicText
import com.donglq.meetingnote.saveMeetingWorkspace
import com.donglq.meetingnote.deleteSavedMeetingSession
import com.donglq.meetingnote.consolidateExactNoteDuplicates
import com.donglq.meetingnote.sync.stableMeetingNoteTitle
import com.donglq.meetingnote.loadMeetingWorkspace
import com.donglq.meetingnote.core.asr.TranscriptSegment
import com.donglq.meetingnote.security.LocalVaultStore
import com.donglq.meetingnote.security.VaultCrypto
import com.donglq.meetingnote.sync.provider.OneDriveGraphStorageProvider
import com.donglq.meetingnote.sync.provider.GraphDeltaCatalogStore
import com.donglq.meetingnote.sync.provider.GraphObjectNotFoundException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.atomic.AtomicInteger
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64


/**
 * Full meeting-session sync. Every audio chunk and the final manifest is encrypted
 * independently; the manifest is uploaded last and is the commit point.
 * OneDrive receives only random IDs and AES-GCM ciphertext.
 */
internal class VaultSessionSync(
    context: Context,
    private val accessToken: suspend () -> String,
    private val shouldContinueAutoSync: () -> Boolean = { true },
    private val onDiagnostic: (String) -> Unit = {}
) {
    private val app = context.applicationContext
    private val vault = LocalVaultStore(app)
    private val random = SecureRandom()
    private val graphDeltaCatalogStore by lazy { GraphDeltaCatalogStore(app.filesDir) }
    // One provider per sync coordinator: retain the resolved Vault folder ID across
    // import and per-note uploads instead of repeating a Graph folder lookup each time.
    private val graphProvider by lazy {
        OneDriveGraphStorageProvider(
            accessToken,
            onDiagnostic = onDiagnostic,
            allowRequest = { shouldContinueAutoSync() }
        )
    }
    // One AutoSync instance handles the import pass and every local upload. Reuse its
    // read-only cloud snapshot so each local note does not trigger another full Vault scan.
    private var remoteObjectSnapshot: List<com.donglq.meetingnote.sync.provider.RemoteObject>? = null
    private var remoteManifestSnapshot: List<RemoteManifest>? = null
    private var deletionTombstonesSynchronized = false
    // Fingerprints verify payload consistency; they are never used as meeting identity.

    suspend fun upload(
        audioUri: Uri,
        audioName: String,
        workspace: MeetingWorkspace,
        transcript: List<TranscriptSegment>
    ): String = VaultOperationCoordinator.withMeasuredLock("upload", onDiagnostic) {
        withContext(Dispatchers.IO) {
        check(vault.hasVault()) { "Thiết bị chưa thiết lập kho mã hóa." }
        val key = vault.unlockOnThisDevice()
        val provider = graphProvider
        val chunkIds = mutableListOf<String>()
        val uploadedChunkIds = java.util.concurrent.ConcurrentHashMap<Int, String>()
        var manifestUploadAttempted = false
        var manifestCommitted = false
        var committedRemoteManifest: com.donglq.meetingnote.sync.provider.RemoteObject? = null
        var audioSnapshot: AudioSnapshot? = null
        try {
            // Stage the content URI with bounded memory and hash it while copying.
            // Upload keeps only the current chunk window resident, never the full recording.
            val audio = stageAudioSnapshot(audioUri)
            audioSnapshot = audio
            // Pull remote deletion markers before any upload/link decision. This prevents
            // an old local copy from being re-linked or re-published after another device deleted it.
            syncDeletionTombstones(provider, key)
            var localMeta = readSyncMetadata(audioUri.toString())
            // Re-read the durable per-URI snapshots immediately before building the
            // encrypted manifest. Auto Sync may have captured its UI snapshot while an
            // ASR/workspace save was still completing; never publish an audio-only
            // revision merely because the caller supplied an older, sparse snapshot.
            val persistedWorkspace = loadMeetingWorkspace(app, audioUri.toString())
            var effectiveWorkspace = mergeWorkspacePayload(workspace, persistedWorkspace)
            val persistedTranscript = readTranscriptDraft(audioUri.toString())
            // The AutoSync caller can hold an older in-memory snapshot while the
            // durable transcript draft has already received the final ASR segments.
            // Select the longer snapshot only when the shorter one is an exact
            // ordered subsequence by stable transcript fields; never guess between
            // divergent edits. Preserve local-only raw text/voice features from either
            // compatible snapshot without uploading speaker embeddings to OneDrive.
            val mergedTranscriptSnapshots = mergeLocalTranscriptSnapshots(transcript, persistedTranscript)
            var effectiveTranscript = mergedTranscriptSnapshots
                ?: if (transcript.isEmpty()) {
                    persistedTranscript
                } else if (persistedTranscript.isEmpty()) {
                    transcript
                } else {
                    // Equal-sized but divergent snapshots must never silently prefer the
                    // caller: it may be stale UI state while the durable draft contains
                    // the user's latest edits (or vice versa). Use the acknowledged
                    // fingerprint as the common ancestor and select the changed branch.
                    val callerFingerprint = localMeta?.fingerprint?.let {
                        sessionFingerprint(audio, effectiveWorkspace, transcript)
                    }
                    val persistedFingerprint = localMeta?.fingerprint?.let {
                        sessionFingerprint(audio, effectiveWorkspace, persistedTranscript)
                    }
                    val callerMatchesAcknowledged = callerFingerprint != null &&
                        callerFingerprint == localMeta?.fingerprint
                    val persistedMatchesAcknowledged = persistedFingerprint != null &&
                        persistedFingerprint == localMeta?.fingerprint
                    onDiagnostic(
                        "SYNC_TRACE transcript_snapshot_diverged session=${localMeta?.sessionId?.takeLast(8) ?: "unlinked"} " +
                            "caller=${transcript.size} persisted=${persistedTranscript.size} " +
                            "callerMatchesAck=$callerMatchesAcknowledged persistedMatchesAck=$persistedMatchesAcknowledged."
                    )
                    when {
                        callerMatchesAcknowledged && !persistedMatchesAcknowledged -> persistedTranscript
                        persistedMatchesAcknowledged && !callerMatchesAcknowledged -> transcript
                        else -> {
                            onDiagnostic(
                                "SYNC_TRACE transcript_snapshot_conflict session=${localMeta?.sessionId?.takeLast(8) ?: "unlinked"}; " +
                                    "không xác định được nhánh mới hơn, giữ nguyên dữ liệu và dừng upload."
                            )
                            throw IllegalStateException(
                                "Hai bản transcript cục bộ khác nhau và không xác định được bản nào mới hơn; đã giữ nguyên cả hai để tránh mất dữ liệu."
                            )
                        }
                    }
                }
            if (effectiveTranscript.size > transcript.size) {
                onDiagnostic(
                    "SYNC_TRACE transcript_snapshot_recovered caller=${transcript.size} persisted=${persistedTranscript.size} selected=${effectiveTranscript.size}."
                )
            }
            // The append-only journal is independent of the mutable workspace snapshot.
            // Replay it before the unchanged check too: this recovers a crash between
            // journal append and workspace snapshot persistence.
            var effectiveMutationEvents = WorkspaceMutationLedger.read(app, audioUri.toString())
            val localTranscriptText = effectiveTranscript.map { it.text.trim() }
                .filter { it.isNotEmpty() }.joinToString(" ")
            effectiveWorkspace = WorkspaceMutationLedger.apply(
                effectiveWorkspace, effectiveMutationEvents, localTranscriptText
            )
            // Build combined and component fingerprints in one pass. The combined
            // value is byte-for-byte identical to sessionFingerprint(); reusing this
            // result avoids hashing the full audio and serializing the workspace twice.
            val initialBreakdown = fingerprintBreakdown(audio, effectiveWorkspace, effectiveTranscript)
            var fingerprint = initialBreakdown.combinedFingerprint
            onDiagnostic(
                "SYNC_TRACE upload_start session=${localMeta?.sessionId?.takeLast(8) ?: "new"} " +
                    "workspace=${initialBreakdown.workspaceFingerprint.take(12)} " +
                    "audio=${initialBreakdown.audioFingerprint.take(12)} " +
                    "transcript=${initialBreakdown.transcriptFingerprint.take(12)} " +
                    "items=${effectiveWorkspace.timedNotes.size + effectiveWorkspace.personalReviewNotes.size + effectiveWorkspace.segmentAnnotations.size + effectiveWorkspace.transcriptHighlights.size} " +
                    "timed=${effectiveWorkspace.timedNotes.size} review=${effectiveWorkspace.personalReviewNotes.size} " +
                    "segments=${effectiveWorkspace.segmentAnnotations.size} highlights=${effectiveWorkspace.transcriptHighlights.size} " +
                    "localRevision=${localMeta?.revision ?: 0} fingerprintMatch=${localMeta?.fingerprint == fingerprint}"
            )
            val linkedTombstone = localMeta?.let { metadata ->
                DeletedSessionStore.all(app).firstOrNull { it.sessionId == metadata.sessionId }
            }
            if (linkedTombstone != null) {
                // A matching Vault session ID is the durable identity. Content may have
                // changed while this device was offline; deletion still wins and the
                // edited copy must never be detached and uploaded as a new session.
                return@withContext "deleted"
            }
            val localEventFingerprint = WorkspaceMutationLedger.fingerprint(effectiveMutationEvents)
            val localPayloadUnchanged = localMeta?.fingerprint == fingerprint &&
                localMeta.eventFingerprint == localEventFingerprint
            if (localMeta?.fingerprint == fingerprint &&
                localMeta.eventFingerprint != localEventFingerprint
            ) {
                onDiagnostic(
                    "Workspace snapshot không đổi nhưng nhật ký hành động có cập nhật chưa được OneDrive xác nhận; tiếp tục upload."
                )
            }
            if (localMeta != null) {
                onDiagnostic("Phiên …${localMeta.sessionId.takeLast(8)} cần cập nhật revision ${localMeta.revision}: fingerprint nội dung note/transcript đã thay đổi.")
            } else {
                onDiagnostic("Bản ghi cục bộ chưa có metadata Vault; kiểm tra liên kết an toàn hoặc tạo session mới.")
            }
            val deletionMarkers = DeletedSessionStore.all(app)
            val remoteManifests = findRemoteManifests(provider, key)
                .filterNot { manifest ->
                    val remoteFingerprint = manifest.manifest.optString("contentFingerprint")
                    deletionMarkers.any { marker ->
                        isSessionCoveredByDeletionTombstone(
                            sessionId = manifest.sessionId,
                            fingerprint = remoteFingerprint,
                            tombstone = marker
                        )
                    }
                }
            if (localMeta != null) {
                val matchingHeads = remoteManifests.filter { it.sessionId == localMeta.sessionId }
                onDiagnostic(
                    "SYNC_TRACE remote_heads session=${localMeta.sessionId.takeLast(8)} " +
                        "count=${matchingHeads.size} revisions=${matchingHeads.map { it.revision }.distinct().sorted().joinToString(",")} " +
                        "localRevision=${localMeta.revision}"
                )
            }
            if (localPayloadUnchanged && localMeta != null) {
                val matchingHeads = remoteManifests.filter { it.sessionId == localMeta.sessionId }
                val highestRevision = matchingHeads.maxOfOrNull { it.revision }
                val highestHeads = matchingHeads.filter { it.revision == highestRevision }
                if (highestRevision == localMeta.revision && highestHeads.size == 1) {
                    onDiagnostic(
                        "SYNC_TRACE unchanged session=${localMeta.sessionId.takeLast(8)} revision=${localMeta.revision}; " +
                            "snapshot, nhật ký hành động và revision OneDrive đều khớp."
                    )
                    return@withContext "unchanged"
                }
                onDiagnostic(
                    "Local snapshot không đổi nhưng OneDrive có revision/nhánh mới cần đối chiếu; không bỏ qua lượt đồng bộ."
                )
            }
            val createdAt = localMeta?.createdAt?.takeIf { it > 0L }
                ?: com.donglq.meetingnote.meetingCreatedAt(audioName, audioUri.toString()).takeIf { it > 0L }
                ?: System.currentTimeMillis()
            if (localMeta == null) {
                // Exact duplicate identity is the pair (meeting title, complete
                // authenticated payload fingerprint). The fingerprint covers audio,
                // Workspace title and important-content text define the duplicate note.
                val localNoteIdentity = exactMeetingDuplicateKey(
                    stableMeetingNoteTitle(workspace.title, audioName), workspace.notes
                )
                val matchingRemote = remoteManifests.filter { remote ->
                    val remoteWorkspace = remote.manifest.optJSONObject("workspace") ?: JSONObject()
                    exactMeetingDuplicateKey(
                        stableMeetingNoteTitle(remoteWorkspace.optString("title"), remote.manifest.optString("audioName")),
                        remoteWorkspace.optString("notes")
                    ) == localNoteIdentity && localNoteIdentity != null
                }
                val existing = matchingRemote.maxByOrNull { it.updatedAt }
                if (existing != null) {
                    writeSyncMetadata(audioUri.toString(),
                        SyncMetadata(
                            existing.sessionId, existing.revision, fingerprint, createdAt,
                            eventFingerprint = localEventFingerprint
                        ))
                    onDiagnostic("Chặn bản ghi trùng hoàn toàn tên và nội dung; liên kết với phiên Vault đã có.")
                    return@withContext "linked-existing"
                }
            }
            val sessionId: String
            val nextRevision: Long
            if (localMeta == null) {
                // No strongly matching remote session exists; create a new logical session.
                sessionId = newObjectId()
                nextRevision = 1L
            } else {
                val heads = remoteManifests.filter { it.sessionId == localMeta.sessionId }
                val highestRevision = heads.maxOfOrNull { it.revision }
                    ?: error("Không tìm thấy phiên bản Vault tương ứng trên OneDrive. Hãy khôi phục lại phiên trước khi tải lên.")
                val highestHeads = heads.filter { it.revision == highestRevision }
                val latest = highestHeads.sortedWith(
                    compareByDescending<RemoteManifest> { it.updatedAt }
                        .thenBy { it.remote.objectId }
                ).first()

                // A newer cloud revision is not itself an error when the local payload is
                // unchanged: merge its authenticated workspace/events below, then adopt the
                // already-committed remote payload without creating another revision.
                // If local content diverged, the compatibility checks below still stop unsafe merges.

                if (localMeta.fingerprint != fingerprint ||
                    localMeta.eventFingerprint != localEventFingerprint ||
                    highestHeads.size > 1 || highestRevision > localMeta.revision
                ) {
                    // A workspace-only divergence is mergeable: preserve local and every
                    // authenticated remote annotation. Audio and transcript must match
                    // byte-for-byte; otherwise stop rather than combine unrelated sessions.
                    // Audio is immutable throughout this upload; reuse its initial component hash.
                    val localAudioFingerprint = initialBreakdown.audioFingerprint
                    val verifiedHeads = highestHeads.map { item ->
                        item to inspectManifestPayload(item, key, provider, forceRecompute = true)
                    }
                    val incompatibleAudio = verifiedHeads.any { (_, remoteParts) ->
                        remoteParts.audioFingerprint != localAudioFingerprint
                    }
                    if (incompatibleAudio) {
                        onDiagnostic(
                            "Không thể hợp nhất phiên …${localMeta.sessionId.takeLast(8)}: audio khác nhau; giữ nguyên dữ liệu hai phía."
                        )
                        throw IllegalStateException(
                            "Audio trên thiết bị khác với OneDrive; đã dừng hợp nhất để bảo toàn dữ liệu."
                        )
                    }

                    val remoteWorkspaces = verifiedHeads.map { (item, _) ->
                        workspaceFromJson(item.manifest.optJSONObject("workspace") ?: JSONObject())
                    }
                    val remoteTranscripts = verifiedHeads.map { (item, _) -> transcriptFromManifest(item) }
                    val remoteMutationEvents = JSONArray()
                    verifiedHeads.forEach { (item, _) ->
                        val history = item.manifest.optJSONArray("workspaceEvents") ?: JSONArray()
                        for (eventIndex in 0 until history.length()) {
                            history.optJSONObject(eventIndex)?.let { remoteMutationEvents.put(JSONObject(it.toString())) }
                        }
                    }
                    effectiveMutationEvents = WorkspaceMutationLedger.union(
                        effectiveMutationEvents, remoteMutationEvents
                    )
                    onDiagnostic(
                        "WORKSPACE_EVENT_SYNC local+cloud events=${effectiveMutationEvents.length()} " +
                            "(local=${WorkspaceMutationLedger.read(app, audioUri.toString()).length()}, cloud=${remoteMutationEvents.length()})."
                    )
                    val mergedTranscript = mergeCompatibleTranscripts(listOf(effectiveTranscript) + remoteTranscripts)
                    val recoveredRemoteTranscript = if (mergedTranscript == null) {
                        recoverSingleRemoteTranscriptWhenLocalEmpty(effectiveTranscript, remoteTranscripts)
                    } else null
                    if (mergedTranscript != null) {
                        effectiveTranscript = mergedTranscript
                    } else if (recoveredRemoteTranscript != null) {
                        // An empty local transcript is absence of data, not a competing
                        // user-edited branch. When exactly one distinct authenticated
                        // non-empty remote transcript exists, recover it so workspace
                        // marks remain anchored to the transcript they were created for.
                        effectiveTranscript = recoveredRemoteTranscript
                        onDiagnostic(
                            "SYNC_TRACE transcript_recovered_from_single_remote_head session=${localMeta.sessionId.takeLast(8)} " +
                                "segments=${effectiveTranscript.size}; local transcript was empty."
                        )
                    } else if (remoteTranscripts.any { it == effectiveTranscript }) {
                        // The local transcript is byte-for-byte represented by at least one
                        // authenticated remote head. Other remote heads contain divergent
                        // transcript edits, so do not choose between them; retain the known
                        // local version and still merge the independent workspace annotations.
                        onDiagnostic(
                            "Transcript có nhiều nhánh sửa khác nhau ở phiên …${localMeta.sessionId.takeLast(8)}, nhưng transcript trên thiết bị khớp một nhánh OneDrive; giữ nguyên transcript và chỉ hợp nhất workspace."
                        )
                    } else {
                        val mismatchSummary = remoteTranscripts.mapIndexed { index, remote ->
                            val firstDifference = (0 until minOf(effectiveTranscript.size, remote.size))
                                .firstOrNull { effectiveTranscript[it] != remote[it] }
                            val fields = if (firstDifference == null) {
                                if (effectiveTranscript.size == remote.size) "ordering/serialization" else "length"
                            } else {
                                val localSegment = effectiveTranscript[firstDifference]
                                val remoteSegment = remote[firstDifference]
                                buildList {
                                    if (localSegment.startMs != remoteSegment.startMs) add("start")
                                    if (localSegment.endMs != remoteSegment.endMs) add("end")
                                    if (localSegment.text != remoteSegment.text) add("text")
                                    if (localSegment.speakerId != remoteSegment.speakerId) add("speaker")
                                }.joinToString("+").ifBlank { "unknown" }
                            }
                            "head${index + 1}=${remote.size} đoạn, firstDiff=${firstDifference?.plus(1) ?: "none"}, fields=$fields"
                        }
                        onDiagnostic(
                            "Chẩn đoán transcript phiên …${localMeta.sessionId.takeLast(8)}: local=${effectiveTranscript.size} đoạn; ${mismatchSummary.joinToString("; ")}."
                        )
                        onDiagnostic(
                            "Transcript trên hai thiết bị có nhánh sửa khác nhau; không chọn hoặc ghi đè nhánh nào. " +
                                "Tiếp tục upload Workspace độc lập; các event được giữ trong nhật ký để đối chiếu sau."
                        )
                    }
                    val workspaceCandidates = if (mergedTranscript != null ||
                        remoteTranscripts.any { it == effectiveTranscript }) {
                        listOf(effectiveWorkspace) + remoteWorkspaces
                    } else {
                        // Character-offset marks belong to a specific transcript. Do not
                        // apply another branch's ranges to the local transcript. Keep the
                        // note text, but detach review-note anchors until a safe re-anchor
                        // can be proven. The immutable event history remains in the manifest.
                        listOf(effectiveWorkspace) + remoteWorkspaces.map { remoteWorkspace ->
                            remoteWorkspace.copy(
                                transcriptHighlights = emptyList(),
                                personalReviewNotes = remoteWorkspace.personalReviewNotes.map {
                                    it.copy(anchorStart = -1, anchorEnd = -1, anchorContext = "")
                                }
                            )
                        }
                    }
                    effectiveWorkspace = mergeWorkspaceVariants(
                        workspaceCandidates,
                        effectiveTranscript.map { it.text.trim() }.filter { it.isNotEmpty() }.joinToString(" ")
                    )
                    onDiagnostic(
                        "Đã hợp nhất workspace và transcript tương thích từ ${remoteWorkspaces.size} bản Vault cho phiên …${localMeta.sessionId.takeLast(8)}; audio đều khớp."
                    )
                }

                sessionId = localMeta.sessionId
                nextRevision = highestRevision + 1L
            }
            val effectiveTranscriptText = effectiveTranscript.map { it.text.trim() }
                .filter { it.isNotEmpty() }.joinToString(" ")
            effectiveWorkspace = WorkspaceMutationLedger.apply(
                effectiveWorkspace, effectiveMutationEvents, effectiveTranscriptText
            )
            // The merge may have changed workspace/transcript, so calculate a fresh
            // breakdown once for this final snapshot and reuse its audio component below.
            val finalBreakdown = fingerprintBreakdown(audio, effectiveWorkspace, effectiveTranscript)
            fingerprint = finalBreakdown.combinedFingerprint

            // A remote revision may already contain exactly the merged payload. In that
            // case, apply it locally and acknowledge its revision instead of publishing
            // a redundant revision for the same bytes.
            val latestRemoteForSession = remoteManifests
                .filter { it.sessionId == sessionId }
                .maxWithOrNull(compareBy<RemoteManifest> { it.revision }.thenBy { it.updatedAt })
            if (latestRemoteForSession != null &&
                latestRemoteForSession.manifest.optString("contentFingerprint") == fingerprint
            ) {
                val latestChunkArray = latestRemoteForSession.manifest.optJSONArray("chunkIds")
                val latestChunkIds = latestChunkArray?.let { array ->
                    (0 until array.length()).map { index -> array.optString(index) }
                }.orEmpty()
                val expectedLatestChunks = ((audio.length + CHUNK_BYTES - 1) / CHUNK_BYTES).toInt()
                val availableLatestChunks = getRemoteObjectSnapshot(provider).map { it.objectId }.toSet()
                val latestAudioReferencesValid = latestChunkIds.size == expectedLatestChunks &&
                    latestChunkIds.all { it.isNotBlank() && it in availableLatestChunks }
                val remoteEvents = latestRemoteForSession.manifest.optJSONArray("workspaceEvents") ?: JSONArray()
                val mergedEventFingerprint = WorkspaceMutationLedger.fingerprint(effectiveMutationEvents)
                if (latestAudioReferencesValid &&
                    WorkspaceMutationLedger.fingerprint(remoteEvents) == mergedEventFingerprint
                ) {
                    if (effectiveWorkspace != workspace) {
                        saveMeetingWorkspace(app, audioUri.toString(), effectiveWorkspace, createdAt, recordMutations = false)
                    }
                    if (effectiveTranscript != transcript) {
                        saveTranscriptDraft(audioUri.toString(), audioName, effectiveTranscript, createdAt)
                    }
                    writeSyncMetadata(
                        audioUri.toString(),
                        SyncMetadata(sessionId, latestRemoteForSession.revision, fingerprint, createdAt,
                            eventFingerprint = mergedEventFingerprint)
                    )
                    WorkspaceMutationLedger.replace(app, audioUri.toString(), effectiveMutationEvents)
                    onDiagnostic(
                        "SYNC_TRACE remote_payload_already_committed session=${sessionId.takeLast(8)} " +
                            "revision=${latestRemoteForSession.revision}; áp dụng cục bộ, không tạo revision mới."
                    )
                    return@withContext "remote-already-current"
                }
            }

            // Reuse immutable audio chunks when their authenticated audio fingerprint
            // matches. Older manifests without this field are verified by decrypting
            // their chunks once; new revisions persist the component fingerprint.
            val localAudioFingerprint = finalBreakdown.audioFingerprint
            var reusedAudioChunks = false
            if (latestRemoteForSession != null) {
                var remoteAudioFingerprint = latestRemoteForSession.manifest.optString("audioFingerprint")
                if (remoteAudioFingerprint.isBlank()) {
                    remoteAudioFingerprint = runCatching {
                        inspectManifestPayload(latestRemoteForSession, key, provider, forceRecompute = true).audioFingerprint
                    }.getOrDefault("")
                }
                val remoteChunkArray = latestRemoteForSession.manifest.optJSONArray("chunkIds")
                val expectedChunkCount = ((audio.length + CHUNK_BYTES - 1) / CHUNK_BYTES).toInt()
                val candidateIds = remoteChunkArray?.let { array ->
                    (0 until array.length()).map { index -> array.optString(index) }
                }.orEmpty()
                val reusable = if (remoteAudioFingerprint == localAudioFingerprint) {
                    val availableIds = getRemoteObjectSnapshot(provider).map { it.objectId }.toSet()
                    reusableAudioChunkIds(
                        remoteAudioFingerprint, localAudioFingerprint, candidateIds,
                        expectedChunkCount, availableIds
                    )
                } else null
                if (reusable != null) {
                    chunkIds.addAll(reusable)
                    reusedAudioChunks = true
                    onDiagnostic(
                        "SYNC_TRACE audio_chunks_reused session=${sessionId.takeLast(8)} " +
                            "chunks=${chunkIds.size}; audio fingerprint khớp, không upload lại audio."
                    )
                } else if (candidateIds.isNotEmpty()) {
                    onDiagnostic(
                        "Chunk audio không đủ điều kiện tái sử dụng (fingerprint/danh mục/độ dài); " +
                            "sẽ tạo audio đầy đủ để tránh manifest tham chiếu thiếu dữ liệu."
                    )
                }
            }
            val count = ((audio.length + CHUNK_BYTES - 1) / CHUNK_BYTES).toInt()
            if (!reusedAudioChunks) {
                // Upload a small bounded window in parallel. Keep the index->ID map
                // independently of coroutine completion so successful objects remain
                // discoverable for cleanup if a sibling upload fails or is cancelled.
                val uploadSlots = Semaphore(3)
                coroutineScope {
                    (0 until count).map { index ->
                        async {
                            uploadSlots.withPermit {
                                val from = index * CHUNK_BYTES
                                val to = minOf(audio.length.toInt(), from + CHUNK_BYTES)
                                // Allocate the exact authenticated chunk frame once. The previous
                                // stream-to-array path copied every 2 MB audio slice a second time
                                // before AES-GCM encryption.
                                val payloadSize = to - from
                                val plain = java.nio.ByteBuffer.allocate(CHUNK_MAGIC.size + 8 + payloadSize)
                                    .put(CHUNK_MAGIC)
                                    .putInt(index)
                                    .putInt(count)
                                    .array()
                                val encrypted = try {
                                    // Read the payload straight into the authenticated frame;
                                    // avoid a second 2 MB temporary array per in-flight chunk.
                                    audio.readRangeInto(from.toLong(), plain, CHUNK_MAGIC.size + 8, payloadSize)
                                    VaultCrypto.encryptObject(key, plain, CHUNK_AAD)
                                } finally {
                                    plain.fill(0)
                                }
                                val id = newObjectId("c")
                                try {
                                    provider.uploadObject(id, encrypted)
                                    uploadedChunkIds[index] = id
                                } finally {
                                    encrypted.fill(0)
                                }
                            }
                        }
                    }.awaitAll()
                }
                // Manifest order is the authenticated audio chunk order, never the
                // order in which network requests happened to complete.
                chunkIds.addAll(uploadedChunkIds.toSortedMap().values)
                check(chunkIds.size == count) { "Tải lên audio chưa đủ chunk; không tạo manifest." }
            }

            val manifest = JSONObject()
                .put("format", "MN-SESSION-2")
                .put("sessionId", sessionId)
                .put("revision", nextRevision)
                .put("createdAt", createdAt)
                .put("updatedAt", System.currentTimeMillis())
                .put("audioName", safeName(audioName))
                .put("audioLength", audio.length)
                // Stable content identity lets deletion markers cover legacy duplicate
                // Vault session IDs created for the same local meeting on older builds.
                .put("contentFingerprint", fingerprint)
                .put("audioFingerprint", localAudioFingerprint)
                .put("chunkIds", JSONArray(chunkIds))
                .put("workspace", workspaceToJson(effectiveWorkspace))
                // Immutable per-item operations travel with every new revision. Older
                // manifests remain readable because this field is optional.
                .put("workspaceEvents", effectiveMutationEvents)
                .put("transcript", JSONArray().apply {
                    effectiveTranscript.forEach { segment ->
                        put(JSONObject()
                            .put("startMs", segment.startMs)
                            .put("endMs", segment.endMs)
                            .put("text", segment.text)
                            .put("speakerId", segment.speakerId ?: JSONObject.NULL))
                    }
                })
            val manifestBytes = (MANIFEST_MAGIC + manifest.toString().toByteArray(Charsets.UTF_8))
            val encryptedManifest = VaultCrypto.encryptObject(key, manifestBytes, MANIFEST_AAD)
            val manifestId = newObjectId("m")
            try {
                // Once the manifest request starts, a lost response is ambiguous:
                // Graph may have committed it even if the client saw an I/O error.
                // Preserve all referenced chunks until a later catalog pass resolves
                // whether the manifest became visible.
                manifestUploadAttempted = true
                committedRemoteManifest = provider.uploadObject(manifestId, encryptedManifest)
                manifestCommitted = true
            } finally {
                encryptedManifest.fill(0)
                manifestBytes.fill(0)
            }
            val committedMetadata = SyncMetadata(
                sessionId, nextRevision, fingerprint, createdAt,
                eventFingerprint = WorkspaceMutationLedger.fingerprint(effectiveMutationEvents)
            )
            if (effectiveWorkspace != workspace) {
                saveMeetingWorkspace(
                    app, audioUri.toString(), effectiveWorkspace, createdAt, recordMutations = false
                )
                onDiagnostic("Đã lưu workspace hợp nhất vào thiết bị sau khi revision mới được xác nhận.")
            }
            if (effectiveTranscript != transcript) {
                saveTranscriptDraft(audioUri.toString(), audioName, effectiveTranscript, createdAt)
                onDiagnostic("Đã lưu transcript đầy đủ hơn vào thiết bị sau khi revision mới được xác nhận.")
            }
            writeSyncMetadata(audioUri.toString(), committedMetadata)
            // Acknowledge the merged journal only after OneDrive has confirmed commit.
            WorkspaceMutationLedger.replace(app, audioUri.toString(), effectiveMutationEvents)
            onDiagnostic(
                "SYNC_TRACE manifest_committed session=${sessionId.takeLast(8)} revision=$nextRevision " +
                    "manifest=${manifestId.takeLast(8)} workspace=${finalBreakdown.workspaceFingerprint.take(12)} " +
                    "items=${effectiveWorkspace.timedNotes.size + effectiveWorkspace.personalReviewNotes.size + effectiveWorkspace.segmentAnnotations.size + effectiveWorkspace.transcriptHighlights.size}"
            )
            committedRemoteManifest?.let { remote ->
                val cached = remoteManifestSnapshot
                if (cached != null) {
                    remoteManifestSnapshot = cached + RemoteManifest(
                        remote, JSONObject(manifest.toString()), sessionId, nextRevision,
                        maxOf(manifest.optLong("updatedAt"), remote.modifiedAtEpochMillis ?: 0L)
                    )
                }
            }
            manifestId
        } finally {
            // Include every confirmed chunk upload even when a sibling coroutine
            // failed before the ordered manifest list could be assembled.
            val cleanupChunkIds = (chunkIds + uploadedChunkIds.values).distinct()
            when (chunkCleanupDisposition(manifestUploadAttempted, manifestCommitted)) {
                ChunkCleanupDisposition.DELETE_UNCOMMITTED -> {
                    // The manifest was never submitted, so these chunks cannot be
                    // referenced by a committed session and are safe to clean up.
                    cleanupChunkIds.forEach { id -> runCatching { provider.deleteObject(id) } }
                }
                ChunkCleanupDisposition.PRESERVE_AMBIGUOUS -> {
                    // The manifest PUT may have succeeded remotely despite a lost
                    // response. Orphaned chunks are safer than a committed manifest
                    // whose audio has been deleted.
                    onDiagnostic("Kết quả commit manifest chưa xác định; giữ ${cleanupChunkIds.size} chunk để bảo toàn khả năng khôi phục. Lượt đồng bộ sau sẽ đối chiếu lại Vault.")
                }
                ChunkCleanupDisposition.NONE -> Unit
            }
            // Always wipe credentials and close the provider before best-effort
            // removal of the staged plaintext recording, even if close() fails.
            try {
                key.fill(0)
                provider.close()
            } finally {
                audioSnapshot?.file?.delete()
            }
        }
        }
    }

    suspend fun restore(preferredAudioUri: String? = null, targetSessionId: String? = null): RestoredSession = VaultOperationCoordinator.withMeasuredLock("restore", onDiagnostic) { withContext(Dispatchers.IO) {
        check(vault.hasVault()) { "Thiết bị chưa thiết lập hoặc khôi phục kho mã hóa." }
        val localMetadata = preferredAudioUri?.let { readSyncMetadata(it)
            ?: error("Thiết bị chưa có định danh đồng bộ cho phiên họp này.") }
        val key = vault.unlockOnThisDevice()
        val provider = graphProvider
        try {
            syncDeletionTombstones(provider, key)
            val deletedSessionIds = DeletedSessionStore.deletedSessionIds(app)
            if (targetSessionId != null && targetSessionId in deletedSessionIds) {
                error("Phiên họp này đã được xóa trên thiết bị và được đánh dấu không khôi phục.")
            }
            val candidates = findRemoteManifests(provider, key)
                .filterNot { it.sessionId in deletedSessionIds }
            val matching = when {
                targetSessionId != null -> candidates.filter { it.sessionId == targetSessionId }
                localMetadata != null -> candidates.filter { it.sessionId == localMetadata.sessionId }
                else -> candidates
            }
            val selected = if (localMetadata != null || targetSessionId != null) {
                val highestRevision = matching.maxOfOrNull { it.revision }
                    ?: error("Chưa tìm thấy phiên họp tương ứng trên OneDrive.")
                resolveEquivalentHead(
                    matching.filter { it.revision == highestRevision }, key, provider
                )
            } else {
                // A new meeting normally starts at revision 1. Choosing the largest
                // revision globally can therefore restore an older, heavily edited meeting.
                // Select the most recently updated session first, then its highest revision.
                val newestUpdate = matching.maxOfOrNull { it.updatedAt }
                    ?: error("Chưa tìm thấy phiên họp nào trên OneDrive.")
                val newestSessionIds = matching.filter { it.updatedAt == newestUpdate }
                    .map { it.sessionId }.distinct()
                check(newestSessionIds.size == 1) {
                    "Có nhiều phiên họp mới nhất cùng thời điểm; không tự chọn để tránh nhầm dữ liệu."
                }
                val newestSession = matching.filter { it.sessionId == newestSessionIds.single() }
                val highestRevision = newestSession.maxOf { it.revision }
                val heads = newestSession.filter { it.revision == highestRevision }
                resolveEquivalentHead(heads, key, provider)
            }
            restoreSelected(selected, preferredAudioUri, key, provider)
        } finally {
            key.fill(0)
            provider.close()
        }
    } }

    private suspend fun restoreSelected(
        selected: RemoteManifest,
        preferredAudioUri: String?,
        key: ByteArray,
        provider: OneDriveGraphStorageProvider
    ): RestoredSession {
        val manifest = selected.manifest
        val sessionId = selected.sessionId
        val revision = selected.revision
        require(manifest.optString("format") in setOf("MN-SESSION-1", "MN-SESSION-2")) {
            "Phiên họp có định dạng không được hỗ trợ."
        }
        val ids = manifest.optJSONArray("chunkIds") ?: error("Manifest thiếu danh sách audio.")
        val audioLength = manifest.optInt("audioLength", -1)
        require(audioLength > 0) { "Manifest có kích thước audio không hợp lệ." }
        val expectedChunkCount = (audioLength + CHUNK_BYTES - 1) / CHUNK_BYTES
        require(ids.length() == expectedChunkCount) {
            "Số chunk audio không khớp kích thước bản ghi."
        }
        onDiagnostic(
            "SYNC_TRACE restore_payload_start session=${sessionId.takeLast(8)} revision=$revision " +
                "chunks=${ids.length()} bytes=$audioLength preferredUriScheme=${preferredAudioUri?.let { Uri.parse(it).scheme } ?: "new"}"
        )
        // Download authenticated chunks into a private staging file. Memory stays
        // bounded by the three in-flight encrypted/plain chunk buffers.
        val stagingDirectory = File(app.cacheDir, "vault_restore").apply { mkdirs() }
        val stagingFile = File.createTempFile("restore_", ".stage", stagingDirectory)
        val seen = BooleanArray(ids.length())
        val chunkIds = (0 until ids.length()).map { ids.getString(it) }
        require(chunkIds.distinct().size == chunkIds.size) {
            stagingFile.delete()
            "Manifest chứa ID chunk audio trùng lặp."
        }
        val completedChunks = AtomicInteger(0)
        val progressLock = Any()
        try {
            java.io.RandomAccessFile(stagingFile, "rw").use { output ->
                output.setLength(audioLength.toLong())
                val downloadSlots = Semaphore(3)
                coroutineScope {
                    chunkIds.map { id ->
                        async(Dispatchers.IO) {
                            downloadSlots.withPermit {
                                val encrypted = provider.downloadObject(id)
                                val plain = try {
                                    VaultCrypto.decryptObject(key, encrypted, CHUNK_AAD)
                                } finally {
                                    encrypted.fill(0)
                                }
                                try {
                                    val input = java.io.DataInputStream(plain.inputStream())
                                    val magic = ByteArray(CHUNK_MAGIC.size).also(input::readFully)
                                    require(magic.contentEquals(CHUNK_MAGIC)) { "Chunk audio không hợp lệ." }
                                    val index = input.readInt()
                                    val total = input.readInt()
                                    require(total == ids.length() && index in seen.indices) {
                                        "Thứ tự chunk audio không hợp lệ."
                                    }
                                    val offset = index * CHUNK_BYTES
                                    val expectedPartLength = minOf(CHUNK_BYTES, audioLength - offset)
                                    require(expectedPartLength > 0 && input.available() == expectedPartLength) {
                                        "Kích thước chunk audio không hợp lệ."
                                    }
                                    val part = ByteArray(expectedPartLength)
                                    try {
                                        input.readFully(part)
                                        synchronized(seen) {
                                            require(!seen[index]) { "Chunk audio bị lặp chỉ số." }
                                            synchronized(output) {
                                                output.seek(offset.toLong())
                                                output.write(part)
                                            }
                                            seen[index] = true
                                        }
                                    } finally {
                                        part.fill(0)
                                    }
                                } finally {
                                    plain.fill(0)
                                }
                                val done = completedChunks.incrementAndGet()
                                if (done == 1 || done % 10 == 0 || done == chunkIds.size) {
                                    synchronized(progressLock) {
                                        onDiagnostic(
                                            "SYNC_TRACE restore_audio_progress session=${sessionId.takeLast(8)} " +
                                                "revision=$revision chunks=$done/${chunkIds.size}"
                                        )
                                    }
                                }
                            }
                        }
                    }.awaitAll()
                }
                output.fd.sync()
            }
            require(seen.all { it }) { "Phiên họp còn thiếu một phần audio." }
            onDiagnostic(
                "SYNC_TRACE restore_audio_downloaded session=${sessionId.takeLast(8)} revision=$revision bytes=$audioLength"
            )

            val directory = File(app.filesDir, "recordings").apply { mkdirs() }
            val name = safeName(manifest.optString("audioName"))
            val preferredUri = preferredAudioUri?.let(Uri::parse)
            val preferredFileUri = preferredUri?.takeIf { it.scheme == "file" }
            val preferredFile = preferredFileUri?.path?.let(::File)
            val existingFile = if (preferredFileUri != null) {
                preferredFile
            } else {
                directory.listFiles()
                    ?.filter { it.isFile && it.extension.equals("m4a", ignoreCase = true) }
                    ?.firstOrNull { file ->
                        readSyncMetadata(Uri.fromFile(file).toString())?.sessionId == sessionId
                    }
            }
            val stableRestoredFile = File(directory, "Restored_${sessionId.takeLast(8)}_$name")
            val outputFile = existingFile ?: stableRestoredFile
            val keepOriginalContentUri = preferredUri?.scheme == "content" &&
                runCatching { contentUriMatchesAudio(preferredUri, stagingFile) }.getOrDefault(false)
            if (preferredUri?.scheme == "content" && !keepOriginalContentUri) {
                throw SecurityException("URI audio đang liên kết không còn trỏ tới đúng bản ghi; giữ nguyên dữ liệu cục bộ, không tạo bản ghi thay thế.")
            }
            val audioUri = when {
                keepOriginalContentUri -> preferredUri!!
                preferredFileUri != null -> preferredFileUri
                else -> Uri.fromFile(outputFile)
            }
            val workspace = workspaceFromJson(manifest.optJSONObject("workspace") ?: JSONObject())
            val segments = buildList {
                val array = manifest.optJSONArray("transcript") ?: JSONArray()
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    add(TranscriptSegment(item.optLong("startMs"), item.optLong("endMs"),
                        item.optString("text"), item.optString("speakerId").takeIf { it.isNotBlank() && it != "null" }))
                }
            }
            val restoredFingerprint = fingerprintForAudioFile(stagingFile, workspace, segments)
            val storedFingerprint = manifest.optString("contentFingerprint")
            val preIdentityFingerprint = fingerprintForAudioFile(
                stagingFile, workspace, segments, preIdentityWorkspace = true
            )
            val legacyFingerprint = fingerprintForAudioFile(
                stagingFile, workspace, segments, legacyWorkspaceOrder = true
            )
            if (!matchesStoredSessionFingerprint(
                    storedFingerprint, restoredFingerprint, legacyFingerprint, preIdentityFingerprint
                )) {
                throw SecurityException(
                    "Dữ liệu tải về không khớp dấu kiểm tra toàn vẹn; bản cục bộ hiện có được giữ nguyên."
                )
            }
            if (storedFingerprint.isNotBlank()) {
                onDiagnostic(
                    if (storedFingerprint == restoredFingerprint)
                        "Payload khôi phục khớp fingerprint có ID; xác minh toàn vẹn thành công."
                    else
                        "Payload khôi phục khớp fingerprint tương thích cũ; xác minh toàn vẹn thành công."
                )
            }
            val createdAt = manifest.optLong("createdAt", 0L).takeIf { it > 0L }
                ?: com.donglq.meetingnote.meetingCreatedAt(name, audioUri.toString()).takeIf { it > 0L }
                ?: selected.updatedAt
            if (!keepOriginalContentUri) {
                publishRestoredAudioAtomically(stagingFile, outputFile)
            }
            saveMeetingWorkspace(app, audioUri.toString(), workspace, createdAt, recordMutations = false)
            val restoredEvents = manifest.optJSONArray("workspaceEvents") ?: JSONArray()
            WorkspaceMutationLedger.replaceFromRemote(app, audioUri.toString(), restoredEvents)
            saveTranscriptDraft(audioUri.toString(), name, segments, createdAt)
            writeSyncMetadata(
                audioUri.toString(),
                SyncMetadata(
                    sessionId, revision, restoredFingerprint, createdAt, System.currentTimeMillis(),
                    WorkspaceMutationLedger.fingerprint(restoredEvents)
                )
            )
            onDiagnostic(
                "SYNC_TRACE restore_persisted session=${sessionId.takeLast(8)} revision=$revision " +
                    "uriScheme=${audioUri.scheme} workspaceItems=${workspace.timedNotes.size + workspace.personalReviewNotes.size + workspace.segmentAnnotations.size + workspace.transcriptHighlights.size}"
            )
            return RestoredSession(audioUri, name, audioLength.toLong(), outputFile, workspace, segments)
        } finally {
            // Plaintext staging is private and short-lived; never retain it after restore.
            stagingFile.delete()
        }
    }


    /**
     * Imports remote-only sessions and applies authenticated deletion markers to
     * matching local copies. Cloud objects are never deleted by this import pass.
     */
    suspend fun importMissingRemoteSessions(): VaultImportSummary {
        val waitingSince = System.currentTimeMillis()
        while (!VaultOperationCoordinator.mutex.tryLock()) {
            val waitedSeconds = (System.currentTimeMillis() - waitingSince) / 1000
            onDiagnostic("Đang chờ khóa Vault: tác vụ khác chưa nhả khóa (${waitedSeconds}s).")
            delay(5000)
        }
        onDiagnostic("Đã lấy khóa Vault sau ${((System.currentTimeMillis() - waitingSince) / 1000)}s. Kiểm tra kho mã hóa…")
        return try {
            withContext(Dispatchers.IO) {
        check(vault.hasVault()) { "Thiết bị chưa thiết lập hoặc khôi phục kho mã hóa." }
        onDiagnostic("Đang mở khóa Vault trên thiết bị…")
        val key = vault.unlockOnThisDevice()
        val provider = graphProvider
        try {
            onDiagnostic("Đang đọc dấu xóa từ OneDrive…")
            // Apply cloud tombstones locally before taking the meeting snapshot.
            syncDeletionTombstones(provider, key)
            val deletedLocally = applyRemoteTombstonesToLocalSessions()
            if (deletedLocally > 0) {
                onDiagnostic("Đã áp dụng dấu xóa lên thiết bị: xóa $deletedLocally bản ghi cục bộ.")
            }
            onDiagnostic("Đang quét danh mục manifest trên OneDrive…")
            val remote = findRemoteManifests(provider, key)
            // Compare the actual local meeting list with Vault-linked session IDs.
            // A local-only session has no sync metadata and is never uploaded or deleted by this scan.
            val localDeduplicated = consolidateExactLocalDuplicates()
            if (localDeduplicated > 0) {
                onDiagnostic("Đã loại $localDeduplicated bản ghi trùng hoàn toàn tên và nội dung trên thiết bị.")
            }
            val localSessions = com.donglq.meetingnote.listSavedMeetingSessions(app)
            val localMetadata = localSessions.mapNotNull { session ->
                readSyncMetadata(session.audioUri)?.let { session.audioUri to it.sessionId }
            }.toMap()
            // Local identity is the exact note title + important content + hashtags.
            // Audio and transcript fingerprints remain integrity/revision checks only.
            val localDuplicateIdentities = localSessions.mapNotNull { session ->
                exactDuplicateKeyForLocal(session)
            }.toMutableSet()
            val deletionMarkers = DeletedSessionStore.all(app)
            var imported = 0
            var alreadyPresent = 0
            var conflicts = 0
            var failed = 0
            val suppressedByDeletion = remote.count { manifest ->
                deletionMarkers.any { marker ->
                    isSessionCoveredByDeletionTombstone(
                        manifest.sessionId,
                        manifest.manifest.optString("contentFingerprint"),
                        marker
                    )
                }
            }
            val groupedRemote = remote.filterNot { manifest ->
                deletionMarkers.any { marker ->
                    isSessionCoveredByDeletionTombstone(
                        manifest.sessionId,
                        manifest.manifest.optString("contentFingerprint"),
                        marker
                    )
                }
            }.groupBy { it.sessionId }
            onDiagnostic("Lọc dấu xóa: chặn $suppressedByDeletion manifest từ ${remote.size} manifest; còn ${groupedRemote.size} session để đối chiếu.")
            val remoteSessions = groupedRemote.size
            val localLinkedRecords = localMetadata.values.count { it in groupedRemote }
            val localLinked = localMetadata.values.filter { it in groupedRemote }.toSet().size
            val localDuplicateLinks = localLinkedRecords - localLinked
            val localUnlinked = localSessions.count { it.audioUri !in localMetadata }
            val localMissingRemote = localMetadata.values.count { it !in groupedRemote }

            // Older AutoSync builds could publish the same local meeting under
            // multiple session IDs. Collapse byte-for-byte identical encrypted
            // payloads during import, without deleting any remote or local copy.
            onDiagnostic("Đã tìm thấy $remoteSessions phiên. Đang kiểm tra các phiên bản…")
            val remoteHeads = linkedMapOf<String, RemoteManifest>()
            var checkedHeads = 0
            for ((sessionId, versions) in groupedRemote) {
                checkedHeads++
                if (checkedHeads == 1 || checkedHeads % 10 == 0 || checkedHeads == remoteSessions) {
                    onDiagnostic("Đang kiểm tra manifest $checkedHeads/$remoteSessions…")
                }
                val highest = versions.maxOfOrNull { it.revision } ?: continue
                val heads = versions.filter { it.revision == highest }
                onDiagnostic(
                    "SYNC_TRACE reconcile_heads session=${sessionId.takeLast(8)} total=${versions.size} highestRevision=$highest " +
                        "headCount=${heads.size} heads=${heads.joinToString(";") { head -> "${head.remote.objectId.takeLast(8)}@${head.revision}:etag=${head.remote.revision?.take(18) ?: "none"}:updated=${head.updatedAt}" }}"
                )
                val selected = runCatching { resolveEquivalentHead(heads, key, provider) }
                    .onSuccess { chosen ->
                        onDiagnostic(
                            "SYNC_TRACE reconcile_selected session=${sessionId.takeLast(8)} object=${chosen.remote.objectId.takeLast(8)} revision=${chosen.revision} " +
                                "sameRevisionHeads=${heads.size}"
                        )
                    }
                    .onFailure { error ->
                        conflicts++
                        onDiagnostic(
                            "SYNC_TRACE reconcile_conflict session=${sessionId.takeLast(8)} revision=$highest " +
                                "headCount=${heads.size} errorType=${error.javaClass.simpleName} " +
                                "reason=${error.localizedMessage?.take(180) ?: "unknown"}"
                        )
                        onDiagnostic(
                            "Phiên …${sessionId.takeLast(8)} có nhiều nhánh revision $highest với payload khác nhau; giữ nguyên các bản và chuyển sang hợp nhất an toàn khi upload. Chi tiết: ${error.localizedMessage ?: "xung đột manifest"}."
                        )
                    }.getOrNull()
                if (selected != null) remoteHeads[sessionId] = selected
            }
            // Refresh a linked local record when OneDrive has a newer revision.
            // Previously, "already linked" skipped restore entirely, leaving a device's
            // older workspace in place even after another device added notes/highlights.
            val sessionEntries = remoteHeads.entries.map { entry -> entry.key to entry.value }
            var remoteOnly = 0
            var refreshed = 0
            var consolidated = 0
            var restoreChecked = 0
            val processedRemoteExactContent = mutableSetOf<String>()
            for ((sessionId, selected) in sessionEntries) {
                val selectedWorkspace = selected.manifest.optJSONObject("workspace") ?: JSONObject()
                val identity = exactMeetingDuplicateKey(
                    stableMeetingNoteTitle(selectedWorkspace.optString("title"), selected.manifest.optString("audioName")),
                    selectedWorkspace.optString("notes")
                )
                if (identity != null && !processedRemoteExactContent.add(identity)) {
                    alreadyPresent++
                    onDiagnostic("Bỏ qua manifest trùng hoàn toàn tên và nội dung với một phiên đã đối chiếu.")
                    continue
                }
                restoreChecked++
                onDiagnostic("Đang đối chiếu phiên cục bộ/OneDrive $restoreChecked/${sessionEntries.size}…")
                val linkedLocals = localSessions.filter { localMetadata[it.audioUri] == sessionId }
                val canonical = linkedLocals.maxByOrNull { it.updatedAt }
                if (canonical != null) {
                    alreadyPresent++
                    val localMeta = readSyncMetadata(canonical.audioUri)
                    var canonicalTranscript = readTranscriptDraft(canonical.audioUri)
                    var safeToConsolidate = true
                    val remoteFingerprint = selected.manifest.optString("contentFingerprint")
                    val equalRevisionFingerprintMismatch =
                        localMeta != null &&
                            selected.revision == localMeta.revision &&
                            remoteFingerprint.isNotBlank() &&
                            remoteFingerprint != localMeta.fingerprint
                    val shouldRefreshLinked =
                        localMeta != null && (
                            selected.revision > localMeta.revision ||
                                equalRevisionFingerprintMismatch
                            )
                    if (shouldRefreshLinked && localMeta != null) {
                        val currentFingerprint = fingerprintForLocalSession(canonical)
                        // A same-revision cloud mismatch is safe to apply only when the
                        // local payload still matches its last acknowledged metadata.
                        // If verification is unavailable, preserve the local copy.
                        val hasPendingLocalEdits = currentFingerprint == null ||
                            localMeta.fingerprint == null ||
                            currentFingerprint != localMeta.fingerprint
                        if (hasPendingLocalEdits) {
                            safeToConsolidate = false
                            if (equalRevisionFingerprintMismatch) {
                                conflicts++
                                onDiagnostic(
                                    "SYNC_TRACE equal_revision_fingerprint_conflict session=${sessionId.takeLast(8)} " +
                                        "revision=${selected.revision} localVerified=${currentFingerprint != null} " +
                                        "localMatchesAcknowledged=${currentFingerprint != null && localMeta.fingerprint != null && currentFingerprint == localMeta.fingerprint}; giữ nguyên hai phía."
                                )
                            } else {
                                onDiagnostic(
                                    "Giữ thay đổi cục bộ chưa upload của phiên …${sessionId.takeLast(8)}; không khôi phục đè revision OneDrive. Sẽ thử hợp nhất khi upload."
                                )
                            }
                        } else {
                            onDiagnostic(
                                if (equalRevisionFingerprintMismatch) {
                                    "SYNC_TRACE equal_revision_fingerprint_refresh session=${sessionId.takeLast(8)} " +
                                        "revision=${selected.revision}; local payload khớp metadata đã xác nhận, kiểm tra lại payload cloud."
                                } else {
                                    "SYNC_TRACE newer_revision_refresh session=${sessionId.takeLast(8)} " +
                                        "localRevision=${localMeta.revision} remoteRevision=${selected.revision}."
                                }
                            )
                            onDiagnostic(
                                "SYNC_TRACE refresh_start session=${sessionId.takeLast(8)} " +
                                    "localRevision=${localMeta.revision} remoteRevision=${selected.revision} " +
                                    "audioUriScheme=${runCatching { Uri.parse(canonical.audioUri).scheme }.getOrNull() ?: "unknown"}"
                            )
                            var refreshOutcome = "unknown"
                            try {
                                val restored = restoreSelected(selected, canonical.audioUri, key, provider)
                                check(restored.audioUri.toString() == canonical.audioUri) {
                                    "Khôi phục đã đổi URI của phiên đang liên kết; từ chối tạo bản ghi/file thay thế."
                                }
                                refreshed++
                                canonicalTranscript = restored.transcript
                                refreshOutcome = "success"
                                onDiagnostic(
                                    "SYNC_TRACE refresh_success session=${sessionId.takeLast(8)} " +
                                        "appliedRevision=${selected.revision} workspaceItems=" +
                                        "${restored.workspace.timedNotes.size + restored.workspace.personalReviewNotes.size + restored.workspace.segmentAnnotations.size + restored.workspace.transcriptHighlights.size} " +
                                        "transcriptSegments=${restored.transcript.size}"
                                )
                            } catch (error: kotlinx.coroutines.CancellationException) {
                                refreshOutcome = "cancelled"
                                throw error
                            } catch (error: Throwable) {
                                safeToConsolidate = false
                                failed++
                                refreshOutcome = "failed"
                                val causes = generateSequence(error as Throwable?) { it.cause }
                                    .take(6)
                                    .joinToString(" <- ") { cause ->
                                        "${cause.javaClass.simpleName}:${cause.localizedMessage?.take(220) ?: "no-message"}"
                                    }
                                onDiagnostic(
                                    "SYNC_TRACE refresh_failure session=${sessionId.takeLast(8)} " +
                                        "localRevision=${localMeta.revision} remoteRevision=${selected.revision} " +
                                        "causeChain=$causes"
                                )
                                onDiagnostic(
                                    "Không cập nhật được phiên đã liên kết …${sessionId.takeLast(8)}; " +
                                        "giữ nguyên dữ liệu cục bộ. Chi tiết: ${error.localizedMessage ?: error.javaClass.simpleName}."
                                )
                            } finally {
                                onDiagnostic(
                                    "SYNC_TRACE refresh_end session=${sessionId.takeLast(8)} " +
                                        "localRevision=${localMeta.revision} remoteRevision=${selected.revision} outcome=$refreshOutcome"
                                )
                            }
                        }
                    }
                    // Run local duplicate detection on every pass, not only after a newer
                    // remote revision. Equal revisions must not suppress local cleanup.
                    if (safeToConsolidate) {
                        consolidated += consolidateExactAudioDuplicates(
                            canonical.audioUri, canonicalTranscript
                        )
                    }
                    continue
                }
                remoteOnly++
                if (identity != null && identity in localDuplicateIdentities) {
                    // "Already present" must also persist the Vault identity locally.
                    // Otherwise a later remote deletion cannot identify this legacy
                    // local-only copy, and the next upload may publish it again.
                    val localMatch = localSessions
                        .filter { exactDuplicateKeyForLocal(it) == identity }
                        .maxByOrNull { it.updatedAt }
                    if (localMatch != null) {
                        val localFingerprint = fingerprintForLocalSession(localMatch)
                        if (localFingerprint != null) {
                            val createdAt = com.donglq.meetingnote.meetingCreatedAt(
                                localMatch.audioName, localMatch.audioUri
                            ).takeIf { it > 0L }
                                ?: selected.manifest.optLong("createdAt", localMatch.updatedAt)
                            writeSyncMetadata(
                                localMatch.audioUri,
                                SyncMetadata(sessionId, selected.revision, localFingerprint, createdAt)
                            )
                            onDiagnostic("Đã liên kết ghi chú cục bộ có nội dung trùng khớp với phiên Vault; lưu định danh để nhận lệnh xóa về sau.")
                        } else {
                            onDiagnostic("Có ghi chú trùng nội dung nhưng chưa đọc được audio để xác minh; chưa tự tạo liên kết.")
                        }
                    }
                    alreadyPresent++
                    continue
                }
                runCatching { restoreSelected(selected, null, key, provider) }
                    .onSuccess { restored ->
                        imported++
                        identity?.let(localDuplicateIdentities::add)
                        consolidated += consolidateExactAudioDuplicates(
                            restored.audioUri.toString(), restored.transcript
                        )
                    }
                    .onFailure { error ->
                        failed++
                        val causeChain = generateSequence(error as Throwable?) { it.cause }
                            .take(6)
                            .joinToString(" <- ") { cause ->
                                "${cause.javaClass.simpleName}:${cause.localizedMessage?.take(180) ?: "no-message"}"
                            }
                        onDiagnostic(
                            "SYNC_TRACE import_failure session=${sessionId.takeLast(8)} " +
                                "revision=${selected.revision} causeChain=$causeChain"
                        )
                        onDiagnostic(
                            "Không khôi phục được phiên Vault …${sessionId.takeLast(8)}; " +
                                "dữ liệu cục bộ hiện có được giữ nguyên."
                        )
                    }
            }
            if (refreshed > 0 || consolidated > 0) {
                onDiagnostic("Đã cập nhật $refreshed phiên từ bản OneDrive mới hơn; hợp nhất an toàn $consolidated bản ghi trùng audio.")
            }
            onDiagnostic(
                "SYNC_TRACE import_summary remoteSessions=$remoteSessions imported=$imported " +
                    "alreadyPresent=$alreadyPresent refreshed=$refreshed conflicts=$conflicts failed=$failed " +
                    "localLinked=$localLinked localLinkedRecords=$localLinkedRecords localMissingRemote=$localMissingRemote"
            )
            onDiagnostic("Đã quét xong danh mục: $remoteSessions phiên; nhận mới $imported; cập nhật $refreshed; hợp nhất $consolidated; bản ghi liên kết trùng trước xử lý $localDuplicateLinks; lỗi nhập/cập nhật từ cloud $failed.")
            VaultImportSummary(imported, alreadyPresent, conflicts, failed, remoteSessions, localLinked, remoteOnly,
                localSessions.size, localUnlinked, localMissingRemote, localLinkedRecords, localDuplicateLinks)
        } finally {
            key.fill(0)
            provider.close()
        }
            }
        } finally {
            VaultOperationCoordinator.mutex.unlock()
        }
    }

    /**
     * Read-only local-to-Vault link diagnostics. Meeting titles and filenames stay on device.
     */
    suspend fun inspectVaultLinks(): List<VaultLinkGroup> = VaultOperationCoordinator.withMeasuredLock("inspect-links", onDiagnostic) { withContext(Dispatchers.IO) {
        check(vault.hasVault()) { "Thiết bị chưa thiết lập hoặc khôi phục kho mã hóa." }
        val key = vault.unlockOnThisDevice()
        val provider = graphProvider
        try {
            val remote = findRemoteManifests(provider, key).groupBy { it.sessionId }
            val remotePayloadCache = mutableMapOf<String, FingerprintBreakdown>()
            val linked = mutableListOf<Pair<String, VaultLocalRecord>>()
            val localSessions = com.donglq.meetingnote.listSavedMeetingSessions(app)
            for (session in localSessions) {
                val metadata = readSyncMetadata(session.audioUri) ?: continue
                val versions = remote[metadata.sessionId] ?: continue
                val latestRevision = versions.maxOfOrNull { it.revision } ?: metadata.revision
                val comparison = runCatching {
                    val latestHeads = versions.filter { it.revision == latestRevision }
                    val latest = resolveEquivalentHead(latestHeads, key, provider)
                    val remotePayload = remotePayloadCache[metadata.sessionId] ?: inspectManifestPayload(
                        latest, key, provider, forceRecompute = true
                    ).also { remotePayloadCache[metadata.sessionId] = it }
                    val localPayload = fingerprintBreakdownForLocalUri(
                        session.audioUri,
                        loadMeetingWorkspace(app, session.audioUri),
                        readTranscriptDraft(session.audioUri)
                    )
                    val different = buildList {
                        if (localPayload.audioFingerprint != remotePayload.audioFingerprint) add("audio")
                        if (localPayload.workspaceFingerprint != remotePayload.workspaceFingerprint) add("workspace")
                        if (localPayload.transcriptFingerprint != remotePayload.transcriptFingerprint) add("transcript")
                    }
                    val metadataState = if (metadata.fingerprint == localPayload.combinedFingerprint) {
                        "metadata hiện tại"
                    } else {
                        "metadata fingerprint cũ"
                    }
                    if (different.isEmpty()) "Payload khớp · $metadataState"
                    else "Payload khác: ${different.joinToString(", ")} · $metadataState"
                }.getOrElse { "Chưa đối chiếu được (${it.javaClass.simpleName})" }
                linked += metadata.sessionId to VaultLocalRecord(
                    title = session.title.ifBlank { "(Chưa đặt tiêu đề)" },
                    audioName = session.audioName,
                    noteCount = session.noteCount,
                    hasTranscript = session.hasTranscript,
                    localRevision = metadata.revision,
                    remoteRevision = latestRevision,
                    updatedAt = session.updatedAt,
                    fingerprintStatus = comparison
                )
            }
            linked.groupBy({ it.first }, { it.second })
                .map { (sessionId, records) ->
                    val latestRevision = remote[sessionId]?.maxOfOrNull { it.revision } ?: 0L
                    VaultLinkGroup(
                        sessionIdHint = sessionId.takeLast(8),
                        remoteRevision = latestRevision,
                        localRecords = records.sortedByDescending { it.updatedAt }
                    )
                }
                .sortedWith(compareByDescending<VaultLinkGroup> { it.localRecords.size }
                    .thenBy { it.sessionIdHint })
        } finally {
            key.fill(0)
            provider.close()
        }
    } }

    /**
     * Apply received tombstones to already-present local copies.
     *
     * A remote URI hash belongs to the deleting device, so it cannot identify the
     * corresponding local URI on this device. The shared Vault session ID is
     * authoritative even if the local payload was edited while offline; a matching
     * legacy fingerprint is used only when no shared session ID is available.
     */
    private fun applyRemoteTombstonesToLocalSessions(): Int {
        val tombstones = DeletedSessionStore.all(app)
        if (tombstones.isEmpty()) return 0

        val sessions = com.donglq.meetingnote.listSavedMeetingSessions(app)
        var deleted = 0
        var matchedBySessionId = 0
        var matchedByUriHash = 0
        var matchedByFingerprint = 0
        var unmatched = 0
        onDiagnostic("Đối chiếu dấu xóa: ${tombstones.size} marker với ${sessions.size} ghi chú cục bộ.")
        for (session in sessions) {
            // A local note can lose its sync metadata after an older duplicate-link
            // repair. It must still be checked against fingerprint-bearing tombstones:
            // the authenticated payload fingerprint is sufficient to identify the
            // deleted copy without relying on the missing Vault session ID.
            val metadata = readSyncMetadata(session.audioUri)
            val localUriHash = DeletedSessionStore.uriHash(session.audioUri)
            // A shared Vault session ID is authoritative even if the local payload
            // was edited offline after another device deleted the session.
            val exactSessionDeletion = metadata != null &&
                tombstones.any { it.sessionId.isNotBlank() && it.sessionId == metadata.sessionId }
            // URI hashes are device-local, but remain exact for the device that
            // originated the delete.
            val exactUriDeletion = tombstones.any { it.uriHash.isNotBlank() && it.uriHash == localUriHash }
            if (exactSessionDeletion || exactUriDeletion) {
                if (exactSessionDeletion) matchedBySessionId++
                if (exactUriDeletion) matchedByUriHash++
                onDiagnostic("Dấu xóa khớp định danh cục bộ (${if (exactSessionDeletion) "sessionId" else "URI"}); xóa bản ghi …${localUriHash.takeLast(6)}.")
                deleteSavedMeetingSession(app, session.audioUri)
                metadataFile(session.audioUri).delete()
                deleted++
                continue
            }
            // Do not use the persisted metadata fingerprint as a gate: it may be
            // stale after an earlier migration or partial sync. Recompute the current
            // payload and compare it with every fingerprint tombstone. Session ID remains
            // the authoritative match even when the local payload was edited offline.
            val candidates = tombstones.filter { tombstone ->
                (metadata != null && tombstone.sessionId.isNotBlank() &&
                    tombstone.sessionId == metadata.sessionId) ||
                    tombstone.fingerprint.isNotBlank()
            }
            if (candidates.isEmpty()) continue

            val currentFingerprints = runCatching {
                val workspace = loadMeetingWorkspace(app, session.audioUri)
                val transcript = readTranscriptDraft(session.audioUri)
                setOf(
                    fingerprintForLocalUri(session.audioUri, workspace, transcript),
                    // Preserve whole-note deletion behavior across the annotation-ID
                    // migration: old tombstones may carry either historical serializer.
                    fingerprintForLocalUri(
                        session.audioUri, workspace, transcript, preIdentityWorkspace = true
                    ),
                    fingerprintForLocalUri(
                        session.audioUri, workspace, transcript, legacyWorkspaceOrder = true
                    )
                )
            }.getOrDefault(emptySet())

            val actions = candidates.flatMap { tombstone ->
                val fingerprintsToCheck = if (tombstone.fingerprint.isNotBlank()) {
                    currentFingerprints.ifEmpty { setOf("") }
                } else {
                    setOf("")
                }
                fingerprintsToCheck.map { localFingerprint ->
                    classifyLocalTombstoneMatch(
                        localSessionId = metadata?.sessionId.orEmpty(),
                        localFingerprint = localFingerprint,
                        tombstoneSessionId = tombstone.sessionId,
                        tombstoneFingerprint = tombstone.fingerprint
                    )
                }
            }
            when {
                actions.any { it == LocalTombstoneAction.DELETE } -> {
                    matchedByFingerprint++
                    onDiagnostic("Dấu xóa khớp fingerprint nội dung; xóa bản ghi …${localUriHash.takeLast(6)}.")
                    // Use the same app-owned deletion path as an explicit local delete.
                    deleteSavedMeetingSession(app, session.audioUri)
                    metadataFile(session.audioUri).delete()
                    deleted++
                }
                else -> {
                    unmatched++
                    onDiagnostic("Chưa khớp dấu xóa cho bản ghi …${localUriHash.takeLast(6)} (metadata=${if (metadata == null) "thiếu" else "có"}, đã thử ${currentFingerprints.size} fingerprint).")
                }
            }
        }
        onDiagnostic("Kết quả đối chiếu dấu xóa: xóa $deleted; khớp sessionId $matchedBySessionId; khớp URI $matchedByUriHash; khớp fingerprint $matchedByFingerprint; chưa khớp $unmatched.")
        return deleted
    }

    /**
     * Replicates deletion markers through the encrypted Vault namespace.
     * Markers contain only an opaque Vault session ID, a one-way local-URI hash,
     * and a timestamp. They are encrypted with the same Vault key/AAD as manifests.
     *
     * Download/merge happens before upload/import/restore decisions so a device
     * cannot resurrect a session merely because its local catalog is stale.
     * Cloud session/audio objects are deliberately never deleted.
     */
    private suspend fun syncDeletionTombstones(
        provider: OneDriveGraphStorageProvider,
        key: ByteArray
    ) {
        if (deletionTombstonesSynchronized) return
        val remoteDeletedIds = mutableSetOf<String>()
        val remoteDeletedFingerprints = mutableSetOf<String>()
        // Keep full identities: a legacy sessionId-only marker does not cover a
        // richer local tombstone that also knows the content fingerprint.
        val remoteMarkers = mutableListOf<DeletionMarkerIdentity>()
        var remoteMarkerCount = 0
        var publishedMarkerCount = 0
        val remoteObjects = getRemoteObjectSnapshot(provider)
        val cacheScope = provider.deltaScope()
        val keyFingerprint = sha256Hex(key)
        var parsedMarkerCacheHits = 0
        for (remote in remoteObjects) {
            // Typed IDs let us skip audio chunks and session manifests here.
            // Legacy untyped IDs can also be 2 MiB audio chunks. Deletion markers
            // are tiny metadata objects, so never download large untyped objects
            // during tombstone discovery.
            // All supported deletion markers use the reserved d_ prefix. Do not
            // download untyped legacy objects here: they may be large encrypted
            // manifests/audio fragments and are not deletion markers.
            if (!remote.objectId.startsWith("d_")) continue
            val parsedCacheKey = remoteMetadataCacheKey(cacheScope, keyFingerprint, remote.objectId)
            val parsedMarker = parsedDeletionMarkerCache.get(parsedCacheKey, remote.revision)
            if (parsedMarker != null) {
                remoteMarkers += DeletionMarkerIdentity(
                    parsedMarker.sessionId, parsedMarker.uriHash, parsedMarker.fingerprint
                )
                remoteMarkerCount++
                parsedMarkerCacheHits++
                if (parsedMarker.sessionId.isNotBlank()) remoteDeletedIds += parsedMarker.sessionId
                if (parsedMarker.fingerprint.isNotBlank()) remoteDeletedFingerprints += parsedMarker.fingerprint
                DeletedSessionStore.add(app, DeletedSessionStore.Tombstone(
                    sessionId = parsedMarker.sessionId,
                    uriHash = parsedMarker.uriHash,
                    deletedAt = parsedMarker.deletedAt,
                    fingerprint = parsedMarker.fingerprint
                ))
                continue
            }
            val cachedCiphertext = readCachedManifestCiphertext(remote)
            var encrypted = cachedCiphertext ?: try {
                provider.downloadObject(remote.objectId)
            } catch (missing: GraphObjectNotFoundException) {
                // The persisted Delta snapshot can outlive an old marker that was
                // physically removed from OneDrive. A confirmed 404 is not a new
                // deletion instruction: prune only this stale cloud-catalog entry,
                // retain every local tombstone, and continue syncing other markers.
                val pruned = graphDeltaCatalogStore.removeConfirmedMissingObject(provider, remote.objectId)
                onDiagnostic(
                    "Vault: OneDrive xác nhận marker …${remote.objectId.takeLast(8)} không còn tồn tại (HTTP 404); " +
                        if (pruned) "đã loại tham chiếu cũ khỏi danh mục Delta, giữ nguyên lịch sử dấu xóa cục bộ."
                        else "tham chiếu đã cũ; giữ nguyên lịch sử dấu xóa cục bộ."
                )
                continue
            }
            var usedCachedCiphertext = cachedCiphertext != null
            val plain = try {
                VaultCrypto.decryptObject(key, encrypted, MANIFEST_AAD)
            } catch (_: Exception) {
                encrypted.fill(0)
                if (cachedCiphertext == null) continue
                onDiagnostic("Vault: Cache dấu xóa không hợp lệ; tải lại marker …${remote.objectId.takeLast(8)}.")
                usedCachedCiphertext = false
                encrypted = try {
                    provider.downloadObject(remote.objectId)
                } catch (missing: GraphObjectNotFoundException) {
                    val pruned = graphDeltaCatalogStore.removeConfirmedMissingObject(provider, remote.objectId)
                    onDiagnostic(
                        "Vault: Cache marker không hợp lệ và OneDrive xác nhận marker …${remote.objectId.takeLast(8)} không còn tồn tại (HTTP 404); " +
                            if (pruned) "đã loại tham chiếu cũ khỏi danh mục Delta, giữ nguyên lịch sử dấu xóa cục bộ."
                            else "giữ nguyên lịch sử dấu xóa cục bộ."
                    )
                    continue
                }
                try {
                    VaultCrypto.decryptObject(key, encrypted, MANIFEST_AAD)
                } catch (_: Exception) {
                    encrypted.fill(0)
                    continue
                }
            }
            if (!usedCachedCiphertext) {
                runCatching { writeCachedManifestCiphertext(remote, encrypted) }
                    .onFailure { onDiagnostic("Vault: Không lưu được cache dấu xóa; vẫn tiếp tục đồng bộ.") }
            }
            encrypted.fill(0)
            try {
                if (plain.size <= MANIFEST_MAGIC.size ||
                    !plain.copyOfRange(0, MANIFEST_MAGIC.size).contentEquals(MANIFEST_MAGIC)
                ) continue
                val marker = JSONObject(
                    String(plain, MANIFEST_MAGIC.size, plain.size - MANIFEST_MAGIC.size, Charsets.UTF_8)
                )
                if (marker.optString("format") != "MN-DELETE-1") continue
                val sessionId = marker.optString("sessionId")
                val fingerprint = marker.optString("fingerprint")
                val uriHash = marker.optString("uriHash")
                // Preserve URI-only legacy markers too. They cannot match a remote
                // manifest alias, but dropping them would lose deletion history.
                if (sessionId.isBlank() && fingerprint.isBlank() && uriHash.isBlank()) continue
                val deletedAt = marker.optLong("deletedAt", remote.modifiedAtEpochMillis ?: System.currentTimeMillis())
                remoteMarkers += DeletionMarkerIdentity(sessionId, uriHash, fingerprint)
                remoteMarkerCount++
                parsedDeletionMarkerCache.put(
                    parsedCacheKey,
                    remote.revision,
                    CachedDeletionMarker(sessionId, uriHash, fingerprint, deletedAt)
                )
                if (sessionId.isNotBlank()) remoteDeletedIds += sessionId
                if (fingerprint.isNotBlank()) remoteDeletedFingerprints += fingerprint
                DeletedSessionStore.add(app, DeletedSessionStore.Tombstone(
                    sessionId = sessionId,
                    uriHash = uriHash,
                    deletedAt = deletedAt,
                    fingerprint = fingerprint
                ))
            } catch (_: Exception) {
                // Ignore unrelated or malformed encrypted objects.
            } finally {
                plain.fill(0)
            }
        }

        // Fingerprints remain a legacy fallback for matching local copies and for
        // suppressing exact-content manifests during import. Do not scan/decrypt every
        // remote manifest just to expand fingerprint aliases during marker discovery.
        // Publish locally known tombstones not already represented in the Vault.
        // IDs are random and each marker is immutable; retries after interruption are safe.
        for (tombstone in DeletedSessionStore.all(app)) {
            val sessionId = tombstone.sessionId
            val fingerprint = tombstone.fingerprint
            if (sessionId.isBlank() && fingerprint.isBlank() && tombstone.uriHash.isBlank()) continue
            val requiredIdentity = DeletionMarkerIdentity(sessionId, tombstone.uriHash, fingerprint)
            // Publish an enriched marker when an older marker has the same sessionId
            // but is missing its fingerprint. That fingerprint is what blocks aliases.
            if (remoteMarkers.any { existing -> DeletionMarkerCoverage.covers(existing, requiredIdentity) }) continue
            val marker = JSONObject()
                .put("format", "MN-DELETE-1")
                .put("sessionId", sessionId)
                .put("uriHash", tombstone.uriHash)
                .put("deletedAt", tombstone.deletedAt)
                .put("fingerprint", fingerprint)
            val plain = MANIFEST_MAGIC + marker.toString().toByteArray(Charsets.UTF_8)
            val encrypted = try {
                VaultCrypto.encryptObject(key, plain, MANIFEST_AAD)
            } finally {
                plain.fill(0)
            }
            try {
                provider.uploadObject(newObjectId("d"), encrypted)
                publishedMarkerCount++
                remoteMarkers += requiredIdentity
                if (sessionId.isBlank()) {
                    onDiagnostic("Đã đồng bộ dấu xóa không có sessionId Vault; URI/fingerprint được giữ trong marker mã hóa.")
                }
                if (sessionId.isNotBlank()) remoteDeletedIds += sessionId
                if (fingerprint.isNotBlank()) remoteDeletedFingerprints += fingerprint
            } finally {
                encrypted.fill(0)
            }
        }
        // Keep this phase marker-only. Walking manifests and deleting chunk objects
        // here couples deletion propagation to a full payload scan and can exhaust
        // the Microsoft session. Cloud garbage collection must run as a separate,
        // resumable maintenance task after every device has observed the marker.
        if (remoteDeletedIds.isNotEmpty()) {
            onDiagnostic("Đã phát hành/nhận dấu xóa cho ${remoteDeletedIds.size} phiên; chưa dọn object dữ liệu OneDrive trong luồng đồng bộ chính.")
        }
        onDiagnostic("Dấu xóa Vault: đọc $remoteMarkerCount marker từ OneDrive ($parsedMarkerCacheHits dùng cache eTag); phát hành $publishedMarkerCount marker mới/bổ sung; nhận diện ${remoteDeletedIds.size} sessionId và ${remoteDeletedFingerprints.size} fingerprint.")
        deletionTombstonesSynchronized = true
    }

    private suspend fun getRemoteObjectSnapshot(
        provider: OneDriveGraphStorageProvider
    ): List<com.donglq.meetingnote.sync.provider.RemoteObject> {
        remoteObjectSnapshot?.let { return it }
        if (!shouldContinueAutoSync()) throw kotlinx.coroutines.CancellationException("Auto Sync đã tắt.")
        onDiagnostic("Đang cập nhật danh mục OneDrive bằng Graph Delta…")
        val objects = graphDeltaCatalogStore.refresh(provider)
        onDiagnostic("Graph Delta: danh mục cục bộ có ${objects.size} object sau khi áp dụng thay đổi; checkpoint đã lưu an toàn.")
        return objects.also { remoteObjectSnapshot = it }
    }

    private suspend fun findRemoteManifests(
        provider: OneDriveGraphStorageProvider,
        key: ByteArray
    ): List<RemoteManifest> {
        remoteManifestSnapshot?.let { return it }
        val found = mutableListOf<RemoteManifest>()
        val candidates = mutableListOf<Pair<com.donglq.meetingnote.sync.provider.RemoteObject, String>>()
        var skippedLargeLegacyObjects = 0
        val objects = getRemoteObjectSnapshot(provider)
        val cacheScope = provider.deltaScope()
        val keyFingerprint = sha256Hex(key)
        var parsedManifestCacheHits = 0

        // Reuse parsed manifests immediately; fetch/decrypt cache misses with a small
        // bounded worker pool instead of making hundreds of serial Graph round trips.
        for (remote in objects) {
            if (!shouldContinueAutoSync()) throw kotlinx.coroutines.CancellationException("Auto Sync đã tắt.")
            if (remote.objectId.startsWith("c_") || remote.objectId.startsWith("d_")) continue
            if (!remote.objectId.startsWith("m_") && remote.sizeBytes > LEGACY_MANIFEST_PROBE_LIMIT_BYTES) {
                skippedLargeLegacyObjects++
                continue
            }
            val cacheKey = remoteMetadataCacheKey(cacheScope, keyFingerprint, remote.objectId)
            val cached = parsedManifestCache.get(cacheKey, remote.revision)
            if (cached != null) {
                found += cached.copy(remote = remote)
                parsedManifestCacheHits++
            } else {
                candidates += remote to cacheKey
            }
        }

        if (candidates.isNotEmpty()) {
            onDiagnostic("Vault: Đang xử lý ${candidates.size} manifest chưa có cache; tối đa 8 lượt tải song song.")
            val completed = AtomicInteger(0)
            val permits = Semaphore(8)
            val parsed = coroutineScope {
                candidates.map { (remote, parsedCacheKey) ->
                    async(Dispatchers.IO) {
                        permits.withPermit {
                            try {
                                if (!shouldContinueAutoSync()) {
                                    throw kotlinx.coroutines.CancellationException("Auto Sync đã tắt.")
                                }
                                val cachedCiphertext = readCachedManifestCiphertext(remote)
                                var encrypted = cachedCiphertext ?: try {
                                    provider.downloadObject(remote.objectId)
                                } catch (missing: GraphObjectNotFoundException) {
                                    val pruned = graphDeltaCatalogStore.removeConfirmedMissingObject(provider, remote.objectId)
                                    onDiagnostic(
                                        "Vault: OneDrive xác nhận manifest …${remote.objectId.takeLast(8)} không còn tồn tại (HTTP 404); " +
                                            if (pruned) "đã loại tham chiếu cũ khỏi danh mục Delta, không xóa dữ liệu cuộc họp cục bộ."
                                            else "tham chiếu đã cũ; dữ liệu cuộc họp cục bộ được giữ nguyên."
                                    )
                                    return@withPermit null
                                }
                                var usedCachedCiphertext = cachedCiphertext != null
                                val plain = try {
                                    VaultCrypto.decryptObject(key, encrypted, MANIFEST_AAD)
                                } catch (_: Exception) {
                                    encrypted.fill(0)
                                    if (cachedCiphertext == null) return@withPermit null
                                    encrypted = try {
                                        provider.downloadObject(remote.objectId)
                                    } catch (missing: GraphObjectNotFoundException) {
                                        val pruned = graphDeltaCatalogStore.removeConfirmedMissingObject(provider, remote.objectId)
                                        onDiagnostic(
                                            "Vault: Cache manifest không hợp lệ và OneDrive xác nhận manifest …${remote.objectId.takeLast(8)} không còn tồn tại (HTTP 404); " +
                                                if (pruned) "đã loại tham chiếu cũ khỏi danh mục Delta, không xóa dữ liệu cuộc họp cục bộ."
                                                else "tham chiếu đã cũ; dữ liệu cuộc họp cục bộ được giữ nguyên."
                                        )
                                        return@withPermit null
                                    }
                                    usedCachedCiphertext = false
                                    try {
                                        VaultCrypto.decryptObject(key, encrypted, MANIFEST_AAD)
                                    } catch (_: Exception) {
                                        encrypted.fill(0)
                                        return@withPermit null
                                    }
                                }
                                if (!usedCachedCiphertext) {
                                    runCatching { writeCachedManifestCiphertext(remote, encrypted) }
                                }
                                encrypted.fill(0)
                                val item = try {
                                    if (plain.size <= MANIFEST_MAGIC.size ||
                                        !plain.copyOfRange(0, MANIFEST_MAGIC.size).contentEquals(MANIFEST_MAGIC)
                                    ) {
                                        null
                                    } else {
                                        val manifest = JSONObject(
                                            String(plain, MANIFEST_MAGIC.size, plain.size - MANIFEST_MAGIC.size, Charsets.UTF_8)
                                        )
                                        val format = manifest.optString("format")
                                        if (format != "MN-SESSION-1" && format != "MN-SESSION-2") {
                                            null
                                        } else {
                                            val sessionId = manifest.optString("sessionId").takeIf { it.isNotBlank() }
                                                ?: remote.objectId
                                            val revision = manifest.optLong("revision", 1L).coerceAtLeast(1L)
                                            val updatedAt = maxOf(
                                                manifest.optLong("updatedAt", 0L),
                                                remote.modifiedAtEpochMillis ?: 0L
                                            )
                                            RemoteManifest(remote, manifest, sessionId, revision, updatedAt)
                                        }
                                    }
                                } catch (_: Exception) {
                                    null
                                } finally {
                                    plain.fill(0)
                                }
                                if (item != null) parsedManifestCache.put(parsedCacheKey, remote.revision, item)
                                item
                            } finally {
                                val count = completed.incrementAndGet()
                                if (count == 1 || count % 50 == 0 || count == candidates.size) {
                                    onDiagnostic("Vault: Đã xử lý $count/${candidates.size} manifest cache miss.")
                                }
                            }
                        }
                    }
                }.awaitAll()
            }
            found.addAll(parsed.filterNotNull())
        }

        if (skippedLargeLegacyObjects > 0) {
            onDiagnostic("Vault: Bỏ qua $skippedLargeLegacyObjects object Vault đời cũ dung lượng lớn trong quét nền.")
        }
        onDiagnostic("Vault: Đã nhận diện ${found.size} manifest; cache eTag dùng lại $parsedManifestCacheHits manifest; tải/giải mã mới ${candidates.size}; bỏ qua $skippedLargeLegacyObjects object legacy lớn.")
        return found.toList().also { remoteManifestSnapshot = it }
    }

    /**
     * Cache only encrypted manifest bytes, keyed by opaque object ID and Graph eTag.
     * The cache never contains decrypted meeting data or Vault keys. A cache miss,
     * missing eTag, corruption, or changed eTag falls back to Graph transparently.
     */
    private fun manifestCacheFile(remote: com.donglq.meetingnote.sync.provider.RemoteObject): File {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(remote.objectId.toByteArray(Charsets.UTF_8))
            .take(16).joinToString("") { "%02x".format(it) }
        return File(File(app.filesDir, "remote_manifest_cache").apply { mkdirs() }, "$digest.json")
    }

    private fun readCachedManifestCiphertext(
        remote: com.donglq.meetingnote.sync.provider.RemoteObject
    ): ByteArray? {
        val eTag = remote.revision?.takeIf { it.isNotBlank() } ?: return null
        return runCatching {
            val file = manifestCacheFile(remote)
            if (!file.isFile) return null
            val json = JSONObject(file.readText(Charsets.UTF_8))
            if (json.optString("eTag") != eTag) return null
            Base64.getDecoder().decode(json.getString("ciphertext"))
        }.getOrNull()
    }

    private fun writeCachedManifestCiphertext(
        remote: com.donglq.meetingnote.sync.provider.RemoteObject,
        ciphertext: ByteArray
    ) {
        val eTag = remote.revision?.takeIf { it.isNotBlank() } ?: return
        val file = manifestCacheFile(remote)
        val temporary = File(file.parentFile, file.name + ".tmp")
        try {
            temporary.writeText(
                JSONObject().put("eTag", eTag)
                    .put("ciphertext", Base64.getEncoder().encodeToString(ciphertext)).toString(),
                Charsets.UTF_8
            )
            if (!temporary.renameTo(file)) {
                file.writeText(temporary.readText(Charsets.UTF_8), Charsets.UTF_8)
                temporary.delete()
            }
        } finally {
            temporary.delete()
        }
    }

    private fun transcriptFromManifest(item: RemoteManifest): List<TranscriptSegment> {
        val array = item.manifest.optJSONArray("transcript") ?: JSONArray()
        return buildList {
            for (index in 0 until array.length()) {
                val segment = array.optJSONObject(index) ?: continue
                add(
                    TranscriptSegment(
                        segment.optLong("startMs"), segment.optLong("endMs"),
                        segment.optString("text"),
                        segment.optString("speakerId").takeIf { it.isNotBlank() && it != "null" }
                    )
                )
            }
        }
    }

    /** Returns the most complete sequence only when every shorter sequence is an exact ordered subset. */
    private fun mergeCompatibleTranscripts(
        variants: List<List<TranscriptSegment>>
    ): List<TranscriptSegment>? {
        val distinct = variants.distinct()
        if (distinct.isEmpty()) return emptyList()
        fun isOrderedSubset(shorter: List<TranscriptSegment>, longer: List<TranscriptSegment>): Boolean {
            if (shorter.isEmpty()) return true
            var cursor = 0
            for (segment in longer) {
                if (segment == shorter[cursor]) {
                    cursor++
                    if (cursor == shorter.size) return true
                }
            }
            return false
        }
        val longest = distinct.maxByOrNull { it.size } ?: return emptyList()
        return if (distinct.all { candidate ->
            candidate === longest || candidate == longest || isOrderedSubset(candidate, longest)
        }) longest else null
    }

    private fun mergeWorkspaceVariants(
        workspaces: List<MeetingWorkspace>,
        transcriptText: String
    ): MeetingWorkspace {
        require(workspaces.isNotEmpty()) { "Không có workspace để hợp nhất." }
        fun mergeText(values: List<String>, separator: String): String =
            values.map { it.trim() }.filter { it.isNotEmpty() }.distinct().joinToString(separator)

        val deletedIds = workspaces.flatMap { it.deletedAnnotationIds }.toSet()
        val annotations = linkedMapOf<String, SegmentAnnotation>()
        workspaces.forEach { candidate ->
            candidate.segmentAnnotations.filterValues { it.id !in deletedIds }.forEach { (key, value) ->
                val previous = annotations[key]
                annotations[key] = if (previous == null) value else SegmentAnnotation(
                    note = mergeText(listOf(previous.note, value.note), "\n"),
                    category = previous.category.ifBlank { value.category },
                    highlighted = previous.highlighted || value.highlighted,
                    hashtags = mergeText(
                        (previous.hashtags + " " + value.hashtags)
                            .split(Regex("[,;\\s]+")).filter { it.isNotBlank() },
                        ", "
                    ),
                    id = previous.id
                )
            }
        }

        val mergedHighlights = workspaces.flatMap { it.transcriptHighlights }
            .distinctBy { it.id }
            .filterNot { it.id in deletedIds }
            .sortedWith(compareBy<TranscriptHighlight> { it.start }.thenBy { it.end }.thenBy { it.colorHex })
        // The important-content panel is a projection of live highlight objects. Rebuild
        // it from the surviving source ranges instead of unioning stale text lines from
        // another device after one of those highlights was explicitly deleted.
        val notes = if (workspaces.any { it.transcriptHighlights.isNotEmpty() }) {
            mergedHighlights.asSequence()
                .filter { it.colorHex != "__STRIKE__" && it.start >= 0 &&
                    it.end <= transcriptText.length && it.end > it.start }
                .map { transcriptText.substring(it.start, it.end).trim().replace(Regex("\\s+"), " ") }
                .filter { it.isNotBlank() }
                .joinToString("\n")
        } else {
            mergeText(workspaces.map { it.notes }, "\n\n--- Nội dung từ thiết bị khác ---\n\n")
        }

        val titles = workspaces.map { it.title }.filter { it.isNotBlank() }.distinct()
        val keywords = workspaces.flatMap { it.keywords.split(Regex("[,;\\s]+")) }
            .map { it.trim() }.filter { it.isNotBlank() }.distinct()
        return MeetingWorkspace(
            title = titles.firstOrNull().orEmpty(),
            notes = notes,
            keywords = keywords.joinToString(", "),
            timedNotes = workspaces.flatMap { it.timedNotes }.distinctBy { it.id }
                .filterNot { it.id in deletedIds }
                .sortedWith(compareBy<TimedMeetingNote> { it.timestampMs }.thenBy { it.text }),
            segmentAnnotations = annotations.toSortedMap(),
            personalReviewNotes = workspaces.flatMap { it.personalReviewNotes }.distinctBy { it.id }
                .filterNot { it.id in deletedIds },
            transcriptHighlights = mergedHighlights,
            deletedAnnotationIds = deletedIds
        )
    }

    private suspend fun resolveEquivalentHead(
        heads: List<RemoteManifest>,
        key: ByteArray,
        provider: OneDriveGraphStorageProvider
    ): RemoteManifest {
        require(heads.isNotEmpty()) { "Không tìm thấy phiên bản Vault." }
        if (heads.size == 1) return heads.single()
        val embeddedFingerprints = heads.map { it.manifest.optString("contentFingerprint") }
        if (embeddedFingerprints.all { it.isNotBlank() }) {
            check(embeddedFingerprints.distinct().size == 1) {
                "Có nhiều nhánh cùng phiên bản với nội dung khác nhau; dữ liệu cục bộ được giữ nguyên."
            }
        } else {
            // Legacy manifests have no authenticated content fingerprint. Compare their
            // decrypted manifest payloads only; audio is fetched only if a restore is needed.
            val manifestPayloads = heads.map { it.manifest.toString() }
            check(manifestPayloads.distinct().size == 1) {
                "Có nhiều nhánh Vault đời cũ cùng phiên bản với metadata khác nhau; không tự chọn để tránh nhầm dữ liệu."
            }
        }
        // Stable winner: newest timestamp, then object ID. No cloud object is deleted.
        return heads.sortedWith(
            compareByDescending<RemoteManifest> { it.updatedAt }
                .thenBy { it.remote.objectId }
        ).first()
    }

    /**
     * Bounded, read-only inventory. Never downloads audio chunks or large legacy objects.
     * Candidate metadata probing has a strict aggregate 16 MiB budget.
     */
    /** Full destructive reset: delete every remote Vault object, then app-owned local meeting data. */
    suspend fun resetAllMeetingData(): VaultResetReport = VaultOperationCoordinator.withMeasuredLock("reset-all-data", onDiagnostic) {
        withContext(Dispatchers.IO) {
            val provider = graphProvider
            var remoteDeleted = 0
            try {
                onDiagnostic("Đang đọc toàn bộ danh mục Vault trước khi xóa…")
                val remoteObjects = mutableListOf<com.donglq.meetingnote.sync.provider.RemoteObject>()
                var continuation: String? = null
                do {
                    val page = provider.listObjects(continuation)
                    remoteObjects += page.objects
                    continuation = page.continuationToken
                    onDiagnostic("Đã lập danh sách ${remoteObjects.size} object Vault…")
                } while (continuation != null)

                // Delete the complete snapshot. If any remote deletion fails, keep local notes intact.
                remoteObjects.distinctBy { it.objectId }.forEachIndexed { index, item ->
                    provider.deleteObject(item.objectId)
                    remoteDeleted++
                    if (remoteDeleted == 1 || remoteDeleted % 20 == 0 || remoteDeleted == remoteObjects.size) {
                        onDiagnostic("Đã xóa $remoteDeleted/${remoteObjects.size} object trên OneDrive…")
                    }
                }

                val directories = listOf("recordings", "workspaces", "transcripts", "workspace_events", "session_sync", "deleted_sessions", "remote_manifest_cache")
                var localFilesDeleted = 0
                directories.forEach { name ->
                    val directory = File(app.filesDir, name)
                    directory.listFiles()?.forEach { child ->
                        if (child.isDirectory) child.deleteRecursively() else child.delete()
                        localFilesDeleted++
                    }
                }
                val exportedNotesDeleted = runCatching { com.donglq.meetingnote.deleteAllPublicSessionFiles(app) }
                    .getOrElse { throw IllegalStateException("Vault OneDrive đã xóa, nhưng không dọn được bản xuất Music/mnote: ${it.localizedMessage}", it) }
                app.getSharedPreferences("meetingnote_sync", Context.MODE_PRIVATE).edit()
                    .putBoolean("auto_sync_enabled", false).apply()
                remoteObjectSnapshot = null
                remoteManifestSnapshot = null
                deletionTombstonesSynchronized = false
                parsedManifestCache.clear()
                parsedDeletionMarkerCache.clear()
                onDiagnostic("Đã xóa Vault từ xa và dữ liệu cuộc họp cục bộ; danh mục Delta trong bộ nhớ sẽ được làm mới ở lượt đồng bộ tiếp theo.")
                VaultResetReport(remoteDeleted, localFilesDeleted, exportedNotesDeleted)
            } finally {
                provider.close()
            }
        }
    }

    suspend fun inspectVaultInventory(): VaultInventoryReport = VaultOperationCoordinator.withMeasuredLock("inspect-inventory", onDiagnostic) { withContext(Dispatchers.IO) {
        check(vault.hasVault()) { "Thiết bị chưa thiết lập hoặc khôi phục kho mã hóa." }
        val key = vault.unlockOnThisDevice()
        val provider = graphProvider
        try {
            val objects = mutableListOf<com.donglq.meetingnote.sync.provider.RemoteObject>()
            var token: String? = null
            do {
                val page = provider.listObjects(token)
                objects += page.objects
                token = page.continuationToken
                onDiagnostic("Kiểm kê Vault: đã đọc ${objects.size} object metadata…")
            } while (token != null)

            var probeBudget = 16L * 1024L * 1024L
            var probedBytes = 0L
            val manifests = mutableListOf<RemoteManifest>()
            for (remote in objects) {
                if (remote.objectId.startsWith("c_") || remote.objectId.startsWith("d_")) continue
                if (remote.sizeBytes > LEGACY_MANIFEST_PROBE_LIMIT_BYTES) continue
                val estimated = remote.sizeBytes.coerceAtLeast(0L)
                if (estimated > probeBudget) continue
                probeBudget -= estimated
                probedBytes += estimated
                val encrypted = runCatching { provider.downloadObject(remote.objectId) }.getOrNull() ?: continue
                val plain = try {
                    VaultCrypto.decryptObject(key, encrypted, MANIFEST_AAD)
                } catch (_: Exception) {
                    encrypted.fill(0)
                    continue
                }
                encrypted.fill(0)
                try {
                    if (plain.size <= MANIFEST_MAGIC.size ||
                        !plain.copyOfRange(0, MANIFEST_MAGIC.size).contentEquals(MANIFEST_MAGIC)) continue
                    val manifest = JSONObject(String(plain, MANIFEST_MAGIC.size,
                        plain.size - MANIFEST_MAGIC.size, Charsets.UTF_8))
                    if (manifest.optString("format") !in setOf("MN-SESSION-1", "MN-SESSION-2")) continue
                    val sessionId = manifest.optString("sessionId").takeIf { it.isNotBlank() } ?: continue
                    manifests += RemoteManifest(
                        remote, manifest, sessionId,
                        manifest.optLong("revision", 1L).coerceAtLeast(1L),
                        maxOf(manifest.optLong("updatedAt", 0L), remote.modifiedAtEpochMillis ?: 0L)
                    )
                } catch (_: Exception) {
                    // Unknown/legacy ciphertext remains classified as unknown.
                } finally {
                    plain.fill(0)
                }
            }

            val referencedChunks = manifests.flatMap { item ->
                val ids = item.manifest.optJSONArray("chunkIds") ?: JSONArray()
                (0 until ids.length()).mapNotNull { index -> ids.optString(index).takeIf { it.isNotBlank() } }
            }.toSet()
            val manifestIds = manifests.map { it.remote.objectId }.toSet()
            val typedChunks = objects.filter { it.objectId.startsWith("c_") }
            val typedDeletes = objects.filter { it.objectId.startsWith("d_") }
            val typedManifests = objects.filter { it.objectId.startsWith("m_") }
            val legacyUnknown = objects.filter {
                !it.objectId.startsWith("c_") && !it.objectId.startsWith("m_") &&
                    !it.objectId.startsWith("d_") && it.objectId !in manifestIds
            }
            val grouped = manifests.groupBy { it.sessionId }
            val latestCount = grouped.values.sumOf { versions ->
                val maxRevision = versions.maxOfOrNull { it.revision } ?: return@sumOf 0
                versions.count { it.revision == maxRevision }
            }
            val oldRevisionCount = (manifests.size - latestCount).coerceAtLeast(0)
            fun bytes(items: List<com.donglq.meetingnote.sync.provider.RemoteObject>) = items.sumOf { it.sizeBytes.coerceAtLeast(0L) }
            VaultInventoryReport(
                totalObjects = objects.size,
                totalBytes = bytes(objects),
                manifestObjects = manifests.size,
                typedManifestObjects = typedManifests.size,
                typedChunkObjects = typedChunks.size,
                referencedChunkObjects = typedChunks.count { it.objectId in referencedChunks },
                unreferencedTypedChunkObjects = typedChunks.count { it.objectId !in referencedChunks },
                deletionMarkerObjects = typedDeletes.size,
                legacyUnknownObjects = legacyUnknown.size,
                legacyUnknownBytes = bytes(legacyUnknown),
                oldRevisionManifests = oldRevisionCount,
                duplicateHeadManifests = (latestCount - grouped.size).coerceAtLeast(0),
                metadataProbeBytes = probedBytes,
                metadataProbeBudgetBytes = 16L * 1024L * 1024L
            )
        } finally {
            key.fill(0)
            provider.close()
        }
    } }

    /**
     * Read-only inspection of duplicate highest-revision manifests.
     * Compares decrypted audio bytes plus encrypted workspace/transcript payloads;
     * no plaintext leaves this device and no cloud object is modified.
     */
    suspend fun inspectVaultConflicts(): List<VaultConflictReport> = VaultOperationCoordinator.withMeasuredLock("inspect-conflicts", onDiagnostic) { withContext(Dispatchers.IO) {
        check(vault.hasVault()) { "Thiết bị chưa thiết lập hoặc khôi phục kho mã hóa." }
        val key = vault.unlockOnThisDevice()
        val provider = graphProvider
        try {
            findRemoteManifests(provider, key).groupBy { it.sessionId }.flatMap { (sessionId, versions) ->
                val highest = versions.maxOfOrNull { it.revision } ?: return@flatMap emptyList()
                val heads = versions.filter { it.revision == highest }
                if (heads.size < 2) return@flatMap emptyList()
                heads.map { item ->
                    val checked = runCatching { inspectManifestPayload(item, key, provider) }
                    VaultConflictManifest(
                        objectHint = item.remote.objectId.takeLast(8),
                        revision = item.revision,
                        updatedAt = item.updatedAt,
                        chunkCount = item.manifest.optJSONArray("chunkIds")?.length() ?: 0,
                        audioLength = item.manifest.optLong("audioLength", -1L),
                        fingerprint = checked.getOrNull()?.combinedFingerprint ?: "",
                        verified = checked.isSuccess
                    )
                }.let { manifests ->
                    listOf(VaultConflictReport(
                        sessionIdHint = sessionId.takeLast(8),
                        revision = highest,
                        manifests = manifests,
                        identicalPayload = manifests.all { it.verified } &&
                            manifests.map { it.fingerprint }.distinct().size == 1
                    ))
                }
            }.sortedBy { it.sessionIdHint }
        } finally {
            key.fill(0)
            provider.close()
        }
    } }


    private suspend fun inspectManifestPayload(
        item: RemoteManifest,
        key: ByteArray,
        provider: OneDriveGraphStorageProvider,
        forceRecompute: Boolean = false
    ): FingerprintBreakdown {
        if (!forceRecompute) {
            item.manifest.optString("contentFingerprint").takeIf { it.isNotBlank() }?.let {
                return FingerprintBreakdown(it, "", "", "")
            }
        }
        val ids = item.manifest.optJSONArray("chunkIds") ?: error("Missing chunks")
        require(ids.length() > 0) { "Empty audio" }
        val audioLength = item.manifest.optLong("audioLength", -1L)
        require(audioLength > 0L && audioLength <= Int.MAX_VALUE.toLong()) { "Invalid audio length" }
        val expectedChunkCount = ((audioLength + CHUNK_BYTES - 1L) / CHUNK_BYTES).toInt()
        require(ids.length() == expectedChunkCount) { "Audio chunk count mismatch" }
        val seen = BooleanArray(ids.length())
        val stageDirectory = File(app.cacheDir, "vault_inspect").apply { mkdirs() }
        val stagedAudio = File.createTempFile("inspect_", ".stage", stageDirectory)
        try {
            java.io.RandomAccessFile(stagedAudio, "rw").use { output ->
                output.setLength(audioLength)
                for (i in 0 until ids.length()) {
                    val encrypted = provider.downloadObject(ids.getString(i))
                    val plain = try {
                        VaultCrypto.decryptObject(key, encrypted, CHUNK_AAD)
                    } finally {
                        encrypted.fill(0)
                    }
                    try {
                        val input = java.io.DataInputStream(plain.inputStream())
                        val magic = ByteArray(CHUNK_MAGIC.size).also(input::readFully)
                        require(magic.contentEquals(CHUNK_MAGIC)) { "Invalid chunk" }
                        val index = input.readInt()
                        val count = input.readInt()
                        require(count == ids.length() && index in seen.indices && !seen[index]) {
                            "Invalid chunk order"
                        }
                        val offset = index.toLong() * CHUNK_BYTES
                        val expectedPartLength = minOf(CHUNK_BYTES.toLong(), audioLength - offset).toInt()
                        require(expectedPartLength > 0 && input.available() == expectedPartLength) {
                            "Invalid chunk length"
                        }
                        val part = ByteArray(expectedPartLength)
                        try {
                            input.readFully(part)
                            output.seek(offset)
                            output.write(part)
                            seen[index] = true
                        } finally {
                            part.fill(0)
                        }
                    } finally {
                        plain.fill(0)
                    }
                }
                output.fd.sync()
            }
            require(seen.all { it }) { "Missing chunk" }
            val workspace = workspaceFromJson(item.manifest.optJSONObject("workspace") ?: JSONObject())
            val segments = buildList {
                val array = item.manifest.optJSONArray("transcript") ?: JSONArray()
                for (i in 0 until array.length()) {
                    val segment = array.optJSONObject(i) ?: continue
                    add(TranscriptSegment(
                        segment.optLong("startMs"), segment.optLong("endMs"),
                        segment.optString("text"),
                        segment.optString("speakerId").takeIf { it.isNotBlank() && it != "null" }
                    ))
                }
            }
            return fingerprintBreakdownForAudioFile(stagedAudio, workspace, segments)
        } finally {
            stagedAudio.delete()
        }
    }

    suspend fun hasRemoteUpdate(audioUri: String): Boolean = VaultOperationCoordinator.withMeasuredLock("check-remote-update", onDiagnostic) {
        withContext(Dispatchers.IO) {
            val local = readSyncMetadata(audioUri) ?: return@withContext false
            check(vault.hasVault()) { "Thiết bị chưa thiết lập kho mã hóa." }
            val key = vault.unlockOnThisDevice()
            val provider = graphProvider
            try {
                syncDeletionTombstones(provider, key)
                if (local.sessionId in DeletedSessionStore.deletedSessionIds(app)) return@withContext false
                val heads = findRemoteManifests(provider, key).filter { it.sessionId == local.sessionId }
                if (heads.isEmpty()) return@withContext false
                val highest = heads.maxOf { it.revision }
                resolveEquivalentHead(heads.filter { it.revision == highest }, key, provider)
                highest > local.revision
            } finally { key.fill(0); provider.close() }
        }
    }

    /**
     * Constant-space comparison for an existing SAF/MediaStore recording.
     * Hashes the stream in bounded reads and compares its digest to the authenticated
     * restored bytes; never allocates another array proportional to recording length.
     */
    private fun fingerprintBreakdownForAudioFile(
        audio: File,
        workspace: MeetingWorkspace,
        transcript: List<TranscriptSegment>,
        legacyWorkspaceOrder: Boolean = false,
        preIdentityWorkspace: Boolean = false
    ): FingerprintBreakdown {
        val workspaceBytes = (when {
            legacyWorkspaceOrder -> workspaceToLegacyJson(workspace)
            preIdentityWorkspace -> workspaceToPreIdentityJson(workspace)
            else -> workspaceToJson(workspace)
        }).toString().toByteArray(Charsets.UTF_8)
        return try {
            val digests = computeStreamingSessionFingerprint(audio.inputStream(), workspaceBytes, transcript)
            FingerprintBreakdown(
                digests.combinedFingerprint,
                digests.audioFingerprint,
                digests.workspaceFingerprint,
                digests.transcriptFingerprint
            )
        } finally {
            workspaceBytes.fill(0)
        }
    }

    private fun fingerprintForAudioFile(
        audio: File,
        workspace: MeetingWorkspace,
        transcript: List<TranscriptSegment>,
        legacyWorkspaceOrder: Boolean = false,
        preIdentityWorkspace: Boolean = false
    ): String = fingerprintBreakdownForAudioFile(
        audio, workspace, transcript, legacyWorkspaceOrder, preIdentityWorkspace
    ).combinedFingerprint

    /** Constant-space comparison against a verified staged audio file. */
    private fun contentUriMatchesAudio(uri: Uri, expectedAudio: File): Boolean {
        val actualDigest = MessageDigest.getInstance("SHA-256")
        val expectedDigest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        var totalBytes = 0L
        try {
            val input = app.contentResolver.openInputStream(uri) ?: return false
            input.use { stream ->
                while (true) {
                    val count = stream.read(buffer)
                    if (count < 0) break
                    val size = if (count == 0) {
                        val one = stream.read()
                        if (one < 0) break
                        buffer[0] = one.toByte()
                        1
                    } else count
                    totalBytes += size.toLong()
                    if (totalBytes > expectedAudio.length()) return false
                    actualDigest.update(buffer, 0, size)
                }
            }
            if (totalBytes != expectedAudio.length()) return false
            expectedAudio.inputStream().use { input ->
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (count > 0) expectedDigest.update(buffer, 0, count)
                }
            }
            val actual = actualDigest.digest()
            val expected = expectedDigest.digest()
            return try { MessageDigest.isEqual(actual, expected) }
            finally { actual.fill(0); expected.fill(0) }
        } finally {
            buffer.fill(0)
        }
    }

    private fun fingerprintForAudioFile(
        audio: File,
        workspace: MeetingWorkspace,
        transcript: List<TranscriptSegment>,
        legacyWorkspaceOrder: Boolean = false,
        preIdentityWorkspace: Boolean = false
    ): String {
        val workspaceBytes = (when {
            legacyWorkspaceOrder -> workspaceToLegacyJson(workspace)
            preIdentityWorkspace -> workspaceToPreIdentityJson(workspace)
            else -> workspaceToJson(workspace)
        }).toString().toByteArray(Charsets.UTF_8)
        return try {
            computeStreamingSessionFingerprint(audio.inputStream(), workspaceBytes, transcript)
                .combinedFingerprint
        } finally {
            workspaceBytes.fill(0)
        }
    }

    /** Copy verified audio beside its destination, then atomically swap without truncating the old file. */
    private fun publishRestoredAudioAtomically(staged: File, destination: File) {
        destination.parentFile?.mkdirs()
        val replacement = File.createTempFile("restore_publish_", ".tmp", destination.parentFile)
        val backup = File.createTempFile("restore_backup_", ".bak", destination.parentFile)
        backup.delete()
        try {
            staged.inputStream().buffered(64 * 1024).use { input ->
                replacement.outputStream().buffered(64 * 1024).use { output ->
                    input.copyTo(output, 64 * 1024)
                    output.flush()
                }
            }
            val hadDestination = destination.exists()
            if (hadDestination) check(destination.renameTo(backup)) {
                "Không thể bảo toàn file audio cục bộ trước khi thay thế."
            }
            if (!replacement.renameTo(destination)) {
                if (hadDestination) backup.renameTo(destination)
                error("Không thể đưa audio đã xác minh vào vị trí lưu trữ.")
            }
            if (hadDestination) backup.delete()
        } finally {
            replacement.delete()
            // If publishing failed after moving the old file, attempt to restore it.
            if (!destination.exists() && backup.exists()) backup.renameTo(destination)
        }
    }


    private data class AudioSnapshot(val file: File, val length: Long, val audioFingerprint: String) {
        fun readRangeInto(offset: Long, target: ByteArray, targetOffset: Int, byteCount: Int) {
            require(offset >= 0L && targetOffset >= 0 && byteCount >= 0)
            require(offset + byteCount <= length && targetOffset + byteCount <= target.size)
            java.io.RandomAccessFile(file, "r").use { input ->
                input.seek(offset)
                input.readFully(target, targetOffset, byteCount)
            }
        }
    }

    /** Copies a provider URI to private cache using a fixed 64 KiB buffer. */
    private fun stageAudioSnapshot(uri: Uri): AudioSnapshot {
        val directory = File(app.cacheDir, "vault_upload").apply { mkdirs() }
        val file = File.createTempFile("audio_", ".stage", directory)
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        var length = 0L
        try {
            val input = app.contentResolver.openInputStream(uri) ?: error("Không đọc được bản ghi.")
            input.use { source ->
                file.outputStream().buffered(64 * 1024).use { target ->
                    while (true) {
                        val read = source.read(buffer)
                        if (read < 0) break
                        // InputStream implementations may legally return zero for a
                        // non-empty buffer. Force progress rather than spinning forever.
                        val bytesRead = if (read == 0) {
                            val single = source.read()
                            if (single < 0) break
                            buffer[0] = single.toByte()
                            1
                        } else read
                        target.write(buffer, 0, bytesRead)
                        digest.update(buffer, 0, bytesRead)
                        length += bytesRead.toLong()
                        require(length <= Int.MAX_VALUE.toLong()) {
                            "Bản ghi vượt quá giới hạn kích thước Vault hiện tại."
                        }
                    }
                }
            }
            require(length > 0L) { "Bản ghi âm đang rỗng." }
            return AudioSnapshot(file, length, digest.digest().joinToString("") { "%02x".format(it) })
        } catch (error: Throwable) {
            file.delete()
            throw error
        } finally {
            buffer.fill(0)
        }
    }

    private fun fingerprintBreakdown(
        audio: AudioSnapshot,
        workspace: MeetingWorkspace,
        transcript: List<TranscriptSegment>
    ): FingerprintBreakdown {
        val workspaceBytes = workspaceToJson(workspace).toString().toByteArray(Charsets.UTF_8)
        try {
            val digests = computeStreamingSessionFingerprint(
                audio.file.inputStream(), workspaceBytes, transcript
            )
            check(digests.audioFingerprint == audio.audioFingerprint) {
                "Audio staging fingerprint changed before Vault upload."
            }
            return FingerprintBreakdown(
                digests.combinedFingerprint,
                digests.audioFingerprint,
                digests.workspaceFingerprint,
                digests.transcriptFingerprint
            )
        } finally {
            workspaceBytes.fill(0)
        }
    }

    private fun sessionFingerprint(
        audio: AudioSnapshot,
        workspace: MeetingWorkspace,
        transcript: List<TranscriptSegment>
    ): String = fingerprintBreakdown(audio, workspace, transcript).combinedFingerprint

    private data class FingerprintBreakdown(
        val combinedFingerprint: String,
        val audioFingerprint: String,
        val workspaceFingerprint: String,
        val transcriptFingerprint: String
    )

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }

    /**
     * Keep the historical combined fingerprint byte-for-byte compatible while
     * exposing component hashes for safe diagnostics. No note/audio content is logged.
     */
    private fun fingerprintBreakdown(
        audio: ByteArray,
        workspace: MeetingWorkspace,
        transcript: List<TranscriptSegment>,
        legacyWorkspaceOrder: Boolean = false,
        preIdentityWorkspace: Boolean = false
    ): FingerprintBreakdown {
        val workspaceBytes = (when {
            legacyWorkspaceOrder -> workspaceToLegacyJson(workspace)
            preIdentityWorkspace -> workspaceToPreIdentityJson(workspace)
            else -> workspaceToJson(workspace)
        }).toString().toByteArray(Charsets.UTF_8)
        val transcriptDigest = MessageDigest.getInstance("SHA-256")
        val combinedDigest = MessageDigest.getInstance("SHA-256")
        combinedDigest.update(audio)
        combinedDigest.update(workspaceBytes)
        transcript.forEach { segment ->
            val start = segment.startMs.toString().toByteArray(Charsets.US_ASCII)
            val end = segment.endMs.toString().toByteArray(Charsets.US_ASCII)
            val text = segment.text.toByteArray(Charsets.UTF_8)
            val speaker = (segment.speakerId ?: "").toByteArray(Charsets.UTF_8)
            listOf(start, end, text, speaker).forEach { part ->
                transcriptDigest.update(part)
                combinedDigest.update(part)
            }
        }
        return FingerprintBreakdown(
            combinedFingerprint = combinedDigest.digest().joinToString("") { "%02x".format(it) },
            audioFingerprint = sha256Hex(audio),
            workspaceFingerprint = sha256Hex(workspaceBytes),
            transcriptFingerprint = transcriptDigest.digest().joinToString("") { "%02x".format(it) }
        )
    }

    /**
     * Recompute a local session fingerprint directly from its content URI.
     * Audio is streamed in bounded reads; only the small workspace JSON and transcript
     * metadata are materialized. This is used by diagnostics/import reconciliation,
     * not just the upload staging path.
     */
    private fun fingerprintBreakdownForLocalUri(
        audioUri: String,
        workspace: MeetingWorkspace,
        transcript: List<TranscriptSegment>,
        legacyWorkspaceOrder: Boolean = false,
        preIdentityWorkspace: Boolean = false
    ): FingerprintBreakdown {
        val workspaceBytes = (when {
            legacyWorkspaceOrder -> workspaceToLegacyJson(workspace)
            preIdentityWorkspace -> workspaceToPreIdentityJson(workspace)
            else -> workspaceToJson(workspace)
        }).toString().toByteArray(Charsets.UTF_8)
        val input = app.contentResolver.openInputStream(Uri.parse(audioUri))
            ?: error("Không đọc được audio cục bộ.")
        return try {
            val digests = input.use {
                computeStreamingSessionFingerprint(it, workspaceBytes, transcript)
            }
            FingerprintBreakdown(
                digests.combinedFingerprint,
                digests.audioFingerprint,
                digests.workspaceFingerprint,
                digests.transcriptFingerprint
            )
        } finally {
            workspaceBytes.fill(0)
        }
    }

    private fun fingerprintForLocalUri(
        audioUri: String,
        workspace: MeetingWorkspace,
        transcript: List<TranscriptSegment>,
        legacyWorkspaceOrder: Boolean = false,
        preIdentityWorkspace: Boolean = false
    ): String = fingerprintBreakdownForLocalUri(
        audioUri, workspace, transcript, legacyWorkspaceOrder, preIdentityWorkspace
    ).combinedFingerprint

    private fun sessionFingerprint(
        audio: ByteArray,
        workspace: MeetingWorkspace,
        transcript: List<TranscriptSegment>,
        legacyWorkspaceOrder: Boolean = false,
        preIdentityWorkspace: Boolean = false
    ): String = fingerprintBreakdown(audio, workspace, transcript, legacyWorkspaceOrder, preIdentityWorkspace).combinedFingerprint

    private fun metadataFile(audioUri: String): File {
        val hash = MessageDigest.getInstance("SHA-256")
            .digest(audioUri.toByteArray(Charsets.UTF_8))
            .take(12).joinToString("") { "%02x".format(it) }
        return File(File(app.filesDir, "session_sync").apply { mkdirs() }, "sync_$hash.json")
    }

    private fun readSyncMetadata(audioUri: String): SyncMetadata? = runCatching {
        val file = metadataFile(audioUri)
        if (!file.isFile) return null
        val json = JSONObject(file.readText(Charsets.UTF_8))
        SyncMetadata(
            json.getString("sessionId"),
            json.getLong("revision"),
            json.optString("fingerprint").takeIf { it.isNotBlank() },
            json.optLong("createdAt", 0L),
            json.optLong("importedAt", 0L).takeIf { it > 0L },
            json.optString("eventFingerprint").takeIf { it.isNotBlank() }
        )
    }.getOrNull()

    private fun writeSyncMetadata(audioUri: String, metadata: SyncMetadata) {
        val file = metadataFile(audioUri)
        val temporary = File(file.parentFile, file.name + ".tmp")
        try {
            temporary.writeText(
                JSONObject().put("sessionId", metadata.sessionId)
                    .put("revision", metadata.revision)
                    .put("fingerprint", metadata.fingerprint ?: JSONObject.NULL)
                    .put("createdAt", metadata.createdAt)
                    .put("importedAt", metadata.importedAt ?: JSONObject.NULL)
                    .put("eventFingerprint", metadata.eventFingerprint ?: JSONObject.NULL).toString(),
                Charsets.UTF_8
            )
            if (!temporary.renameTo(file)) {
                file.writeText(temporary.readText(Charsets.UTF_8), Charsets.UTF_8)
                temporary.delete()
            }
        } finally {
            temporary.delete()
        }
    }

    private data class SyncMetadata(
        val sessionId: String,
        val revision: Long,
        val fingerprint: String? = null,
        val createdAt: Long = 0L,
        val importedAt: Long? = null,
        val eventFingerprint: String? = null
    )
    private data class RemoteManifest(
        val remote: com.donglq.meetingnote.sync.provider.RemoteObject,
        val manifest: JSONObject,
        val sessionId: String,
        val revision: Long,
        val updatedAt: Long
    )

    private data class CachedDeletionMarker(
        val sessionId: String,
        val uriHash: String,
        val fingerprint: String,
        val deletedAt: Long
    )

    private fun fingerprintForLocalSession(session: com.donglq.meetingnote.SavedMeetingSession): String? =
        runCatching {
            fingerprintForLocalUri(
                session.audioUri,
                loadMeetingWorkspace(app, session.audioUri),
                readTranscriptDraft(session.audioUri)
            )
        }.getOrNull()

    /** Computes the note-level duplicate key from the current workspace, never stale sync metadata. */
    private fun exactDuplicateKeyForLocal(session: com.donglq.meetingnote.SavedMeetingSession): String? {
        val workspace = loadMeetingWorkspace(app, session.audioUri)
        return exactMeetingDuplicateKey(
            stableMeetingNoteTitle(workspace.title, session.audioName), workspace.notes
        )
    }

    /**
     * Removes only exact note duplicates: identical title, important content and hashtags.
     * A Vault-linked record is preferred as canonical. No deletion tombstone is written
     * because this is local duplicate cleanup, not a user-requested cloud deletion.
     */
    private fun consolidateExactLocalDuplicates(): Int = consolidateExactNoteDuplicates(app)


    /**
     * When two local records contain byte-identical audio from the same meeting,
     * keep the record linked to the selected Vault session and merge the other
     * workspace into it before removing the duplicate local record. No tombstone
     * is written: this is a local deduplication, not a user-requested cloud delete.
     */
    private fun consolidateExactAudioDuplicates(
        canonicalAudioUri: String,
        canonicalTranscript: List<TranscriptSegment>
    ): Int = consolidateExactLocalDuplicates()

    private fun audioDigest(uri: Uri): ByteArray? {
        return runCatching {
            val digest = MessageDigest.getInstance("SHA-256")
            val stream = app.contentResolver.openInputStream(uri) ?: error("Không đọc được audio.")
            stream.use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (count > 0) digest.update(buffer, 0, count)
                }
            }
            digest.digest()
        }.getOrNull()
    }

    private fun mergeWorkspaces(primary: MeetingWorkspace, secondary: MeetingWorkspace): MeetingWorkspace {
        fun mergeText(a: String, b: String, separator: String = "\n"): String =
            listOf(a.trim(), b.trim()).filter { it.isNotEmpty() }.distinct().joinToString(separator)
        fun <T> union(a: List<T>, b: List<T>): List<T> = (a + b).distinct()
        val deletedIds = primary.deletedAnnotationIds + secondary.deletedAnnotationIds
        val annotations = linkedMapOf<String, SegmentAnnotation>()
        (secondary.segmentAnnotations.keys + primary.segmentAnnotations.keys).forEach { key ->
            val preferred = primary.segmentAnnotations[key]?.takeIf { it.id !in deletedIds }
            val extra = secondary.segmentAnnotations[key]?.takeIf { it.id !in deletedIds }
            if (preferred != null || extra != null) annotations[key] = when {
                preferred == null -> extra!!
                extra == null -> preferred
                else -> SegmentAnnotation(
                    note = mergeText(preferred.note, extra.note),
                    category = preferred.category.ifBlank { extra.category },
                    highlighted = preferred.highlighted || extra.highlighted,
                    hashtags = (preferred.hashtags.split(Regex("[,\\s]+")) + extra.hashtags.split(Regex("[,\\s]+")))
                        .filter { it.isNotBlank() }.distinct().joinToString(" "),
                    id = preferred.id
                )
            }
        }
        return MeetingWorkspace(
            title = primary.title.ifBlank { secondary.title },
            notes = mergeText(primary.notes, secondary.notes),
            keywords = (primary.keywords.split(Regex("[,\\s]+")) + secondary.keywords.split(Regex("[,\\s]+")))
                .filter { it.isNotBlank() }.distinct().joinToString(", "),
            timedNotes = union(primary.timedNotes, secondary.timedNotes).distinctBy { it.id }.filterNot { it.id in deletedIds },
            segmentAnnotations = annotations,
            personalReviewNotes = union(primary.personalReviewNotes, secondary.personalReviewNotes).distinctBy { it.id }.filterNot { it.id in deletedIds },
            transcriptHighlights = union(primary.transcriptHighlights, secondary.transcriptHighlights).distinctBy { it.id }.filterNot { it.id in deletedIds },
            deletedAnnotationIds = deletedIds
        )
    }

    /**
     * Reconcile the caller's in-memory transcript with the durable local draft.
     * A longer snapshot wins only if every segment in the shorter snapshot appears
     * in order with identical timing, text and speaker assignment. This recovers
     * trailing ASR segments without silently choosing between divergent edits.
     */
    private fun mergeLocalTranscriptSnapshots(
        caller: List<TranscriptSegment>,
        persisted: List<TranscriptSegment>
    ): List<TranscriptSegment>? {
        if (caller.isEmpty()) return persisted
        if (persisted.isEmpty()) return caller

        fun sameSyncedSegment(a: TranscriptSegment, b: TranscriptSegment): Boolean =
            a.startMs == b.startMs && a.endMs == b.endMs &&
                a.text == b.text && a.speakerId == b.speakerId

        fun isOrderedSubset(shorter: List<TranscriptSegment>, longer: List<TranscriptSegment>): Boolean {
            var cursor = 0
            for (candidate in longer) {
                if (cursor < shorter.size && sameSyncedSegment(shorter[cursor], candidate)) cursor++
            }
            return cursor == shorter.size
        }

        val selected = when {
            isOrderedSubset(caller, persisted) -> persisted
            isOrderedSubset(persisted, caller) -> caller
            else -> return null
        }

        // rawText and speakerEmbedding are local-only metadata. Retain them from
        // whichever compatible snapshot has them; embeddings are never serialized
        // into the encrypted cloud manifest.
        return selected.map { segment ->
            val richer = (listOf(caller, persisted).asSequence().flatten())
                .firstOrNull { sameSyncedSegment(it, segment) }
            segment.copy(
                rawText = segment.rawText?.takeIf { it.isNotBlank() }
                    ?: richer?.rawText?.takeIf { it.isNotBlank() },
                speakerEmbedding = segment.speakerEmbedding ?: richer?.speakerEmbedding
            )
        }
    }

    private fun readTranscriptDraft(audioUri: String): List<TranscriptSegment> {
        return runCatching {
            val key = MessageDigest.getInstance("SHA-256").digest(audioUri.toByteArray(Charsets.UTF_8))
                .take(12).joinToString("") { "%02x".format(it) }
            val file = File(File(app.filesDir, "transcripts"), "draft_$key.json")
            if (!file.isFile) return@runCatching emptyList()
            val root = JSONObject(readAtomicText(file))
            if (root.optString("audioUri") != audioUri) return@runCatching emptyList()
            val array = root.optJSONArray("segments") ?: JSONArray()
            buildList {
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    add(TranscriptSegment(
                        startMs = item.optLong("startMs"),
                        endMs = item.optLong("endMs"),
                        text = item.optString("text"),
                        speakerId = item.optString("speakerId").takeIf { it.isNotBlank() && it != "null" },
                        rawText = item.optString("rawText").takeIf { it.isNotBlank() && it != "null" },
                        speakerEmbedding = item.optJSONArray("speakerEmbedding")?.let { vector ->
                            buildList {
                                for (vectorIndex in 0 until vector.length()) {
                                    add(vector.optDouble(vectorIndex).toFloat())
                                }
                            }
                        }
                    ))
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun saveTranscriptDraft(audioUri: String, audioName: String, segments: List<TranscriptSegment>, createdAt: Long) {
        val key = MessageDigest.getInstance("SHA-256").digest(audioUri.toByteArray(Charsets.UTF_8))
            .take(12).joinToString("") { "%02x".format(it) }
        val directory = File(app.filesDir, "transcripts").apply { mkdirs() }
        val json = JSONObject().put("audioUri", audioUri).put("audioName", audioName)
            .put("createdAt", createdAt)
            .put("originalText", segments.map { it.text.trim() }.filter { it.isNotEmpty() }.joinToString(" "))
            .put("segments", JSONArray().apply {
                segments.forEach { put(JSONObject().put("startMs", it.startMs).put("endMs", it.endMs)
                    .put("text", it.text).put("speakerId", it.speakerId ?: JSONObject.NULL)) }
            })
        writeAtomicText(File(directory, "draft_$key.json"), json.toString())
    }

    private fun workspaceFromJson(root: JSONObject): MeetingWorkspace {
        val annotations = linkedMapOf<String, SegmentAnnotation>()
        root.optJSONObject("segmentAnnotations")?.let { obj ->
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = obj.optJSONObject(k) ?: continue
                annotations[k] = SegmentAnnotation(v.optString("note"), v.optString("category"),
                    v.optBoolean("highlighted"), v.optString("hashtags"),
                    v.optString("id").takeIf { it.isNotBlank() } ?: legacyNoteItemId("segment", k))
            }
        }
        fun array(name: String) = root.optJSONArray(name) ?: JSONArray()
        val timed = buildList { val a = array("timedNotes"); for (i in 0 until a.length()) {
            val x = a.optJSONObject(i) ?: continue
            add(TimedMeetingNote(x.optLong("timestampMs"), x.optString("text"),
                x.optString("id").takeIf { it.isNotBlank() }
                    ?: legacyNoteItemId("timed-note", x.optLong("timestampMs").toString() + "|" + x.optString("text"), i)))
        } }
        val reviews = buildList { val a = array("personalReviewNotes"); for (i in 0 until a.length()) {
            val x = a.optJSONObject(i) ?: continue
            add(PersonalReviewNote(x.optString("quote"), x.optString("type"), x.optString("note"),
                x.optInt("anchorStart", -1), x.optInt("anchorEnd", -1), x.optString("anchorContext"),
                x.optString("id").takeIf { it.isNotBlank() } ?: legacyNoteItemId(
                    "personal-note", x.optString("quote") + "|" + x.optString("type") + "|" + x.optString("note") + "|" +
                        x.optInt("anchorStart", -1) + "|" + x.optInt("anchorEnd", -1) + "|" + x.optString("anchorContext"), i)))
        } }
        val highlights = buildList { val a = array("transcriptHighlights"); for (i in 0 until a.length()) {
            val x = a.optJSONObject(i) ?: continue
            add(TranscriptHighlight(x.optInt("start"), x.optInt("end"), x.optString("colorHex"),
                x.optString("id").takeIf { it.isNotBlank() }
                    ?: legacyNoteItemId("transcript-markup", x.optInt("start").toString() + "|" + x.optInt("end") + "|" + x.optString("colorHex"), i)))
        } }
        val deletedIds = buildSet {
            val ids = root.optJSONArray("deletedAnnotationIds") ?: JSONArray()
            for (i in 0 until ids.length()) ids.optString(i).takeIf { it.isNotBlank() }?.let(::add)
        }
        return MeetingWorkspace(root.optString("title"), root.optString("notes"), root.optString("keywords"),
            timed, annotations, reviews, highlights, deletedIds)
    }

    private fun newObjectId(type: String = ""): String = ByteArray(24).also(random::nextBytes)
        .let { (if (type.isBlank()) "" else "${type}_") + Base64.getUrlEncoder().withoutPadding().encodeToString(it) }

    private fun safeName(value: String): String {
        val name = value.substringAfterLast('/').substringAfterLast('\\')
            .replace(Regex("[^A-Za-z0-9._-]"), "_").take(100)
        return name.ifBlank { "MeetingNote.m4a" }
    }

    companion object {
        // Parsed metadata is retained only in process memory. It is keyed by Vault
        // scope + key fingerprint + object ID and reused only for the same Graph eTag.
        // Full manifests are already needed by the active sync flow; no plaintext is
        // written to disk by this optimization.
        private val parsedManifestCache = EtagSnapshotCache<RemoteManifest>(maxEntries = 512)
        private val parsedDeletionMarkerCache = EtagSnapshotCache<CachedDeletionMarker>(maxEntries = 512)

        private fun remoteMetadataCacheKey(scope: String, keyFingerprint: String, objectId: String): String =
            MessageDigest.getInstance("SHA-256")
                .digest("$scope|$keyFingerprint|$objectId".toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }

        private const val CHUNK_BYTES = 2 * 1024 * 1024
        private const val LEGACY_MANIFEST_PROBE_LIMIT_BYTES = 1024 * 1024L
        private val CHUNK_MAGIC = "MNCHUNK1".toByteArray(Charsets.US_ASCII)
        private val MANIFEST_MAGIC = "MNMANIFEST1".toByteArray(Charsets.US_ASCII)
        private val CHUNK_AAD = "MeetingNote:SessionAudioChunk:v1".toByteArray(Charsets.US_ASCII)
        private val MANIFEST_AAD = "MeetingNote:SessionManifest:v1".toByteArray(Charsets.US_ASCII)
    }
}

internal 
data class VaultResetReport(
    val remoteObjectsDeleted: Int,
    val localFilesDeleted: Int,
    val exportedNotesDirectoryDeleted: Boolean
)

data class VaultInventoryReport(
    val totalObjects: Int,
    val totalBytes: Long,
    val manifestObjects: Int,
    val typedManifestObjects: Int,
    val typedChunkObjects: Int,
    val referencedChunkObjects: Int,
    val unreferencedTypedChunkObjects: Int,
    val deletionMarkerObjects: Int,
    val legacyUnknownObjects: Int,
    val legacyUnknownBytes: Long,
    val oldRevisionManifests: Int,
    val duplicateHeadManifests: Int,
    val metadataProbeBytes: Long,
    val metadataProbeBudgetBytes: Long
)

internal data class VaultConflictManifest(
    val objectHint: String,
    val revision: Long,
    val updatedAt: Long,
    val chunkCount: Int,
    val audioLength: Long,
    val fingerprint: String,
    val verified: Boolean
)

internal data class VaultConflictReport(
    val sessionIdHint: String,
    val revision: Long,
    val manifests: List<VaultConflictManifest>,
    val identicalPayload: Boolean
)

internal data class VaultImportSummary(
    val imported: Int,
    val alreadyPresent: Int,
    val conflicts: Int,
    val failed: Int,
    val remoteSessions: Int = 0,
    val localLinked: Int = 0,
    val remoteOnly: Int = 0,
    val localTotal: Int = 0,
    val localUnlinked: Int = 0,
    val localMissingRemote: Int = 0,
    val localLinkedRecords: Int = 0,
    val localDuplicateLinks: Int = 0
)

internal data class VaultLocalRecord(
    val title: String,
    val audioName: String,
    val noteCount: Int,
    val hasTranscript: Boolean,
    val localRevision: Long,
    val remoteRevision: Long,
    val updatedAt: Long,
    val fingerprintStatus: String = "Chưa kiểm tra"
)

internal data class VaultLinkGroup(
    val sessionIdHint: String,
    val remoteRevision: Long,
    val localRecords: List<VaultLocalRecord>
)

internal data class RestoredSession(
    val audioUri: Uri,
    val audioName: String,
    val audioSize: Long,
    val audioFile: File,
    val workspace: MeetingWorkspace,
    val transcript: List<TranscriptSegment>
)