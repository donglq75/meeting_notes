package com.donglq.meetingnote

import android.media.MediaRecorder
import android.net.Uri
import android.os.Bundle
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Divider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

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
                        stopRecording = ::stopRecording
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
            val output = File(directory, "MeetingNote_$stamp.m4a")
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
    stopRecording: () -> AudioSelection?
) {
    var selectedAudio by remember { mutableStateOf<AudioSelection?>(null) }
    var isRecording by remember { mutableStateOf(false) }
    var recordingError by remember { mutableStateOf<String?>(null) }
    val audioPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        selectedAudio = uri?.let(describeAudio)
        recordingError = null
    }
    val microphonePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            recordingError = startRecording()
            isRecording = recordingError == null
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
                "Ghi nhận cuộc họp · Xử lý hoàn toàn trên thiết bị",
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
                Column {
                    Text("Chế độ ngoại tuyến", fontWeight = FontWeight.SemiBold)
                    Text(
                        "Không có quyền Internet. Bản ghi được lưu trong vùng dữ liệu riêng của ứng dụng, không tự tải lên.",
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
                        Text("Dùng để thử nghiệm với bản ghi từ ứng dụng khác.", style = MaterialTheme.typography.bodySmall)
                    }
                }
                OutlinedButton(
                    onClick = { audioPicker.launch(arrayOf("audio/*")) },
                    enabled = !isRecording,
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
                    Text("Có thể phát lại bằng trình phát âm thanh của máy; chức năng nhận dạng sẽ được bổ sung ở bước tiếp theo.", style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(onClick = {}, enabled = false, modifier = Modifier.fillMaxWidth()) {
                        Text("Nhận dạng — đang tích hợp engine")
                    }
                }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Lộ trình gần nhất", style = MaterialTheme.typography.titleMedium)
            RoadmapItem("01", "Ghi âm và import audio cục bộ", true)
            RoadmapItem("02", "Tích hợp ASR tiếng Việt chạy offline", false)
            RoadmapItem("03", "Hiển thị transcript và mốc thời gian", false)
            RoadmapItem("04", "Phát lại, hiệu đính và benchmark model", false)
        }
        Text(
            "Bản thử nghiệm 0.2.0 · Ghi âm lưu trong dữ liệu riêng của ứng dụng.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun RoadmapItem(number: String, title: String, complete: Boolean) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(number, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
        Text(title, style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.weight(1f))
        Text(if (complete) "✓" else "○", color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun formatFileSize(bytes: Long): String {
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb >= 1) "%.1f MB".format(mb) else "%.0f KB".format(bytes / 1024.0)
}
