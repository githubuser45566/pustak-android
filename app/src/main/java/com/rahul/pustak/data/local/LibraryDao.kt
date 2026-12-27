package com.rahul.pustak.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface LibraryDao {
    @Query("SELECT * FROM library_books ORDER BY CASE WHEN lastReadAt > 0 THEN lastReadAt ELSE addedAt END DESC")
    fun observeAll(): Flow<List<LibraryBookEntity>>

    @Query("SELECT COUNT(*) FROM library_books")
    fun observeCount(): Flow<Int>

    @Query(
        """
        SELECT * FROM library_books
        WHERE (:favoritesOnly = 0 OR isFavorite = 1)
          AND (:formatFilter IS NULL OR UPPER(format) = UPPER(:formatFilter))
          AND (
            :query = '' OR
            title LIKE '%' || :query || '%' OR
            writer LIKE '%' || :query || '%' OR
            category LIKE '%' || :query || '%' OR
            language LIKE '%' || :query || '%' OR
            CAST(year AS TEXT) LIKE '%' || :query || '%'
          )
        ORDER BY CASE WHEN lastReadAt > 0 THEN lastReadAt ELSE addedAt END DESC
        """
    )
    fun observeFiltered(
        query: String,
        formatFilter: String?,
        favoritesOnly: Boolean
    ): Flow<List<LibraryBookEntity>>

    @Query("SELECT * FROM library_books WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): LibraryBookEntity?

    @Query("SELECT * FROM library_books WHERE contentSha256 = :sha256 LIMIT 1")
    suspend fun findByContentHash(sha256: String): LibraryBookEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(book: LibraryBookEntity)

    @Query("DELETE FROM library_books WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query(
        """
        UPDATE library_books
        SET currentPage = :currentPage,
            totalPages = :totalPages,
            scrollOffset = :scrollOffset,
            lastReadAt = :lastReadAt
        WHERE id = :id
        """
    )
    suspend fun updateProgress(
        id: String,
        currentPage: Int,
        totalPages: Int,
        scrollOffset: Int,
        lastReadAt: Long
    )

    @Query("UPDATE library_books SET rotationDegrees = :rotationDegrees, lockRotation = :lockRotation WHERE id = :id")
    suspend fun updateRotation(id: String, rotationDegrees: Int, lockRotation: Boolean)

    @Query("UPDATE library_books SET isFavorite = :isFavorite WHERE id = :id")
    suspend fun updateFavorite(id: String, isFavorite: Boolean)

    @Query("UPDATE library_books SET localPath = :localPath, fileSizeBytes = :fileSizeBytes WHERE id = :id")
    suspend fun updateLocalFile(id: String, localPath: String, fileSizeBytes: Long)

    @Query(
        """
        UPDATE library_books
        SET title = :title,
            writer = :writer,
            language = :language,
            category = :category,
            year = :year
        WHERE id = :id
        """
    )
    suspend fun updateMetadata(
        id: String,
        title: String,
        writer: String,
        language: String,
        category: String,
        year: Int?
    )
}
