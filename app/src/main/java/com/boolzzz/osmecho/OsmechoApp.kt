package com.boolzzz.osmecho

import android.app.Application
import android.util.Log
import com.boolzzz.osmecho.data.db.OsmechoDatabase
import com.boolzzz.osmecho.data.prefs.AppPreferences
import com.boolzzz.osmecho.data.repo.OsmechoRepository
import com.boolzzz.osmecho.network.EdgeTtsService
import com.boolzzz.osmecho.network.LlmService
import com.boolzzz.osmecho.network.MediaIngestionService
import com.boolzzz.osmecho.player.PlayerController
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class OsmechoApp : Application() {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    lateinit var repository: OsmechoRepository
        private set

    lateinit var playerController: PlayerController
        private set

    override fun onCreate() {
        super.onCreate()

        val db = OsmechoDatabase.getInstance(this)
        val prefs = AppPreferences(this)
        val llm = LlmService()
        val tts = EdgeTtsService(this)
        val ingestion = MediaIngestionService(this)

        repository = OsmechoRepository(db, prefs, llm, tts, ingestion)
        playerController = PlayerController(this)

        appScope.launch {
            repository.ensureDefaultGroup()
            runCatching {
                YoutubeDL.getInstance().init(this@OsmechoApp)
                FFmpeg.getInstance().init(this@OsmechoApp)
            }.onFailure { e ->
                Log.e("OsmechoApp", "Failed to init YoutubeDL / FFmpeg", e)
            }
        }
    }
}
