package com.rahul.pustak.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface OcrCacheDao {
    @Query("SELECT * FROM ocr_page_cache WHERE bookId = :bookId AND pageIndex = :pageIndex LIMIT 1")
    suspend fun getPage(bookId: String, pageIndex: Int): OcrPageCacheEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: OcrPageCacheEntity)

    @Query("DELETE FROM ocr_page_cache WHERE bookId = :bookId AND pageIndex = :pageIndex")
    suspend fun deletePage(bookId: String, pageIndex: Int)

    @Query("DELETE FROM ocr_page_cache WHERE bookId = :bookId")
    suspend fun deleteForBook(bookId: String)
}
