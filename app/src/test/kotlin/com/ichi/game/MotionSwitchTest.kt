package com.ichi.game

import android.animation.ValueAnimator
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.ichi.game.ui.HomeScreen
import com.ichi.game.ui.IchiTheme
import com.ichi.game.ui.Motion
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Phones with animations switched off in their settings. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h740dp-xhdpi")
class MotionSwitchTest {
  @get:Rule val ui = createComposeRule()
  private fun phoneScale(x: Float) { ValueAnimator::class.java.getMethod("setDurationScale", Float::class.java).invoke(null, x) }
  private fun home() = ui.setContent { IchiTheme { HomeScreen("", {}, false, {}, {}, {}, {}, {}, {}, onMotion = { Motion.wanted = it }) } }

  @Before fun unasked() { Motion.wanted = null }
  @After fun restore() { phoneScale(1f); Motion.wanted = null }

  @Test fun `a phone without animations offers them, and the answer can be changed`() {
    phoneScale(0f)
    assertFalse(Motion.on)
    home()
    ui.onNodeWithText("Turn on in Ichi").performScrollTo().performClick()
    assertTrue(Motion.on)
    ui.onNodeWithText("Turn on in Ichi").assertDoesNotExist()
    ui.onNodeWithText("Turn animations off").performScrollTo().performClick()
    assertFalse(Motion.on)
  }

  @Test fun `other phones are not asked`() {
    home()
    assertTrue(Motion.on)
    ui.onNodeWithText("Turn on in Ichi").assertDoesNotExist()
    ui.onNodeWithText("Turn animations", substring = true).assertDoesNotExist()
  }
}
