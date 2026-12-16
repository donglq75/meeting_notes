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
            workspaceLoadedFor = audio.uri.toString()
        }
    }

    LaunchedEffect(selectedAudio?.uri, meetingTitle, meetingNotes, meetingKeywords, timedNotes, segmentAnnotations, workspaceLoadedFor) {
        val audio = selectedAudio ?: return@LaunchedEffect
        if (workspaceLoadedFor != audio.uri.toString()) return@LaunchedEffect
        delay(500)
        runCatching {
            withContext(Dispatchers.IO) {
                saveMeetingWorkspace(context, audio.uri.toString(),
                    MeetingWorkspace(meetingTitle, meetingNotes, meetingKeywords, timedNotes, segmentAnnotations))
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
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Sổ ghi chép cuộc họp", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    Text("Ghi chú và từ khóa được lưu riêng với audio, hoàn toàn trên điện thoại.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedTextField(value = meetingTitle, onValueChange = { meetingTitle = it },
                        modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Tên cuộc họp") })
                    OutlinedTextField(value = meetingKeywords, onValueChange = { meetingKeywords = it },
                        modifier = Modifier.fillMaxWidth(), minLines = 2,
                        label = { Text("Keywords / hashtag chung (phân cách bằng dấu phẩy)") },
                        placeholder = { Text("#DuAnABC, #BVTC, #TienDo, anh Phong") })
                    OutlinedTextField(value = meetingNotes, onValueChange = { meetingNotes = it },
                        modifier = Modifier.fillMaxWidth(), minLines = 3,
                        label = { Text("Ghi chú chung của cuộc họp") },
                        placeholder = { Text("Ghi nhanh ý chính, nội dung cần hỏi lại, kết luận…") })
                    Text("Ghi chú nhanh theo thời điểm", fontWeight = FontWeight.SemiBold)
                    Text(
                        if (isRecording) "Đang ghi âm · mốc hiện tại " + formatTimestamp(
                            (SystemClock.elapsedRealtime() - (recordingStartedAtElapsed ?: SystemClock.elapsedRealtime())).coerceAtLeast(0L)
                        ) else if (isPlaying) "Đang nghe lại · mốc hiện tại " + formatTimestamp(playbackPosition.toLong())
                        else "Có thể thêm ghi chú tại vị trí đang nghe hoặc ghi chú chung.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(value = quickNoteText, onValueChange = { quickNoteText = it },
                        modifier = Modifier.fillMaxWidth(), minLines = 2, maxLines = 4,
                        label = { Text("Ghi nhanh ý vừa trao đổi") },
                        placeholder = { Text("Ví dụ: Anh Phong xác nhận bàn giao ngày 15/01…") })
                    Button(
                        onClick = {
                            val note = quickNoteText.trim()
                            if (note.isNotEmpty()) {
                                val timestamp = if (isRecording) {
                                    (SystemClock.elapsedRealtime() - (recordingStartedAtElapsed ?: SystemClock.elapsedRealtime())).coerceAtLeast(0L)
                                } else playbackPosition.toLong().coerceAtLeast(0L)
                                timedNotes = (timedNotes + TimedMeetingNote(timestamp, note)).sortedBy { it.timestampMs }
                                quickNoteText = ""
                            }
                        },
                        enabled = quickNoteText.isNotBlank(),
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(if (isRecording) "Lưu ghi chú tại thời điểm ghi âm" else "Lưu ghi chú tại mốc đang nghe") }
                    if (timedNotes.isNotEmpty()) {
                        Text("Ghi chú theo dòng thời gian", fontWeight = FontWeight.SemiBold)
                        timedNotes.forEachIndexed { noteIndex, note ->
                            Row(
                                modifier = Modifier.fillMaxWidth().clickable {
                                    if (!isRecording) {
                                        val target = note.timestampMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                                        playbackPosition = target
                                        runCatching { mediaPlayer?.seekTo(target) }
                                        if (mediaPlayer != null && !isPlaying) {
                                            runCatching { mediaPlayer?.start() }
                                            isPlaying = true
                                        }
                                    }
                                }.padding(vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(formatTimestamp(note.timestampMs), style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary)
                                Text(note.text, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                                Text("×", modifier = Modifier.clickable {
                                    timedNotes = timedNotes.filterIndexed { index, _ -> index != noteIndex }
                                }, color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                    Text(if (workspaceLoadedFor == selectedAudio?.uri.toString()) "Tự lưu trên thiết bị" else "Đang khôi phục ghi chú…",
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
                    Text("Bản ghi lời nói", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    transcriptStatus?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    }
                    if (transcriptText.isNotBlank()) {
                        Text(
                            "Các đoạn được chia theo mức năng lượng thích ứng và khoảng dừng tự nhiên; thời gian là mốc theo đoạn, chưa phải thời điểm chính xác của từng từ. Chạm một đoạn để nghe và chỉnh sửa nội dung.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (transcriptSegments.isNotEmpty()) {
                            Text("Phụ đề bám theo audio", fontWeight = FontWeight.SemiBold)
                            transcriptSegments.forEachIndexed { index, segment ->
                                val isActive = isPlaying &&
                                    playbackPosition.toLong() >= segment.startMs &&
                                    playbackPosition.toLong() < segment.endMs
                                Card(
                                    modifier = Modifier.fillMaxWidth().clickable {
                                        val target = segment.startMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                                        playbackPosition = target
                                        runCatching { mediaPlayer?.seekTo(target) }
                                        if (mediaPlayer != null && !isPlaying) {
                                            runCatching { mediaPlayer?.start() }
                                            isPlaying = true
                                        }
                                    },
                                    colors = CardDefaults.cardColors(
                                        containerColor = if (segmentAnnotations[segmentAnnotationKey(segment.startMs, segment.endMs)]?.highlighted == true) MaterialTheme.colorScheme.tertiaryContainer
                                        else if (isActive) MaterialTheme.colorScheme.primaryContainer
                                        else MaterialTheme.colorScheme.surfaceVariant
                                    )
                                ) {
                                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(
                                            "${formatTimestamp(segment.startMs)} – ${formatTimestamp(segment.endMs)}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                        OutlinedTextField(
                                            value = segment.text,
                                            onValueChange = { editedText ->
                                                val updated = transcriptSegments.toMutableList()
                                                updated[index] = segment.copy(text = editedText)
                                                transcriptSegments = updated
                                                transcriptText = formatTranscriptSegments(updated)
                                            },
                                            modifier = Modifier.fillMaxWidth(),
                                            minLines = 2,
                                            maxLines = 6,
                                            label = { Text("Nội dung đoạn") }
                                        )

                                        val annotationKey = segmentAnnotationKey(segment.startMs, segment.endMs)
                                        val annotation = segmentAnnotations[annotationKey] ?: SegmentAnnotation()
                                        OutlinedTextField(value = annotation.note, onValueChange = { value ->
                                            segmentAnnotations = segmentAnnotations + (annotationKey to annotation.copy(note = value))
                                        }, modifier = Modifier.fillMaxWidth(), minLines = 2, maxLines = 4,
                                            label = { Text("Ghi chú của tôi cho đoạn này") },
                                            placeholder = { Text("Ghi nhanh ý kiến, việc cần làm hoặc nội dung cần hỏi lại…") })
                                        OutlinedTextField(value = annotation.hashtags, onValueChange = { value ->
                                            segmentAnnotations = segmentAnnotations + (annotationKey to annotation.copy(hashtags = value))
                                        }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                                            label = { Text("Keywords / hashtag của đoạn") },
                                            placeholder = { Text("#AnhPhong, #TienDo") })
                                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                            FilterChip(selected = annotation.highlighted, onClick = {
                                                segmentAnnotations = segmentAnnotations + (annotationKey to annotation.copy(highlighted = !annotation.highlighted))
                                            }, label = { Text("Nổi bật") })
                                            FilterChip(selected = annotation.category == "Quyết định", onClick = {
                                                segmentAnnotations = segmentAnnotations + (annotationKey to annotation.copy(category = if (annotation.category == "Quyết định") "" else "Quyết định"))
                                            }, label = { Text("Quyết định") })
                                        }
                                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                            FilterChip(selected = annotation.category == "Việc cần làm", onClick = {
                                                segmentAnnotations = segmentAnnotations + (annotationKey to annotation.copy(category = if (annotation.category == "Việc cần làm") "" else "Việc cần làm"))
                                            }, label = { Text("Việc cần làm") })
                                            FilterChip(selected = annotation.category == "Cần xác minh", onClick = {
                                                segmentAnnotations = segmentAnnotations + (annotationKey to annotation.copy(category = if (annotation.category == "Cần xác minh") "" else "Cần xác minh"))
                                            }, label = { Text("Cần xác minh") })
                                        }
                                    }
                                }
                            }
                        }
                        Text(
                            "Bạn có thể sửa trực tiếp từng đoạn ở trên. MeetingNote tự lưu bản nháp cục bộ và khôi phục khi mở lại cùng tệp audio.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedButton(
                            onClick = {
                                val snapshot = transcriptText
                                val audioName = selectedAudio?.name ?: "MeetingNote"
                                scope.launch {
                                    try {
                                        val savedFile = withContext(Dispatchers.IO) {
                                            val directory = File(context.filesDir, "transcripts").apply { mkdirs() }
                                            val safeName = audioName.substringBeforeLast('.')
                                                .replace(Regex("[^A-Za-z0-9_-]"), "_")
                                                .take(48)
                                            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                                            File(directory, safeName + "_" + stamp + ".txt").apply {
                                                writeText(
                                                    "MeetingNote · Gipformer 1.5 INT8\n\n" + snapshot,
                                                    Charsets.UTF_8
                                                )
                                            }
                                        }
                                        transcriptStatus = "Đã lưu bản transcript cục bộ: " + savedFile.name
                                    } catch (error: Exception) {
                                        transcriptError = error.localizedMessage ?: "Không lưu được transcript."
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.Save, contentDescription = null)
                            Text("  Lưu transcript trên thiết bị")
                        }
                        OutlinedButton(
                            onClick = {
                                val snapshot = transcriptText
                                val audioName = selectedAudio?.name ?: "MeetingNote"
                                val safeName = audioName.substringBeforeLast('.')
                                    .replace(Regex("[^A-Za-z0-9_-]"), "_")
                                    .take(48)
                                val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                                exportTextPending = "MeetingNote · Gipformer 1.5 INT8\\n\\n" + snapshot
                                transcriptExporter.launch(safeName + "_transcript_" + stamp + ".txt")
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.UploadFile, contentDescription = null)
                            Text("  Xuất bản ghi TXT…")
                        }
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
            "MeetingNote 0.6.1 · Ghi chú trực tiếp theo mốc audio, transcript, highlight và hashtag offline.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

private fun formatTranscriptSegments(segments: List<TranscriptSegment>): String =
    segments.joinToString("\n\n") { segment ->
        "[" + formatTimestamp(segment.startMs) + " – " + formatTimestamp(segment.endMs) + "]\n" + segment.text.trim()
    }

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
