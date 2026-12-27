package com.rahul.pustak.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface OcrCacheDao {
    @Query(
        """
        SELECT * FROM ocr_page_cache
        WHERE bookId = :bookId AND pageIndex = :pageIndex AND mode = :mode AND fileFingerprint = :fileFingerprint
        LIMIT 1
        """
    )
    suspend fun getPage(
        bookId: String,
        pageIndex: Int,
        mode: String,
        fileFingerprint: String
    ): OcrPageCacheEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: OcrPageCacheEntity)

    @Query("DELETE FROM ocr_page_cache WHERE bookId = :bookId")
    suspend fun deleteForBook(bookId: String)
}
