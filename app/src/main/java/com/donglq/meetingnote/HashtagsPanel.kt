package com.donglq.meetingnote

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.weight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

internal data class HashtagSourceMatch(
    val item: String,
    val highlight: TranscriptHighlight?
)

/** Resolves a hashtag to its matching important-content item and source transcript range. */
internal fun resolveHashtagSourceMatch(
    tag: String,
    meetingNotes: String,
    transcriptText: String,
    transcriptHighlights: List<TranscriptHighlight>
): HashtagSourceMatch? {
    val importantItems = meetingNotes.split("\n").filter { it.isNotBlank() }
    val keyword = tag.removePrefix("#").replace("_", " ")
    val sourceIndex = importantItems.indexOfFirst { item ->
        val generated = "#" + item.trim().replace(Regex("\\s+"), "_")
            .replace(Regex("[^\\p{L}\\p{N}_#]"), "")
        generated.equals(tag, ignoreCase = true) || item.contains(keyword, ignoreCase = true)
    }
    if (sourceIndex < 0) return null

    val item = importantItems[sourceIndex]
    val matchingHighlights = transcriptHighlights.filter { highlight ->
        highlight.start >= 0 && highlight.end >= highlight.start && highlight.end <= transcriptText.length &&
            transcriptText.substring(highlight.start, highlight.end).trim() == item
    }
    val occurrence = importantItems.take(sourceIndex + 1).count { it == item } - 1
    return HashtagSourceMatch(item, matchingHighlights.getOrNull(occurrence.coerceAtLeast(0)))
}

@Composable
internal fun HashtagsPanel(
    modifier: Modifier,
    meetingNotes: String,
    meetingKeywords: String,
    transcriptText: String,
    transcriptHighlights: List<TranscriptHighlight>,
    onCopy: () -> Unit,
    onKeywordsChange: (String) -> Unit,
    onOpenSource: (HashtagSourceMatch) -> Unit
) {
    Card(modifier = modifier, shape = RoundedCornerShape(10.dp)) {
        Column(Modifier.fillMaxSize().padding(5.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(modifier = Modifier.height(28.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "HASHTAG",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onCopy, enabled = meetingKeywords.isNotBlank(), modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Default.ContentCopy, contentDescription = "Sao chép hashtags", modifier = Modifier.size(20.dp))
                }
            }
            val hashtagItems = meetingKeywords.split(Regex("\\s+")).filter { it.isNotBlank() }
            if (hashtagItems.isNotEmpty()) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    hashtagItems.forEach { tag ->
                        FilterChip(
                            selected = false,
                            onClick = {
                                resolveHashtagSourceMatch(tag, meetingNotes, transcriptText, transcriptHighlights)
                                    ?.let(onOpenSource)
                            },
                            label = { Text(tag, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }
            }
            OutlinedTextField(
                value = meetingKeywords,
                onValueChange = onKeywordsChange,
                modifier = Modifier.fillMaxWidth().weight(1f),
                placeholder = { Text("Chọn từ khóa từ nội dung chính, ví dụ #TienDo #ChiPhi…") },
                textStyle = MaterialTheme.typography.bodySmall,
                maxLines = 4
            )
        }
    }
}
