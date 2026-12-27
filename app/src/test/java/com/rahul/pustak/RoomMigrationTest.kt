package com.rahul.pustak

import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.platform.app.InstrumentationRegistry
import com.rahul.pustak.data.local.PustakDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RoomMigrationTest {

    @get:Rule
    val helper: MigrationTestHelper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        PustakDatabase::class.java,
        emptyList(),
        FrameworkSQLiteOpenHelperFactory()
    )

    @Test
    fun migrateAllVersionsFrom1To5PreservesLibraryRows() {
        helper.createDatabase(TEST_DB, 1).apply {
            execSQL(
                """
                INSERT INTO library_books (
                    id, source, sourceId, title, writer, language, category, year, format,
                    coverUrl, downloadUrl, localPath, fileSizeBytes, currentPage, totalPages,
                    scrollOffset, rotationDegrees, lockRotation, isFavorite, addedAt, lastReadAt
                ) VALUES (
                    'archive:godaan:EPUB', 'ARCHIVE', 'godaan', 'Godaan', 'Premchand', 'Hindi',
                    'Fiction', 1936, 'EPUB', NULL, NULL, '/tmp/godaan.epub', 1024,
                    3, 20, 120, 0, 0, 1, 1000, 2000
                )
                """.trimIndent()
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(
            TEST_DB,
            5,
            true,
            PustakDatabase.MIGRATION_1_2,
            PustakDatabase.MIGRATION_2_3,
            PustakDatabase.MIGRATION_3_4,
            PustakDatabase.MIGRATION_4_5
        )

        db.query("SELECT title, writer, currentPage, scrollOffset, contentSha256 FROM library_books WHERE id = 'archive:godaan:EPUB'").use { cursor ->
            assertEquals(1, cursor.count)
            cursor.moveToFirst()
            assertEquals("Godaan", cursor.getString(0))
            assertEquals("Premchand", cursor.getString(1))
            assertEquals(3, cursor.getInt(2))
            assertEquals(120, cursor.getInt(3))
            assertNull(cursor.getString(4))
        }
        db.close()
    }

    @Test
    fun migrate3To5RecreatesOcrCacheAndAddsSha256Column() {
        helper.createDatabase(TEST_DB, 3).apply {
            execSQL(
                """
                INSERT INTO ocr_page_cache (bookId, pageIndex, text, usedOcr, updatedAt)
                VALUES ('archive:test:PDF', 0, 'legacy text', 1, 1000)
                """.trimIndent()
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(
            TEST_DB,
            5,
            true,
            PustakDatabase.MIGRATION_3_4,
            PustakDatabase.MIGRATION_4_5
        )

        db.query("SELECT COUNT(*) FROM ocr_page_cache").use { cursor ->
            cursor.moveToFirst()
            assertEquals(0, cursor.getInt(0))
        }
        db.close()
    }

    companion object {
        private const val TEST_DB = "pustak_migration_test.db"
    }
}
