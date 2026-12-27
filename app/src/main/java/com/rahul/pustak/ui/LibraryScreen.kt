package com.rahul.pustak.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.rahul.pustak.data.local.LibraryBookEntity
import com.rahul.pustak.data.model.BookFormat
import com.rahul.pustak.data.model.LibraryGroupBy

@Composable
fun LibraryScreen(
    books: List<LibraryBookEntity>,
    totalLibraryCount: Int,
    uiState: LibraryUiState,
    onSearchChange: (String) -> Unit,
    onGroupByChange: (LibraryGroupBy) -> Unit,
    onFormatFilterChange: (BookFormat?) -> Unit,
    onToggleFavoritesOnly: () -> Unit,
    onImportClick: () -> Unit,
    onOpenBook: (LibraryBookEntity) -> Unit,
    onToggleFavorite: (LibraryBookEntity) -> Unit,
    onDeleteBook: (LibraryBookEntity) -> Unit,
    onUpdateMetadata: (id: String, title: String, writer: String, language: String, category: String, year: Int?) -> Unit
) {
    var editingBook by remember { mutableStateOf<LibraryBookEntity?>(null) }

    val grouped: Map<String, List<LibraryBookEntity>> = remember(books, uiState.groupBy) {
        when (uiState.groupBy) {
            LibraryGroupBy.ALL -> mapOf("All Books" to books)
            LibraryGroupBy.LANGUAGE -> books.groupBy { it.language.ifBlank { "Unknown" } }.toSortedMap()
            LibraryGroupBy.CATEGORY -> books.groupBy { it.category.ifBlank { "General" } }.toSortedMap()
            LibraryGroupBy.WRITER -> books.groupBy { it.writer.ifBlank { "Unknown Writer" } }.toSortedMap()
            LibraryGroupBy.YEAR -> books.groupBy { it.year?.toString() ?: "Unknown Year" }
                .toSortedMap(compareByDescending { it })
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = uiState.searchQuery,
                onValueChange = onSearchChange,
                modifier = Modifier.weight(1f),
                placeholder = { Text("Filter library by title, writer, year...") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                singleLine = true
            )
            Spacer(Modifier.width(8.dp))
            Button(
                onClick = onImportClick,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 14.dp)
            ) {
                Icon(Icons.Default.Add, contentDescription = null)
                Spacer(Modifier.width(4.dp))
                Text("Import")
            }
        }

        // Organize By row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            LibraryGroupBy.entries.forEach { group ->
                FilterChip(
                    selected = uiState.groupBy == group,
                    onClick = { onGroupByChange(group) },
                    label = { Text("By ${group.label}") }
                )
            }
        }

        // Format + Favorites row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = uiState.favoritesOnly,
                onClick = onToggleFavoritesOnly,
                label = { Text("Favorites") }
            )
            FilterChip(
                selected = uiState.formatFilter == null,
                onClick = { onFormatFilterChange(null) },
                label = { Text("All Formats") }
            )
            BookFormat.entries.forEach { fmt ->
                FilterChip(
                    selected = uiState.formatFilter == fmt,
                    onClick = { onFormatFilterChange(fmt) },
                    label = { Text(fmt.label) }
                )
            }
        }

        if (books.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(24.dp)
                ) {
                    Text(
                        text = if (totalLibraryCount == 0) {
                            "Your library is empty. Download free books from Discover or tap Import to open local EPUB, PDF, or CBZ files."
                        } else {
                            "No library books match your filter."
                        },
                        style = MaterialTheme.typography.bodyMedium
                    )
                    if (totalLibraryCount == 0) {
                        Spacer(Modifier.height(12.dp))
                        OutlinedButton(onClick = onImportClick) {
                            Text("Import Local EPUB / PDF / CBZ")
                        }
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                grouped.forEach { (sectionTitle, sectionBooks) ->
                    if (uiState.groupBy != LibraryGroupBy.ALL) {
                        item(key = "header_$sectionTitle") {
                            Text(
                                text = "$sectionTitle (${sectionBooks.size})",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(top = 6.dp, bottom = 2.dp)
                            )
                        }
                    }
                    items(sectionBooks, key = { it.id }) { book ->
                        LibraryBookCard(
                            book = book,
                            onClick = { onOpenBook(book) },
                            onToggleFavorite = { onToggleFavorite(book) },
                            onEdit = { editingBook = book },
                            onDelete = { onDeleteBook(book) }
                        )
                    }
                }
            }
        }
    }

    editingBook?.let { target ->
        var title by remember(target.id) { mutableStateOf(target.title) }
        var writer by remember(target.id) { mutableStateOf(target.writer) }
        var language by remember(target.id) { mutableStateOf(target.language) }
        var category by remember(target.id) { mutableStateOf(target.category) }
        var yearText by remember(target.id) { mutableStateOf(target.year?.toString().orEmpty()) }

        AlertDialog(
            onDismissRequest = { editingBook = null },
            title = { Text("Organize Book Details") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Title") }, singleLine = true)
                    OutlinedTextField(value = writer, onValueChange = { writer = it }, label = { Text("Writer") }, singleLine = true)
                    OutlinedTextField(value = language, onValueChange = { language = it }, label = { Text("Language") }, singleLine = true)
                    OutlinedTextField(value = category, onValueChange = { category = it }, label = { Text("Category") }, singleLine = true)
                    OutlinedTextField(
                        value = yearText,
                        onValueChange = { yearText = it.filter(Char::isDigit).take(4) },
                        label = { Text("Year") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onUpdateMetadata(
                            target.id,
                            title.trim().ifEmpty { target.title },
                            writer.trim().ifEmpty { "Unknown Writer" },
                            language.trim().ifEmpty { "Unknown" },
                            category.trim().ifEmpty { "General" },
                            yearText.toIntOrNull()
                        )
                        editingBook = null
                    }
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { editingBook = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun LibraryBookCard(
    book: LibraryBookEntity,
    onClick: () -> Unit,
    onToggleFavorite: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .width(56.dp)
                    .height(80.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = book.format,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
                if (!book.coverUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = book.coverUrl,
                        contentDescription = book.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }

            Spacer(Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = book.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = book.writer,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = listOfNotNull(
                        book.format,
                        book.language,
                        book.year?.toString(),
                        book.category
                    ).joinToString(" • "),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (book.totalPages > 0) {
                    Text(
                        text = "Progress: ${book.currentPage + 1} / ${book.totalPages}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }
            }

            Column(horizontalAlignment = Alignment.End) {
                Row {
                    IconButton(onClick = onToggleFavorite) {
                        Icon(
                            imageVector = if (book.isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                            contentDescription = "Favorite",
                            tint = if (book.isFavorite) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(onClick = onEdit) {
                        Icon(Icons.Default.Edit, contentDescription = "Edit tags")
                    }
                    IconButton(onClick = onDelete) {
                        Icon(Icons.Default.Delete, contentDescription = "Remove")
                    }
                }
            }
        }
    }
}
