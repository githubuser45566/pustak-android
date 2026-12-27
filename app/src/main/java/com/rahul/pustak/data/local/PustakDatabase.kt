package com.rahul.pustak.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [LibraryBookEntity::class, OcrPageCacheEntity::class],
    version = 3,
    exportSchema = false
)
abstract class PustakDatabase : RoomDatabase() {
    abstract fun libraryDao(): LibraryDao
    abstract fun ocrCacheDao(): OcrCacheDao

    companion object {
        @Volatile
        private var INSTANCE: PustakDatabase? = null

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE INDEX IF NOT EXISTS index_library_books_writer ON library_books(writer)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_library_books_language ON library_books(language)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_library_books_category ON library_books(category)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_library_books_year ON library_books(year)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_library_books_format ON library_books(format)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_library_books_isFavorite ON library_books(isFavorite)")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS ocr_page_cache (
                        bookId TEXT NOT NULL,
                        pageIndex INTEGER NOT NULL,
                        text TEXT NOT NULL,
                        usedOcr INTEGER NOT NULL,
                        updatedAt INTEGER NOT NULL,
                        PRIMARY KEY(bookId, pageIndex)
                    )
                    """.trimIndent()
                )
            }
        }

        fun getInstance(context: Context): PustakDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    PustakDatabase::class.java,
                    "pustak_library.db"
                ).addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
