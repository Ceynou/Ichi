package com.ichi.game

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.ichi.core.*
import com.ichi.game.ui.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Starts from nothing and makes what comes with the game, by tapping only. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h740dp-xhdpi")
class EditorTest {
  @get:Rule val ui = createComposeRule()

  private val blank = FieldEffect("mine", "Mine")
  private fun edit(start: FieldEffect = blank): () -> FieldEffect {
    var saved: FieldEffect? = null
    ui.setContent { IchiTheme { CompositionLocalProvider(LocalPalette provides DeckRules().palette) { EffectEditor(start, onClose = {}) { saved = it } } } }
    return { tap("Save"); saved!! }
  }
  private fun press(n: SemanticsNodeInteraction) { n.performSemanticsAction(SemanticsActions.OnClick); ui.waitForIdle() }
  private fun tap(text: String, nth: Int = 0) = press(ui.onAllNodes(hasText(text) and hasClickAction())[nth])
  private fun color(card: String, pile: String) = press(ui.onNodeWithContentDescription("$card goes on $pile"))
  private val pairs = listOf("Red" to "Blue", "Blue" to "Red", "Green" to "Yellow", "Yellow" to "Green")
  private fun reach(e: FieldEffect) = CardColor.entries.take(4).map { Table(Card(0, it, Rank.N1), it, 0, listOf(e.overrides), DeckRules().palette).playableColors }

  @Test fun `inverted colors from scratch`() {
    val save = edit()
    tap("Change what matches")
    pairs.forEach { (a, b) -> color(b, a) }
    val e = save()
    assertEquals("Red and Blue match each other. Green and Yellow match each other.", e.description)
    assertEquals(reach(Presets.byId("inverted_colors")), reach(e))
  }

  @Test fun `swapped colors from scratch`() {
    val save = edit()
    tap("Change what matches")
    // The last color can't be taken away, so the new one comes first.
    ui.onNodeWithContentDescription("Red goes on Red").assertIsNotEnabled()
    pairs.forEach { (a, b) -> color(b, a); color(a, a) }
    val e = save()
    assertEquals("Red goes only on Blue, and Blue on Red. Green goes only on Yellow, and Yellow on Green.", e.description)
    assertEquals(reach(Presets.byId("swapped_colors")), reach(e))
  }

  @Test fun `a house rule with two exact cards`() {
    val save = edit()
    tap("Make something happen")
    tap("7"); tap("Swap hands")
    tap("Make something else happen")
    tap("0", 1); tap("Reverse", ui.onAllNodes(hasText("Reverse") and hasClickAction()).fetchSemanticsNodes().lastIndex)
    val e = save()
    assertEquals(listOf(Rank.N7 to EffectAction.SWAP_HANDS, Rank.N0 to EffectAction.REVERSE), e.triggers.map { it.condition.cardRank to it.effect.action })
    assertEquals("Playing a 7: that player may swap hands with someone. Playing a 0: play changes direction.", e.description)
  }

  @Test fun `every built-in effect survives the editor`() {
    // Opening and saving one mustn't change what it does.
    for (p in Presets.all) p.sanitized().let { assertEquals(p, it); assertEquals(p, p.with(p.triggers).copy(effect = p.effect)); assertTrue(p.name, describeEffect(p).isNotEmpty()) }
  }
}
