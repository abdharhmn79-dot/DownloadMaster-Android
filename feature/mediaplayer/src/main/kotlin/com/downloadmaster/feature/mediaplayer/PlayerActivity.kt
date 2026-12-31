package com.downloadmaster.feature.mediaplayer

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.PictureInPictureParams
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.os.IBinder
import android.provider.OpenableColumns
import android.provider.Settings
import android.util.Rational
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.media3.common.C
import androidx.media3.ui.PlayerView
import com.downloadmaster.core.files.FileSystems
import com.downloadmaster.core.files.LocalFileSystem
import java.io.File
import java.io.IOException
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val EXTRA_LOCATION = "location"
private const val PICK_SUBTITLE = 1
private val speeds = floatArrayOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)

/** Video and audio player screen: gestures, subtitles, playlist, PiP and the floating window. */
class PlayerActivity : Activity() {
    private lateinit var playerView: PlayerView
    private lateinit var toolbar: LinearLayout
    private lateinit var indicator: TextView
    private var service: PlaybackService? = null
    private var bound = false
    private var pending: String? = null
    private var leftPictureInPicture = false
    private val scope: CoroutineScope = MainScope()
    private val hideIndicator = Runnable { indicator.visibility = View.GONE }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            val connected = (binder as PlaybackService.LocalBinder).service
            service = connected
            connected.hideFloating()
            playerView.player = connected.player
            pending?.let(::open)
            pending = null
        }

        override fun onServiceDisconnected(name: ComponentName) {
            service = null
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        volumeControlStream = AudioManager.STREAM_MUSIC
        buildLayout()
        if (savedInstanceState == null) pending = intent.getStringExtra(EXTRA_LOCATION)
        val serviceIntent = Intent(this, PlaybackService::class.java)
        startService(serviceIntent)
        bound = bindService(
            serviceIntent.setAction(PlaybackService.ACTION_LOCAL), connection, Context.BIND_AUTO_CREATE,
        )
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val location = intent.getStringExtra(EXTRA_LOCATION) ?: return
        if (service == null) pending = location else open(location)
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    @SuppressLint("ClickableViewAccessibility")
    private fun buildLayout() {
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        playerView = PlayerView(this)
        root.addView(playerView, FrameLayout.LayoutParams(-1, -1))

        toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            gravity = Gravity.END
        }
        fun button(symbol: String, description: Int, action: () -> Unit) {
            val button = TextView(this).apply {
                text = symbol
                contentDescription = getString(description)
                textSize = 18f
                setTextColor(Color.WHITE)
                setShadowLayer(6f, 0f, 0f, Color.BLACK)
                minWidth = dp(48)
                minHeight = dp(48)
                gravity = Gravity.CENTER
                setOnClickListener { action() }
            }
            toolbar.addView(button)
        }
        button("✕", R.string.player_close) {
            service?.stopPlayback()
            finish()
        }
        button("1x", R.string.player_speed, ::chooseSpeed)
        button("CC", R.string.player_subtitles, ::chooseSubtitles)
        button("☰", R.string.player_playlist, ::choosePlaylist)
        button("⧉", R.string.player_pip, ::enterPip)
        button("❐", R.string.player_floating, ::float)
        root.addView(toolbar, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))

        indicator = TextView(this).apply {
            textSize = 20f
            setTextColor(Color.WHITE)
            setShadowLayer(6f, 0f, 0f, Color.BLACK)
            visibility = View.GONE
        }
        root.addView(indicator, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))

        val detector = GestureDetector(
            this,
            object : GestureDetector.SimpleOnGestureListener() {
                private var travelled = 0f

                override fun onDown(e: MotionEvent): Boolean {
                    travelled = 0f
                    return true
                }

                override fun onSingleTapUp(e: MotionEvent): Boolean {
                    if (playerView.isControllerFullyVisible) playerView.hideController() else playerView.showController()
                    return true
                }

                // Vertical swipes: brightness on the left half, volume on the right.
                override fun onScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
                    if (e1 == null || abs(distanceY) < abs(distanceX)) return false
                    travelled += distanceY / playerView.height.coerceAtLeast(1)
                    if (abs(travelled) < 0.05f) return true
                    val step = if (travelled > 0) 1 else -1
                    travelled = 0f
                    if (e1.x < playerView.width / 2) changeBrightness(step) else changeVolume(step)
                    return true
                }
            },
        )
        playerView.setOnTouchListener { _, event -> detector.onTouchEvent(event) }
        setContentView(root)
    }

    private fun show(text: String) {
        indicator.text = text
        indicator.visibility = View.VISIBLE
        indicator.removeCallbacks(hideIndicator)
        indicator.postDelayed(hideIndicator, 800)
    }

    private fun changeBrightness(step: Int) {
        val attributes = window.attributes
        // A negative value means "follow the system"; start from the middle then.
        val current = attributes.screenBrightness.takeIf { it >= 0 } ?: 0.5f
        attributes.screenBrightness = (current + step * 0.05f).coerceIn(0.01f, 1f)
        window.attributes = attributes
        show(getString(R.string.player_brightness, (attributes.screenBrightness * 100).toInt()))
    }

    private fun changeVolume(step: Int) {
        val audio = getSystemService(AudioManager::class.java)
        val maximum = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val value = (audio.getStreamVolume(AudioManager.STREAM_MUSIC) + step).coerceIn(0, maximum)
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, value, 0)
        show(getString(R.string.player_volume, value * 100 / maximum.coerceAtLeast(1)))
    }

    private fun open(location: String) {
        scope.launch {
            try {
                val (items, index) = withContext(Dispatchers.IO) { queueFor(location) }
                service?.play(items, index)
            } catch (_: IOException) {
                Toast.makeText(this@PlayerActivity, R.string.player_cannot_open, Toast.LENGTH_LONG).show()
            } catch (_: SecurityException) {
                Toast.makeText(this@PlayerActivity, R.string.player_cannot_open, Toast.LENGTH_LONG).show()
            }
        }
    }

    /** A file in a normal folder plays with its neighbours and their subtitle files. */
    private fun queueFor(location: String): Pair<List<PlayItem>, Int> {
        if (location.startsWith("content://")) {
            return listOf(PlayItem(location, displayName(Uri.parse(location)))) to 0
        }
        val files = FileSystems(listOf(LocalFileSystem()))
        val selected = files.of(location).node(location) ?: throw IOException("Missing file")
        val folder = File(location).parent?.let { files.of(it).list(it) }.orEmpty()
        val (nodes, index) = PlayerLogic.playlist(selected, folder)
        val items = nodes.map { node ->
            val subtitles = PlayerLogic.sidecarSubtitles(node.name, folder.map { it.name }).mapNotNull { name ->
                val source = File(File(node.ref).parentFile, name)
                subtitle(name, source.inputStream().use { it.readBytes() })
            }
            PlayItem(node.ref, node.name, subtitles)
        }
        return items to index
    }

    private fun displayName(uri: Uri): String =
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: uri.lastPathSegment.orEmpty()

    /** A UTF-8 copy of a subtitle file, or null for an unknown format or an implausible size. */
    private fun subtitle(name: String, bytes: ByteArray): Subtitle? {
        val mime = PlayerLogic.subtitleMime(name) ?: return null
        if (bytes.size > 5 * 1024 * 1024) return null
        val directory = File(cacheDir, "subtitles").apply { mkdirs() }
        val copy = File(directory, "${bytes.contentHashCode()}.${name.substringAfterLast('.')}")
        copy.writeBytes(PlayerLogic.toUtf8(bytes))
        return Subtitle(Uri.fromFile(copy), mime, PlayerLogic.subtitleLanguage(name))
    }

    private fun chooseSpeed() {
        val player = service?.player ?: return
        val names = speeds.map { "${it}x" }.toTypedArray()
        val current = speeds.indexOfFirst { it == player.playbackParameters.speed }
        AlertDialog.Builder(this)
            .setTitle(R.string.player_speed)
            .setSingleChoiceItems(names, current) { dialog, which ->
                player.setPlaybackSpeed(speeds[which])
                dialog.dismiss()
            }
            .show()
    }

    private fun chooseSubtitles() {
        val player = service?.player ?: return
        val off = C.TRACK_TYPE_TEXT in player.trackSelectionParameters.disabledTrackTypes
        val options = arrayOf(
            getString(R.string.player_subtitle_file),
            getString(if (off) R.string.player_subtitles_on else R.string.player_subtitles_off),
        )
        AlertDialog.Builder(this)
            .setTitle(R.string.player_subtitles)
            .setItems(options) { _, which ->
                if (which == 0) {
                    startActivityForResult(
                        Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),
                        PICK_SUBTITLE,
                    )
                } else {
                    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !off)
                        .build()
                }
            }
            .show()
    }

    @Deprecated("The platform Activity has no other result API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (requestCode != PICK_SUBTITLE || resultCode != RESULT_OK || uri == null) return
        scope.launch {
            val subtitle = withContext(Dispatchers.IO) {
                try {
                    contentResolver.openInputStream(uri)?.use { subtitle(displayName(uri), it.readBytes()) }
                } catch (_: IOException) {
                    null
                }
            }
            if (subtitle == null) {
                Toast.makeText(this@PlayerActivity, R.string.player_bad_subtitle, Toast.LENGTH_LONG).show()
            } else {
                service?.addSubtitle(subtitle)
            }
        }
    }

    private fun choosePlaylist() {
        val player = service?.player ?: return
        val titles = Array(player.mediaItemCount) { player.getMediaItemAt(it).mediaMetadata.title?.toString().orEmpty() }
        AlertDialog.Builder(this)
            .setTitle(R.string.player_playlist)
            .setSingleChoiceItems(titles, player.currentMediaItemIndex) { dialog, which ->
                player.seekTo(which, 0)
                player.play()
                dialog.dismiss()
            }
            .show()
    }

    private fun enterPip() {
        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) return
        val size = service?.player?.videoSize
        val builder = PictureInPictureParams.Builder()
        if (size != null && size.width > 0 && size.height > 0) {
            // Android only accepts ratios between 1:2.39 and 2.39:1.
            val ratio = (size.width.toFloat() / size.height).coerceIn(0.42f, 2.38f)
            builder.setAspectRatio(Rational((ratio * 1000).toInt(), 1000))
        }
        runCatching { enterPictureInPictureMode(builder.build()) }
    }

    private fun float() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, R.string.player_overlay_permission, Toast.LENGTH_LONG).show()
            startActivity(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")),
            )
            return
        }
        val target = service ?: return
        playerView.player = null
        target.showFloating()
        finish()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        val player = service?.player ?: return
        // Video moves into a small window; audio simply keeps playing.
        if (player.isPlaying && player.videoSize.width > 0 && !isFinishing) enterPip()
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        toolbar.visibility = if (isInPictureInPictureMode) View.GONE else View.VISIBLE
        playerView.useController = !isInPictureInPictureMode
        leftPictureInPicture = !isInPictureInPictureMode
    }

    override fun onResume() {
        super.onResume()
        leftPictureInPicture = false
    }

    override fun onStop() {
        super.onStop()
        // Closing the small window (not expanding it) stops the video.
        if (leftPictureInPicture) service?.player?.pause()
    }

    override fun onDestroy() {
        playerView.player = null
        if (bound) unbindService(connection)
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        fun intent(context: Context, location: String): Intent =
            Intent(context, PlayerActivity::class.java).putExtra(EXTRA_LOCATION, location)
    }
}
