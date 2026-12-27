package com.ichi.game

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.ichi.core.*
import com.ichi.game.ui.GameScreen
import com.ichi.game.ui.IchiTheme
import kotlinx.coroutines.flow.MutableSharedFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Effects must never get in the way of playing, reading or ending a game. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h740dp-xhdpi")
class EffectsTest {
  @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
  private val sent = mutableListOf<Action>()
  private val problems = MutableSharedFlow<String>(extraBufferCapacity = 4)
  private val red5 = Card(1, CardColor.RED, Rank.N5)
  private val start = GameView(0, listOf(PlayerView(0, "Me", false, 1), PlayerView(1, "Kuma", true, 4)), 1, listOf(red5),
    Table(Card(9, CardColor.RED, Rank.N2), CardColor.RED, 0, emptyList()), 50, Phase.Turn(0), 1, null, null, 1, emptyList(), listOf(LogEntry(1, "Kuma plays Red 2", LogKind.PLAY)), null)
  private var view by mutableStateOf(start)

  private fun show(host: Boolean = true) = ui.setContent {
    IchiTheme { GameScreen(SessionState(0, host, emptyList(), GameConfig(), view), problems, { sent += it }, {}, {}, {}) }
  }
  private fun happen(vararg whats: What, change: GameView.() -> GameView) {
    val seq = view.happenings.size
    view = view.change().copy(phaseId = view.phaseId + 1, happenings = view.happenings + whats.mapIndexed { i, w -> Happening(seq + i + 1, w) })
  }

  @Test fun `the result of a game follows the winning card`() {
    show()
    happen(What.Played(0, red5, 1, false), What.Won(0)) { copy(hand = emptyList(), phase = Phase.Over(0)) }
    ui.onNodeWithText("You win!").assertExists()
    ui.onNodeWithText("Play again").assertHasClickAction()
    ui.onNodeWithText("Back to table").assertHasClickAction()
    ui.onNodeWithText("4 cards", useUnmergedTree = true).assertExists()
    ui.onNodeWithText("Menu").assertDoesNotExist()
  }

  @Test fun `a guest who comes back to a finished game sees its result`() {
    view = start.copy(phase = Phase.Over(1))
    show(host = false)
    ui.onNodeWithText("Kuma wins").assertExists()
    ui.onNodeWithText("The host can start another round.").assertExists()
    ui.onNodeWithText("Leave").assertHasClickAction()
  }

  @Test fun `new buttons work at once and old ones are gone`() {
    show()
    ui.waitForIdle()
    ui.mainClock.autoAdvance = false
    happen { copy(phase = Phase.Contest(1, Card(50, CardColor.RED, Rank.N7), 2, PlayType.SAME_DIGIT, "2 × 7", listOf(0))) }
    fun count(text: String) = ui.onAllNodesWithText(text).fetchSemanticsNodes().size
    // Well within the transition, there is always exactly one set of buttons.
    repeat(4) { ui.mainClock.advanceTimeByFrame(); assertEquals(1, count("Draw") + count("Contest")) }
    ui.onNodeWithText("Contest").performClick()
    ui.mainClock.advanceTimeByFrame()
    assertEquals(listOf<Action>(Action.Contest), sent)
  }

  @Test fun `effects add nothing for screen readers`() {
    show()
    happen(What.IchiCalled(0, 0), What.Drew(1, 2, true), What.Skipped(0)) { copy(phase = Phase.Turn(1)) }
    ui.onNodeWithText("ICHI!").assertDoesNotExist()
    ui.onNodeWithText("You're skipped").assertDoesNotExist()
    ui.onNodeWithText("Kuma's turn").assertExists()
  }

  @Test fun `a refused move is explained`() {
    show()
    ui.waitForIdle()
    problems.tryEmit("You can't do that now")
    ui.onNodeWithText("You can't do that now").assertExists()
  }
}
