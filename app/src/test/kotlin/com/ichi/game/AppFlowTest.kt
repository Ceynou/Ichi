package com.ichi.game

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.ichi.core.*
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import androidx.lifecycle.ViewModelProvider

/** Drives the real activity with taps. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h740dp-xhdpi")
class AppFlowTest {
  @get:Rule val ui = createAndroidComposeRule<MainActivity>()
  private val model get() = ViewModelProvider(ui.activity)[AppModel::class.java]

  /** Saved settings outlive each test's activity. */
  @Before fun freshInstall() {
    model.setConfig(GameConfig())
    model.learned.value = false
    ui.waitForIdle()
  }

  private fun tap(text: String) { ui.onNodeWithText(text).performSemanticsAction(SemanticsActions.OnClick); ui.waitForIdle() }

  @Test fun `a person can play a bot game from the home screen`() {
    tap("Play with bots")
    ui.onNodeWithText("Start with 4 players").assertExists()
    // Without clocks the test sets the pace.
    model.setConfig(model.config.value.run { copy(timers = timers.copy(enabled = false)) })
    tap("Start with 4 players")

    val session = model.session.value as HostSession
    var acted = 0 // draw, pass, and a second round; bots play at their real pace
    val stop = System.currentTimeMillis() + 60_000
    while (acted < 3 && System.currentTimeMillis() < stop) {
      ui.waitForIdle()
      val v = session.state.value.view!!
      when (val p = v.phase) {
        is Phase.Turn -> if (p.player == 0) {
          val button = if (v.table.pendingDraw > 0) "Take ${v.table.pendingDraw}" else if (p.hasDrawn) "Pass" else "Draw"
          if (ui.onAllNodesWithText(button).fetchSemanticsNodes().isNotEmpty()) { tap(button); acted++ }
        }
        is Phase.Contest -> if (0 in p.waitingFor && ui.onAllNodesWithText("Let it go").fetchSemanticsNodes().isNotEmpty()) tap("Let it go")
        is Phase.Ichi -> if (0 in p.waitingFor && ui.onAllNodesWithText("Ichi!").fetchSemanticsNodes().isNotEmpty()) tap("Ichi!")
        is Phase.Guess -> if (0 in p.waitingFor && ui.onAllNodesWithText("Wild").fetchSemanticsNodes().isNotEmpty()) { ui.onNodeWithText("Wild").performClick(); tap("Lock in guess") }
        is Phase.Choice -> {}
        is Phase.Over -> { ui.onNodeWithText("Play again").assertExists(); return }
      }
      Thread.sleep(50)
    }
    assertEquals(3, acted)
    tap("Menu"); tap("Leave game")
    ui.onNodeWithText("Leave the game?").assertExists()
    tap("Leave")
    ui.onNodeWithText("Play with bots").assertExists()
  }

  @Test fun `rules can be changed, an effect created, and both survive as JSON`() {
    tap("Edit rules")
    tap("Base game")
    ui.onNodeWithContentDescription("More: Starting hand").performScrollTo().performClick()
    assertEquals(11, model.config.value.baseRules.startingHand)
    ui.onNodeWithText("Field effects").performScrollTo().performClick()
    ui.onNodeWithText("Create your own effect").performScrollTo().performClick()
    ui.onNodeWithText("Name").performTextInput("Blue Tax")
    ui.onNodeWithText("Make something happen").performClick()
    ui.onNodeWithText("Blue").performScrollTo().performClick()
    ui.onNodeWithText("Playing a blue card: the next player draws 1.").assertExists()
    tap("Save")
    val made = model.config.value.modules.fieldEffects.custom.single()
    assertEquals("Blue Tax", made.name)
    assertTrue(made.id in model.config.value.modules.fieldEffects.pool)
    tap("JSON")
    ui.onNode(hasSetTextAction()).performTextReplacement("{broken")
    tap("Apply")
    ui.onNodeWithText("Can't read this", substring = true).assertExists()
  }

  @Test fun `a checkered straight can be made up from nothing`() {
    fun pick(text: String, nth: Int = 0) { ui.onAllNodesWithText(text)[nth].performSemanticsAction(SemanticsActions.OnClick); ui.waitForIdle() }
    tap("Edit rules")
    ui.onNodeWithText("Your own combos").performScrollTo().performClick()
    pick("Create your own combo")
    ui.onNodeWithText("Name").performTextInput("Checkers")
    repeat(2) { ui.onNodeWithContentDescription("More: At least").performScrollTo().performClick() }
    pick("In a row"); pick("My own order")
    repeat(6) { ui.onNodeWithContentDescription("More: Caught bluffer draws").performScrollTo().performClick() }
    // The example is looked for in the background.
    ui.waitUntil(5_000) { ui.onAllNodesWithContentDescription("Red 0").fetchSemanticsNodes().isNotEmpty() }
    pick("Save")
    val r = model.config.value.modules.customCombos.single()
    assertEquals("5 cards, numbers in a row, colored red, green and so on. The next player draws 1. Bluffing costs 10, a wrong contest 3.", r.description)
    fun cards(vararg c: Pair<CardColor, Rank>) = c.mapIndexed { i, (color, rank) -> Card(i, color, rank) }
    val red = CardColor.RED; val green = CardColor.GREEN
    assertTrue(r.matches(cards(red to Rank.N1, green to Rank.N2, red to Rank.N3, green to Rank.N4, red to Rank.N5)))
    assertFalse(r.matches(cards(red to Rank.N1, green to Rank.N2, green to Rank.N3, red to Rank.N4, red to Rank.N5)))
    assertEquals(model.config.value, ConfigJson.decode(ConfigJson.encode(model.config.value)))
  }

  @Test fun `join screen refuses nonsense addresses`() {
    ui.runOnUiThread { model.screen.value = Screen.JOIN }
    ui.onNode(hasSetTextAction()).performTextInput("not an address")
    tap("Join")
    ui.onNodeWithText("That isn't an address").assertExists()
  }

  @Test fun `rule sets warn before replacing changes and keep custom effects`() {
    tap("Edit rules")
    tap("Simple")
    assertEquals(RuleSet.SIMPLE, RuleSet.of(model.config.value))
    tap("Base game")
    ui.onNodeWithContentDescription("More: Starting hand").performScrollTo().performClick()
    val mine = FieldEffect("mine", "Mine", overrides = Overrides(contestsDisabled = true))
    model.setConfig(model.config.value.run { copy(modules = modules.copy(fieldEffects = modules.fieldEffects.copy(custom = listOf(mine)))) })
    ui.waitForIdle()
    tap("Standard")
    assertNull(RuleSet.of(model.config.value))
    tap("Switch")
    assertEquals(RuleSet.STANDARD, RuleSet.of(model.config.value))
    assertEquals(listOf(mine), model.config.value.modules.fieldEffects.custom)
  }

  @Test fun `a newcomer can finish the walkthrough by following it`() {
    tap("Learn to play")
    fun cards(vararg names: String) = names.forEach { ui.onNodeWithContentDescription(it).performClick() }
    fun next(title: String) { ui.onNodeWithText(title).assertExists(); tap("Next") }
    tap("Draw") // not what step 1 asks for
    ui.onNodeWithText("Red 7 is the only one that fits. Tap it, then Play.").assertExists()
    cards("Red 7"); tap("Play"); next("Red goes on red")
    tap("Draw"); next("You drew Blue 8")
    cards("Red +2"); tap("Play"); next("Now it's +4")
    cards("Blue 5", "Green 5", "Red 5"); tap("Play 3 cards"); next("Three cards gone")
    cards("Blue 2", "Green 8", "Red 9"); tap("Bluff with 3"); next("They believed you")
    tap("Contest"); next("Caught!")
    tap("Ichi!"); next("You were first")
    ui.onNode(hasText("Blue") and isToggleable()).performClick(); ui.onNode(hasText("4") and isToggleable()).performClick(); tap("Lock in guess"); next("One out of two")
    tap("Red Inferno · 3"); tap("OK")
    ui.onNodeWithText("Rules can change").assertExists()
    tap("Finish")
    ui.onNodeWithText("You're ready").assertExists()
    assertFalse(model.learned.value)
    tap("Play with bots")
    ui.onNodeWithText("Start with 4 players").assertExists()
    assertTrue(model.learned.value)
  }

  @Test fun `the page left behind is only a picture`() {
    ui.mainClock.autoAdvance = false
    fun press(text: String) { ui.onNodeWithText(text).performSemanticsAction(SemanticsActions.OnClick); ui.mainClock.advanceTimeBy(100) }
    press("How to play")
    ui.onNodeWithText("Learn to play").assertDoesNotExist()
    ui.onNodeWithText("Special cards").assertExists()
    press("Back")
    ui.onNodeWithText("Special cards").assertDoesNotExist()
    press("Play with bots"); press("Start with 4 players")
    ui.onNodeWithText("Start with 4 players").assertDoesNotExist()
    // Leaving clears the game while its page is still on the way out, dialog included.
    press("Menu"); press("Leave game"); press("Leave")
    ui.onNodeWithText("Leave the game?").assertDoesNotExist()
    ui.onNodeWithText("Learn to play").assertExists()
    // Back during that moment belongs to the new page, which has none: the app closes instead of reopening the dialog.
    ui.runOnUiThread { ui.activity.onBackPressedDispatcher.onBackPressed() }
    assertTrue(ui.activity.isFinishing)
  }

  @Test fun `nothing depends on animations`() {
    val scale = android.animation.ValueAnimator::class.java.getMethod("setDurationScale", Float::class.java)
    scale.invoke(null, 0f)
    try {
      ui.mainClock.autoAdvance = false
      fun press(text: String) { ui.onNodeWithText(text).performSemanticsAction(SemanticsActions.OnClick); repeat(3) { ui.mainClock.advanceTimeByFrame() } }
      press("Join a table"); ui.onNodeWithText("Looking for tables nearby").assertIsDisplayed(); press("Back")
      press("Play with bots"); ui.onNodeWithText("You").assertIsDisplayed()
      press("Add a bot"); press("Start with 5 players"); ui.onNodeWithText("Menu").assertIsDisplayed()
    } finally { scale.invoke(null, 1f) }
  }

  @Test fun `an open table keeps the app alive until the host leaves`() {
    val app = shadowOf(ui.activity.application)
    model.hostTable(1, true)
    val stop = System.currentTimeMillis() + 10_000
    var started = app.nextStartedService
    while (started == null && System.currentTimeMillis() < stop) { Thread.sleep(50); started = app.nextStartedService }
    assertEquals(TableService::class.java.name, started?.component?.className)
    while (app.nextStoppedService != null) { /* stops from before the table opened */ }
    model.leaveTable()
    assertEquals(TableService::class.java.name, app.nextStoppedService?.component?.className)
  }

  @Test fun `solo play needs no background service`() {
    model.hostTable(3, false)
    assertNull(shadowOf(ui.activity.application).nextStartedService)
    model.leaveTable()
  }
}
