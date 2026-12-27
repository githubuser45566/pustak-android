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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.rahul.pustak.data.model.BookFormat
import com.rahul.pustak.data.model.BookSource
import com.rahul.pustak.data.model.CatalogBook
import com.rahul.pustak.data.model.SortOption

private val LANGUAGES = listOf(
    "Hindi", "All", "English", "Sanskrit", "Urdu", "Marathi", "Bengali", "Tamil", "Gujarati", "Punjabi"
)

private val CATEGORIES = listOf(
    "All", "Literature", "Fiction", "Poetry", "History", "Philosophy", "Religion", "Science", "Biography", "Children", "Comics"
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiscoverScreen(
    state: DiscoverUiState,
    savedBookIds: Set<String>,
    onSearchQueryChange: (String) -> Unit,
    onSelectLanguage: (String) -> Unit,
    onSelectCategory: (String) -> Unit,
    onSelectFormat: (BookFormat?) -> Unit,
    onApplyAdvancedFilters: (writer: String, yearFrom: Int?, yearTo: Int?, source: BookSource?, sort: SortOption) -> Unit,
    onTriggerSearch: () -> Unit,
    onLoadMore: () -> Unit,
    onBookClick: (CatalogBook) -> Unit,
    onWriterClick: (String) -> Unit
) {
    var showFilterSheet by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = state.filter.query,
                onValueChange = onSearchQueryChange,
                modifier = Modifier.weight(1f),
                placeholder = { Text("Search free books, writers, topics...") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    if (state.filter.query.isNotEmpty()) {
                        IconButton(onClick = {
                            onSearchQueryChange("")
                            onTriggerSearch()
                        }) {
                            Icon(Icons.Default.Clear, contentDescription = "Clear")
                        }
                    }
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onTriggerSearch() })
            )
            Spacer(Modifier.width(8.dp))
            OutlinedButton(
                onClick = { showFilterSheet = true },
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 14.dp)
            ) {
                Icon(Icons.Default.FilterList, contentDescription = "Filters")
            }
        }

        // Language quick row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            LANGUAGES.forEach { lang ->
                FilterChip(
                    selected = state.filter.language.equals(lang, ignoreCase = true),
                    onClick = {
                        onSelectLanguage(lang)
                        onTriggerSearch()
                    },
                    label = { Text(lang) }
                )
            }
        }

        // Category & Format quick row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = state.filter.format == null,
                onClick = {
                    onSelectFormat(null)
                    onTriggerSearch()
                },
                label = { Text("All Formats") }
            )
            BookFormat.entries.forEach { fmt ->
                FilterChip(
                    selected = state.filter.format == fmt,
                    onClick = {
                        onSelectFormat(fmt)
                        onTriggerSearch()
                    },
                    label = { Text(fmt.label) }
                )
            }
            CATEGORIES.forEach { cat ->
                val active = (cat == "All" && state.filter.category.isBlank()) ||
                    state.filter.category.equals(cat, ignoreCase = true)
                FilterChip(
                    selected = active,
                    onClick = {
                        onSelectCategory(if (cat == "All") "" else cat)
                        onTriggerSearch()
                    },
                    label = { Text(cat) }
                )
            }
        }

        // Active filter summary bar
        if (state.filter.writer.isNotBlank() || state.filter.yearFrom != null || state.filter.yearTo != null || state.filter.source != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (state.filter.writer.isNotBlank()) {
                    AssistChip(
                        onClick = {
                            onApplyAdvancedFilters("", state.filter.yearFrom, state.filter.yearTo, state.filter.source, state.filter.sort)
                            onTriggerSearch()
                        },
                        label = { Text("Writer: ${state.filter.writer} ×") }
                    )
                }
                if (state.filter.yearFrom != null || state.filter.yearTo != null) {
                    val label = "Year: ${state.filter.yearFrom ?: "*"}–${state.filter.yearTo ?: "*"}"
                    AssistChip(
                        onClick = {
                            onApplyAdvancedFilters(state.filter.writer, null, null, state.filter.source, state.filter.sort)
                            onTriggerSearch()
                        },
                        label = { Text("$label ×") }
                    )
                }
                state.filter.source?.let { src ->
                    AssistChip(
                        onClick = {
                            onApplyAdvancedFilters(state.filter.writer, state.filter.yearFrom, state.filter.yearTo, null, state.filter.sort)
                            onTriggerSearch()
                        },
                        label = { Text("${src.label} ×") }
                    )
                }
            }
        }

        when {
            state.isLoading -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator()
                        Spacer(Modifier.height(12.dp))
                        Text("Fetching free books...", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            state.errorMessage != null && state.books.isEmpty() -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(24.dp)
                    ) {
                        Text(state.errorMessage, style = MaterialTheme.typography.bodyMedium)
                        Spacer(Modifier.height(12.dp))
                        Button(onClick = onTriggerSearch) { Text("Retry") }
                    }
                }
            }
            state.books.isEmpty() -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        "No free books matched those filters. Try broadening Language or Category.",
                        modifier = Modifier.padding(24.dp)
                    )
                }
            }
            else -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item {
                        Text(
                            text = "${state.totalFound} free matches • Sorted by ${state.filter.sort.label}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    items(state.books, key = { it.id }) { book ->
                        val isSaved = savedBookIds.any { it.startsWith("${book.id}:") }
                        CatalogBookCard(
                            book = book,
                            isSaved = isSaved,
                            onClick = { onBookClick(book) },
                            onWriterClick = { onWriterClick(book.writer) }
                        )
                    }

                    if (state.hasMore) {
                        item {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                if (state.isLoadingMore) {
                                    CircularProgressIndicator(modifier = Modifier.size(28.dp))
                                } else {
                                    OutlinedButton(onClick = onLoadMore) {
                                        Text("Load More Books")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showFilterSheet) {
        var writerText by remember(state.filter.writer) { mutableStateOf(state.filter.writer) }
        var yearFromText by remember(state.filter.yearFrom) { mutableStateOf(state.filter.yearFrom?.toString().orEmpty()) }
        var yearToText by remember(state.filter.yearTo) { mutableStateOf(state.filter.yearTo?.toString().orEmpty()) }
        var selectedSource by remember(state.filter.source) { mutableStateOf(state.filter.source) }
        var selectedSort by remember(state.filter.sort) { mutableStateOf(state.filter.sort) }

        ModalBottomSheet(onDismissRequest = { showFilterSheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("Filter & Organize Catalog", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

                OutlinedTextField(
                    value = writerText,
                    onValueChange = { writerText = it },
                    label = { Text("Writer / Author") },
                    placeholder = { Text("e.g. Premchand, Tagore, Dinkar") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = yearFromText,
                        onValueChange = { yearFromText = it.filter(Char::isDigit).take(4) },
                        label = { Text("Year From") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = yearToText,
                        onValueChange = { yearToText = it.filter(Char::isDigit).take(4) },
                        label = { Text("Year To") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }

                Text("Source", style = MaterialTheme.typography.labelLarge)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = selectedSource == null,
                        onClick = { selectedSource = null },
                        label = { Text("All Free Sources") }
                    )
                    listOf(BookSource.ARCHIVE, BookSource.GUTENDEX, BookSource.OPEN_LIBRARY).forEach { src ->
                        FilterChip(
                            selected = selectedSource == src,
                            onClick = { selectedSource = src },
                            label = { Text(src.label) }
                        )
                    }
                }

                Text("Sort Order", style = MaterialTheme.typography.labelLarge)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SortOption.entries.forEach { sortOpt ->
                        FilterChip(
                            selected = selectedSort == sortOpt,
                            onClick = { selectedSort = sortOpt },
                            label = { Text(sortOpt.label) }
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            onApplyAdvancedFilters("", null, null, null, SortOption.DOWNLOADS)
                            showFilterSheet = false
                            onTriggerSearch()
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Reset")
                    }
                    Button(
                        onClick = {
                            onApplyAdvancedFilters(
                                writerText.trim(),
                                yearFromText.toIntOrNull(),
                                yearToText.toIntOrNull(),
                                selectedSource,
                                selectedSort
                            )
                            showFilterSheet = false
                            onTriggerSearch()
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Apply")
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

@Composable
private fun CatalogBookCard(
    book: CatalogBook,
    isSaved: Boolean,
    onClick: () -> Unit,
    onWriterClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
    ) {
        Row(modifier = Modifier.padding(12.dp)) {
            Box(
                modifier = Modifier
                    .width(72.dp)
                    .height(104.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = book.title.take(2).uppercase(),
                    style = MaterialTheme.typography.titleMedium,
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
                Spacer(Modifier.height(2.dp))
                Text(
                    text = book.writer,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.clickable(onClick = onWriterClick)
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = listOfNotNull(
                        book.language,
                        book.year?.toString(),
                        book.category
                    ).joinToString(" • "),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(6.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val formats = if (book.availableFormats.isNotEmpty()) {
                        book.availableFormats.map { it.format }
                    } else {
                        book.hintedFormats
                    }
                    formats.take(3).forEach { fmt ->
                        SuggestionChip(
                            onClick = onClick,
                            label = { Text(fmt.label, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                    if (isSaved) {
                        Text(
                            text = "Saved",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}
