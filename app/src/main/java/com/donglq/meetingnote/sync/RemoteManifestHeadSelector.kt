package com.donglq.meetingnote.sync

/**
 * The metadata needed to validate and deterministically choose among manifests
 * at the same revision. The payload string is used only for legacy manifests
 * that predate authenticated content fingerprints.
 */
internal data class RemoteManifestHeadCandidate(
    val objectId: String,
    val updatedAt: Long,
    val contentFingerprint: String,
    val legacyManifestPayload: String
)

/** Pure same-revision equivalence validation and stable winner selection. */
internal object RemoteManifestHeadSelector {
    fun selectIndex(candidates: List<RemoteManifestHeadCandidate>): Int {
        require(candidates.isNotEmpty()) { "Không tìm thấy phiên bản Vault." }
        if (candidates.size == 1) return 0

        val embeddedFingerprints = candidates.map { it.contentFingerprint }
        if (embeddedFingerprints.all { it.isNotBlank() }) {
            check(embeddedFingerprints.distinct().size == 1) {
                "Có nhiều nhánh cùng phiên bản với nội dung khác nhau; dữ liệu cục bộ được giữ nguyên."
            }
        } else {
            // Legacy manifests have no authenticated content fingerprint. Compare
            // their decrypted manifest payloads only; audio is fetched only if restore is needed.
            val manifestPayloads = candidates.map { it.legacyManifestPayload }
            check(manifestPayloads.distinct().size == 1) {
                "Có nhiều nhánh Vault đời cũ cùng phiên bản với metadata khác nhau; không tự chọn để tránh nhầm dữ liệu."
            }
        }

        // Stable winner: newest timestamp, then lexicographically smallest object ID.
        return candidates.indices.sortedWith(
            compareByDescending<Int> { candidates[it].updatedAt }
                .thenBy { candidates[it].objectId }
        ).first()
    }
}
