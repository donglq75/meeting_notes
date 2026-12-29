package com.donglq.meetingnote.core.asr

import java.io.InputStream

/** Provider-neutral boundary for speech-recognition runtimes running fully on-device. */
interface AsrEngine {
    val engineId: String
    val engineVersion: String
    val capabilities: AsrCapabilities

    suspend fun transcribe(
        audio: InputStream,
        mimeType: String?,
        onProgress: (Float) -> Unit = {}
    ): AsrResult
}

data class AsrCapabilities(
    val segmentTimestamps: Boolean,
    val wordTimestamps: Boolean,
    val streaming: Boolean,
    val speakerLabels: Boolean
)

data class AsrResult(
    val segments: List<TranscriptSegment>,
    val processingTimeMs: Long,
    val engineId: String,
    val engineVersion: String
)

data class TranscriptSegment(
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val speakerId: String? = null,
    /** Original recognizer output before any number/date formatting; kept local for QA. */
    val rawText: String? = null,
    /** Local 3D-Speaker embedding, retained only in the private transcript draft for user-confirmed learning. */
    val speakerEmbedding: List<Float>? = null
)
