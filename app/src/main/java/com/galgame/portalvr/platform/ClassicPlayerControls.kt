package com.galgame.portalvr.platform

import android.content.Context
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import com.galgame.portalvr.R
import kotlin.math.roundToInt

/** Content of the separate top-center PICO Augment. SDL has its own full-window surface. */
internal class ClassicPlayerControls(
    context: Context,
    private val gameSurface: View,
    private val onGameKey: (Int) -> Unit,
    private val onFinish: () -> Unit,
) {
    private enum class Page { CLOSED, SETTINGS, EXIT }

    val view = LinearLayout(context)
    private val context = view.context
    private val gear = ImageButton(context)
    private val left = LinearLayout(context)
    private val right = LinearLayout(context)
    private val menuHeight = maxOf(dp(48), (20 * context.resources.displayMetrics.scaledDensity).roundToInt() + dp(20))
    private var page = Page.CLOSED
    private var dismissingTouch = false
    private val gameBounds = Rect()

    init {
        view.gravity = Gravity.CENTER
        addMenuSide(left)
        gear.apply {
            contentDescription = "展开播放器设置"
            isFocusableInTouchMode = true
            setImageResource(R.drawable.ic_player_settings)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = capsule()
            setOnClickListener { if (page == Page.CLOSED) show(Page.SETTINGS) else show(Page.CLOSED) }
        }
        view.addView(gear, LinearLayout.LayoutParams(dp(48), dp(48)))
        addMenuSide(right)
    }

    private fun addMenuSide(content: LinearLayout) {
        content.gravity = Gravity.CENTER
        val scroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            isFillViewport = true
            visibility = View.GONE
            addView(content, FrameLayout.LayoutParams(WRAP_CONTENT, MATCH_PARENT))
        }
        view.addView(scroll, LinearLayout.LayoutParams(WRAP_CONTENT, menuHeight, 1f))
    }

    fun back() {
        show(if (page == Page.CLOSED) Page.EXIT else Page.CLOSED)
    }

    /** Dismiss on a game-area tap without delivering half a pointer sequence to SDL. */
    fun dismissOnGameTouch(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            dismissingTouch = false
            if (page != Page.CLOSED && gameSurface.getGlobalVisibleRect(gameBounds) &&
                gameBounds.contains(event.x.toInt(), event.y.toInt())) {
                dismissingTouch = true
                show(Page.CLOSED)
            }
        }
        if (!dismissingTouch) return false
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            dismissingTouch = false
        }
        return true
    }

    private fun show(next: Page) {
        page = next
        left.removeAllViews()
        right.removeAllViews()
        view.background = if (next == Page.CLOSED) null else capsule()
        gear.contentDescription = if (next == Page.CLOSED) "展开播放器设置" else "收起播放器设置"
        if (next == Page.CLOSED) {
            (left.parent as View).visibility = View.GONE
            (right.parent as View).visibility = View.GONE
            gameSurface.requestFocus()
            return
        }
        when (next) {
            Page.SETTINGS -> {
                val hz = gameSurface.display?.refreshRate
                val status = if (hz != null && hz > 0) "目标 90 fps · 屏幕 ${hz.roundToInt()} Hz" else "目标 90 fps"
                left.button("返回书库") { show(Page.EXIT) }
                left.button("Enter", "发送 Enter 键") { show(Page.CLOSED); onGameKey(KeyEvent.KEYCODE_ENTER) }
                right.button("Esc", "发送 Esc 键") { show(Page.CLOSED); onGameKey(KeyEvent.KEYCODE_ESCAPE) }
                right.label(status)
            }
            Page.EXIT -> {
                left.button("继续游玩") { show(Page.CLOSED) }
                left.button("确认返回书库", click = onFinish)
                right.label("请先在游戏内保存进度")
            }
            Page.CLOSED -> Unit
        }
        // Symmetric widths keep the gear at the same world position on every page.
        val sides = listOf(left, right)
        val width = sides.maxOf {
            it.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.makeMeasureSpec(menuHeight, View.MeasureSpec.EXACTLY))
            it.measuredWidth
        }
        for (side in sides) {
            val scroll = side.parent as HorizontalScrollView
            scroll.layoutParams = LinearLayout.LayoutParams(width, menuHeight, 1f)
            scroll.visibility = View.VISIBLE
            scroll.scrollTo(0, 0)
        }
        gear.requestFocus()
    }

    private fun LinearLayout.button(title: String, description: String = title, click: () -> Unit) {
        addView(Button(context, null, android.R.attr.borderlessButtonStyle).apply {
            text = title
            contentDescription = description
            textSize = 15f
            isSingleLine = true
            isAllCaps = false
            minimumWidth = dp(48)
            setTextColor(0xFFCEF1DA.toInt())
            setOnClickListener { click() }
        }, LinearLayout.LayoutParams(WRAP_CONTENT, MATCH_PARENT))
    }

    private fun LinearLayout.label(value: String) {
        addView(TextView(context).apply {
            text = value
            textSize = 13f
            isSingleLine = true
            setTextColor(Color.LTGRAY)
            setPadding(dp(12), 0, dp(12), 0)
        })
    }

    private fun dp(value: Int) = (value * context.resources.displayMetrics.density).roundToInt()

    private fun capsule() = GradientDrawable().apply {
        setColor(0xF12B3331.toInt())
        setStroke(dp(1), 0x66F7F1E5)
        cornerRadius = dp(24).toFloat()
    }
}
