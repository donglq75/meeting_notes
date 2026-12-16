package com.donglq.meetingnote

import android.content.Intent
import android.media.MediaRecorder
import android.media.MediaPlayer
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Divider
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.donglq.meetingnote.asr.GipformerAsrEngine
import com.donglq.meetingnote.core.asr.TranscriptSegment
import java.io.File
import java.io.FileInputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private var mediaRecorder: MediaRecorder? = null
    private var activeRecording: File? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    MeetingNoteHome(
                        describeAudio = ::describeAudio,
                        startRecording = ::startRecording,
                        stopRecording = ::stopRecording,
                        activeRecordingSelection = ::activeRecordingSelection
                    )
                }
            }
        }
    }

    private fun describeAudio(uri: Uri): AudioSelection {
        val selection = contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
            null, null, null
        )?.use { cursor ->
            if (!cursor.moveToFirst()) return@use null
            val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
            val name = if (nameIndex >= 0) cursor.getString(nameIndex) else null
            val size = if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) cursor.getLong(sizeIndex) else null
            AudioSelection(uri, name ?: "Tệp âm thanh", size)
        }
        return selection ?: AudioSelection(uri, "Tệp âm thanh", null)
    }

    private fun startRecording(): String? {
        return try {
            val directory = File(filesDir, "recordings").apply { mkdirs() }
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val output = File(directory, "MeetingNote_" + stamp + ".m4a")
            val recorder = MediaRecorder()
            recorder.setAudioSource(MediaRecorder.AudioSource.MIC)
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            recorder.setAudioEncodingBitRate(128000)
            recorder.setAudioSamplingRate(44100)
            recorder.setOutputFile(output.absolutePath)
            recorder.prepare()
            recorder.start()
            mediaRecorder = recorder
            activeRecording = output
            null
        } catch (error: Exception) {
            runCatching { mediaRecorder?.release() }
            mediaRecorder = null
            activeRecording?.delete()
            activeRecording = null
            error.message ?: "Không thể bắt đầu ghi âm. Hãy kiểm tra quyền micro."
        }
    }

    private fun activeRecordingSelection(): AudioSelection? {
        val output = activeRecording ?: return null
        return AudioSelection(Uri.fromFile(output), output.name, output.length())
    }

    private fun stopRecording(): AudioSelection? {
        val recorder = mediaRecorder ?: return null
        val output = activeRecording
        return try {
            recorder.stop()
            output?.takeIf { it.exists() && it.length() > 0L }?.let {
                AudioSelection(Uri.fromFile(it), it.name, it.length())
            }
        } catch (_: RuntimeException) {
            output?.delete()
            null
        } finally {
            runCatching { recorder.reset() }
            runCatching { recorder.release() }
            mediaRecorder = null
            activeRecording = null
        }
    }

    override fun onDestroy() {
        mediaRecorder?.let { recorder ->
            runCatching { recorder.stop() }
            runCatching { recorder.release() }
        }
        mediaRecorder = null
        activeRecording = null
        super.onDestroy()
    }
}

private data class AudioSelection(val uri: Uri, val name: String, val sizeBytes: Long?)

@Composable
private fun MeetingNoteHome(
    describeAudio: (Uri) -> AudioSelection,
    startRecording: () -> String?,
    stopRecording: () -> AudioSelection?,
    activeRecordingSelection: () -> AudioSelection?
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val asrEngine = remember(context) { GipformerAsrEngine(context.applicationContext) }

    var selectedAudio by remember { mutableStateOf<AudioSelection?>(null) }
    var isRecording by remember { mutableStateOf(false) }
    var recordingError by remember { mutableStateOf<String?>(null) }
    var isRecognizing by remember { mutableStateOf(false) }
    var asrProgress by remember { mutableStateOf(0f) }
    var transcriptText by remember { mutableStateOf("") }
    var transcriptFieldValue by remember { mutableStateOf(TextFieldValue("")) }
    var selectedTranscriptText by remember { mutableStateOf("") }
    var reviewNoteDraft by remember { mutableStateOf("") }
    var reviewNoteType by remember { mutableStateOf("Ý kiến cá nhân") }
    var personalReviewNotes by remember { mutableStateOf<List<PersonalReviewNote>>(emptyList()) }
    var transcriptSegments by remember { mutableStateOf<List<TranscriptSegment>>(emptyList()) }
    var transcriptStatus by remember { mutableStateOf<String?>(null) }
    var transcriptError by remember { mutableStateOf<String?>(null) }
    var meetingTitle by remember { mutableStateOf("") }
    var meetingNotes by remember { mutableStateOf("") }
    var meetingKeywords by remember { mutableStateOf("") }
    var timedNotes by remember { mutableStateOf<List<TimedMeetingNote>>(emptyList()) }
    var quickNoteText by remember { mutableStateOf("") }
    var recordingStartedAtElapsed by remember { mutableStateOf<Long?>(null) }
    var segmentAnnotations by remember { mutableStateOf<Map<String, SegmentAnnotation>>(emptyMap()) }
    var workspaceLoadedFor by remember { mutableStateOf<String?>(null) }
    var exportTextPending by remember { mutableStateOf<String?>(null) }
    var mediaPlayer by remember { mutableStateOf<MediaPlayer?>(null) }
    var isPlaying by remember { mutableStateOf(false) }
    var isPreparingAudio by remember { mutableStateOf(false) }
    var playbackPosition by remember { mutableStateOf(0) }
    var playbackDuration by remember { mutableStateOf(0) }
    var playbackError by remember { mutableStateOf<String?>(null) }

    DisposableEffect(selectedAudio?.uri) {
        onDispose {
            runCatching { mediaPlayer?.stop() }
            runCatching { mediaPlayer?.release() }
            mediaPlayer = null
        }
    }
    LaunchedEffect(mediaPlayer, isPlaying) {
        while (isPlaying && mediaPlayer != null) {
            playbackPosition = runCatching { mediaPlayer?.currentPosition ?: 0 }.getOrDefault(0)
            delay(250)
        }
    }

    LaunchedEffect(transcriptText) {
        if (transcriptFieldValue.text != transcriptText) {
            transcriptFieldValue = TextFieldValue(transcriptText, selection = TextRange(transcriptText.length))
            selectedTranscriptText = ""
        }
    }

    LaunchedEffect(selectedAudio?.uri) {
        val audio = selectedAudio ?: return@LaunchedEffect
        workspaceLoadedFor = null
        val workspace = withContext(Dispatchers.IO) {
            loadMeetingWorkspace(context, audio.uri.toString())
        }
        if (selectedAudio?.uri == audio.uri) {
            meetingTitle = workspace.title
            meetingNotes = workspace.notes
            meetingKeywords = workspace.keywords
            timedNotes = workspace.timedNotes
            segmentAnnotations = workspace.segmentAnnotations
            personalReviewNotes = workspace.personalReviewNotes
            workspaceLoadedFor = audio.uri.toString()
        }
    }

    LaunchedEffect(selectedAudio?.uri, meetingTitle, meetingNotes, meetingKeywords, timedNotes, segmentAnnotations, personalReviewNotes, workspaceLoadedFor) {
        val audio = selectedAudio ?: return@LaunchedEffect
        if (workspaceLoadedFor != audio.uri.toString()) return@LaunchedEffect
        delay(500)
        runCatching {
            withContext(Dispatchers.IO) {
                saveMeetingWorkspace(context, audio.uri.toString(),
                    MeetingWorkspace(meetingTitle, meetingNotes, meetingKeywords, timedNotes, segmentAnnotations, personalReviewNotes))
            }
        }
    }

    LaunchedEffect(selectedAudio?.uri, transcriptSegments) {
        val audio = selectedAudio
        val segments = transcriptSegments
        if (audio != null && segments.isNotEmpty()) {
            delay(700)
            runCatching {
                withContext(Dispatchers.IO) { saveTranscriptDraft(context, audio, segments) }
            }
        }
    }

    val transcriptExporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val content = exportTextPending
        exportTextPending = null
        if (uri != null && content != null) {
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri, "w")?.use { output ->
                            output.write(content.toByteArray(Charsets.UTF_8))
                            output.flush()
                        } ?: error("Android không mở được vị trí lưu tệp.")
                    }
                    transcriptStatus = "Đã xuất transcript TXT thành công. Bạn có thể tìm tệp trong Download hoặc thư mục vừa chọn."
                    transcriptError = null
                } catch (error: Exception) {
                    transcriptError = error.localizedMessage ?: "Không xuất được transcript TXT. Hãy thử chọn thư mục khác."
                }
            }
        }
    }

    val audioPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            runCatching { mediaPlayer?.release() }
            mediaPlayer = null
            isPlaying = false
            isPreparingAudio = false
            playbackPosition = 0
            playbackDuration = 0
            playbackError = null
            val selection = describeAudio(uri)
            selectedAudio = selection
            recordingError = null
            transcriptError = null
            transcriptStatus = null
            transcriptText = ""
            transcriptSegments = emptyList()
            scope.launch {
                val savedDraft = withContext(Dispatchers.IO) { loadTranscriptDraft(context, selection) }
                if (selectedAudio?.uri == selection.uri && !savedDraft.isNullOrEmpty()) {
                    transcriptSegments = savedDraft
                    transcriptText = formatTranscriptSegments(savedDraft)
                    transcriptStatus = "Đã khôi phục bản transcript đã tự lưu trên thiết bị."
                }
            }
        }
    }
    val microphonePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            recordingError = startRecording()
            isRecording = recordingError == null
            if (isRecording) {
                selectedAudio = activeRecordingSelection()
                recordingStartedAtElapsed = SystemClock.elapsedRealtime()
                quickNoteText = ""
            }
        } else {
            recordingError = "Bạn chưa cấp quyền micro. Có thể bật quyền này trong Cài đặt ứng dụng."
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("MeetingNote", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Text(
                "Ghi nhận cuộc họp · Nhận dạng tiếng Việt ngay trên thiết bị",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
            Row(
                modifier = Modifier.padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Default.Lock, contentDescription = null)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Chế độ ngoại tuyến", fontWeight = FontWeight.SemiBold)
                    Text(
                        "Không khai báo quyền Internet. Audio được giải mã và nhận dạng trên máy; mô hình Gipformer 1.5 INT8 được đóng gói sẵn trong APK, không tải khi chạy.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }

        Text("Ghi âm cuộc họp", style = MaterialTheme.typography.titleLarge)
        Card {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Mic, contentDescription = null)
                    Column {
                        Text("Ghi âm bằng micro điện thoại", fontWeight = FontWeight.SemiBold)
                        Text("Âm thanh AAC, định dạng M4A; chỉ lưu cục bộ trên máy.", style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (isRecording) {
                    Text("Đang ghi âm… Hãy nhấn Dừng khi kết thúc.", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold)
                    Button(
                        onClick = {
                            selectedAudio = stopRecording()
                            isRecording = false
                            recordingStartedAtElapsed = null
                            if (selectedAudio == null) recordingError = "Bản ghi quá ngắn hoặc không thể hoàn tất. Hãy thử ghi lại."
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Stop, contentDescription = null)
                        Text("  Dừng và lưu bản ghi")
                    }
                } else {
                    Button(
                        onClick = { microphonePermission.launch(android.Manifest.permission.RECORD_AUDIO) },
                        enabled = !isRecognizing,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Mic, contentDescription = null)
                        Text("  Bắt đầu ghi âm")
                    }
                }
                recordingError?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                Divider()
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.AudioFile, contentDescription = null)
                    Column {
                        Text("Hoặc chọn tệp audio có sẵn", fontWeight = FontWeight.SemiBold)
                        Text("Hỗ trợ các định dạng âm thanh mà Android giải mã được, gồm M4A/AAC và WAV.", style = MaterialTheme.typography.bodySmall)
                    }
                }
                OutlinedButton(
                    onClick = { audioPicker.launch(arrayOf("audio/*")) },
                    enabled = !isRecording && !isRecognizing,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.UploadFile, contentDescription = null)
                    Text("  Chọn tệp âm thanh")
                }

                selectedAudio?.let { audio ->
                    Divider()
                    Text("Audio đã chọn", fontWeight = FontWeight.SemiBold)
                    Text(audio.name, fontWeight = FontWeight.Medium)
                    Text(
                        audio.sizeBytes?.let(::formatFileSize) ?: "Chưa xác định dung lượng",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            enabled = !isPreparingAudio && !isRecording,
                            onClick = {
                                playbackError = null
                                try {
                                    val current = mediaPlayer
                                    if (current?.isPlaying == true) {
                                        current.pause()
                                        isPlaying = false
                                    } else if (current != null) {
                                        current.start()
                                        isPlaying = true
                                    } else {
                                        isPreparingAudio = true
                                        val player = MediaPlayer()
                                        player.setDataSource(context, audio.uri)
                                        player.setOnPreparedListener { prepared ->
                                            playbackDuration = prepared.duration.coerceAtLeast(0)
                                            playbackPosition = 0
                                            isPreparingAudio = false
                                            prepared.start()
                                            isPlaying = true
                                        }
                                        player.setOnCompletionListener { completed ->
                                            isPlaying = false
                                            playbackPosition = completed.duration.coerceAtLeast(0)
                                            completed.seekTo(0)
                                        }
                                        player.setOnErrorListener { _, _, _ ->
                                            isPreparingAudio = false
                                            isPlaying = false
                                            playbackError = "Không phát được tệp âm thanh này."
                                            true
                                        }
                                        mediaPlayer = player
                                        player.prepareAsync()
                                    }
                                } catch (error: Exception) {
                                    isPreparingAudio = false
                                    playbackError = error.localizedMessage ?: "Không mở được bản ghi để nghe lại."
                                }
                            }
                        ) {
                            Icon(if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, contentDescription = null)
                            Text(if (isPreparingAudio) "  Đang mở…" else if (isPlaying) "  Tạm dừng" else "  Nghe lại bản ghi")
                        }
                        Text(
                            if (playbackDuration > 0) "${formatTimestamp(playbackPosition.toLong())} / ${formatTimestamp(playbackDuration.toLong())}"
                            else "Phát toàn bộ audio",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    if (playbackDuration > 0 && !isRecording) {
                        Slider(
                            value = playbackPosition.toFloat().coerceIn(0f, playbackDuration.toFloat()) / playbackDuration.toFloat(),
                            onValueChange = { fraction ->
                                val target = (fraction * playbackDuration).toInt()
                                playbackPosition = target
                                runCatching { mediaPlayer?.seekTo(target) }
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    playbackError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                    Button(
                        onClick = {
                            scope.launch {
                                isRecognizing = true
                                asrProgress = 0f
                                transcriptError = null
                                transcriptStatus = "Đang chuẩn bị nhận dạng…"
                                transcriptText = ""
                                transcriptSegments = emptyList()
                                try {
                                    val input = withContext(Dispatchers.IO) {
                                        if (audio.uri.scheme == "file") {
                                            val path = audio.uri.path ?: error("Không đọc được đường dẫn bản ghi.")
                                            FileInputStream(File(path))
                                        } else {
                                            context.contentResolver.openInputStream(audio.uri)
                                                ?: error("Không mở được tệp âm thanh đã chọn.")
                                        }
                                    }
                                    val result = asrEngine.transcribe(input, "audio/*") { value ->
                                        scope.launch(Dispatchers.Main) {
                                            asrProgress = value.coerceIn(0f, 1f)
                                        }
                                    }
                                    transcriptSegments = result.segments
                                    transcriptText = formatTranscriptSegments(result.segments)
                                    transcriptStatus = if (result.segments.isEmpty()) {
                                        "Đã chạy ASR nhưng chưa nhận ra lời nói rõ ràng trong tệp."
                                    } else {
                                        "Hoàn tất · " + result.segments.size + " đoạn · " +
                                            formatDuration(result.processingTimeMs) + " xử lý · " +
                                            result.engineVersion
                                    }
                                } catch (error: Exception) {
                                    transcriptError = error.localizedMessage ?: "Nhận dạng thất bại. Hãy thử lại với tệp âm thanh khác."
                                    transcriptStatus = null
                                } finally {
                                    isRecognizing = false
                                }
                            }
                        },
                        enabled = !isRecognizing && !isRecording,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(if (isRecognizing) "Đang nhận dạng…" else "Nhận dạng tiếng Việt offline")
                    }
                }
            }
        }

        if (isRecognizing) {
            Card {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Gipformer 1.5 đang xử lý trên điện thoại", fontWeight = FontWeight.SemiBold)
                    LinearProgressIndicator(
                        progress = { asrProgress },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        "Đang dò khoảng im lặng dài trên thiết bị rồi nhận dạng từng vùng lời nói. Lần đầu khởi tạo mô hình có thể mất thêm thời gian; không cần kết nối mạng.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        if (selectedAudio != null) {
            Card {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Nội dung chính", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    Text("Chọn câu hoặc đoạn trong văn bản bên dưới rồi đưa lên đây. Bản gốc không bị thay đổi.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedTextField(
                        value = meetingNotes,
                        onValueChange = { meetingNotes = it },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 4,
                        label = { Text("Các ý chính đã chọn") },
                        placeholder = { Text("Những nội dung quan trọng sẽ tập hợp ở đây…") }
                    )
                    Button(
                        onClick = {
                            val picked = selectedTranscriptText.trim()
                            if (picked.isNotEmpty()) {
                                meetingNotes = if (meetingNotes.isBlank()) picked else meetingNotes.trimEnd() + "\n" + picked
                                selectedTranscriptText = ""
                            }
                        },
                        enabled = selectedTranscriptText.isNotBlank(),
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Đưa phần đang chọn lên Nội dung chính") }
                    Divider()
                    Text("Ghi chú riêng của tôi", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text("Chọn một đoạn trong văn bản, sau đó ghi nhận thông tin sai, phản biện hoặc nội dung bổ sung.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("Thông tin sai", "Phản biện").forEach { kind ->
                                FilterChip(selected = reviewNoteType == kind, onClick = { reviewNoteType = kind }, label = { Text(kind) })
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("Bổ sung", "Cần theo dõi").forEach { kind ->
                                FilterChip(selected = reviewNoteType == kind, onClick = { reviewNoteType = kind }, label = { Text(kind) })
                            }
                        }
                    }
                    OutlinedTextField(
                        value = reviewNoteDraft,
                        onValueChange = { reviewNoteDraft = it },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 2,
                        label = { Text("Ghi chú của tôi") },
                        placeholder = { Text("Nhập nhận xét hoặc thông tin bổ sung…") }
                    )
                    Button(
                        onClick = {
                            val quote = selectedTranscriptText.trim()
                            val note = reviewNoteDraft.trim()
                            if (quote.isNotEmpty() && note.isNotEmpty()) {
                                personalReviewNotes = personalReviewNotes + PersonalReviewNote(quote, reviewNoteType, note)
                                reviewNoteDraft = ""
                                selectedTranscriptText = ""
                            }
                        },
                        enabled = selectedTranscriptText.isNotBlank() && reviewNoteDraft.isNotBlank(),
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Lưu note gắn với đoạn đang chọn") }
                    personalReviewNotes.forEachIndexed { index, item ->
                        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(item.type, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
                                    Text("Xóa", color = MaterialTheme.colorScheme.error, modifier = Modifier.clickable {
                                        personalReviewNotes = personalReviewNotes.filterIndexed { i, _ -> i != index }
                                    })
                                }
                                Text("“" + item.quote + "”", style = MaterialTheme.typography.bodySmall)
                                Text(item.note, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                    Text(if (workspaceLoadedFor == selectedAudio?.uri.toString()) "Tự lưu offline trên thiết bị" else "Đang khôi phục dữ liệu…",
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                }
            }
        }

        transcriptError?.let {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                Text(it, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onErrorContainer)
            }
        }

        if (transcriptStatus != null || transcriptText.isNotBlank()) {
            Card {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Văn bản cuộc họp", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    transcriptStatus?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    }
                    if (transcriptText.isNotBlank()) {
                        Text("Văn bản được trình bày liên tục như một biên bản. Bạn có thể bôi chọn một hoặc nhiều câu để đưa vào Nội dung chính hoặc gắn note cá nhân.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        OutlinedTextField(
                            value = transcriptFieldValue,
                            readOnly = true,
                            onValueChange = { value ->
                                transcriptFieldValue = value
                                transcriptText = value.text
                                val selection = value.selection
                                selectedTranscriptText = if (!selection.collapsed) {
                                    value.text.substring(selection.min, selection.max)
                                } else ""
                            },
                            modifier = Modifier.fillMaxWidth(),
                            minLines = 10,
                            maxLines = 28,
                            label = { Text("Transcript đầy đủ – có thể chọn và chỉnh sửa") }
                        )
                        if (selectedTranscriptText.isNotBlank()) {
                            Text("Đang chọn: " + selectedTranscriptText.take(180) + if (selectedTranscriptText.length > 180) "…" else "",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                        }
                        OutlinedButton(
                            onClick = {
                                val snapshot = transcriptText
                                val audioName = selectedAudio?.name ?: "MeetingNote"
                                scope.launch {
                                    try {
                                        val savedFile = withContext(Dispatchers.IO) {
                                            val directory = File(context.filesDir, "transcripts").apply { mkdirs() }
                                            val safeName = audioName.substringBeforeLast('.').replace(Regex("[^A-Za-z0-9_-]"), "_").take(48)
                                            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                                            File(directory, safeName + "_" + stamp + ".txt").apply {
                                                writeText("MeetingNote · Gipformer 1.5 INT8\\n\\n" + snapshot, Charsets.UTF_8)
                                            }
                                        }
                                        transcriptStatus = "Đã lưu transcript cục bộ: " + savedFile.name
                                    } catch (error: Exception) {
                                        transcriptError = error.localizedMessage ?: "Không lưu được transcript."
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Lưu văn bản TXT trên điện thoại") }
                        OutlinedButton(
                            onClick = {
                                val audioName = selectedAudio?.name ?: "MeetingNote"
                                val safeName = audioName.substringBeforeLast('.').replace(Regex("[^A-Za-z0-9_-]"), "_").take(48)
                                val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                                exportTextPending = "MeetingNote · Gipformer 1.5 INT8\\n\\n" + transcriptText
                                transcriptExporter.launch(safeName + "_transcript_" + stamp + ".txt")
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Xuất văn bản TXT…") }
                    }
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Engine ASR", style = MaterialTheme.typography.titleMedium)
            Text("Gipformer 1.5 · 68M · INT8 · Sherpa-ONNX 2.0.4", fontWeight = FontWeight.SemiBold)
            Text(
                "Chia đoạn bằng ngưỡng năng lượng thích ứng, ngưỡng bật/tắt có độ trễ và khoảng dừng tự nhiên; giữ 250 ms đệm ở rìa lời nói. Phụ đề tô sáng theo từng đoạn khi phát lại; chưa có timestamp từng từ hoặc phân biệt người nói.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Text(
            "MeetingNote 0.7.0 · Đọc biên bản, chọn ý chính và ghi chú phản biện offline.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

private fun formatTranscriptSegments(segments: List<TranscriptSegment>): String =
    segments.map { it.text.trim() }.filter { it.isNotEmpty() }.joinToString(" ")

private fun transcriptDraftFile(context: android.content.Context, audio: AudioSelection): File {
    val key = MessageDigest.getInstance("SHA-256")
        .digest(audio.uri.toString().toByteArray(Charsets.UTF_8))
        .take(12)
        .joinToString("") { "%02x".format(it) }
    return File(File(context.filesDir, "transcripts").apply { mkdirs() }, "draft_" + key + ".json")
}

private fun saveTranscriptDraft(context: android.content.Context, audio: AudioSelection, segments: List<TranscriptSegment>) {
    val root = JSONObject()
        .put("audioUri", audio.uri.toString())
        .put("audioName", audio.name)
        .put("segments", JSONArray().apply {
            segments.forEach { segment ->
                put(JSONObject()
                    .put("startMs", segment.startMs)
                    .put("endMs", segment.endMs)
                    .put("text", segment.text)
                    .put("speakerId", segment.speakerId))
            }
        })
    transcriptDraftFile(context, audio).writeText(root.toString(), Charsets.UTF_8)
}

private fun loadTranscriptDraft(context: android.content.Context, audio: AudioSelection): List<TranscriptSegment>? {
    val file = transcriptDraftFile(context, audio)
    if (!file.isFile) return null
    return try {
        val root = JSONObject(file.readText(Charsets.UTF_8))
        if (root.optString("audioUri") != audio.uri.toString()) return null
        val items = root.optJSONArray("segments") ?: return null
        buildList {
            for (index in 0 until items.length()) {
                val item = items.optJSONObject(index) ?: continue
                add(TranscriptSegment(
                    startMs = item.optLong("startMs"),
                    endMs = item.optLong("endMs"),
                    text = item.optString("text"),
                    speakerId = item.optString("speakerId").takeIf { it.isNotBlank() }
                ))
            }
        }
    } catch (_: Exception) {
        null
    }
}

private fun formatFileSize(bytes: Long): String {
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb >= 1) "%.1f MB".format(mb) else "%.0f KB".format(bytes / 1024.0)
}

private fun formatTimestamp(milliseconds: Long): String {
    val totalSeconds = milliseconds.coerceAtLeast(0L) / 1000L
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        "%02d:%02d:%02d".format(hours, minutes, seconds)
    } else {
        "%02d:%02d".format(minutes, seconds)
    }
}

private fun formatDuration(milliseconds: Long): String {
    return if (milliseconds >= 60_000L) {
        "%.1f phút".format(milliseconds / 60_000.0)
    } else {
        "%.1f giây".format(milliseconds / 1000.0)
    }
}
