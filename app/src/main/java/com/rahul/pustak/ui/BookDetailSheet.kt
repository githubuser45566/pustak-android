package com.rahul.pustak.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rahul.pustak.data.model.BookFileOption
import com.rahul.pustak.data.model.CatalogBook

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookDetailSheet(
    book: CatalogBook,
    resolvedFiles: List<BookFileOption>,
    isResolvingFiles: Boolean,
    fileResolveError: String?,
    downloadingBookId: String?,
    downloadProgress: Float?,
    downloadError: String?,
    savedBookIds: Set<String>,
    onDismiss: () -> Unit,
    onFilterByWriter: (String) -> Unit,
    onDownloadAndOpen: (BookFileOption) -> Unit,
    onCancelDownload: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = book.title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Writer: ${book.writer}",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f)
                )
                OutlinedButton(onClick = { onFilterByWriter(book.writer) }) {
                    Text("More by Writer")
                }
            }

            Text(
                text = listOfNotNull(
                    "Language: ${book.language}",
                    "Category: ${book.category}",
                    book.year?.let { "Year: $it" },
                    "Source: ${book.source.label}"
                ).joinToString(" • "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (book.description.isNotBlank()) {
                Text(
                    text = book.description.take(260) + if (book.description.length > 260) "…" else "",
                    style = MaterialTheme.typography.bodySmall
                )
            }

            Spacer(Modifier.height(4.dp))
            Text(
                text = "Available Free Editions (${resolvedFiles.size})",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )

            when {
                isResolvingFiles -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.width(20.dp).height(20.dp))
                        Spacer(Modifier.width(10.dp))
                        Text("Checking free download files...")
                    }
                }
                fileResolveError != null -> {
                    Text(fileResolveError, color = MaterialTheme.colorScheme.error)
                }
                resolvedFiles.isEmpty() -> {
                    Text("No direct download files found.")
                }
                else -> {
                    resolvedFiles.forEach { option ->
                        val targetId = "${book.id}:${option.format.name}"
                        val isDownloading = downloadingBookId == targetId
                        val isSaved = savedBookIds.contains(targetId)
                        val sizeText = if (option.sizeBytes > 0) {
                            val mb = option.sizeBytes / (1024.0 * 1024.0)
                            String.format(" (%.1f MB)", mb)
                        } else {
                            ""
                        }

                        Column(modifier = Modifier.fillMaxWidth()) {
                            Button(
                                onClick = { onDownloadAndOpen(option) },
                                enabled = downloadingBookId == null,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = if (isSaved) {
                                        "Open ${option.format.label}$sizeText"
                                    } else {
                                        "Download & Read ${option.format.label}$sizeText"
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (option.fileName.isNotBlank()) {
                                Text(
                                    text = option.fileName.substringAfterLast('/'),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (isDownloading) {
                                Spacer(Modifier.height(4.dp))
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    if (downloadProgress != null) {
                                        LinearProgressIndicator(
                                            progress = { downloadProgress },
                                            modifier = Modifier.weight(1f)
                                        )
                                    } else {
                                        LinearProgressIndicator(modifier = Modifier.weight(1f))
                                    }
                                    TextButton(onClick = onCancelDownload) {
                                        Text("Cancel")
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (downloadError != null) {
                Text(downloadError, color = MaterialTheme.colorScheme.error)
            }

            Spacer(Modifier.height(20.dp))
        }
    }
}
