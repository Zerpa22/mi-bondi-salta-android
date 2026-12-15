package com.nesktf.guemaps

import android.app.Application
import android.content.pm.ApplicationInfo
import com.nesktf.guemaps.data.local.GuemapsDatabase
import com.nesktf.guemaps.data.remote.RawResponseRecorder
import com.nesktf.guemaps.data.remote.SaetaApiClient
import com.nesktf.guemaps.data.repository.BusRepository
import com.nesktf.guemaps.data.repository.CardRepository
import org.osmdroid.config.Configuration
import java.io.File

class GuemapsApplication : Application() {

    val database: GuemapsDatabase by lazy { GuemapsDatabase(this) }
    val apiClient: SaetaApiClient by lazy { SaetaApiClient() }

    val busRepository: BusRepository by lazy { BusRepository(apiClient, database) }
    val cardRepository: CardRepository by lazy { CardRepository(apiClient, database) }

    override fun onCreate() {
        super.onCreate()

        // Configure osmdroid tile caching and user agent
        val config = Configuration.getInstance()
        config.userAgentValue = packageName

        val basePath = File(filesDir, "osmdroid")
        val tileCache = File(cacheDir, "osmdroid/tiles")
        if (!basePath.exists()) basePath.mkdirs()
        if (!tileCache.exists()) tileCache.mkdirs()

        config.osmdroidBasePath = basePath
        config.osmdroidTileCache = tileCache

        // TEMPORAL (Etapa 0-B): registrar respuestas reales de la API, solo en compilaciones de depuración.
        if ((applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            RawResponseRecorder.enable(this)
        }
    }
}
