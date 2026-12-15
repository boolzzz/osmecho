package com.boolzzz.osmecho.player

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import androidx.media3.common.Player
import androidx.media3.session.CommandButton
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.boolzzz.osmecho.OsmechoApp
import com.boolzzz.osmecho.R
import com.google.common.util.concurrent.Futures
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.boolzzz.osmecho.MainActivity

class PlaybackService : MediaSessionService() {
    private var mediaSession: MediaSession? = null

    private val controls get() = (application as OsmechoApp).playerController
    private val shuffle = SessionCommand("osmecho.shuffle", Bundle.EMPTY)

    @OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
            .build()

        val player = ExoPlayer.Builder(this)
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()

        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        controls.attach(player)
        player.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                if (!events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION) &&
                    !events.contains(Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED)) return
                val word = player.currentMediaItem?.mediaId?.startsWith("word:") == true
                mediaSession?.setCustomLayout(if (!word) emptyList() else listOf(
                    CommandButton.Builder().setSessionCommand(shuffle)
                        .setIconResId(R.drawable.ic_shuffle)
                        .setDisplayName(if (player.shuffleModeEnabled) "关闭随机" else "随机听词").build()
                ))
            }
        })
        mediaSession = MediaSession.Builder(this, player)
            .setCallback(object : MediaSession.Callback {
                override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
                    val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon().add(shuffle).build()
                    return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                        .setAvailableSessionCommands(commands).build()
                }

                override fun onCustomCommand(session: MediaSession, controller: MediaSession.ControllerInfo,
                    customCommand: SessionCommand, args: Bundle) =
                    if (customCommand == shuffle && controls.vocab.active.value != null) {
                        player.shuffleModeEnabled = !player.shuffleModeEnabled
                        Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                    } else super.onCustomCommand(session, controller, customCommand, args)
            })
            .setSessionActivity(openAppIntent)
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? {
        return mediaSession
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaSession?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        mediaSession?.run {
            controls.detach(player as ExoPlayer)
            player.release()
            release()
            mediaSession = null
        }
        super.onDestroy()
    }
}