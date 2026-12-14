package com.uch.android

import android.app.Application
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.uch.android.data.UchApiClient
import com.uch.android.data.UchVaultDb

class UchApplication : Application() {
    lateinit var vault: UchVaultDb
        private set
    lateinit var api: UchApiClient
        private set

    override fun onCreate() {
        super.onCreate()
        PDFBoxResourceLoader.init(applicationContext)
        vault = UchVaultDb(this)
        api = UchApiClient(vault)
    }
}
