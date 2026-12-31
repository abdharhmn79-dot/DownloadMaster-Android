package com.downloadmaster.feature.mediaplayer

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import androidx.media3.common.Player
import androidx.media3.ui.PlayerView
import kotlin.math.abs

/** A small draggable video window over other apps. Needs the "display over other apps" permission. */
class FloatingPlayer(
    private val context: Context,
    private val player: Player,
    private val onExpand: () -> Unit,
    private val onClose: () -> Unit,
) {
    private val manager = context.getSystemService(WindowManager::class.java)
    private var root: View? = null
    private var video: PlayerView? = null

    @SuppressLint("ClickableViewAccessibility")
    fun show() {
        val themed = ContextThemeWrapper(context, android.R.style.Theme_Material)
        val density = context.resources.displayMetrics.density
        fun px(dp: Int) = (dp * density).toInt()

        val params = WindowManager.LayoutParams(
            px(256),
            px(144),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.LEFT
            x = px(16)
            y = px(96)
        }
        val frame = FrameLayout(themed).apply { setBackgroundColor(Color.BLACK) }
        val view = PlayerView(themed)
        view.useController = false
        view.player = player
        frame.addView(view, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        fun button(symbol: String, gravity: Int, action: () -> Unit) {
            val label = TextView(themed).apply {
                text = symbol
                textSize = 18f
                setTextColor(Color.WHITE)
                setShadowLayer(4f, 0f, 0f, Color.BLACK)
                setPadding(px(10), px(6), px(10), px(6))
                setOnClickListener { action() }
            }
            frame.addView(
                label,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, gravity,
                ),
            )
        }
        button("✕", Gravity.TOP or Gravity.RIGHT, onClose)
        button("⛶", Gravity.TOP or Gravity.LEFT, onExpand)

        // Drag to move; a tap pauses or resumes.
        val slop = ViewConfiguration.get(context).scaledTouchSlop
        var startX = 0f
        var startY = 0f
        var originX = 0
        var originY = 0
        var dragged = false
        view.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = event.rawX
                    startY = event.rawY
                    originX = params.x
                    originY = params.y
                    dragged = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - startX
                    val dy = event.rawY - startY
                    if (dragged || abs(dx) > slop || abs(dy) > slop) {
                        dragged = true
                        params.x = originX + dx.toInt()
                        params.y = originY + dy.toInt()
                        manager.updateViewLayout(frame, params)
                    }
                }
                MotionEvent.ACTION_UP -> if (!dragged) {
                    if (player.isPlaying) player.pause() else player.play()
                }
            }
            true
        }
        manager.addView(frame, params)
        root = frame
        video = view
    }

    fun hide() {
        video?.player = null
        root?.let { manager.removeView(it) }
        root = null
        video = null
    }
}
