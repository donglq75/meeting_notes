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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.IconButton
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.withStyle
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
    var transcriptHighlights by remember { mutableStateOf<List<TranscriptHighlight>>(emptyList()) }
    var showReviewDialog by remember { mutableStateOf(false) }
    var showSavedNotesDialog by remember { mutableStateOf(false) }
    var transcriptSegments by remember { mutableStateOf<List<TranscriptSegment>>(emptyList()) }
    var transcriptStatus by remember { mutableStateOf<String?>(null) }
    var transcriptError by remember { mutableStateOf<String?>(null) }
    var meetingTitle by remember { mutableStateOf("") }
    var meetingNotes by remember { mutableStateOf("") }
    var mainContentFieldValue by remember { mutableStateOf(TextFieldValue("")) }
    var selectedMainText by remember { mutableStateOf("") }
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

    LaunchedEffect(meetingNotes) {
        if (mainContentFieldValue.text != meetingNotes) {
            mainContentFieldValue = TextFieldValue(meetingNotes, selection = TextRange(meetingNotes.length))
            selectedMainText = ""
        }
    }

    LaunchedEffect(transcriptText, transcriptHighlights) {
        if (transcriptFieldValue.text != transcriptText || transcriptHighlights.isNotEmpty()) {
            transcriptFieldValue = TextFieldValue(buildTranscriptAnnotatedString(transcriptText, transcriptHighlights), selection = TextRange(transcriptText.length))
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
            transcriptHighlights = workspace.transcriptHighlights
            workspaceLoadedFor = audio.uri.toString()
        }
    }

    LaunchedEffect(selectedAudio?.uri, meetingTitle, meetingNotes, meetingKeywords, timedNotes, segmentAnnotations, personalReviewNotes, transcriptHighlights, workspaceLoadedFor) {
        val audio = selectedAudio ?: return@LaunchedEffect
        if (workspaceLoadedFor != audio.uri.toString()) return@LaunchedEffect
        delay(500)
        runCatching {
            withContext(Dispatchers.IO) {
                saveMeetingWorkspace(context, audio.uri.toString(),
                    MeetingWorkspace(meetingTitle, meetingNotes, meetingKeywords, timedNotes, segmentAnnotations, personalReviewNotes, transcriptHighlights))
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
        modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("MeetingNote", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Text(if (isRecording) "● REC" else "OFFLINE", color = if (isRecording) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelSmall)
            IconButton(onClick = {
                if (isRecording) {
                    selectedAudio = stopRecording()
                    isRecording = false
                    recordingStartedAtElapsed = null
                    if (selectedAudio == null) recordingError = "Bản ghi không thể hoàn tất."
                } else microphonePermission.launch(android.Manifest.permission.RECORD_AUDIO)
            }, enabled = !isRecognizing) {
                Icon(if (isRecording) Icons.Default.Stop else Icons.Default.Mic, contentDescription = if (isRecording) "Dừng ghi âm" else "Ghi âm")
            }
            IconButton(onClick = { audioPicker.launch(arrayOf("audio/*")) }, enabled = !isRecording && !isRecognizing) {
                Icon(Icons.Default.AudioFile, contentDescription = "Chọn tệp âm thanh")
            }
            IconButton(onClick = {
                val audio = selectedAudio ?: return@IconButton
                playbackError = null
                try {
                    val current = mediaPlayer
                    if (current?.isPlaying == true) {
                        current.pause(); isPlaying = false
                    } else if (current != null) {
                        current.start(); isPlaying = true
                    } else {
                        isPreparingAudio = true
                        val player = MediaPlayer()
                        player.setDataSource(context, audio.uri)
                        player.setOnPreparedListener { prepared ->
                            playbackDuration = prepared.duration.coerceAtLeast(0)
                            playbackPosition = 0
                            isPreparingAudio = false
                            prepared.start(); isPlaying = true
                        }
                        player.setOnCompletionListener { completed ->
                            isPlaying = false
                            playbackPosition = completed.duration.coerceAtLeast(0)
                            completed.seekTo(0)
                        }
                        player.setOnErrorListener { _, _, _ ->
                            isPreparingAudio = false; isPlaying = false
                            playbackError = "Không phát được audio."; true
                        }
                        mediaPlayer = player
                        player.prepareAsync()
                    }
                } catch (error: Exception) {
                    isPreparingAudio = false
                    playbackError = error.localizedMessage ?: "Không mở được audio."
                }
            }, enabled = selectedAudio != null && !isRecording && !isPreparingAudio) {
                Icon(if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, contentDescription = "Nghe lại")
            }
            IconButton(onClick = {
                val audio = selectedAudio ?: return@IconButton
                scope.launch {
                    isRecognizing = true; asrProgress = 0f
                    transcriptError = null
                    transcriptStatus = "Đang nhận dạng offline…"
                    transcriptText = ""; transcriptSegments = emptyList()
                    transcriptHighlights = emptyList()
                    try {
                        val input = withContext(Dispatchers.IO) {
                            if (audio.uri.scheme == "file") {
                                val path = audio.uri.path ?: error("Không đọc được bản ghi.")
                                FileInputStream(File(path))
                            } else context.contentResolver.openInputStream(audio.uri) ?: error("Không mở được tệp audio.")
                        }
                        val result = asrEngine.transcribe(input, "audio/*") { value ->
                            scope.launch(Dispatchers.Main) { asrProgress = value.coerceIn(0f, 1f) }
                        }
                        transcriptSegments = result.segments
                        transcriptText = formatTranscriptSegments(result.segments)
                        transcriptStatus = if (result.segments.isEmpty()) "Không nhận ra lời nói rõ ràng." else "Hoàn tất · ${result.segments.size} đoạn"
                    } catch (error: Exception) {
                        transcriptError = error.localizedMessage ?: "Nhận dạng thất bại."
                        transcriptStatus = null
                    } finally { isRecognizing = false }
                }
            }, enabled = selectedAudio != null && !isRecognizing && !isRecording) {
                Text("ASR", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
            }
        }
        selectedAudio?.let { audio ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(audio.name, style = MaterialTheme.typography.labelSmall, maxLines = 1, modifier = Modifier.weight(1f))
                if (playbackDuration > 0) Text("${formatTimestamp(playbackPosition.toLong())}/${formatTimestamp(playbackDuration.toLong())}", style = MaterialTheme.typography.labelSmall)
                if (isRecognizing) Text("${(asrProgress * 100).toInt()}%", style = MaterialTheme.typography.labelSmall)
            }
            if (isRecognizing) LinearProgressIndicator(progress = { asrProgress }, modifier = Modifier.fillMaxWidth())
        }
        recordingError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall) }
        transcriptError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall) }
        playbackError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall) }

        Card(modifier = Modifier.fillMaxWidth().weight(2f), shape = RoundedCornerShape(10.dp)) {
            Column(Modifier.fillMaxSize().padding(8.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("VĂN BẢN PHỤ ĐỀ", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    transcriptStatus?.let { Text(it, style = MaterialTheme.typography.labelSmall, maxLines = 1) }
                }
                if (transcriptText.isBlank()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("Ghi âm hoặc chọn file, sau đó nhấn ASR", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    }
                } else {
                    BasicTextField(
                        value = transcriptFieldValue,
                        onValueChange = { value ->
                            transcriptFieldValue = value
                            val selection = value.selection
                            selectedTranscriptText = if (!selection.collapsed) value.text.substring(selection.min, selection.max) else ""
                        },
                        readOnly = true,
                        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface, RoundedCornerShape(6.dp)).padding(6.dp),
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                        cursorBrush = androidx.compose.ui.graphics.SolidColor(MaterialTheme.colorScheme.primary)
                    )
                }
                if (selectedTranscriptText.isNotBlank()) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        TextButton(onClick = {
                            val manager = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                            manager.setPrimaryClip(android.content.ClipData.newPlainText("MeetingNote", selectedTranscriptText))
                        }) { Text("Copy") }
                        TextButton(onClick = {
                            meetingNotes = if (meetingNotes.isBlank()) selectedTranscriptText.trim()
                                else meetingNotes.trimEnd() + "\n" + selectedTranscriptText.trim()
                            selectedTranscriptText = ""
                        }) { Text("Nội dung chính") }
                        TextButton(onClick = { showReviewDialog = true }) { Text("Note") }
                        listOf("#55B86A", "#E65B5B", "#E8C547", "#9B72CF").forEach { hex ->
                            val color = Color(android.graphics.Color.parseColor(hex))
                            Box(Modifier.size(25.dp).background(color, CircleShape).clickable {
                                val range = transcriptFieldValue.selection
                                if (!range.collapsed) {
                                    transcriptHighlights = transcriptHighlights + TranscriptHighlight(range.min, range.max, hex)
                                    transcriptFieldValue = TextFieldValue(
                                        buildTranscriptAnnotatedString(transcriptText, transcriptHighlights),
                                        selection = TextRange(range.max)
                                    )
                                    selectedTranscriptText = ""
                                }
                            })
                        }
                    }
                }
            }
        }

        Card(modifier = Modifier.fillMaxWidth().weight(1f), shape = RoundedCornerShape(10.dp)) {
            Column(Modifier.fillMaxSize().padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("NỘI DUNG ĐÁNG CHÚ Ý", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    TextButton(onClick = { showSavedNotesDialog = true }, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
                        Text("Notes ${personalReviewNotes.size}")
                    }
                }
                OutlinedTextField(
                    value = mainContentFieldValue,
                    onValueChange = { value ->
                        mainContentFieldValue = value
                        meetingNotes = value.text
                        val range = value.selection
                        selectedMainText = if (!range.collapsed) value.text.substring(range.min, range.max) else ""
                    },
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    placeholder = { Text("Các câu/ý đã chọn từ phụ đề…") },
                    textStyle = MaterialTheme.typography.bodySmall,
                    maxLines = 5
                )
                if (selectedMainText.isNotBlank()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(selectedMainText.take(45), style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f), maxLines = 1)
                        TextButton(onClick = {
                            val tag = "#" + selectedMainText.trim().replace(Regex("\\s+"), "_")
                            val existing = meetingKeywords.split(Regex("\\s+")).filter { it.isNotBlank() }
                            if (existing.none { it.equals(tag, ignoreCase = true) }) {
                                meetingKeywords = (existing + tag).joinToString(" ")
                            }
                            selectedMainText = ""
                        }) { Text("→ Hashtag") }
                    }
                }
            }
        }

        Card(modifier = Modifier.fillMaxWidth().weight(1f), shape = RoundedCornerShape(10.dp)) {
            Column(Modifier.fillMaxSize().padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("KEYWORDS / HASHTAGS", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                OutlinedTextField(
                    value = meetingKeywords, onValueChange = { meetingKeywords = it },
                    modifier = Modifier.fillMaxSize(), placeholder = { Text("Chọn từ khóa từ nội dung chính, ví dụ #TienDo #ChiPhi…") },
                    textStyle = MaterialTheme.typography.bodySmall,
                    maxLines = 4
                )
            }
        }
    }

    if (showReviewDialog) {
        AlertDialog(
            onDismissRequest = { showReviewDialog = false },
            title = { Text("Ghi chú cá nhân") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("“${selectedTranscriptText.take(220)}”", style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf("Thông tin sai", "Phản biện", "Bổ sung", "Theo dõi").forEach { kind ->
                            FilterChip(selected = reviewNoteType == kind, onClick = { reviewNoteType = kind }, label = { Text(kind, style = MaterialTheme.typography.labelSmall) })
                        }
                    }
                    OutlinedTextField(value = reviewNoteDraft, onValueChange = { reviewNoteDraft = it }, label = { Text("Nhận xét của bạn") }, minLines = 2)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (selectedTranscriptText.isNotBlank() && reviewNoteDraft.isNotBlank()) {
                        personalReviewNotes = personalReviewNotes + PersonalReviewNote(selectedTranscriptText.trim(), reviewNoteType, reviewNoteDraft.trim())
                        reviewNoteDraft = ""; selectedTranscriptText = ""
                    }
                    showReviewDialog = false
                }) { Text("Lưu") }
            },
            dismissButton = { TextButton(onClick = { showReviewDialog = false }) { Text("Hủy") } }
        )
    }
    if (showSavedNotesDialog) {
        AlertDialog(
            onDismissRequest = { showSavedNotesDialog = false },
            title = { Text("Ghi chú cá nhân (${personalReviewNotes.size})") },
            text = {
                Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    personalReviewNotes.forEachIndexed { index, item ->
                        Column {
                            Text(item.type, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                            Text("“${item.quote}”", style = MaterialTheme.typography.bodySmall)
                            Text(item.note, style = MaterialTheme.typography.bodyMedium)
                            TextButton(onClick = { personalReviewNotes = personalReviewNotes.filterIndexed { i, _ -> i != index } }) { Text("Xóa") }
                        }
                        Divider()
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showSavedNotesDialog = false }) { Text("Đóng") } }
        )
    }

}

private fun buildTranscriptAnnotatedString(text: String, highlights: List<TranscriptHighlight>): AnnotatedString = buildAnnotatedString {
    append(text)
    highlights.forEach { item ->
        val start = item.start.coerceIn(0, text.length)
        val end = item.end.coerceIn(start, text.length)
        if (end > start) {
            runCatching { addStyle(SpanStyle(background = Color(android.graphics.Color.parseColor(item.colorHex))), start, end) }
        }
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
