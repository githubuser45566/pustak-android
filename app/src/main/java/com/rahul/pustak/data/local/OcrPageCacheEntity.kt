package com.rahul.pustak.data.local

import androidx.room.Entity

@Entity(
    tableName = "ocr_page_cache",
    primaryKeys = ["bookId", "pageIndex", "mode"]
)
data class OcrPageCacheEntity(
    val bookId: String,
    val pageIndex: Int,
    val mode: String,
    val fileFingerprint: String,
    val text: String,
    val usedOcr: Boolean,
    val updatedAt: Long = System.currentTimeMillis()
)
