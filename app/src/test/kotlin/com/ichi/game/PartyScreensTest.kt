package com.ichi.game

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.ichi.core.*
import com.ichi.game.ui.*
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.random.Random

/** Watching, replays, rule sets and the tools around them. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h740dp-xhdpi")
class PartyScreensTest {
  @get:Rule val ui = createComposeRule()

  private fun card(id: Int, color: CardColor?, rank: Rank) = Card(id, color, rank)
  private fun tap(text: String) { ui.onNodeWithText(text).performSemanticsAction(SemanticsActions.OnClick); ui.waitForIdle() }
  private val kuma = listOf(card(20, CardColor.RED, Rank.N4), card(21, CardColor.BLUE, Rank.N9))
  private val neko = listOf(card(30, CardColor.GREEN, Rank.N6))
  private val table = Table(card(90, CardColor.RED, Rank.N3), CardColor.RED, 0, emptyList())
  private fun view(done: Boolean) = GameView(0, listOf(PlayerView(0, "Me", false, if (done) 0 else 1, place = if (done) 1 else null), PlayerView(1, "Kuma", true, 2), PlayerView(2, "Neko", true, 1)), 1,
    if (done) emptyList() else listOf(card(1, CardColor.RED, Rank.N1)), table, 40, Phase.Turn(1), 5, null, null, 5, emptyList(), listOf(LogEntry(1, "Kuma plays Red 3", LogKind.PLAY)), null,
    hands = if (done) mapOf(0 to emptyList(), 1 to kuma, 2 to neko) else emptyMap())
  private fun show(v: () -> GameView, act: (Action) -> Unit = {}) = ui.setContent { IchiTheme { GameScreen(SessionState(0, true, emptyList(), GameConfig(), v()), emptyFlow(), act, {}, {}, {}) } }

  @Test fun `whoever is done sees the hand of the player they tap`() {
    show({ view(true) })
    ui.onNodeWithText("You came in 1st").assertExists()
    ui.onNodeWithText("Kuma's hand").assertExists() // it's Kuma's turn
    ui.onNodeWithContentDescription("Red 4").assertExists()
    ui.onNode(hasContentDescription("Neko") and hasClickAction()).performClick()
    ui.onNodeWithText("Neko's hand").assertExists()
    ui.onNodeWithContentDescription("Green 6").assertExists()
    ui.onAllNodesWithContentDescription("Red 4").assertCountEquals(0)
    ui.onNodeWithText("New game").assertExists() // only bots are left
  }

  @Test fun `whoever still plays sees no hands, but learns the name`() {
    show({ view(false) })
    ui.onAllNodesWithText("Kuma").assertCountEquals(0)
    ui.onNode(hasContentDescription("Kuma") and SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Playing")).assertExists()
    ui.onNode(hasContentDescription("Neko") and SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Up next")).performClick()
    ui.onAllNodesWithText("Neko's hand").assertCountEquals(0)
    ui.onAllNodesWithContentDescription("Green 6").assertCountEquals(0)
  }

  @Test fun `two fingers spread a large hand, and cards still answer to taps`() {
    val hand = List(20) { card(it, CardColor.entries[it % 4], Rank.entries[it % 10]) }
    show({ view(false).copy(hand = hand, phase = Phase.Turn(0)) })
    val first = ui.onNodeWithContentDescription("Red 0").fetchSemanticsNode().size.width
    ui.onNodeWithText("20 cards. Spread two fingers to zoom").assertExists()
    ui.onNodeWithContentDescription("Red 0").performTouchInput { down(0, center); down(1, center + percentOffset(.5f, 0f)); repeat(8) { moveBy(1, percentOffset(.2f, 0f)) }; up(0); up(1) }
    ui.waitForIdle()
    ui.onNodeWithText("20 cards. Swipe to see them all").assertExists()
    assertTrue(ui.onNodeWithContentDescription("Red 0").fetchSemanticsNode().size.width > first)
    ui.onAllNodesWithText("Play 2 cards").assertCountEquals(0)
    tap("Fit all")
    ui.onNodeWithText("20 cards. Spread two fingers to zoom").assertExists()
  }

  @Test fun `the Totem asks before it is shown`() {
    val sent = mutableListOf<Action>()
    show({ view(false).copy(hand = listOf(card(7, null, Rank.TOTEM), card(8, CardColor.RED, Rank.N1)), phase = Phase.Turn(0)) }, { sent += it })
    ui.onNodeWithContentDescription("Totem").performClick()
    tap("Show it and go out")
    assertEquals(listOf(Action.Play(listOf(7))), sent)
  }

  private fun record(): Recording {
    val e = GameEngine(GameConfig(timers = Timers(enabled = false)), List(3) { Seat(it, listOf("Me", "Kuma", "Neko")[it], true) }, Random(4), 0)
    val bots = List(3) { Bot(e.rules, Random(it)) }
    val frames = mutableListOf(Frame(0, e.openView(0)))
    var log = e.openView(0).log.lastOrNull()?.seq ?: 0; var what = e.openView(0).happenings.lastOrNull()?.seq ?: 0
    while (e.phase !is Phase.Over) {
      val p = when (val ph = e.phase) { is Phase.Turn -> ph.player; is Phase.Contest -> ph.waitingFor[0]; is Phase.Ichi -> ph.waitingFor[0]; is Phase.Guess -> ph.waitingFor[0]; is Phase.Choice -> ph.player; is Phase.Over -> break }
      e.submit(p, bots[p].decide(e.viewFor(p, 0))!!, 0)
      val v = e.openView(0)
      frames += Frame(frames.size * 800L, v.copy(log = v.log.filter { it.seq > log }, happenings = v.happenings.filter { it.seq > what }))
      log = v.log.lastOrNull()?.seq ?: log; what = v.happenings.lastOrNull()?.seq ?: what
    }
    return Recording(1_000, e.config, 0, frames)
  }

  @Test fun `a recording plays, jumps and ends`() {
    val r = record()
    ui.mainClock.autoAdvance = false
    ui.setContent { IchiTheme { ReplayScreen(r) {} } }
    ui.mainClock.advanceTimeBy(500)
    ui.onNodeWithText("Your hand").assertExists()
    ui.onNodeWithText("Turn ${r.frames[0].view.turn} of ${r.turns}").assertExists()
    ui.onNode(hasContentDescription("Kuma") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
    ui.mainClock.advanceTimeBy(300)
    ui.onNodeWithText("Kuma's hand").assertExists()
    ui.onNodeWithText("Pause").performSemanticsAction(SemanticsActions.OnClick)
    ui.mainClock.advanceTimeBy(300)
    ui.onNodeWithText("Next").performSemanticsAction(SemanticsActions.OnClick)
    ui.mainClock.advanceTimeBy(300)
    ui.onNodeWithText("Turn ${r.frames[0].view.turn + 1} of ${r.turns}").assertExists()
    ui.onNodeWithContentDescription("Position in the game").performSemanticsAction(SemanticsActions.SetProgress) { it(r.frames.lastIndex.toFloat()) }
    ui.mainClock.advanceTimeBy(3_000)
    ui.onNodeWithText("${r.players[r.ranking!![0]].name} wins").assertExists()
    ui.onAllNodesWithText("Play again").assertCountEquals(0)
  }

  @Test fun `games are kept, listed and deleted`() {
    val dir = java.io.File.createTempFile("replays", "").also { it.delete() }
    val r = record()
    Replays(dir).run { load(); save(r); save(r); assertEquals(1, list.value.size) }
    val again = Replays(dir).also { it.load() }
    assertEquals(r.players[r.ranking!![0]].name, again.list.value.single().winner)
    assertEquals(r, again.open(1_000))
    again.delete(1_000)
    assertNull(again.open(1_000)); assertTrue(again.list.value.isEmpty())
    dir.deleteRecursively()
  }

  // Naming one opens a dialog with a text field, with which Robolectric never settles. That part is only checked on a device.
  @Test fun `rule sets are changed, switched and deleted`() {
    var config by mutableStateOf(RuleSet.STANDARD.config)
    var saved by mutableStateOf(listOf(Preset("Mine", config)))
    var current by mutableStateOf<String?>("Mine")
    ui.setContent { IchiTheme { RulesScreen(config, { config = it }, {}, Shelf(saved, current, { n -> current = n; saved.firstOrNull { it.name == n }?.let { config = it.config } },
      { n -> saved = saved.filter { it.name != n } + Preset(n, config); current = n }, { _, _ -> }, { n -> saved = saved.filter { it.name != n }; current = null })) } }
    ui.onNodeWithContentDescription("Bluffing: As it is").performSemanticsAction(SemanticsActions.SetProgress) { it(-2f) }
    ui.waitForIdle()
    assertEquals(200, config.modules.stackBluffing.bluffPenaltyPercent)
    ui.onNodeWithText("You've changed Mine.").assertExists()
    tap("Save changes")
    assertEquals(200, saved.single().config.modules.stackBluffing.bluffPenaltyPercent)
    tap("Balanced")
    assertEquals(RuleSet.BALANCED, RuleSet.of(config))
    tap("Mine")
    assertEquals(200, config.modules.stackBluffing.bluffPenaltyPercent)
    tap("Delete")
    ui.onNodeWithText("Delete Mine?").assertExists()
    ui.onAllNodesWithText("Delete").onLast().performSemanticsAction(SemanticsActions.OnClick); ui.waitForIdle()
    assertTrue(saved.isEmpty())
  }

  @Test fun `rule sets are still there after a restart`() {
    val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()
    val a = AppModel(app)
    a.setConfig(RuleSet.SIMPLE.config); a.savePreset("Family")
    a.setConfig(RuleSet.BALANCED.config); a.savePreset("Friends")
    a.renamePreset("Family", "Friends") // taken
    a.renamePreset("Family", "Kids")
    val b = AppModel(app)
    assertEquals(listOf("Kids", "Friends"), b.presets.value.map { it.name })
    assertEquals("Friends", b.preset.value)
    b.usePreset("Kids")
    assertEquals(RuleSet.SIMPLE, RuleSet.of(b.config.value))
    b.deletePreset("Kids")
    assertNull(b.preset.value)
    assertEquals(listOf("Friends"), AppModel(app).presets.value.map { it.name })
  }

  @Test fun `bots check the rules`() {
    ui.setContent { IchiTheme { RulesScreen(RuleSet.SIMPLE.config, {}, {}) } }
    ui.onNodeWithText("Check the balance with bots").performScrollTo()
    tap("Check the balance with bots")
    tap("Play 400 games")
    ui.waitUntil(60_000) { ui.onAllNodesWithText("Who wins with 4 players").fetchSemanticsNodes().isNotEmpty() }
    ui.onNodeWithText("Bluffer").assertExists()
  }

  @Test fun `every field effect has its weather`() {
    var e by mutableStateOf(Presets.all[0])
    show({ view(false).copy(effects = listOf(ActiveEffect(e, 3))) })
    (Presets.all + FieldEffect("mine", "Mine", triggerHook = Hook.ON_CARD_PLAYED, condition = EffectCondition(CardColor.GREEN), effect = EffectSpec())).forEach { e = it; ui.waitForIdle(); moodOf(it) }
    assertEquals(Presets.main.size - 1, Presets.main.map { moodOf(it).weather }.toSet().size) // the two color swaps share theirs
  }
}
