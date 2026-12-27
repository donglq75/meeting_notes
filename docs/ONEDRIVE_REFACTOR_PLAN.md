# OneDrive / Vault refactor – audit and execution plan

## Scope and safety

This refactor starts from the tested diagnostic head `21d112694b25808fd81a16c2729f8bdd182ac8bd` (branch `fix/vault-fingerprint-diagnostics`). It does not modify OneDrive objects or local meeting data. The owner has confirmed that the current ten meeting records are disposable test fixtures and may be cleared after the replacement build is validated on both devices. No reset is performed by this code change.

## Findings from the current runtime

### 1. The runtime sync path is still a monolith

- `MainActivity.autoSyncAllSessions()` runs a full-catalog pass: import/refresh remote sessions, then iterate local sessions and call `VaultSessionSync.upload()`.
- `VaultSessionSync` currently owns upload, restore, import/reconcile, deletion-marker handling, link inspection, inventory inspection, conflict inspection, reset, metadata serialization and fingerprinting in one large class.
- `VAULT_MUTEX` serializes Vault operations process-wide. `MainActivity.autoSyncInFlight` is a second gate for AutoSync/manual sync and the per-note revision poll. These are different layers with different responsibilities; the refactor must make their ownership explicit rather than adding another lock.
- The full-catalog path caches remote objects/manifests within one `VaultSessionSync` instance. Preserve this optimization and verify that the cache is updated after a committed manifest.
- AutoSync is currently scheduled every 15 minutes while the app is foregrounded and not recording/paused. It is not a 30-second poll.

### 1a. Concurrent diagnostic scans found and serialized

- Upload, restore, reset and the import pass already use the process-wide Vault mutex, but the three expensive read-only diagnostics (link inspection, inventory and duplicate-head inspection) did not.
- Those diagnostics could therefore scan/download from Graph while AutoSync or another diagnostic was active, defeating the intended single-operation policy and adding avoidable Graph traffic.
- This branch now puts all three diagnostics behind the same `VAULT_MUTEX`. It does not add another lock or change remote/local data.

### 2. The new engine package is scaffolding, not the runtime engine

- `EncryptedUploadCoordinator` is only referenced by its unit test; production upload bypasses it.
- `VaultSyncReconciler` is only referenced by its unit test; production code currently selects the highest numeric revision and checks whether a remote revision is newer. The runtime manifest does not yet persist parent revision, device identity or per-device sequence.
- Therefore the causal conflict model described in the design document is not implemented in the live sync path. Do not claim it is active or simply wire the current helper into production: the manifest schema and migration rules must be designed first.

### 3. Current manifest and fingerprint compatibility

- Runtime manifests are encrypted `MN-SESSION-2` JSON with a stable `sessionId`, numeric `revision`, creation/update timestamps, opaque chunk IDs, workspace, transcript and a `contentFingerprint`.
- Earlier serialization order for `segmentAnnotations` was map-order dependent. The current writer sorts keys and the reader retains a legacy serializer to recognize old fingerprints.
- The current combined SHA-256 is computed by concatenating audio bytes, workspace JSON bytes and transcript fields without explicit field lengths/domain separators. Preserve legacy verification, but introduce a versioned, length-delimited canonical digest for new manifests only after tests cover old and new formats. A new digest must never be mistaken for a new session identity.
- Upload refuses to publish when a linked session's remote revision is newer, and diagnostic builds stop when component payloads disagree. Keep the safety stop until the source of any mismatch is understood.

### 3a. Restore integrity gap found and fixed in this branch

- The restore path decrypted every chunk and recomputed a local fingerprint, but previously did not compare that result with the authenticated `contentFingerprint` stored in the manifest before writing the restored audio/workspace locally.
- This branch now verifies the stored fingerprint before persisting the restored session. It accepts either the current canonical workspace serialization or the historical map-order serialization used by older MN-SESSION-2 writers; fingerprint-less legacy manifests remain readable.
- An unrecognized non-empty fingerprint now aborts restore and preserves the existing local record. A small pure compatibility function has unit tests for canonical, legacy, missing and invalid fingerprints.

### 4. Graph transport constraints

- The provider lists object files in pages of 200 and follows Graph continuation links.
- Routine manifest discovery and deletion-marker discovery cache **encrypted object ciphertext only**, keyed by opaque object ID plus the Graph eTag. Unchanged manifests/markers are decrypted locally from the app-private cache rather than downloaded again. A changed/missing eTag, absent cache, or invalid cached ciphertext falls back to Graph; Vault reset clears this cache. No decrypted title, notes, transcript, audio, or Vault key is persisted by this optimization.
- This reduces repeat downloads of unchanged manifest bodies, but it does **not** yet remove the full object-catalog listing or the need to download changed/new manifests. Delta-query persistence and a truly change-driven reconcile pass remain future work; do not describe this as full incremental sync.
- Audio is split into 2 MiB plaintext chunks before encryption; each encrypted chunk is uploaded as an independent object and the encrypted manifest is uploaded last as the commit point.
- The provider uses simple content upload with a 4 MiB object limit; resumable Graph upload sessions remain out of scope. Routine sync now uses Graph Delta for the remote object catalog.
- GET retries are bounded; PUT/POST/DELETE are not retried automatically because a connection failure can leave completion ambiguous.
- Keep the provider transport-only: opaque IDs and ciphertext in, no Vault key or plaintext meeting content.

### 5. User-visible OneDrive results

- The app already has one chronological `syncDiagnosticLog` (up to 300 entries) and a Copy action, but inventory/link/conflict/reset outcomes were partly held in separate status fields and reports.
- This branch routes the final inventory, link, conflict and reset results into the same copyable log, and also routes OneDrive connection status there. The Copy separator is corrected to actual line breaks.
- The next UI pass should make this the sole user-facing activity/result stream for AutoSync, Sync Now, sign-in/connectivity, restore/import, and any retained advanced Vault action. Keep detailed reports as optional expandable content, not as competing status systems.

## Target design

1. **One coordinator:** one process-wide sync coordinator owns scheduling, cancellation, and serialization for AutoSync, Sync Now, revision checks, restore/import and Vault maintenance.
2. **One reconcile pass:** enumerate the remote catalog once, load the local index once, create an explicit plan, then execute only required downloads/uploads/deletes. No per-note full catalog scans.
3. **Stable identity:** `sessionId` is identity. Fingerprints verify payload equality only. Revision is version order, not identity.
4. **Versioned canonical payload digest:** new manifests use explicit format/version and length-delimited canonical fields. Old manifest formats remain readable and verifiable; no bulk migration is required merely to read them.
5. **Safe commit:** upload encrypted chunks, verify successful transfer, then publish encrypted manifest last. Never delete prior chunks/manifests until retention and device acknowledgement rules exist.
6. **Deletion:** explicit tombstones only. Do not infer deletion from a missing local file. Session-ID match is authoritative; legacy URI/fingerprint matching remains a compatibility fallback with conservative tests.
7. **Conflict behavior:** never silently overwrite concurrent edits. Before adopting causal revision chains, add versioned parent/device/sequence fields and migration tests. Until then, keep the current remote-newer safety stop.
8. **One activity log:** all OneDrive actions emit structured start/progress/result/failure/cancel events to one bounded log. The same panel serves AutoSync and manual operations; one Copy action exports the complete run.
9. **No destructive cleanup in routine sync:** inventory/conflict/link inspection are diagnostic-only and must not be required for normal sync. Retire controls that no longer help users after the new path is validated.

## Execution order

- [x] Inspect the current runtime paths, manifest format, provider constraints, tests and CI workflow.
- [x] Create an isolated refactor branch from the green diagnostic build.
- [x] Begin routing OneDrive operation outcomes into the shared copyable log.
- [x] Verify restored payloads against the manifest fingerprint, retaining the legacy serializer compatibility path and adding unit tests.
- [x] Serialize all three expensive Vault diagnostics with the existing process-wide Vault mutex.
- [ ] Finish routing progress/error events from every OneDrive operation into the same log.
- [x] Extract the process-wide operation gate and Vault mutex into `VaultOperationCoordinator`; keep the Activity request gate distinct from the suspend mutex so rejected requests do not queue behind a long catalog pass.
- [ ] Continue extracting scheduling/cancellation and the explicit reconciliation plan from `VaultSessionSync`; the current extraction centralizes ownership but does not yet make the runtime incremental.
- [x] Add Graph provider tests for pagination, folder reuse and rejection of non-Graph continuation URLs.
- [x] Add a Graph Delta page primitive: initial delta request, opaque nextLink paging, final deltaLink capture, changed-object metadata and deleted-object markers keyed by Graph driveItem ID; reject non-Graph links and distinguish expired checkpoints from initial-endpoint errors.
- [x] Add a durable per-drive/per-folder Delta catalog and connect it to routine manifest discovery; checkpoint writes happen only after a complete page sequence.
- [x] Persist the opaque deltaLink and object catalog atomically in app-private storage, scoped by signed-in drive ID and Vault folder ID; commit only after every page is fetched and applied.
- [x] Integrate Delta upserts/deletions into the routine runtime catalog used by manifest discovery; rebuild from a fresh initial Delta enumeration when a stored checkpoint expires. Explicit inventory/reset maintenance paths remain full enumerations by design.
- [ ] Add deterministic tests for no-op, local-new, remote-new, concurrent edits, delete-vs-edit, tombstone propagation, retry ambiguity and legacy manifest compatibility.
- [ ] Remove or wire unused engine scaffolding; no dead architecture layers left behind.
- [ ] Update `SYNC_DESIGN.md` and security/architecture docs to describe implemented behavior, not aspirational behavior.
- [ ] Add broader runtime sync tests for account/folder scope, partial-page failure, deletion/reordering idempotency and expired checkpoint rebuild.
- [ ] Run CI and inspect the APK artifact.
- [ ] Test on both devices with the current disposable fixtures before clearing anything.
- [ ] Only after the new build passes: reset the test Vault and local test notes on both devices, then run the controlled two-device test matrix.

## Test matrix after the refactor

1. Create one note on phone -> tablet receives exactly one copy.
2. Create one note on tablet -> phone receives exactly one copy.
3. Sync unchanged notes repeatedly -> zero new revisions and no repeated multi-megabyte transfers.
4. Edit workspace/transcript on phone -> tablet receives one new revision; phone does not re-upload it.
5. Edit independently on both devices -> preserve both versions or surface a clear conflict; never silently overwrite.
6. Delete on phone -> tablet removes the matching session after sync; repeat in reverse.
7. Turn network off during transfer -> local note remains intact; retry is safe and does not create duplicate manifests.
8. Disable AutoSync during a run -> no new Graph request starts after cancellation is observed.
9. Reinstall/restore on a clean device -> Recovery Key restores the same Vault and sessions.
10. Copy the activity log -> includes operation, timestamps, progress, final counts and errors without tokens, keys, plaintext audio or transcript.

## Explicitly out of scope for the reset

Resetting test fixtures does not justify deleting old production compatibility code blindly. Old manifests may be disposable in this user's test Vault, but old format readers are still needed unless all supported installations are guaranteed to upgrade together. The reset is a test-environment cleanup, not a substitute for a versioned migration strategy.
