package com.ichi.game

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.ichi.core.*
import com.ichi.game.ui.GameScreen
import com.ichi.game.ui.IchiTheme
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Phases that are hard to reach on demand in a real game. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h740dp-xhdpi")
class GameScreenTest {
  @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
  private val sent = mutableListOf<Action>()
  private val hand = listOf(Card(1, CardColor.RED, Rank.N5), Card(2, CardColor.BLUE, Rank.N5), Card(3, null, Rank.WILD))

  private fun show(phase: Phase, config: GameConfig = GameConfig()) = ui.setContent {
    IchiTheme {
      GameScreen(SessionState(0, true, emptyList(), config, GameView(0, listOf(PlayerView(0, "Me", false, 3), PlayerView(1, "Kuma", true, 1)), 1, hand,
        Table(Card(9, CardColor.RED, Rank.N2), CardColor.RED, 0, emptyList()), 50, phase, 1, null, null, 1, emptyList(), emptyList(), null)), emptyFlow(), { sent += it }, {}, {}, {})
    }
  }

  @Test fun `guess a colored card`() {
    show(Phase.Guess(1, 0, listOf(0)))
    ui.onNodeWithText("Blue").performClick(); ui.onNodeWithText("Skip").performClick(); ui.onNodeWithText("Lock in guess").performClick()
    assertEquals(listOf<Action>(Action.Guess(CardColor.BLUE, Rank.SKIP)), sent)
  }

  @Test fun `guess an action card when all actions count`() {
    show(Phase.Guess(1, 0, listOf(0)), GameConfig(modules = Modules(ichi = IchiRules(coloredActionsAreAction = true))))
    ui.onNodeWithText("Skip").assertDoesNotExist()
    ui.onNodeWithText("Action").performClick(); ui.onNodeWithText("Lock in guess").performClick()
    assertEquals(listOf<Action>(Action.Guess(null)), sent)
  }

  @Test fun `swap hands`() {
    show(Phase.Choice(0, ChoiceKind.SWAP_HANDS)); ui.onNodeWithText("Kuma (1)").performClick()
    assertEquals(listOf<Action>(Action.Choose(player = 1)), sent)
  }

  @Test fun `discard by tapping a card`() {
    show(Phase.Choice(0, ChoiceKind.DISCARD)); ui.onNodeWithContentDescription("Blue 5").performClick()
    assertEquals(listOf<Action>(Action.Choose(card = 2)), sent)
  }

  @Test fun `take a card or decline`() {
    show(Phase.Choice(0, ChoiceKind.TAKE_CARD, listOf(Card(50, CardColor.GREEN, Rank.N8))))
    ui.onNodeWithContentDescription("Green 8").performClick(); ui.onNodeWithText("No thanks").performClick()
    assertEquals(listOf(Action.Choose(card = 50), Action.Choose()), sent)
  }

  @Test fun `the last card tapped is the visible one`() {
    show(Phase.Turn(0))
    ui.onNodeWithContentDescription("Red 5").performClick(); ui.onNodeWithContentDescription("Blue 5").performClick()
    ui.onNodeWithText("Play 2 cards").performClick()
    assertEquals(listOf<Action>(Action.Play(listOf(1, 2), PlayType.SAME_DIGIT)), sent)
  }

  @Test fun `a contest shows what both sides stand to lose`() {
    show(Phase.Contest(1, Card(50, CardColor.RED, Rank.DRAW2), 2, PlayType.SAME_ACTION, "2 × +2", listOf(0)))
    ui.onNodeWithText("If it's a bluff, they draw 8 and it's your turn\nIf it's true, you draw 4").assertExists()
    ui.onNodeWithText("Contest").performClick()
    assertEquals(listOf<Action>(Action.Contest), sent)
  }

  @Test fun `the draw pile can be tapped, but only on your turn`() {
    show(Phase.Turn(0))
    ui.onNodeWithContentDescription("Draw pile").performClick()
    assertEquals(listOf<Action>(Action.Draw), sent)
  }

  @Test fun `help opens over the game`() {
    show(Phase.Turn(1))
    ui.onNodeWithContentDescription("Draw pile").assertDoesNotExist()
    ui.onNodeWithText("Help").performClick(); ui.onNodeWithText("Special cards").assertExists()
    ui.onNodeWithText("Back").performClick(); ui.onNodeWithText("Kuma's turn").assertExists()
  }

  private fun state(hand: List<Card>, reveal: Reveal? = null) =
    SessionState(0, true, emptyList(), GameConfig(), GameView(0, listOf(PlayerView(0, "Me", false, hand.size), PlayerView(1, "Kuma", true, 5)), 1, hand,
      Table(Card(9, CardColor.RED, Rank.N2), CardColor.RED, 0, emptyList()), 50, Phase.Turn(1), 1, null, null, 1, emptyList(), emptyList(), reveal))
  /** Time only moves as told, so that things can be caught halfway. */
  private fun after(ms: Long, change: () -> Unit = {}) { ui.runOnUiThread { change(); Snapshot.sendApplyNotifications() }; ui.mainClock.advanceTimeBy(ms) }
  private fun show(state: () -> SessionState) = ui.setContent { IchiTheme { GameScreen(state(), emptyFlow(), {}, {}, {}, {}) } }

  @Test fun `an old contest result doesn't follow into the next game`() {
    var s by mutableStateOf(state(hand))
    ui.mainClock.autoAdvance = false
    show { s }
    after(3_000)
    after(1_500) { s = state(hand, Reveal(1, "It was real", "Kuma draws 2", hand.take(2), true)) }
    ui.onNodeWithText("It was real").assertExists()
    after(600) { s = state(hand) }
    ui.onNodeWithText("It was real").assertDoesNotExist()
  }

  @Test fun `the New tag goes away even if the hand changes meanwhile`() {
    var s by mutableStateOf(state(hand))
    ui.mainClock.autoAdvance = false
    show { s }
    after(3_000)
    after(2_000) { s = state(hand + Card(4, CardColor.GREEN, Rank.N1)) }
    ui.onNodeWithText("New", useUnmergedTree = true).assertExists()
    after(7_000) { s = state(hand.drop(1) + Card(4, CardColor.GREEN, Rank.N1)) }
    ui.onNodeWithText("New", useUnmergedTree = true).assertDoesNotExist()
  }

  @Test fun `the first hand of the next game has no New tags`() {
    var s by mutableStateOf(state(hand))
    ui.mainClock.autoAdvance = false
    show { s }
    after(3_000)
    after(2_000) { s = s.copy(view = s.view!!.copy(phase = Phase.Over(1))) }
    // One of the ids comes back.
    after(3_000) { s = state(hand.take(1) + Card(4, CardColor.GREEN, Rank.N1)) }
    ui.onNodeWithContentDescription("Green 1").assertExists()
    ui.onNodeWithText("New", useUnmergedTree = true).assertDoesNotExist()
  }

  @Test fun `your own combo can be claimed, and one color that doesn't fit says what is missing`() {
    val rule = ComboRule("mix", "Mixed trio", colors = ColorPattern.DIFFERENT)
    // With the lenient rule it would simply be a bluff.
    val config = GameConfig(modules = Modules(customCombos = listOf(rule), stackBluffing = StackBluffing(mismatchIsBluff = false)))
    val cards = listOf(Card(1, CardColor.RED, Rank.N5), Card(2, CardColor.BLUE, Rank.N8), Card(3, CardColor.GREEN, Rank.N1), Card(4, CardColor.BLUE, Rank.N9))
    val sent = mutableListOf<Action>()
    ui.setContent { IchiTheme { GameScreen(state(cards).run { copy(config = config, view = view!!.copy(phase = Phase.Turn(0))) }, emptyFlow(), { sent += it }, {}, {}, {}) } }
    ui.onNodeWithContentDescription("Blue 8").performClick(); ui.onNodeWithContentDescription("Blue 9").performClick()
    // It is true, but nothing blue goes on this pile, so it can't be claimed.
    ui.onNodeWithText("2 × blue").assertExists().assert(hasClickAction().not())
    ui.onNodeWithText("Doesn't match red or 2").assertExists()
    ui.onAllNodesWithText("2 × 9", substring = true).onFirst().assertExists()
    ui.onNodeWithContentDescription("Blue 9").performClick()
    ui.onNodeWithContentDescription("Red 5").performClick(); ui.onNodeWithContentDescription("Green 1").performClick()
    ui.onNodeWithText("Mixed trio").performClick()
    ui.onNodeWithText("Play 3 cards").performClick()
    assertEquals(listOf<Action>(Action.Play(listOf(2, 1, 3), PlayType.CUSTOM, rule = "mix")), sent)
  }

  @Test fun `anything goes lets a wrong card be played, and contested`() {
    val config = GameConfig(modules = Modules(stackBluffing = StackBluffing(anythingGoes = true)))
    val cards = listOf(Card(1, CardColor.RED, Rank.N5), Card(2, CardColor.BLUE, Rank.N8), Card(3, CardColor.GREEN, Rank.N1))
    val sent = mutableListOf<Action>()
    var phase by mutableStateOf<Phase>(Phase.Turn(0))
    ui.setContent { IchiTheme { GameScreen(state(cards).run { copy(config = config, view = view!!.copy(phase = phase)) }, emptyFlow(), { sent += it }, {}, {}, {}) } }
    ui.onNodeWithContentDescription("Blue 8").performClick()
    ui.onNodeWithText("It doesn't match red or 2. It stays unless someone contests").assertExists()
    ui.onNodeWithText("Play it anyway").performClick()
    assertEquals(listOf<Action>(Action.Play(listOf(2))), sent)
    // Someone else's single card can be contested, without a word about whether it is right.
    phase = Phase.Contest(1, Card(9, CardColor.GREEN, Rank.N8), 1, PlayType.SINGLE, "Green 8", listOf(0))
    ui.waitForIdle()
    ui.onNodeWithText("plays: Green 8", substring = true).assertExists()
    ui.onNodeWithText("If it isn't allowed, they draw 2", substring = true).assertExists()
    ui.onNodeWithText("Contest").performClick()
    assertEquals(Action.Contest, sent.last())
  }
}
