package com.rahul.pustak.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
fun TtsPlayerBar(
    state: TtsUiState,
    darkSurface: Boolean,
    onTogglePlayPause: () -> Unit,
    onPrevChunk: () -> Unit,
    onNextChunk: () -> Unit,
    onCycleSpeed: () -> Unit,
    onCycleVoiceMode: () -> Unit,
    onStop: () -> Unit,
    onReOcrPage: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val containerColor = if (darkSurface) Color(0xFF1A1C20) else MaterialTheme.colorScheme.secondaryContainer
    val contentColor = if (darkSurface) Color.White else MaterialTheme.colorScheme.onSecondaryContainer

    Surface(
        color = containerColor,
        contentColor = contentColor,
        tonalElevation = 4.dp,
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onPrevChunk, enabled = state.currentChunkIndex > 0) {
                        Icon(Icons.Default.SkipPrevious, "Previous sentence")
                    }
                    IconButton(onClick = onTogglePlayPause) {
                        Icon(
                            imageVector = if (state.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                            contentDescription = if (state.isPlaying) "Pause" else "Play"
                        )
                    }
                    IconButton(
                        onClick = onNextChunk,
                        enabled = state.currentChunkIndex + 1 < state.totalChunks
                    ) {
                        Icon(Icons.Default.SkipNext, "Next sentence")
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    AssistChip(
                        onClick = onCycleSpeed,
                        label = { Text("${state.speechRate}x", style = MaterialTheme.typography.labelSmall) }
                    )
                    Spacer(Modifier.width(4.dp))
                    AssistChip(
                        onClick = onCycleVoiceMode,
                        label = { Text(state.voiceMode.label, style = MaterialTheme.typography.labelSmall) }
                    )
                    if (onReOcrPage != null) {
                        IconButton(onClick = onReOcrPage) {
                            Icon(Icons.Default.Refresh, "Re-run OCR for this page")
                        }
                    }
                    IconButton(onClick = onStop) {
                        Icon(Icons.Default.Close, "Close audio")
                    }
                }
            }

            val info = buildString {
                if (state.totalChunks > 0) {
                    append("Audio ${(state.currentChunkIndex + 1).coerceAtMost(state.totalChunks)}/${state.totalChunks}")
                } else {
                    append("Audio")
                }
                if (!state.statusNote.isNullOrBlank()) {
                    append(" • ")
                    append(state.statusNote)
                }
            }
            Text(
                text = info,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 8.dp, bottom = 4.dp)
            )
        }
    }
}
