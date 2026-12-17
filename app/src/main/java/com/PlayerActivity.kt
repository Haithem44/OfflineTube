package com.haithem44.offlinetube

import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.FrameLayout
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Contrast
import androidx.media3.effect.HslAdjustment
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView

@OptIn(UnstableApi::class)
class PlayerActivity : AppCompatActivity() {

    private var player: ExoPlayer? = null
    private var playerView: PlayerView? = null
    private var videoUri: Uri? = null
    private var enhance = true
    private var position = 0L
    private var playWhenReady = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val uriString = intent.getStringExtra("video_uri")
        if (uriString == null) {
            Toast.makeText(this, "لم يتم العثور على الفيديو", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        videoUri = Uri.parse(uriString)

        savedInstanceState?.let {
            position = it.getLong("position")
            enhance = it.getBoolean("enhance")
            playWhenReady = it.getBoolean("play")
        }

        val root = FrameLayout(this)
        val view = PlayerView(this)
        playerView = view
        root.addView(view, FrameLayout.LayoutParams(-1, -1))

        val toggle = Button(this)
        toggle.text = if (enhance) "التحسين: مفعّل" else "التحسين: متوقف"
        toggle.setOnClickListener {
            enhance = !enhance
            toggle.text = if (enhance) "التحسين: مفعّل" else "التحسين: متوقف"
            releasePlayer()
            startPlayer()
        }
        val params = FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END)
        params.topMargin = 100
        root.addView(toggle, params)
        setContentView(root)
    }

    private fun startPlayer() {
        val uri = videoUri ?: return
        val renderers = DefaultRenderersFactory(this)
            .setEnableDecoderFallback(true)
        player = ExoPlayer.Builder(this, renderers).build().also { p ->
            playerView?.player = p
            if (enhance) {
                p.setVideoEffects(listOf(
                    Contrast(0.12f),
                    HslAdjustment.Builder().adjustSaturation(12f).build()
                ))
            }
            p.setMediaItem(MediaItem.fromUri(uri), position)
            p.playWhenReady = playWhenReady
            p.prepare()
        }
    }

    private fun releasePlayer() {
        player?.let {
            position = it.currentPosition
            playWhenReady = it.playWhenReady
            it.release()
        }
        player = null
        playerView?.player = null
    }

    override fun onStart() {
        super.onStart()
        startPlayer()
    }

    override fun onStop() {
        releasePlayer()
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putLong("position", player?.currentPosition ?: position)
        outState.putBoolean("enhance", enhance)
        outState.putBoolean("play", player?.playWhenReady ?: playWhenReady)
        super.onSaveInstanceState(outState)
    }
}
