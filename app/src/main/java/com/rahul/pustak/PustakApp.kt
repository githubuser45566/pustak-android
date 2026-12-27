package com.rahul.pustak

import android.app.Application
import com.rahul.pustak.data.local.PustakDatabase
import com.rahul.pustak.data.repository.BookRepository
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader

class PustakApp : Application() {
    val database by lazy { PustakDatabase.getInstance(this) }
    val repository by lazy { BookRepository(this, database, database.libraryDao(), database.ocrCacheDao()) }

    override fun onCreate() {
        super.onCreate()
        PDFBoxResourceLoader.init(applicationContext)
    }
}
