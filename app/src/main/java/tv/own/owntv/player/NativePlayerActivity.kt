package tv.own.owntv.player

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.media.MediaPlayer
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.VideoView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import tv.own.owntv.R

/**
 * The Android framework's VideoView uses MediaPlayer and the device's media stack.
 * Keep this screen private, with one player and a result carrying the resume point.
 */
class NativePlayerActivity : ComponentActivity() {
    private lateinit var video: VideoView
    private lateinit var controls: LinearLayout
    private lateinit var status: TextView
    private lateinit var subtitles: TextView
    private lateinit var timeline: SeekBar
    private lateinit var pauseButton: Button
    private lateinit var retryButton: Button
    private var media: MediaPlayer? = null
    private val handler = Handler(Looper.getMainLooper())
    private var position = 0
    private var duration = 0
    private var buffering = 0
    private var openedAt = 0L
    private var firstFrame = -1L
    private var seekAt = 0L
    private var lastSeek = -1L
    private var dragging = false
    private var pendingSeek: Int? = null
    private val commitSeek = Runnable {
        val target = pendingSeek ?: return@Runnable
        pendingSeek = null
        if (prepared) {
            seekAt = SystemClock.elapsedRealtime()
            position = target
            video.seekTo(target)
        }
    }
    private var failed = false
    private var prepared = false
    private var completed = false
    private val watchSession by lazy {
        org.koin.core.context.GlobalContext.getOrNull()?.getOrNull<tv.own.owntv.core.live.WatchSession>()
    }
    private val sourceId by lazy { intent.getLongExtra("source_id", -1) }
    private val hide = Runnable {
        if (!failed && video.isPlaying) {
            controls.visibility = View.GONE
            video.requestFocus()
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            if (prepared && !failed) {
                if (!dragging && pendingSeek == null && (seekAt == 0L || SystemClock.elapsedRealtime() - seekAt > 10_000)) {
                    position = video.currentPosition.coerceAtLeast(0)
                    timeline.progress = position.coerceAtMost(duration)
                }
                pauseButton.setText(if (video.isPlaying) R.string.film_native_pause else R.string.film_native_play)
                status.text = if (firstFrame < 0) getString(R.string.film_native_opening)
                    else getString(R.string.film_native_status, firstFrame, buffering, lastSeek)
            }
            handler.postDelayed(this, 500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = finishPlayback()
        })
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val url = intent.data
        if (url?.scheme?.lowercase() !in listOf("http", "https")) {
            finish()
            return
        }
        position = (savedInstanceState?.getInt("position")
            ?: ((intent.extras?.get("position") as? Number)?.toLong() ?: 0L)
                .coerceIn(0L, Int.MAX_VALUE.toLong()).toInt())
        video = VideoView(this).apply {
            isFocusable = true
            isFocusableInTouchMode = true
            setOnKeyListener { _, keyCode, event ->
                event.action == KeyEvent.ACTION_DOWN && handlePlayerKey(keyCode)
            }
        }
        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            addView(video, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        }
        controls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 16, 24, 18)
            setBackgroundColor(0xD9000000.toInt())
        }
        val title = TextView(this).apply {
            text = intent.getStringExtra("title") ?: getString(R.string.film_native_player)
            textSize = 22f
            setTextColor(Color.WHITE)
        }
        controls.addView(title)
        status = TextView(this).apply { textSize = 16f; setTextColor(Color.WHITE) }
        controls.addView(status)
        timeline = SeekBar(this).apply {
            isEnabled = false
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                    if (fromUser && !dragging) seek(value)
                }
                override fun onStartTrackingTouch(bar: SeekBar) { dragging = true; handler.removeCallbacks(hide) }
                override fun onStopTrackingTouch(bar: SeekBar) { dragging = false; seek(bar.progress) }
            })
        }
        controls.addView(timeline)
        val buttons = LinearLayout(this).apply { gravity = Gravity.CENTER }
        fun button(text: Int, action: () -> Unit): Button = Button(this).apply {
            setText(text)
            setOnClickListener { revealControls(); action() }
            buttons.addView(this)
        }
        pauseButton = button(R.string.film_native_pause) { togglePlayback() }
        button(R.string.film_native_rewind) { seek((pendingSeek ?: video.currentPosition) - 15_000) }
        button(R.string.film_native_forward) { seek((pendingSeek ?: video.currentPosition) + 15_000) }
        button(R.string.film_native_audio) { chooseTrack(MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_AUDIO) }
        button(R.string.film_native_subtitles) { chooseTrack(MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_TIMEDTEXT) }
        retryButton = button(R.string.common_retry) { openVideo() }.apply { visibility = View.GONE }
        button(R.string.common_back) { finishPlayback() }
        controls.addView(buttons)
        root.addView(controls, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        subtitles = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 24f
            gravity = Gravity.CENTER
            setShadowLayer(3f, 1f, 1f, Color.BLACK)
        }
        root.addView(subtitles, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { bottomMargin = 160 })
        setContentView(root)
        pauseButton.requestFocus()
        openVideo()
        handler.post(tick)
    }

    private fun openVideo() {
        val uri = intent.data ?: return
        video.stopPlayback()
        media = null
        failed = false
        prepared = false
        completed = false
        firstFrame = -1
        lastSeek = -1
        seekAt = 0
        pendingSeek = null
        handler.removeCallbacks(commitSeek)
        buffering = 0
        status.setText(R.string.film_native_opening)
        timeline.isEnabled = false
        retryButton.visibility = View.GONE
        val values = intent.getStringArrayExtra("headers").orEmpty()
        val headers = values.asList().chunked(2).filter { it.size == 2 }.associate { it[0] to it[1] }
        video.setOnPreparedListener { player ->
            media = player
            prepared = true
            duration = video.duration.coerceAtLeast(0)
            timeline.max = duration
            timeline.isEnabled = duration > 0
            player.setOnTimedTextListener { _, text -> subtitles.text = text?.text.orEmpty() }
            player.setOnBufferingUpdateListener { _, percent -> buffering = percent.coerceIn(0, 100) }
            player.setOnSeekCompleteListener {
                if (seekAt > 0) lastSeek = SystemClock.elapsedRealtime() - seekAt
                seekAt = 0
            }
            if (position > 0) video.seekTo(position)
            video.start()
            revealControls()
        }
        video.setOnInfoListener { _, what, _ ->
            if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START && firstFrame < 0) {
                firstFrame = SystemClock.elapsedRealtime() - openedAt
            }
            false
        }
        video.setOnErrorListener { _, what, extra ->
            failed = true
            prepared = false
            media = null
            controls.visibility = View.VISIBLE
            retryButton.visibility = View.VISIBLE
            status.text = getString(R.string.film_native_error, what, extra)
            retryButton.requestFocus()
            true
        }
        video.setOnCompletionListener {
            completed = true
            position = duration
            finishPlayback()
        }
        openedAt = SystemClock.elapsedRealtime()
        runCatching { video.setVideoURI(uri, headers) }.onFailure {
            failed = true
            status.text = getString(R.string.film_native_error, 1, 0)
            retryButton.visibility = View.VISIBLE
        }
    }

    private fun revealControls() {
        controls.visibility = View.VISIBLE
        handler.removeCallbacks(hide)
        handler.postDelayed(hide, 5_000)
    }

    private fun togglePlayback() {
        if (!prepared) return
        if (video.isPlaying) video.pause() else video.start()
    }

    private fun seek(target: Int) {
        if (!prepared || duration <= 0) return
        pendingSeek = target.coerceIn(0, duration)
        timeline.progress = pendingSeek ?: position
        handler.removeCallbacks(commitSeek)
        handler.postDelayed(commitSeek, 160)
        revealControls()
    }

    private fun chooseTrack(type: Int) {
        val player = media ?: return
        val tracks = runCatching { player.trackInfo }.getOrNull() ?: return
        val candidates = tracks.indices.filter {
            tracks[it].trackType == type || type == MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_TIMEDTEXT &&
                tracks[it].trackType == MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_SUBTITLE
        }
        if (candidates.isEmpty()) return
        val subtitlePicker = type != MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_AUDIO
        val labels = candidates.map { index -> getString(R.string.film_native_track, index + 1, tracks[index].language) }
        val options = if (subtitlePicker) listOf(getString(R.string.common_off)) + labels else labels
        AlertDialog.Builder(this)
            .setTitle(if (type == MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_AUDIO) R.string.film_native_audio else R.string.film_native_subtitles)
            .setItems(options.toTypedArray()) { _, which ->
                runCatching {
                    if (subtitlePicker && which == 0) {
                        for (kind in listOf(MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_TIMEDTEXT,
                            MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_SUBTITLE)) {
                            val selected = player.getSelectedTrack(kind)
                            if (selected >= 0) player.deselectTrack(selected)
                        }
                        subtitles.text = ""
                    } else player.selectTrack(candidates[if (subtitlePicker) which - 1 else which])
                }
                revealControls()
            }
            .setNegativeButton(R.string.common_cancel, null)
            .show()
    }

    private fun handlePlayerKey(keyCode: Int): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> { togglePlayback(); revealControls(); return true }
            KeyEvent.KEYCODE_MEDIA_PLAY -> { if (prepared) video.start(); revealControls(); return true }
            KeyEvent.KEYCODE_MEDIA_PAUSE -> { if (prepared) video.pause(); revealControls(); return true }
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { seek((pendingSeek ?: position) + 15_000); return true }
            KeyEvent.KEYCODE_MEDIA_REWIND -> { seek((pendingSeek ?: position) - 15_000); return true }
        }
        if (controls.visibility != View.VISIBLE && keyCode in listOf(
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_ENTER)) {
            revealControls()
            pauseButton.requestFocus()
            return true
        }
        return false
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean =
        handlePlayerKey(keyCode) || super.onKeyDown(keyCode, event)

    private fun saveResult() {
        if (prepared && !failed && !completed && duration > 0) position = video.currentPosition.coerceIn(0, duration)
        setResult(RESULT_OK, Intent().putExtra("position", position.toLong()).putExtra("duration", duration.toLong()))
    }

    private fun finishPlayback() {
        saveResult()
        finish()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        saveResult()
        outState.putInt("position", position)
        super.onSaveInstanceState(outState)
    }

    override fun onStart() {
        super.onStart()
        watchSession?.openAuxiliary(sourceId)
    }

    override fun onStop() {
        watchSession?.closeAuxiliary(sourceId)
        if (::video.isInitialized) {
            saveResult()
            handler.removeCallbacksAndMessages(null)
            video.stopPlayback()
            media = null
            prepared = false
            if (!isChangingConfigurations) finish()
        }
        super.onStop()
    }
}
