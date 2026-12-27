package com.rahul.pustak.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "library_books",
    indices = [
        Index(value = ["writer"]),
        Index(value = ["language"]),
        Index(value = ["category"]),
        Index(value = ["year"]),
        Index(value = ["format"]),
        Index(value = ["isFavorite"]),
        Index(value = ["contentSha256"])
    ]
)
data class LibraryBookEntity(
    @PrimaryKey val id: String,
    val source: String,
    val sourceId: String,
    val title: String,
    val writer: String,
    val language: String,
    val category: String,
    val year: Int?,
    val format: String,
    val coverUrl: String?,
    val downloadUrl: String?,
    val localPath: String?,
    val fileSizeBytes: Long = 0L,
    val contentSha256: String? = null,
    val currentPage: Int = 0,
    val totalPages: Int = 0,
    val scrollOffset: Int = 0,
    val rotationDegrees: Int = 0,
    val lockRotation: Boolean = false,
    val isFavorite: Boolean = false,
    val addedAt: Long = System.currentTimeMillis(),
    val lastReadAt: Long = 0L
)
