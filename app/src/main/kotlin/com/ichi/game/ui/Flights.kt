package com.ichi.game.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ichi.core.Card
import com.ichi.core.CardColor
import com.ichi.core.GameView
import com.ichi.core.Phase
import com.ichi.core.PlayerView
import com.ichi.core.Table
import com.ichi.core.What
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random

/** Travel times in milliseconds, and the gaps between cards that leave one after another. */
internal const val FLY = 380L
internal const val SLIDE = 280L
internal const val STACK_GAP = 55L
internal const val SLIDE_GAP = 35L
internal const val DRAW_GAP = 90L

/** Time between the first and the last of [n] cards leaving. Many cards leave in quicker succession. */
internal fun spread(n: Int, gap: Long) = if (n < 2) 0L else minOf(gap * (n - 1), 420L)

private val Glide = CubicBezierEasing(.3f, .1f, .3f, 1f)

/** One card on its way. Its target is looked up on every frame, so it lands right even if the table shifts meanwhile. */
@Stable
internal class Flight(
  /** Null if nobody at this phone may know it. */
  val card: Card?,
  val source: Spot,
  val target: Spot,
  val startsUp: Boolean,
  val endsUp: Boolean,
  /** The pile card it becomes. */
  val rest: PileCard? = null,
  val sourceAngle: Float = 0f,
  val millis: Long = FLY,
  /** How far it swings towards the middle of the table, as part of the distance. */
  val swing: Float = .16f,
  /** How much larger it gets halfway, as if lifted off the table. */
  val rise: Float = .14f,
) {
  var from: Rect? = null
  val t = Animatable(0f)
}

/** A card lying on the pile. It keeps the angle it landed at. */
@Stable
internal class PileCard(val card: Card?, seed: Int, landed: Boolean = true) {
  private val r = Random(seed * 7919 + 13)
  val angle = r.nextFloat() * 13f - 6.5f
  val dx = r.nextFloat() * .1f - .05f
  val dy = r.nextFloat() * .08f - .04f
  /** 0 to 1 for a card that turned up without having traveled. */
  val drop = Animatable(if (landed) 1f else 0f)
  /** From beside the pile to its place, for a card tucked under it. */
  val tuck = Animatable(1f)
  /** The color picked for a wild card, and how far it has spread. */
  var color by mutableStateOf<CardColor?>(null)
  val paint = Animatable(0f)
}

/** The stack beside the pile. Its first [landed] cards have arrived. */
internal data class Waiting(val top: Card, val count: Int, val landed: Int = count)

/**
 * The visible side of one happening. The view is already past it, so until its cards land an act owes the table a few
 * corrections ([seats], [deck], [arriving]). They end with the act, which is why counts can't drift from the truth.
 */
@Stable
internal class Act(val cue: What?, val lead: Long, val movesPile: Boolean = false, val movesStack: Boolean = false, val play: suspend Act.() -> Unit) {
  val seats = mutableStateMapOf<Int, Int>()
  var deck by mutableIntStateOf(0)
  /** Cards in your hand that are still on their way. */
  val arriving = mutableStateMapOf<Int, Unit>()
  /** Comes after cards that are still to be turned over, and would give away what they are. */
  var secret = false
  /** Cards that already left their place in the view, shown there until they take off. */
  val held = mutableListOf<Flight>()
  var job: Job? = null
  var started by mutableStateOf(false)
  /** False if a card needn't be flown to your hand, because it's there already. */
  fun brings(c: Card?) = c == null || c.id in arriving
}

/** You have something to decide, for which you need to see all your cards. */
private fun GameView.asksYou() = when (val p = phase) {
  is Phase.Turn -> p.player == you
  is Phase.Contest -> you in p.waitingFor
  is Phase.Ichi, is Phase.Over -> false
  is Phase.Guess -> you in p.waitingFor
  is Phase.Choice -> p.player == you
}

/** What the table shows while cards are under way: the pile, the waiting stack, the counts and the cards in the air. */
@Stable
internal class CardMotion(private val stage: Stage) {
  private val acts = mutableStateListOf<Act>()
  private var view: GameView? = null
  private var backs = 0
  val flights = mutableStateListOf<Flight>()
  /** Bottom to top, only the last few. */
  var pile by mutableStateOf(emptyList<PileCard>())
    private set
  /** The table that goes with the visible top card. */
  var table by mutableStateOf<Table?>(null)
    private set
  var waiting by mutableStateOf<Waiting?>(null)
    private set
  /** Size of a card on the table. */
  var cardWidth by mutableStateOf(90.dp)

  fun count(p: PlayerView) = (p.handCount + acts.sumOf { it.seats[p.id] ?: 0 }).coerceAtLeast(0)
  fun deckCount(v: GameView) = (v.deckCount + acts.sumOf { it.deck }).coerceAtLeast(0)
  /** The card has a place in your hand, but is still on its way there. */
  fun hides(cardId: Int) = acts.any { cardId in it.arriving }
  /** The card gets its place in your hand later, when what happened before it has been shown. */
  fun awaits(cardId: Int) = acts.any { !it.started && cardId in it.arriving && (it.secret || view?.asksYou() == false) }

  fun reset() {
    acts.toList().forEach { it.job?.cancel() }
    acts.clear(); flights.clear()
    pile = emptyList(); waiting = null
  }

  /** Brings what no running act is about to change in line with the view. */
  fun sync(v: GameView? = view) {
    view = v ?: return
    if (acts.none { it.movesPile }) {
      val top = v.table.pileTop
      if (pile.isEmpty() && v.turn > 4) pile = List(3) { back() }
      val at = pile.indexOfLast { it.card?.id == top.id }
      if (at < 0) lay(PileCard(top, top.id, landed = !stage.moving)) else if (at < pile.lastIndex) pile = pile.take(at + 1)
      pile.last().color = v.table.activeColor.takeIf { top.rank.isWild }
      table = v.table
    }
    if (acts.none { it.movesStack }) waiting = (v.phase as? Phase.Contest)?.let { Waiting(it.top, it.count) }
  }

  private fun lay(card: PileCard) { pile = (pile + card).takeLast(6) }
  private fun back() = PileCard(null, --backs)
  private fun resting(c: Card?) = if (c == null) back() else PileCard(c, c.id)

  // ---- Planning: what the view skipped over ----

  /** The acts that lead from [old] to [v]. Without [news] (in a lesson) it goes by what changed. */
  fun plan(old: GameView, v: GameView, news: List<What>): List<Act> {
    view = v
    val told = v.happenings.isNotEmpty()
    val moves = if (told) news else guess(old, v)
    if (!stage.moving) { sync(v); return news.map { Act(it, 0) {} } }
    val gone = old.hand.filter { c -> v.hand.none { it.id == c.id } }.toMutableList()
    val came = v.hand.filter { c -> old.hand.none { it.id == c.id } }.toMutableList()
    fun MutableList<Card>.next(n: Int): List<Card?> = List(n) { removeFirstOrNull() }
    var known: List<Card>? = null

    val planned = moves.mapIndexed { i, w ->
      // "Skipped" goes right over the count and its "+2", which should be read first.
      val lead = Stage.lead(w) + if (w is What.Drew && (moves.getOrNull(i + 1) as? What.Skipped)?.player == w.player) 450 else 0
      val cue = w.takeIf { told }
      fun act(pile: Boolean = false, stack: Boolean = false, play: suspend Act.() -> Unit = {}) = Act(cue, lead, pile, stack, play)
      when (w) {
        is What.Played -> {
          val mine = w.player == v.you
          if (mine) gone.removeAll { it.id == w.top.id }
          val from = if (mine) gone.next(w.count - 1) + w.top else List(w.count - 1) { null } + w.top
          val flights = from.mapIndexed { n, c -> leave(w.player, c, if (w.waits) Spot.WaitingCard(n) else Spot.Pile, up = n == w.count - 1, onPile = !w.waits) }
          act(pile = !w.waits, stack = w.waits) { played(w, flights) }.also { a -> if (mine) flights.forEach { hold(a, it) } }
        }
        is What.Settled -> { val cards = known ?: (List(w.count - 1) { null } + w.top); known = null; act(pile = true, stack = true) { settled(cards) } }
        is What.Revealed -> { known = w.cards; act() }
        is What.TookBack -> {
          known = null
          val cards = if (w.player == v.you) came.next(w.count) else List(w.count) { null }
          // Even if nothing stays: the draw stack it would have answered is gone, which mustn't show before the verdict.
          act(pile = true, stack = true) { tookBack(w, cards, v) }.also { it.expect(cards) }
        }
        is What.Drew -> { val cards = if (w.player == v.you) came.next(w.count) else List(w.count) { null }; act { draw(w.player, cards) }.also { it.expect(cards) } }
        is What.Took -> { val cards = if (w.player == v.you) came.next(1) else listOf(null); act { draw(w.player, cards) }.also { it.expect(cards) } }
        is What.Discarded -> {
          val f = leave(w.player, if (w.player == v.you) gone.removeFirstOrNull() else null, Spot.Pile, up = false, onPile = true)
          act { discarded(w.player, f) }.also { if (w.player == v.you) hold(it, f) }
        }
        is What.Swapped -> if (w.a == v.you || w.b == v.you) {
          val other = if (w.a == v.you) w.b else w.a
          val later = moves.drop(i + 1).sumOf { if (it is What.Drew && it.player == v.you) it.count else 0 }
          val mine = came.next((came.size - later).coerceAtLeast(0)).filterNotNull()
          val out = gone.map { Flight(it, Spot.HandCard(it.id), Spot.TileCard(other), startsUp = true, endsUp = false, millis = 460) }
          gone.clear()
          act { swappedWithMe(other, out, mine) }.also { a -> a.expect(mine); out.forEach { hold(a, it) } }
        } else act { swapped(w) }
        is What.Out -> act { thrown(w.player, w.cards, Spot.Pile) }
        is What.Saved -> act { thrown(w.player, w.lost, if (w.totem) Spot.Pile else Spot.Deck); deck = 0 }
        is What.Inherited -> { val cards = if (w.player == v.you) came.next(w.count) else List(w.count) { null }; act { handed(w, cards) }.also { it.expect(cards) } }
        What.Reshuffled -> act { reshuffled() }
        else -> act()
      }
    }

    // Walking back from the truth shows what everyone held before each move.
    val held = v.players.associate { it.id to it.handCount }.toMutableMap()
    var deck = v.deckCount
    for ((a, w) in planned.zip(moves).asReversed()) {
      fun owe(p: Int, n: Int) { a.seats[p] = n; held[p] = (held[p] ?: 0) + n }
      when (w) {
        is What.Played -> owe(w.player, w.count)
        is What.Discarded -> owe(w.player, 1)
        is What.TookBack -> owe(w.player, -w.count)
        is What.Drew -> { owe(w.player, -w.count); a.deck = w.count; deck += w.count }
        is What.Took -> { owe(w.player, -1); a.deck = 1; deck++ }
        is What.Swapped -> { val d = (held[w.b] ?: 0) - (held[w.a] ?: 0); owe(w.a, d); owe(w.b, -d) }
        is What.Out -> owe(w.player, w.cards)
        is What.Saved -> { owe(w.player, w.lost); if (!w.totem) { a.deck = -w.lost; deck -= w.lost } }
        is What.Inherited -> owe(w.player, -w.count)
        What.Reshuffled -> { a.deck = -deck; deck = 0 }
        else -> {}
      }
    }
    acts += planned
    val turning = moves.indexOfFirst { it is What.Revealed }
    if (turning >= 0) planned.drop(turning + 1).forEach { it.secret = true }
    if (v.asksYou()) {
      var wait = 0L
      acts.filter { !it.started }.forEach { if (wait > 400 && !it.secret) it.arriving.clear(); wait += it.lead }
    }
    sync(v)
    return planned
  }

  /** Lessons only show the outcome of a move. */
  private fun guess(old: GameView, v: GameView): List<What> = buildList {
    val stack = old.phase as? Phase.Contest
    val back = if (stack != null && v.phase !is Phase.Contest && v.table.pileTop.id != stack.top.id) stack else null
    val played = old.hand.count { c -> v.hand.none { it.id == c.id } }
    if (played > 0 && old.hand.any { it.id == v.table.pileTop.id }) add(What.Played(v.you, v.table.pileTop, played, false))
    if (back != null) add(What.TookBack(back.owner, back.count, 0))
    v.players.forEach { p ->
      val more = p.handCount - (old.players.firstOrNull { it.id == p.id }?.handCount ?: 0) - (if (p.id == back?.owner) back.count else 0) + (if (p.id == v.you) played else 0)
      if (more > 0) add(What.Drew(p.id, more, false))
    }
  }

  /** The opening hand. */
  fun deal(v: GameView): Act? {
    view = v
    if (!stage.moving) { sync(v); return null }
    val mine = sorted(v.hand)
    val others = v.players.filter { it.id != v.you && it.handCount > 0 }
    val a = Act(null, 400) {
      // Building the screen takes a few slow frames, which would swallow the first cards.
      repeat(3) { withFrameNanos {} }
      coroutineScope {
        launch { each(mine.size, 45) { i -> deck--; fly(Flight(mine[i], Spot.Deck, Spot.HandCard(mine[i].id), false, true, millis = 320)); arriving.remove(mine[i].id) } }
        // A few cards stand for each opponent's hand.
        val trips = if (others.size > 4) 1 else 2
        launch {
          each(others.size * trips, 45) { i ->
            val p = others[i % others.size]
            deck--
            fly(Flight(null, Spot.Deck, Spot.TileCard(p.id), false, false, millis = 300))
            seats[p.id] = if (i / others.size == trips - 1) 0 else -(p.handCount / 2)
          }
        }
      }
    }
    a.expect(mine)
    others.forEach { a.seats[it.id] = -it.handCount }
    a.deck = mine.size + others.size * if (others.size > 4) 1 else 2
    acts += a
    sync(v)
    return a
  }

  private fun Act.expect(cards: List<Card?>) = cards.forEach { if (it != null) arriving[it.id] = Unit }

  /** A card on its way from a player to the table. */
  private fun leave(player: Int, c: Card?, to: Spot, up: Boolean, onPile: Boolean): Flight {
    val mine = player == view?.you
    val rest = if (onPile) resting(c.takeIf { up }) else null
    return Flight(c, if (!mine) Spot.TileCard(player) else if (c != null) Spot.HandCard(c.id) else Spot.Hand, to, startsUp = mine && c != null, endsUp = up, rest)
  }

  // ---- Playing ----

  suspend fun perform(a: Act) {
    a.started = true
    try {
      if (stage.moving) {
        // The very first cards wait for the table to be laid out.
        repeat(20) { if (stage.bounds(Spot.Deck) == null) withFrameNanos {} }
        a.play(a)
      }
    } finally {
      flights.removeAll(a.held)
      acts.remove(a)
      sync()
    }
  }

  private fun hold(a: Act, f: Flight) { if (lift(f)) a.held += f }
  private fun lift(f: Flight): Boolean {
    f.from = stage.bounds(f.source) ?: return false
    flights += f
    return true
  }

  private suspend fun fly(f: Flight) {
    if (f.from == null && !lift(f)) return
    try { f.t.animateTo(1f, tween(f.millis.toInt(), easing = Glide)) } finally { flights.remove(f) }
  }

  private suspend fun each(n: Int, gap: Long, go: suspend (Int) -> Unit) = coroutineScope {
    val all = spread(n, gap)
    repeat(n) { i -> launch { if (i > 0) delay(all * i / (n - 1)); go(i) } }
  }

  private fun Act.pay(player: Int, n: Int) { seats[player] = (seats[player] ?: 0) + n }

  private suspend fun Act.played(w: What.Played, cards: List<Flight>) {
    if (w.waits) waiting = Waiting(w.top, w.count, 0)
    each(cards.size, STACK_GAP) { i ->
      pay(w.player, -1)
      fly(cards[i])
      if (w.waits) waiting = waiting?.copy(landed = i + 1) else lay(cards[i].rest!!)
    }
  }

  private suspend fun settled(cards: List<Card?>) {
    val flights = cards.mapIndexed { i, c -> Flight(c, Spot.WaitingCard(i), Spot.Pile, startsUp = i == cards.lastIndex, endsUp = c != null, resting(c), millis = SLIDE, swing = 0f) }
    if (waiting != null) flights.forEach { lift(it) }
    waiting = null
    each(cards.size, SLIDE_GAP) { i -> if (flights[i].from != null) fly(flights[i]); lay(flights[i].rest!!) }
  }

  private suspend fun Act.tookBack(w: What.TookBack, cards: List<Card?>, v: GameView) {
    val n = w.count + w.stayed
    val from = waiting
    // Staying cards go on the pile; the view only knows the last of them.
    val stay = List(w.stayed) { i -> val c = v.table.pileTop.takeIf { i == w.stayed - 1 }; Flight(c, Spot.WaitingCard(i), Spot.Pile, false, c != null, resting(c), millis = SLIDE, swing = 0f) }
    val back = cards.mapIndexed { i, c ->
      val source = if (from != null) Spot.WaitingCard(w.stayed + i) else Spot.Pile
      val top = from?.top?.takeIf { w.stayed + i == n - 1 && w.stayed == 0 }
      if (w.player == v.you) Flight(c, source, c?.let { Spot.HandCard(it.id) } ?: Spot.Hand, false, c != null)
      else Flight(top, source, Spot.TileCard(w.player), top != null, false)
    }
    (stay + back.filterIndexed { i, _ -> brings(cards[i]) }).forEach { lift(it) }
    waiting = null
    coroutineScope {
      launch { each(stay.size, SLIDE_GAP) { fly(stay[it]); lay(stay[it].rest!!) } }
      launch { each(back.size, STACK_GAP) { if (brings(cards[it])) fly(back[it]); pay(w.player, 1); cards[it]?.let { c -> arriving.remove(c.id) } } }
    }
  }

  private suspend fun Act.draw(player: Int, cards: List<Card?>) = each(cards.size, DRAW_GAP) { i ->
    val c = cards[i]
    deck--
    if (brings(c)) fly(Flight(c, Spot.Deck, if (player != view?.you) Spot.TileCard(player) else if (c != null) Spot.HandCard(c.id) else Spot.Hand, false, c != null))
    pay(player, 1)
    if (c != null) arriving.remove(c.id)
  }

  /** Many cards leave a player at once. A few stand for all of them. */
  private suspend fun Act.thrown(player: Int, count: Int, to: Spot) {
    val n = minOf(count, 7)
    val from = if (player == view?.you) Spot.Hand else Spot.TileCard(player)
    each(n, 45) { i -> pay(player, if (i == n - 1) -(seats[player] ?: 0) else -count / n); fly(Flight(null, from, to, false, false, swing = .3f)) }
  }

  private suspend fun Act.handed(w: What.Inherited, cards: List<Card?>) = each(cards.size, DRAW_GAP) { i ->
    val c = cards[i]
    val from = if (w.from == view?.you) Spot.Hand else Spot.TileCard(w.from)
    if (brings(c)) fly(Flight(c, from, if (w.player != view?.you) Spot.TileCard(w.player) else if (c != null) Spot.HandCard(c.id) else Spot.Hand, false, c != null))
    pay(w.player, 1)
    if (c != null) arriving.remove(c.id)
  }

  /** Flies to the side of the pile, then slips under it. */
  private suspend fun Act.discarded(player: Int, f: Flight) {
    pay(player, -1)
    f.rest!!.tuck.snapTo(0f)
    fly(f)
    pile = (listOf(f.rest) + pile).let { if (it.size > 6) it.take(1) + it.takeLast(5) else it }
    f.rest.tuck.animateTo(1f, tween(260, easing = Glide))
  }

  private suspend fun Act.swapped(w: What.Swapped) = coroutineScope {
    for ((from, to) in listOf(w.a to w.b, w.b to w.a)) launch {
      each(4, 40) { i ->
        // One bundle passes below the other.
        fly(Flight(null, Spot.TileCard(from), Spot.TileCard(to), false, false, millis = 460, swing = if (from == w.a) .55f else .15f, rise = 1.3f))
        if (i == 0) seats[to] = 0
      }
    }
  }

  private suspend fun Act.swappedWithMe(other: Int, out: List<Flight>, mine: List<Card>) = coroutineScope {
    launch { each(out.size, 40) { fly(out[it]); seats[other] = 0 } }
    launch { each(mine.size, 40) { i -> if (brings(mine[i])) fly(Flight(mine[i], Spot.TileCard(other), Spot.HandCard(mine[i].id), false, true, millis = 460)); arriving.remove(mine[i].id) } }
  }

  private suspend fun Act.reshuffled() {
    val under = pile.dropLast(1).let { u -> List((4 - u.size).coerceAtLeast(0)) { back() } + u }
    val sweep = under.asReversed().map { Flight(it.card, Spot.Pile, Spot.Deck, it.card != null, false, sourceAngle = it.angle, millis = 340, swing = .3f) }
    pile = pile.takeLast(1)
    sweep.forEach { lift(it) }
    // The top card stays and has to cover the ones that slip out from under it.
    val top = pile.lastOrNull()?.let { Flight(it.card, Spot.Pile, Spot.Pile, true, true, it) }
    top?.t?.snapTo(1f)
    if (top != null) hold(this, top)
    val all = deck
    each(sweep.size, 45) { i -> fly(sweep[i]); deck = maxOf(deck, all - all * (i + 1) / sweep.size) }
  }
}

internal fun sorted(hand: List<Card>) = hand.sortedWith(compareBy({ it.color?.ordinal ?: 9 }, { it.rank.ordinal }))

/** Cards travelling across the screen, drawn above everything on the table. */
@Composable
internal fun FlightLayer(stage: Stage) = Box(Modifier.fillMaxSize().clearAndSetSemantics {}.spot(stage, Spot.Air)) {
  stage.cards.flights.forEach { key(it) { FlyingCard(stage, it, stage.cards.cardWidth) } }
}

@Composable
private fun FlyingCard(stage: Stage, f: Flight, width: Dp) = Box(Modifier.size(width, width * 1.45f).graphicsLayer {
  val from = f.from ?: return@graphicsLayer
  val air = stage.air ?: return@graphicsLayer
  val t = f.t.value
  val seen = stage.bounds(f.target)
  val to = seen ?: from
  // The hand as a whole is a place, but not a card's size.
  fun widthOf(spot: Spot, r: Rect) = if (spot == Spot.Hand) size.width * .7f else r.width
  val w1 = widthOf(f.target, to)
  val x0 = from.center.x
  val y0 = from.center.y
  val dx = to.center.x + (f.rest?.dx ?: 0f) * w1 - x0 + if (f.rest != null && f.rest.tuck.value < 1f) w1 * TUCK else 0f
  val dy = to.center.y + (f.rest?.dy ?: 0f) * w1 - y0
  val high = sin(PI.toFloat() * t)
  // Towards the middle, so that no card leaves the screen on its way.
  val sideways = if (x0 + dx / 2 < air.center.x) f.swing else -f.swing
  val upright = if (y0 + dy / 2 < air.top) f.swing else -f.swing
  translationX = x0 + dx * t + high * sideways * abs(dy) - air.left - size.width / 2
  translationY = y0 + dy * t + high * upright * abs(dx) - air.top - size.height / 2
  val scale = (widthOf(f.source, from) * (1 - t) + w1 * t) / size.width * (1f + f.rise * high)
  scaleX = scale; scaleY = scale
  rotationZ = f.sourceAngle * (1 - t) + (f.rest?.angle ?: 0f) * t - high * 60f * sideways
  if (seen == null && t > .2f) alpha = 0f
}) {
  /** 0 is face down, 1 is face up. */
  fun up(): Float {
    val a = if (f.startsUp) 1f else 0f
    val b = if (f.endsUp) 1f else 0f
    val t = ((f.t.value - .15f) / .6f).coerceIn(0f, 1f)
    return a + (b - a) * t * t * (3 - 2 * t)
  }
  fun GraphicsLayerScope.turn() { val u = up(); rotationY = if (u > .5f) -180f * (1 - u) else 180f * u; cameraDistance = 14f }
  // A cut-paper shadow that falls further away the higher the card is.
  Box(Modifier.matchParentSize().graphicsLayer { turn(); val high = sin(PI.toFloat() * f.t.value); translationX = 7.dp.toPx() * high; translationY = 12.dp.toPx() * high; alpha = .35f * high }
    .drawBehind { drawRoundRect(Color.Black, cornerRadius = CornerRadius(size.width * .14f)) })
  Box(Modifier.graphicsLayer { turn() }) {
    if (!f.startsUp || !f.endsUp) CardBack(width, Modifier.graphicsLayer { alpha = if (up() > .5f) 0f else 1f })
    if (f.card != null && (f.startsUp || f.endsUp)) CardFace(f.card, width, Modifier.graphicsLayer { alpha = if (up() > .5f) 1f else 0f }, f.rest?.color)
  }
}

/** Where a tucked card starts, in card widths from the pile. */
internal const val TUCK = .8f
