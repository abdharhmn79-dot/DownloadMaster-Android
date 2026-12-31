package com.downloadmaster.feature.mediaplayer

import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import android.os.Binder
import android.os.IBinder
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.downloadmaster.core.common.PlaybackPosition
import com.downloadmaster.core.common.PlaybackRepository
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class Subtitle(val uri: Uri, val mimeType: String, val language: String?)

data class PlayItem(val location: String, val title: String, val subtitles: List<Subtitle> = emptyList())

private const val SEEK_MS = 10_000L
private const val SAVE_EVERY_MS = 5_000L

/**
 * Owns the player, so playback continues in the background; Media3 shows the media
 * notification and lock-screen controls for the session.
 */
@AndroidEntryPoint
class PlaybackService : MediaSessionService() {
    @Inject
    lateinit var positions: PlaybackRepository

    lateinit var player: ExoPlayer
        private set
    private lateinit var session: MediaSession
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    // Saving must finish even while the service is being destroyed.
    private val storage = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var floating: FloatingPlayer? = null

    inner class LocalBinder : Binder() {
        val service: PlaybackService get() = this@PlaybackService
    }

    override fun onBind(intent: Intent?): IBinder? =
        if (intent?.action == ACTION_LOCAL) LocalBinder() else super.onBind(intent)

    override fun onCreate() {
        super.onCreate()
        player = ExoPlayer.Builder(this)
            .setSeekBackIncrementMs(SEEK_MS)
            .setSeekForwardIncrementMs(SEEK_MS)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build(),
                // Pause for calls and other players.
                true,
            )
            // Pause when headphones are unplugged.
            .setHandleAudioBecomingNoisy(true)
            .build()
        session = MediaSession.Builder(this, player)
            .setSessionActivity(
                PendingIntent.getActivity(
                    this, 0, Intent(this, PlayerActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
                ),
            )
            .build()
        addSession(session)
        player.addListener(listener)
        scope.launch {
            while (isActive) {
                delay(SAVE_EVERY_MS)
                if (player.isPlaying) save()
            }
        }
    }

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (!isPlaying) save()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED) save()
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) restore()
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int,
        ) {
            // Leaving an item through next, previous or the playlist: remember where it was.
            if (oldPosition.mediaItemIndex != newPosition.mediaItemIndex) {
                val old = oldPosition.mediaItem ?: return
                val at = oldPosition.positionMs
                storage.launch {
                    positions.position(old.mediaId)?.let { positions.save(it.copy(positionMs = at)) }
                }
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession = session

    fun play(items: List<PlayItem>, index: Int) {
        save()
        scope.launch {
            val saved = positions.position(items[index].location)
            val start = saved?.let { PlayerLogic.resumeAt(it.positionMs, it.durationMs) } ?: 0
            player.setMediaItems(items.map { it.toMediaItem() }, index, start)
            player.prepare()
            player.play()
        }
    }

    private fun restore() {
        val id = player.currentMediaItem?.mediaId ?: return
        scope.launch {
            val saved = positions.position(id) ?: return@launch
            val at = PlayerLogic.resumeAt(saved.positionMs, saved.durationMs)
            if (at > 0 && player.currentMediaItem?.mediaId == id) player.seekTo(at)
        }
    }

    private fun save() {
        val item = player.currentMediaItem ?: return
        val duration = player.duration
        if (duration == C.TIME_UNSET || duration <= 0) return
        val position = PlaybackPosition(
            item.mediaId, item.mediaMetadata.title?.toString().orEmpty(), player.currentPosition, duration,
        )
        storage.launch { positions.save(position) }
    }

    private fun PlayItem.toMediaItem(): MediaItem = MediaItem.Builder()
        .setMediaId(location)
        .setUri(if (location.startsWith("content://")) Uri.parse(location) else Uri.fromFile(java.io.File(location)))
        .setMediaMetadata(MediaMetadata.Builder().setTitle(title).build())
        .setSubtitleConfigurations(subtitles.map { configuration(it, selected = false) })
        .build()

    private fun configuration(subtitle: Subtitle, selected: Boolean): MediaItem.SubtitleConfiguration =
        MediaItem.SubtitleConfiguration.Builder(subtitle.uri)
            .setMimeType(subtitle.mimeType)
            .setLanguage(subtitle.language)
            .setSelectionFlags(if (selected) C.SELECTION_FLAG_DEFAULT else 0)
            .build()

    /** Shows a subtitle file the user picked, keeping the current position. */
    fun addSubtitle(subtitle: Subtitle) {
        val item = player.currentMediaItem ?: return
        val index = player.currentMediaItemIndex
        val position = player.currentPosition
        val updated = item.buildUpon()
            .setSubtitleConfigurations(listOf(configuration(subtitle, selected = true)))
            .build()
        player.replaceMediaItem(index, updated)
        player.seekTo(index, position)
        player.prepare()
    }

    fun showFloating() {
        hideFloating()
        floating = FloatingPlayer(
            this,
            player,
            onExpand = {
                hideFloating()
                startActivity(Intent(this, PlayerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            },
            onClose = {
                hideFloating()
                stopPlayback()
            },
        ).also { it.show() }
    }

    fun hideFloating() {
        floating?.hide()
        floating = null
    }

    fun stopPlayback() {
        save()
        player.stop()
        player.clearMediaItems()
        stopSelf()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        save()
        hideFloating()
        scope.cancel()
        session.release()
        player.release()
        super.onDestroy()
    }

    companion object {
        const val ACTION_LOCAL = "com.downloadmaster.action.BIND_PLAYER"
    }
}
