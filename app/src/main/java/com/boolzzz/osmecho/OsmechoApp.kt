package com.boolzzz.osmecho

import android.app.Application
import android.util.Log
import com.boolzzz.osmecho.domain.VocabTagCatalog
import com.boolzzz.osmecho.data.db.OsmechoDatabase
import com.boolzzz.osmecho.data.prefs.AppPreferences
import com.boolzzz.osmecho.data.repo.OsmechoRepository
import com.boolzzz.osmecho.network.EdgeTtsService
import com.boolzzz.osmecho.network.MediaIngestionService
import com.boolzzz.osmecho.network.ai.AiGateway
import com.boolzzz.osmecho.network.asr.AudioTranscriber
import com.boolzzz.osmecho.player.PlayerController
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class OsmechoApp : Application() {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val mediaTools = CompletableDeferred<Boolean>()
    suspend fun awaitMediaToolsReady(): Boolean = mediaTools.await()

    lateinit var repository: OsmechoRepository
        private set

    lateinit var playerController: PlayerController
        private set

    override fun onCreate() {
        super.onCreate()

        val db = OsmechoDatabase.getInstance(this)
        val prefs = AppPreferences(this)
        val llm = AiGateway(prefs)
        val tts = EdgeTtsService(this)
        val ingestion = MediaIngestionService(this, ::awaitMediaToolsReady)
        val transcriber = AudioTranscriber(this, llm, ::awaitMediaToolsReady)

        repository = OsmechoRepository(db, prefs, llm, transcriber, appScope, tts, ingestion, VocabTagCatalog(this))
        playerController = PlayerController(this)

        appScope.launch {
            val initialized = runCatching {
                YoutubeDL.getInstance().init(this@OsmechoApp)
                FFmpeg.getInstance().init(this@OsmechoApp)
            }.onFailure { e ->
                Log.e("OsmechoApp", "Failed to init YoutubeDL / FFmpeg", e)
            }.isSuccess
            mediaTools.complete(initialized)
        }
        appScope.launch { repository.ensureDefaultGroup() }
        repository.imports.recover()
    }
}
