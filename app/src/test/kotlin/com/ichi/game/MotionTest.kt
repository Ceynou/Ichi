package com.ichi.game

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.ichi.core.*
import com.ichi.game.ui.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.random.Random

/** Whatever the cards on screen are doing, they must end up showing the real table. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h740dp-xhdpi")
class MotionTest {
  @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
  private lateinit var stage: Stage
  private var view by mutableStateOf<GameView?>(null)

  private fun check(where: String) {
    val v = view!!
    val c = stage.cards
    v.players.forEach { assertEquals("$where: cards of ${it.name}", it.handCount, c.count(it)) }
    assertEquals("$where: deck", v.deckCount, c.deckCount(v))
    assertEquals("$where: pile", v.table.pileTop, c.pile.last().card)
    assertEquals("$where: table", v.table, c.table)
    assertEquals("$where: waiting", (v.phase as? Phase.Contest)?.let { Waiting(it.top, it.count) }, c.waiting)
    assertTrue("$where: hidden cards", v.hand.none { c.hides(it.id) })
    assertTrue("$where: cards in the air", c.flights.isEmpty())
    assertTrue("$where: busy", !stage.busy)
  }

  private fun next(e: GameEngine, bots: List<Bot>, r: Random) {
    val mover = when (val p = e.phase) {
      is Phase.Turn -> p.player
      is Phase.Contest -> p.waitingFor.random(r)
      is Phase.Ichi -> p.waitingFor.random(r)
      is Phase.Guess -> p.waitingFor.random(r)
      is Phase.Choice -> p.player
      is Phase.Over -> return
    }
    val v = e.viewFor(mover, 0)
    val p = v.phase as? Phase.Choice
    // Bots turn down most rewards.
    val a = when (p?.kind) {
      ChoiceKind.TAKE_CARD -> Action.Choose(card = p.cards.randomOrNull(r)?.id)
      ChoiceKind.SWAP_HANDS -> Action.Choose(player = v.players.map { it.id }.filter { it != mover }.random(r))
      else -> bots[mover].decide(v)!!
    }
    e.submit(mover, a, 0, v.phaseId)
  }

  @Test fun `the table on screen always catches up with the game`() = play(games = 6, checkEvery = 15, settle = 20_000)

  @Test fun `without animations the table on screen is never behind`() {
    stage = Stage(still = true)
    play(games = 2, checkEvery = 1, settle = 50)
  }

  @Test fun `after a long absence the table shows how things are, not what was missed`() {
    val r = Random(4)
    val e = GameEngine(GameConfig(timers = Timers(enabled = false)), List(4) { Seat(it, "P$it", true) }, r, 0)
    val bots = List(4) { Bot(e.rules, r) }
    stage = Stage()
    view = e.viewFor(0, 0).also(stage::update)
    val from = view!!.happenings.last().seq
    while (e.viewFor(0, 0).happenings.last().seq < from + 24) next(e, bots, r)
    // Few enough that none is missing, but far too many to watch.
    view = e.viewFor(0, 0).also(stage::update)
    check("back again")
  }

  private fun play(games: Int, checkEvery: Int, settle: Long) {
    if (!::stage.isInitialized) stage = Stage()
    ui.mainClock.autoAdvance = false
    val r = Random(6)
    // Jackpots, rewards and limits bring out the rarer moves.
    fun config(jackpot: JackpotReward) = GameConfig(BaseRules(startingHand = 10), DeckRules(totem = jackpot == JackpotReward.DISCARD_EXTRA), Timers(enabled = false), Elimination(jackpot == JackpotReward.DISCARD_EXTRA, 16, TooMany.GIVE_ACTIONS), Modules(stackBluffing = StackBluffing(validStackReward = ValidStackReward.CARD_OF_CHOICE), jackpot = Jackpot(reward = jackpot),
      customCombos = listOf(ComboRule("swap", "Swap", minCards = 2, maxCards = 2, colors = ColorPattern.DIFFERENT, onAnything = true, results = listOf(EffectSpec(action = EffectAction.SWAP_HANDS)))).filter { jackpot == JackpotReward.SWAP_HANDS }))
    val told = mutableSetOf<String>()
    repeat(games) { game ->
      val n = listOf(4, 8, 2, 5, 3, 6)[game]
      val e = GameEngine(config(if (game != 1) JackpotReward.SWAP_HANDS else JackpotReward.DISCARD_EXTRA), List(n) { Seat(it, "P$it", true) }, r, 0)
      val bots = List(n) { Bot(e.rules, r) }
      view = e.viewFor(0, 0)
      if (game == 0) ui.setContent {
        IchiTheme {
          val v = view!!
          remember(v) { v.also(stage::update) }
          LaunchedEffect(Unit) { stage.run() }
          Column {
            Opponents(v, stage, false, null, null)
            Box(Modifier.weight(1f)) { TableCenter(v, stage, null); FlightLayer(stage) }
            HandArea(v, stage, v.hand, emptyList(), emptySet(), emptySet(), null, remember { HandZoom() }) {}
          }
          Box(Modifier.fillMaxSize().stageRoot(stage))
        }
      }
      repeat(90) { step ->
        // Several moves can arrive at once, at any point of a running animation.
        repeat(r.nextInt(1, 4)) { next(e, bots, r) }
        ui.runOnUiThread { view = e.viewFor(0, 0); Snapshot.sendApplyNotifications() }
        told.addAll(view!!.happenings.map { it.what.javaClass.simpleName })
        ui.mainClock.advanceTimeBy(r.nextLong(0, 900))
        if (step % checkEvery == checkEvery - 1) { ui.mainClock.advanceTimeBy(settle); check("game $game step $step") }
      }
    }
    if (games == 6) assertTrue("only $told", told.containsAll(listOf("Settled", "TookBack", "Drew", "Took", "Swapped", "Discarded", "Reshuffled")))
  }
}
