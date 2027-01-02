package com.donglq.meetingnote

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.donglq.meetingnote.security.LocalVaultStore

@Composable
internal fun VaultSetupDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val store = remember(context) { LocalVaultStore(context.applicationContext) }
    var recoveryKey by remember { mutableStateOf<String?>(null) }
    var acknowledged by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var createdHere by remember { mutableStateOf(false) }
    var alreadyConfigured by remember { mutableStateOf(store.hasVault()) }
    val exportEnvelope = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        if (uri != null) {
            runCatching {
                val bytes = store.readRecoveryEnvelope()
                try {
                    context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                        ?: error("Không mở được tệp đích.")
                } finally {
                    bytes.fill(0)
                }
            }.onSuccess { statusMessage = "Đã xuất tệp khôi phục đã mã hóa. Tệp này không chứa Recovery Key." }
                .onFailure { statusMessage = it.localizedMessage ?: "Không xuất được tệp khôi phục." }
        }
    }
    val importEnvelope = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            runCatching {
                val recovery = recoveryKey?.trim().orEmpty()
                require(recovery.isNotBlank()) { "Nhập Recovery Key trước khi chọn tệp." }
                val envelope = context.contentResolver.openInputStream(uri)?.use { input ->
                    val buffer = ByteArray(70)
                    var total = 0
                    while (total < buffer.size) {
                        val count = input.read(buffer, total, buffer.size - total)
                        if (count < 0) break
                        total += count
                    }
                    require(total == 69 && input.read() == -1) {
                        "Tệp recovery envelope không đúng kích thước."
                    }
                    buffer.copyOf(total)
                } ?: error("Không đọc được tệp khôi phục.")
                try {
                    store.restoreWithRecoveryKey(envelope, recovery)
                } finally {
                    envelope.fill(0)
                }
            }.onSuccess {
                alreadyConfigured = true
                recoveryKey = null
                statusMessage = "Khôi phục vault trên thiết bị này thành công."
            }.onFailure { statusMessage = it.localizedMessage ?: "Không khôi phục được vault." }
        }
    }

    AlertDialog(
        onDismissRequest = { if (recoveryKey == null) onDismiss() },
        title = { Text("Kho mã hóa MeetingNote") },
        text = {
            Column(
                Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Kho mã hóa bảo vệ khóa dữ liệu trên thiết bị. Recovery Key dùng để khôi phục vault trên điện thoại hoặc máy tính bảng khác.")
                if (alreadyConfigured) {
                    Text("Thiết bị này đã có vault cục bộ.")
                    OutlinedButton(onClick = { exportEnvelope.launch("MeetingNote-recovery-envelope.mne") }) {
                        Text("Xuất tệp khôi phục đã mã hóa")
                    }
                    Text("Chỉ tệp envelope được xuất; tệp không chứa Recovery Key. Hãy giữ Recovery Key riêng.")
                } else if (createdHere) {
                    Text("RECOVERY KEY — hãy lưu chính xác ở nơi an toàn. MeetingNote không thể xem lại khóa này sau khi đóng.")
                    SelectionContainer {
                        Text(recoveryKey.orEmpty(), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(onClick = { exportEnvelope.launch("MeetingNote-recovery-envelope.mne") }) {
                        Text("Xuất tệp khôi phục đã mã hóa")
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = acknowledged, onCheckedChange = { acknowledged = it })
                        Text("Tôi đã lưu Recovery Key ở nơi an toàn.")
                    }
                    Text("Không lưu Recovery Key cùng thư mục OneDrive đồng bộ.")
                } else {
                    Text("Khôi phục trên thiết bị mới: nhập Recovery Key, sau đó chọn tệp recovery envelope đã xuất từ thiết bị cũ.")
                    OutlinedTextField(
                        value = recoveryKey.orEmpty(),
                        onValueChange = { recoveryKey = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Recovery Key") },
                        singleLine = true
                    )
                    OutlinedButton(
                        onClick = { importEnvelope.launch(arrayOf("application/octet-stream", "*/*")) },
                        enabled = !recoveryKey.isNullOrBlank()
                    ) { Text("Chọn tệp và khôi phục vault") }
                    if (recoveryKey == null) {
                        Text("Hoặc tạo vault mới trên thiết bị này.")
                        Button(onClick = {
                            runCatching { store.createVault() }
                                .onSuccess { recoveryKey = it.recoveryKey; createdHere = true; statusMessage = null }
                                .onFailure { statusMessage = it.localizedMessage ?: "Không tạo được vault." }
                        }) { Text("Tạo Recovery Key mới") }
                    }
                }
                statusMessage?.let { Text(it, color = if (it.startsWith("Đã") || it.startsWith("Khôi phục")) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            when {
                alreadyConfigured -> TextButton(onClick = onDismiss) { Text("Đóng") }
                recoveryKey == null -> TextButton(onClick = onDismiss) { Text("Để sau") }
                else -> Button(onClick = onDismiss, enabled = acknowledged) { Text("Hoàn tất") }
            }
        },
        dismissButton = {
            if (recoveryKey != null && !alreadyConfigured && !createdHere) {
                TextButton(onClick = { if (acknowledged) onDismiss() }) { Text("Đóng") }
            }
        }
    )
}

