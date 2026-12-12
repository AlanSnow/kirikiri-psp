package com.galgame.portalvr

import android.graphics.Rect
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.RelativeLayout
import androidx.test.platform.app.InstrumentationRegistry
import com.galgame.portalvr.platform.ClassicPlayerControls
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ClassicPlayerControlsTest {
    @Test fun floatingMenuKeepsItsBottomCenterAndLeavesTheGameAtFullSize() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val context = ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_Material)
            val root = RelativeLayout(context)
            val game = View(context)
            root.addView(game, RelativeLayout.LayoutParams(-1, -1))
            var finished = false
            val controls = ClassicPlayerControls(context, game, {}, { finished = true })

            fun layout(width: Int, height: Int): Rect {
                root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
                root.layout(0, 0, width, height)
                val area = Rect()
                game.getHitRect(area)
                assertEquals(Rect(0, 0, width, height), area)
                assertEquals(1, root.childCount)
                val palette = controls.view
                palette.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.AT_MOST),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.AT_MOST))
                palette.layout(0, 0, palette.measuredWidth, palette.measuredHeight)
                val gear = palette.getChildAt(1)
                assertTrue(kotlin.math.abs(gear.left + gear.right - palette.width) <= 1)
                assertTrue(kotlin.math.abs(gear.top + gear.bottom - palette.height) <= 1)
                if (gear.contentDescription == "展开播放器设置") assertEquals(gear.width, palette.width)
                return area
            }

            fun click(description: String) {
                val matches = ArrayList<View>()
                controls.view.findViewsWithText(matches, description, View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION)
                assertTrue(matches.single().performClick())
            }

            for ((w, h) in listOf(1920 to 1080, 1280 to 960, 700 to 500)) {
                val closed = layout(w, h)
                click("展开播放器设置")
                assertEquals(closed, layout(w, h))
                click("返回书库")
                assertEquals(closed, layout(w, h))
                click("继续游玩")
                assertEquals(closed, layout(w, h))
            }
            controls.back()
            click("确认返回书库")
            assertTrue(finished)
        }
    }
}
