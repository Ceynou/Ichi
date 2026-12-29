package com.ichi.game.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.ichi.core.*
import com.ichi.core.CardColor.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.emptyFlow

/** A tiny scripted game: each step changes the view and says what happened. */
class Scene(val opening: GameView) {
  private var v = opening
  val steps = mutableListOf<Pair<Long, GameView>>()
  private var seq = 0
  /** Applies [change] together with its [whats], then waits [ms] before the next step. */
  fun step(ms: Long, vararg whats: What, change: GameView.() -> GameView) {
    v = v.change().let { n ->
      n.copy(phaseId = v.phaseId + 1, players = n.players.map { if (it.id == n.you) it.copy(handCount = n.hand.size) else it },
        happenings = (v.happenings + whats.map { Happening(++seq, it) }).takeLast(32))
    }
    steps += ms to v
  }
}

object Scenes {
  private fun c(id: Int, color: CardColor?, rank: Rank) = Card(id, color, rank)
  private val myHand = listOf(c(1, RED, Rank.N7), c(2, BLUE, Rank.N7), c(3, GREEN, Rank.N7), c(4, RED, Rank.SKIP), c(5, BLUE, Rank.N4), c(6, YELLOW, Rank.DRAW2), c(7, null, Rank.WILD))
  private val start = GameView(0, listOf(PlayerView(0, "You", false, 7), PlayerView(1, "Kuma", true, 6), PlayerView(2, "Neko", true, 5), PlayerView(3, "Tanuki", true, 8)), 1, myHand,
    Table(c(90, RED, Rank.N3), RED, 0, emptyList()), 60, Phase.Turn(0), 1, 12_000, 15_000, 4,
    listOf(ActiveEffect(Presets.all.first { it.id == "red_inferno" }, 3)), listOf(LogEntry(1, "Kuma plays Red 3", LogKind.PLAY)), null)

  private fun GameView.pile(card: Card, pending: Int = 0, color: CardColor = card.color ?: table.activeColor) = copy(table = table.copy(pileTop = card, activeColor = color, pendingDraw = pending))
  private fun GameView.give(player: Int, n: Int) = if (player == you) copy(hand = hand + List(n) { c(200 + hand.size + it, CardColor.entries[(it + 1) % 4], Rank.entries[(it * 3 + 1) % 10]) }, deckCount = deckCount - n)
    else copy(players = players.map { if (it.id == player) it.copy(handCount = it.handCount + n) else it }, deckCount = (deckCount - n).coerceAtLeast(0))
  private fun GameView.lose(vararg ids: Int) = copy(hand = hand.filter { it.id !in ids })
  private fun GameView.turn(p: Int) = copy(phase = Phase.Turn(p))
  private fun GameView.say(text: String, kind: LogKind = LogKind.PLAY) = copy(log = log + LogEntry(log.last().seq + 1, text, kind))
  private fun scene(from: GameView = start, build: Scene.() -> Unit) = { Scene(from).apply(build) }

  private val blue5 = c(50, BLUE, Rank.N5)
  private val bluff = listOf(c(60, YELLOW, Rank.N2), c(61, RED, Rank.N8), c(62, RED, Rank.N7))
  private val real = listOf(c(63, YELLOW, Rank.N7), c(64, BLUE, Rank.N7), c(62, RED, Rank.N7))
  private fun Scene.kumaStacks(cards: List<Card>) = step(2_500, What.Played(1, cards.last(), 3, true)) {
    give(1, -3).copy(phase = Phase.Contest(1, cards.last(), 3, PlayType.SAME_DIGIT, "3 × 7", listOf(0, 2, 3))).say("Kuma stacks 3 cards: 3 × 7")
  }

  val all: Map<String, () -> Scene> = linkedMapOf(
    "play" to scene { step(2_500, What.Played(0, myHand[0], 1, false)) { lose(1).pile(myHand[0]).turn(1).say("You play Red 7") } },
    "opponent" to scene(start.copy(phase = Phase.Turn(1))) { step(2_500, What.Played(1, c(40, RED, Rank.N9), 1, false)) { give(1, -1).pile(c(40, RED, Rank.N9)).turn(2).say("Kuma plays Red 9") } },
    "draw" to scene { step(2_500, What.Drew(0, 1, false)) { give(0, 1).copy(phase = Phase.Turn(0, true)).say("You draw 1", LogKind.INFO) } },
    "opponentdraw" to scene(start.copy(phase = Phase.Turn(2))) { step(2_500, What.Drew(2, 1, false)) { give(2, 1).copy(phase = Phase.Turn(2, true)).say("Neko draws 1", LogKind.INFO) } },
    "skip" to scene { step(2_500, What.Played(0, myHand[3], 1, false), What.Skipped(1)) { lose(4).pile(myHand[3]).turn(2).say("You play Red Skip") } },
    "skipme" to scene(start.copy(phase = Phase.Turn(3))) { step(2_500, What.Played(3, c(41, RED, Rank.SKIP), 1, false), What.Skipped(0)) { give(3, -1).pile(c(41, RED, Rank.SKIP)).turn(1).say("Tanuki plays Red Skip") } },
    "reverse" to scene(start.copy(phase = Phase.Turn(1))) { step(2_500, What.Played(1, c(42, RED, Rank.REVERSE), 1, false), What.Reversed(-1)) { give(1, -1).pile(c(42, RED, Rank.REVERSE)).copy(direction = -1).turn(0).say("Kuma plays Red Reverse") } },
    "wild" to scene { step(2_500, What.Played(0, myHand[6], 1, false)) { lose(7).pile(myHand[6], color = GREEN).turn(1).say("You play Wild, pick green") } },
    "plus" to scene(start.copy(phase = Phase.Turn(2))) {
      step(1_500, What.Played(2, c(43, RED, Rank.DRAW2), 1, false), What.PoolGrew(2, 2)) { give(2, -1).pile(c(43, RED, Rank.DRAW2), 2).turn(3).say("Neko plays Red +2") }
      step(1_500, What.Played(3, c(44, null, Rank.WILD4), 1, false), What.PoolGrew(4, 6)) { give(3, -1).pile(c(44, null, Rank.WILD4), 6).turn(0).say("Tanuki plays Wild +4") }
      step(2_800, What.Drew(0, 6, true)) { give(0, 6).pile(c(44, null, Rank.WILD4)).turn(1).say("You draw 6 from the draw stack", LogKind.PENALTY) }
    },
    "stack" to scene { step(2_500, What.Played(0, myHand[2], 3, true)) { lose(1, 2, 3).copy(phase = Phase.Contest(0, myHand[2], 3, PlayType.SAME_DIGIT, "3 × 7", listOf(1, 2, 3))).say("You stack 3 cards: 3 × 7") }
      step(2_500, What.Settled(0, myHand[2], 3), What.Skipped(1)) { pile(myHand[2]).turn(2) } },
    "caught" to scene(start.copy(phase = Phase.Turn(1))) { kumaStacks(bluff)
      step(5_000, What.Revealed(0, 1, true, bluff), What.TookBack(1, 3, 0), What.Drew(1, 3, true), What.TookTurn(0)) { give(1, 6).turn(0).say("You catch Kuma bluffing", LogKind.CONTEST).copy(reveal = Reveal(1, "Caught bluffing", "You caught Kuma's 3 × 7. Kuma draws 3", bluff, false)) } },
    "honest" to scene(start.copy(phase = Phase.Turn(1))) { kumaStacks(real)
      step(5_000, What.Revealed(0, 1, false, real), What.Drew(0, 2, true), What.Settled(1, real.last(), 3), What.Skipped(2)) { give(0, 2).pile(real.last()).turn(3).say("You contest, but it was real", LogKind.CONTEST).copy(reveal = Reveal(1, "It was real", "You contested Kuma's 3 × 7 and draw 2", real, true)) } },
    "ichi" to scene(start.copy(hand = listOf(myHand[1], myHand[4]))) {
      step(2_000, What.Played(0, myHand[1], 1, false)) { lose(2).pile(myHand[1]).copy(phase = Phase.Ichi(0, listOf(0, 1, 2, 3))) }
      step(3_500, What.IchiCalled(0, 0), What.Drew(1, 2, true), What.Drew(2, 2, true), What.Drew(3, 2, true)) { give(1, 2).give(2, 2).give(3, 2).turn(1).say("You call ICHI!", LogKind.ICHI) } },
    "guessed" to scene(start.copy(phase = Phase.Ichi(2, listOf(0, 1, 2, 3)), players = start.players.map { if (it.id == 2) it.copy(handCount = 1) else it })) {
      step(2_500, What.IchiCalled(0, 2)) { copy(phase = Phase.Guess(2, 0, listOf(0))) }
      step(4_500, What.Guessed(2, 2, blue5), What.Drew(2, 2, true)) { give(2, 2).turn(3).copy(reveal = Reveal(1, "Nailed it", "The table guessed blue 5. Neko draws 2 and skips a turn", listOf(blue5), false)) } },
    "wrongguess" to scene(start.copy(phase = Phase.Guess(2, 0, listOf(0)), players = start.players.map { if (it.id == 2) it.copy(handCount = 1) else it })) {
      step(3_000, What.Guessed(2, 0), What.GoesAgain(2)) { turn(2).say("The table guessed red 1. Wrong! Neko takes another turn", LogKind.ICHI) } },
    "field" to scene(start.copy(effects = emptyList())) {
      step(2_500, What.FieldStarted("red_inferno", "Red Inferno")) { copy(effects = start.effects) }
      step(2_500, What.Played(0, myHand[0], 1, false), What.FieldTriggered("red_inferno"), What.Drew(1, 1, true)) { lose(1).pile(myHand[0]).give(1, 1).turn(1) }
      step(2_000, What.FieldFaded("red_inferno", "Red Inferno")) { copy(effects = emptyList()) } },
    "swap" to scene { step(3_000, What.Swapped(0, 2)) { copy(hand = List(5) { c(300 + it, CardColor.entries[it % 4], Rank.entries[it + 1]) }).give(2, 2).turn(1).say("You swap hands with Neko") } },
    "timeout" to scene { step(2_500, What.TimedOut(0), What.Drew(0, 1, false)) { give(0, 1).turn(1).say("You ran out of time", LogKind.INFO) } },
    "shuffle" to scene(start.copy(phase = Phase.Turn(2), deckCount = 0)) { step(2_500, What.Reshuffled, What.Drew(2, 1, false)) { copy(deckCount = 40).give(2, 1).copy(phase = Phase.Turn(2, true)) } },
    "busted" to scene { step(1_500, What.Played(0, myHand[2], 3, true)) { lose(1, 3, 5).copy(phase = Phase.Contest(0, myHand[2], 3, PlayType.SAME_DIGIT, "3 × 7", listOf(1, 2, 3))).say("You stack 3 cards: 3 × 7") }
      val lie = listOf(myHand[0], myHand[4], myHand[2])
      step(5_000, What.Revealed(2, 0, true, lie), What.TookBack(0, 3, 0), What.Drew(0, 3, true), What.TookTurn(2)) { copy(hand = hand + lie).give(0, 3).turn(2).say("Neko catches you bluffing", LogKind.CONTEST).copy(reveal = Reveal(1, "Caught bluffing", "Neko caught your 3 × 7. You draw 3", lie, false)) } },
    "queue" to scene(start.copy(phase = Phase.Turn(1))) { kumaStacks(real)
      step(5_000, What.Revealed(2, 1, false, real), What.Drew(2, 2, true), What.Settled(1, real.last(), 3), What.FieldTriggered("red_inferno"), What.Drew(0, 1, true), What.Skipped(2)) { give(2, 2).give(0, 1).pile(real.last()).turn(3).copy(reveal = Reveal(1, "It was real", "Neko contested Kuma's 3 × 7 and draws 2", real, true)) }
      step(2_500, What.Played(3, c(45, RED, Rank.N1), 1, false), What.FieldTriggered("red_inferno"), What.Drew(0, 1, true)) { give(3, -1).pile(c(45, RED, Rank.N1)).give(0, 1).turn(0) } },
    "rewards" to scene {
      step(1_500, What.Discarded(0)) { lose(5).turn(1) }
      step(1_500, What.Discarded(1)) { give(1, -1).turn(2) }
      step(1_500, What.Took(0)) { give(0, 1).turn(3) }
      step(1_500, What.Took(3)) { give(3, 1).turn(1) }
      step(2_500, What.Swapped(1, 3)) { give(1, 4).give(3, -4).turn(2) } },
    "crowd" to scene(start.copy(phase = Phase.Turn(6), hand = List(23) { c(400 + it, CardColor.entries.getOrNull(it % 5), if (it % 5 == 4) Rank.WILD else Rank.entries[it % 13]) },
      players = start.players + listOf(PlayerView(4, "Kitsune", true, 1), PlayerView(5, "Usagi", true, 4), PlayerView(6, "Tora", true, 9), PlayerView(7, "Hebi", true, 2)))) {
      step(1_500, What.Played(6, c(46, RED, Rank.DRAW2), 1, false), What.PoolGrew(2, 2)) { give(6, -1).pile(c(46, RED, Rank.DRAW2), 2).turn(7) }
      step(1_500, What.Played(7, c(47, RED, Rank.N7), 1, false), What.Drew(0, 4, true)) { give(7, -1).pile(c(47, RED, Rank.N7)).give(0, 4).turn(0) }
      step(2_500, What.Played(0, c(400, RED, Rank.N0), 5, true)) { lose(400, 401, 402, 403, 404).copy(phase = Phase.Contest(0, c(400, RED, Rank.N0), 5, PlayType.SAME_DIGIT, "5 × 0", (1..7).toList())) } },
    "out" to scene(start.copy(phase = Phase.Turn(1), players = start.players.map { if (it.id == 1) it.copy(handCount = 25) else it })) {
      step(3_000, What.Drew(1, 1, false), What.Out(1, false, 24), What.Inherited(1, 0, 2)) { copy(players = players.map { if (it.id == 1) it.copy(handCount = 0, out = true) else it }).give(0, 2).turn(2).say("Kuma is out with 26 cards", LogKind.PENALTY) } },
    "totem" to scene { step(3_000, What.Drew(0, 1, false), What.Saved(0, true, 5)) { copy(hand = hand.take(3)).turn(1).say("The Totem saves You, who keeps 3 cards", LogKind.FIELD) } },
    "watch" to scene(start.copy(phase = Phase.Turn(2), hand = start.hand.take(1))) {
      val hands = mapOf(0 to emptyList(), 1 to List(6) { c(500 + it, CardColor.entries[it % 4], Rank.entries[it + 2]) }, 2 to List(5) { c(510 + it, CardColor.entries[(it + 1) % 4], Rank.entries[it + 4]) }, 3 to List(8) { c(520 + it, CardColor.entries[(it + 2) % 4], Rank.entries[it + 1]) })
      fun GameView.done() = copy(players = players.map { if (it.id == 0) it.copy(place = 1) else it }, hands = hands)
      step(2_500, What.Finished(0, 1)) { copy(hand = emptyList()).done().say("You are done and come in 1st", LogKind.WIN) }
      step(4_000, What.Played(2, bluff.last(), 3, true)) { give(2, -3).copy(phase = Phase.Contest(2, bluff.last(), 3, PlayType.SAME_DIGIT, "3 × 7", listOf(1, 3)), stack = bluff).done().say("Neko stacks 3 cards: 3 × 7") } },
    "win" to scene(start.copy(hand = myHand.take(1))) { step(6_000, What.Played(0, myHand[0], 1, false), What.Won(0)) { lose(1).pile(myHand[0]).copy(phase = Phase.Over(0)) } },
    "lose" to scene(start.copy(phase = Phase.Turn(1))) { step(6_000, What.Played(1, c(45, RED, Rank.N1), 1, false), What.Won(1)) { give(1, -6).pile(c(45, RED, Rank.N1)).copy(phase = Phase.Over(1)) } },
  )
}

/** A quiet moment under each field effect. */
private val weathers: Map<String, () -> Scene> = Presets.all.associate { e -> "field:${e.id}" to { Scene(Scenes.all.getValue("play")().opening.copy(effects = listOf(ActiveEffect(e, 4)))).apply { step(60_000) { this } } } }

/** Loops one scene, or plays them all with "-e scene all". */
class LabActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    val name = intent.getStringExtra("scene") ?: "all"
    val scenes = if (name == "all") Scenes.all.values.toList() else listOf((Scenes.all + weathers).getValue(name))
    Motion.wanted = true
    // "--ez calm true" leaves out the moving backgrounds.
    if (intent.getBooleanExtra("calm", false)) Look.ambience = false
    setMovingContent {
      IchiTheme {
        var round by remember { mutableStateOf(0) }
        val scene = remember(round) { scenes[round % scenes.size]() }
        var view by remember(round) { mutableStateOf<GameView?>(null) }
        LaunchedEffect(round) {
          val s = scene.steps
          view = scene.opening
          delay(1_200)
          s.forEach { (ms, v) -> view = v; delay(ms) }
          round++
        }
        androidx.compose.runtime.key(round) {
          view?.let { GameScreen(SessionState(0, true, emptyList(), GameConfig(), it), emptyFlow(), {}, {}, {}, {}) }
        }
      }
    }
  }
}
