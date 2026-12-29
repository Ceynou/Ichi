package com.ichi.game.ui

import com.ichi.game.Sounds
import com.ichi.game.Sounds.Sound

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import com.ichi.core.GameView
import com.ichi.core.Phase
import com.ichi.core.What
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.atan

/** The part of the screen between the opponents and the log. */
internal data object Middle : Spot
/** The card that shows the result of a contest. */
internal data object Result : Spot

/** Field effects have their own ink, between the chips and the paper. */
private val FieldInk = Color(0xFF8E7CC3)
private val Gold = Color(0xFFF2B631)

/** Bursts, banners and vibration that answer what happens. Drawn above the cards; never takes touches. */
@Composable
internal fun EffectsLayer(stage: Stage, v: GameView, fx: Fx) {
  val view by rememberUpdatedState(v)
  val feel by rememberUpdatedState(rememberFeel())
  LaunchedEffect(stage, fx) {
    val answers = Answers(this, stage, fx, { view }, { feel })
    stage.cues.collect(answers::to)
  }
  LaunchedEffect(fx) { fx.run() }
  Canvas(Modifier.fillMaxSize()) { fx.draw(this) }
}

/** Moves the whole table when something hits hard. Only the picture moves: places on the [Stage] and touches stay put. */
internal fun Modifier.shaken(fx: Fx): Modifier = drawWithContent { translate(fx.dx, fx.dy) { this@drawWithContent.drawContent() } }.graphicsLayer {}

/** Decides what each happening looks and feels like. */
private class Answers(private val scope: CoroutineScope, private val stage: Stage, private val fx: Fx, private val view: () -> GameView, private val feel: () -> Feel) {
  private val v get() = view()
  private fun px(dp: Float) = fx.px(dp)
  private fun seat(p: Int) = stage.seat(p, v)
  private fun name(p: Int) = v.player(p).name
  private fun later(ms: Long, block: () -> Unit) { scope.launch { if (Stage.motionOn) delay(ms); block() } }

  /** What each happening sounds like. The card itself is heard as it lands. */
  private fun sound(what: What) {
    val you = v.you
    when (what) {
      is What.Played -> later(Stage.lead(what) - TOUCH) { Sounds.play(if (what.count > 1) Sound.STACK else Sound.CARD) }
      is What.Discarded -> later(250) { Sounds.play(Sound.CARD) }
      is What.Drew -> Sounds.play(if (what.penalty && what.player == you) Sound.PLUS else Sound.DRAW, if (what.player == you) 1f else .6f)
      is What.Took, is What.Inherited, is What.TookBack -> Sounds.play(Sound.DRAW, .7f)
      is What.PoolGrew -> Sounds.play(Sound.PLUS, 1f, (1.15f - what.total * .02f).coerceAtLeast(.7f))
      is What.Skipped -> Sounds.play(Sound.SKIP, if (what.player == you) 1f else .6f)
      is What.Reversed -> Sounds.play(Sound.REVERSE)
      is What.GoesAgain, is What.TookTurn -> Sounds.play(Sound.AGAIN, .8f)
      is What.Shielded -> Sounds.play(Sound.SHIELD)
      is What.TimedOut -> if (what.player == you) Sounds.play(Sound.NO)
      is What.IchiCalled -> Sounds.play(Sound.ICHI)
      is What.Revealed -> later(verdictAt(what.cards.size)) { Sounds.play(if (v.reveal?.good == false) Sound.BLUFF else Sound.TRUTH) }
      is What.Guessed -> later(if (what.card == null) 0 else verdictAt(1)) { Sounds.play(if (what.right > 0) Sound.BLUFF else Sound.TRUTH) }
      is What.FieldStarted -> Sounds.play(Sound.FIELD)
      is What.Swapped -> Sounds.play(Sound.SWAP)
      What.Reshuffled -> Sounds.play(Sound.SHUFFLE)
      is What.Out -> Sounds.play(Sound.OUT)
      is What.Saved -> Sounds.play(Sound.SHIELD, 1f, .8f)
      is What.Finished -> Sounds.play(if (what.player == you) Sound.WIN else Sound.TRUTH, if (what.player == you) 1f else .7f)
      is What.Won -> later(350) { Sounds.play(if (what.player == you) Sound.WIN else Sound.LOSE) }
      is What.Settled, is What.FieldTriggered, is What.FieldFaded -> {}
    }
  }

  fun to(what: What) {
    sound(what)
    when (what) {
      is What.Out -> {
        if (what.player == v.you) { banner(if (what.totem) "The Totem takes you" else "Too many cards", Vermilion, 28f); fx.shake(8f); feel().hit(scope) } else tag(what.player, "Out!", Vermilion)
        pulse(what.player, Vermilion)
      }
      is What.Saved -> {
        if (what.player == v.you) { banner(if (what.totem) "Saved by the Totem" else "Lost a turn", Gold, 26f); feel().hit(scope) } else tag(what.player, if (what.totem) "Totem!" else "Too many", Gold)
        pulse(what.player, Gold)
      }
      is What.Finished -> {
        if (what.player == v.you) { banner("You're ${ordinal(what.place)}!", Good, 34f); feel().done(); stage.bounds(Spot.Pile)?.let { fx.splash(it, Good, 24, 380f, 6f) } } else tag(what.player, ordinal(what.place), Good)
        pulse(what.player, Good)
      }
      is What.Inherited -> { if (what.player != v.you) tag(what.player, "+${what.count}", Gold); pulse(what.player, Gold) }
      is What.Played -> later(Stage.lead(what) - TOUCH) {
        if (fx.covered) return@later
        val at = stage.bounds(if (what.waits) Spot.Waiting else Spot.Pile) ?: return@later
        land(at, (what.top.color ?: v.table.activeColor).paint, if (what.top.rank.isAction || what.count > 1) 20 else 12)
      }
      is What.Settled -> later(Stage.lead(what) - TOUCH) { if (!fx.covered) stage.bounds(Spot.Pile)?.let { land(it, (what.top.color ?: v.table.activeColor).paint, 12) } }
      is What.PoolGrew -> grew(what.total)
      is What.Drew -> if (what.penalty) hit(what.player, what.count)
      is What.Skipped -> skipped(what.player)
      is What.Reversed -> reversed(what.direction)
      is What.GoesAgain -> {
        if (what.player == v.you) { banner("Go again!", Good, 26f); feel().done() } else tag(what.player, "Goes again", Good)
        pulse(what.player, Good)
      }
      is What.TookTurn -> {
        if (what.player == v.you) { banner("Your turn!", Good, 26f); feel().done() } else tag(what.player, "Takes the turn", Good)
        pulse(what.player, Good)
      }
      is What.Shielded -> {
        if (what.player == v.you) { banner("Blocked!", Good, 26f); feel().done() } else tag(what.player, "Blocked!", Good)
        pulse(what.player, Good)
      }
      is What.TimedOut -> if (what.player == v.you) { banner("Time's up", Gold, 26f); feel().no() } else tag(what.player, "Time's up", Gold)
      is What.IchiCalled -> ichi(what.by, what.target)
      is What.Guessed -> guessed(what.target, what.right)
      is What.FieldStarted -> fieldStarts(what)
      is What.FieldTriggered -> fieldHits(what)
      is What.FieldFaded -> fieldFades(what)
      is What.Swapped -> { pulse(what.a, Gold); pulse(what.b, Gold); if (v.you == what.a || v.you == what.b) feel().hit(scope) }
      is What.Won -> stage.bounds(Spot.Pile)?.let { if (what.player == v.you) { fx.splash(it, Vermilion, 26, 420f, 7f); fx.shake(4f) } }
      is What.Revealed, is What.TookBack, is What.Discarded, is What.Took, What.Reshuffled -> {}
    }
  }

  /** Room for the large marks: the middle of the table, and on a small screen also the log below it. */
  private fun table(): Rect? = stage.bounds(Middle)?.let { if (it.height < px(170f)) it.copy(bottom = it.bottom + px(LOG - 20)) else it }

  // ---- Cards ----

  private fun land(at: Rect, color: Color, drops: Int) {
    fx.splash(at, color, drops)
    if (Stage.motionOn) fx.add(Mark(null, 300f) { t, _ -> ring(color, at, ramp(t, 0f, 300f), px(13f), px(5f), at.width * .14f) })
  }

  /** The number on the pile hits harder the bigger it gets, then settles into its badge. */
  private fun grew(total: Int) {
    val pile = stage.bounds(Spot.Pile) ?: return
    val big = minOf(total, 16) / 16f
    val r = px(34 + 26 * big)
    val text = fx.word("+$total", 30 + 24 * big)
    val seen = !fx.covered
    if (seen) fx.add(Mark(Spot.Pile, 980f) { t, left ->
      val go = inOut(ramp(-left, -230f, 230f))
      val at = Offset(mix(pile.center.x, pile.right, go), mix(pile.center.y, pile.top, go))
      val s = mix(1.7f, 1f, out(ramp(t, 0f, 170f))) * mix(1f, .3f, go)
      splat(Vermilion, at, r * s, total)
      word(text, Ink, at, r * 1.5f, s)
    })
    later(90) { if (seen) fx.splash(pile, Vermilion, 8 + minOf(total, 16), 240f + 16 * minOf(total, 16)); fx.shake(1.5f + 6 * big) }
    // Whoever has to answer it now.
    val next = (v.phase as? Phase.Turn)?.player
    if (next != null) later(260) { pulse(next, Vermilion) }
    if (next == v.you) feel().hit(scope) else feel().tick()
  }

  private fun hit(player: Int, count: Int) {
    val you = player == v.you
    val seat = (if (you) seat(player) else tile(player)) ?: return
    val much = minOf(count, 10) / 10f
    val r = if (you) px((if (fx.covered) 32f else 42f) + 14 * much) else minOf(px(27 + 10 * much), seat.width * .46f)
    // In the corner of a tile, so the name can still be read.
    val start = if (you) lower(r, aside = true) else Offset(seat.right - r * .72f, seat.bottom - r * .6f)
    // Cards that need another row push the table up.
    val floor = stage.bounds(Middle)?.bottom ?: 0f
    val text = fx.word("+$count", if (you) 38 + 12 * much else 24 + 8 * much)
    fx.add(Mark(player, 1_150f) { t, left ->
      val at = if (you) start + Offset(0f, (stage.bounds(Middle)?.bottom ?: floor) - floor) else start
      val rise = out(ramp(-left, -330f, 330f))
      val s = mix(1.8f, 1f, out(ramp(t, 0f, 160f)))
      splat(Vermilion, at, r * s * (1 - ramp(rise, 0f, .5f)), count + player)
      word(text, lerp(Ink, Vermilion, ramp(rise, 0f, .35f)), at - Offset(0f, rise * px(if (you) 40f else 12f)), r * 1.55f, s, 1 - ramp(rise, .6f, .4f))
    })
    pulse(player, Vermilion)
    later(70) {
      fx.splash(Rect(start, r * .8f), Vermilion, 8 + minOf(count, 10) * if (you) 2 else 1, if (you) 380f else 220f, if (you) 6f else 4f)
      if (you) { fx.shake(4 + 6 * much); feel().hit(scope) }
    }
  }

  // ---- Whose turn it is ----

  private fun skipped(player: Int) {
    if (player == v.you) {
      banner("You're skipped", Paper, 36f)
      pulse(player, Paper)
      fx.shake(3f); feel().hit(scope)
      return
    }
    val seat = tile(player) ?: return
    val text = fx.word("Skipped", 17f)
    fx.add(Mark(player, 1_250f) { t, left ->
      val thick = minOf(px(32f), seat.height * .5f)
      brush(Paper, Offset(seat.left, seat.center.y + seat.height * .16f), Offset(seat.right, seat.center.y - seat.height * .16f), thick, out(ramp(t, 0f, 210f)), 1 - ramp(left, 0f, 240f), player)
      tilted(-.32f * seat.height / seat.width, seat.center) { word(text, Ink, seat.center, seat.width * .8f, alpha = ramp(t, 90f, 110f) * ramp(left, 60f, 120f)) }
    })
    later(160) { fx.splash(Rect(Offset(seat.right - px(6f), seat.top + seat.height * .3f), px(8f)), Paper, 7, 200f, 3f) }
  }

  /** One round of the table in the new direction, and then a nod from each player in the new order. */
  private fun reversed(direction: Int) {
    val m = table() ?: return
    val rx = minOf(m.width * .43f, px(168f)); val ry = minOf(m.height * .44f, rx * .82f)
    val box = Rect(m.center.x - rx, m.center.y - ry, m.center.x + rx, m.center.y + ry)
    if (!fx.covered) fx.add(Mark(Middle, 1_050f) { t, left -> enso(Paper, box, if (direction > 0) 105f else 75f, direction * 305f, px(15f), inOut(ramp(t, 0f, 560f)), 1 - ramp(left, 0f, 260f)) })
    val me = v.players.indexOfFirst { it.id == v.you }
    for (i in 1 until v.players.size) {
      val p = v.players[Math.floorMod(me + i * direction, v.players.size)].id
      later(80L + 480L * i / v.players.size) { pulse(p, Paper, once = true) }
    }
    feel().tick()
  }

  /** An outline around a player's place. */
  private fun pulse(player: Int, color: Color, once: Boolean = false) = ringOn(if (player == v.you) Spot.Hand else Spot.Seat(player), color, once)
  /** Stays around [spot] if that grows or moves meanwhile, like a hand that gets another row. */
  private fun ringOn(spot: Spot, color: Color, once: Boolean = false) = fx.add(Mark(null, if (once) 420f else 760f) { t, _ ->
    val r = stage.bounds(spot) ?: return@Mark
    ring(color, r, ramp(t, 0f, 420f), px(9f), px(5f), px(14f))
    if (!once) ring(color, r, ramp(t, 300f, 460f), px(9f), px(5f), px(14f))
  })

  // ---- Ichi ----

  /** One stroke across the table: the character itself. */
  private fun ichi(by: Int, target: Int) {
    val m = table() ?: return
    val you = v.you
    val who = when {
      by == target -> if (by == you) "You call it first" else "${name(by)} calls it first"
      target == you -> "${name(by)} beats you to it"
      by == you -> "You beat ${name(target)} to it"
      else -> "${name(by)} beats ${name(target)} to it"
    }
    val thick = minOf(m.height * .5f, px(104f))
    val shout = fx.word("ICHI!", thick / px(1f) * .74f)
    val line = fx.word(who, 20f)
    val y = m.center.y - thick * .16f
    val lean = m.width * .025f
    fx.add(Mark(Middle, 1_750f) { t, left ->
      val dry = 1 - ramp(left, 0f, 280f)
      brush(Vermilion, Offset(m.left + px(20f), y + lean), Offset(m.right - px(20f), y - lean), thick, out(ramp(t, 0f, 260f)), dry, 3)
      val fade = ramp(left, 80f, 160f)
      tilted(-2 * lean / m.width, m.center) {
        word(shout, Ink, Offset(m.center.x, y), m.width * .8f, mix(1.6f, 1f, out(ramp(t, 130f, 170f))), ramp(t, 130f, 90f) * fade)
        val under = Offset(m.center.x, y + thick * .5f + px(20f))
        val half = minOf(line.size.width / 2f + px(22f), m.width * .47f)
        brush(Paper, Offset(under.x - half, under.y), Offset(under.x + half, under.y), px(36f), out(ramp(t, 260f, 200f)), dry, 20)
        word(line, Ink, under, half * 1.75f, alpha = ramp(t, 340f, 120f) * fade)
      }
    })
    later(200) { fx.splash(Rect(m.left + px(40f), y - thick * .4f, m.right - px(40f), y + thick * .4f), Vermilion, 30, 420f, 7f); fx.shake(7f) }
    pulse(by, Vermilion)
    if (by == you) feel().done() else if (target == you) feel().hit(scope) else feel().tick()
  }

  private fun guessed(target: Int, right: Int) {
    // With something right the card itself is turned over; see RevealCard.
    if (right > 0) return
    if (target == v.you) banner("They guessed wrong", Good, 24f) else tag(target, "Safe!", Good)
    feel().tick()
  }

  // ---- Field effects ----

  /** Its name appears large and then moves into its chip. */
  private fun fieldStarts(what: What.FieldStarted) {
    val m = table() ?: return
    val chip = Spot.Field(what.effectId)
    val text = fx.word(what.name, 28f)
    val half = minOf(text.size.width / 2f + px(34f), m.width * .47f)
    val c = if (fx.covered) lower(px(30f)) else Offset(m.center.x, m.top + minOf(m.height * .3f, px(56f)))
    fx.add(Mark(Middle, 1_120f) { t, left ->
      val to = stage.bounds(chip)
      val go = if (to == null) 0f else inOut(ramp(t, 780f, 300f))
      val at = if (to == null) c else lerp(c, to.center, go)
      val s = mix(1f, .32f, go)
      withTransform({ translate(at.x, at.y); rotate(-3f * (1 - go), Offset.Zero); scale(s, s, Offset.Zero) }) {
        brush(lerp(FieldInk, InkHigh, go), Offset(-half, 0f), Offset(half, 0f), px(58f), out(ramp(t, 0f, 260f)), if (to == null) 1 - ramp(left, 0f, 220f) else 0f, 9)
        word(text, if (go > .5f) Paper else Ink, Offset.Zero, half * 1.7f, alpha = ramp(t, 110f, 130f) * ramp(left, 0f, 60f))
      }
    })
    later(1_080) { ringOn(chip, FieldInk); stage.bounds(chip)?.let { fx.splash(it, FieldInk, 10, 180f, 3f) } }
    feel().tick()
  }

  /** The chip answers, and a stroke runs from it to whoever is hit next. */
  private fun fieldHits(what: What.FieldTriggered) {
    val spot = Spot.Field(what.effectId)
    val chip = stage.bounds(spot) ?: return
    ringOn(spot, FieldInk)
    val next = v.happenings.dropWhile { it.what !== what }.getOrNull(1)?.what
    val victim = when (next) { is What.Drew -> next.player; is What.Skipped -> next.player; is What.GoesAgain -> next.player; else -> null } ?: return
    val to = if (victim == v.you) lower(px(30f)) else seat(victim)?.center ?: return
    val from = Offset(chip.center.x, chip.bottom)
    fx.add(Mark(null, 620f) { t, left -> brush(FieldInk, from, to, px(13f), inOut(ramp(t, 40f, 230f)), 1 - ramp(left, 0f, 240f), 14) })
  }

  private fun fieldFades(what: What.FieldFaded) {
    val chip = stage.bounds(Spot.Field(what.effectId)) ?: return
    val text = fx.word(what.name, 14f)
    fx.add(Mark(null, 1_000f) { t, left ->
      val y = chip.center.y + px(10f) * out(ramp(t, 250f, 700f))
      word(text, Muted, Offset(chip.center.x, y), alpha = ramp(left, 0f, 450f))
      brush(FieldInk, Offset(chip.center.x - text.size.width * .6f, y), Offset(chip.center.x + text.size.width * .6f, y), px(4f), out(ramp(t, 0f, 240f)), 1 - ramp(left, 0f, 400f), 2)
    })
  }

  // ---- Words ----

  /** The card with a result, while there is one. */
  private fun result(): Rect? = if (fx.covered) stage.bounds(Result)?.deflate(px(12f)) else null

  /** What a result leaves visible of an opponent's tile. */
  private fun tile(player: Int): Rect? = seat(player)?.let { s -> result()?.let { s.copy(bottom = it.top.coerceIn(minOf(s.top + px(36f), s.bottom), s.bottom)) } ?: s }

  /**
   * Where things that concern you are shown: just above the latest log line, clear of the panel and your hand. A result
   * pushes them down as far as there is room for something that reaches [half] to either side, and small things [aside].
   */
  private fun lower(half: Float, aside: Boolean = false): Offset {
    val m = stage.bounds(Middle) ?: return Offset.Zero
    val y = m.bottom - px(8f)
    val r = result() ?: return Offset(m.center.x, y)
    val free = r.bottom + half * .8f; val last = m.bottom + px(LOG) - half
    return Offset(if (aside && free > last) r.right - half * .8f else m.center.x, maxOf(y, minOf(free, last)))
  }

  private fun banner(text: String, color: Color, dp: Float) {
    val m = table() ?: return
    val at = lower(px(dp * 1.05f))
    val t0 = fx.word(text, dp)
    val half = minOf(t0.size.width / 2f + px(36f), m.width * .48f)
    val lean = half * .045f
    fx.queue(Mark(Spot.Hand, 1_500f) { t, left ->
      brush(color, Offset(at.x - half, at.y + lean), Offset(at.x + half, at.y - lean), px(dp * 2.1f), out(ramp(t, 0f, 240f)), 1 - ramp(left, 0f, 240f), 5)
      withTransform({ rotate(-2.6f, at) }) { word(t0, Ink, at, half * 1.66f, mix(1.25f, 1f, out(ramp(t, 90f, 160f))), ramp(t, 90f, 100f) * ramp(left, 60f, 130f)) }
    })
  }

  /** A short word across an opponent's tile. */
  private fun tag(player: Int, text: String, color: Color) {
    val seat = tile(player) ?: return
    val t0 = fx.word(text, 16f)
    fx.add(Mark(player, 1_250f) { t, left ->
      brush(color, Offset(seat.left + px(2f), seat.center.y + px(4f)), Offset(seat.right - px(2f), seat.center.y), minOf(px(32f), seat.height * .5f), out(ramp(t, 0f, 210f)), 1 - ramp(left, 0f, 220f), player + 6)
      word(t0, Ink, Offset(seat.center.x, seat.center.y + px(2f)), seat.width * .8f, alpha = ramp(t, 80f, 100f) * ramp(left, 60f, 120f))
    })
  }
}

/** Tilts [block] like a stroke that climbs by [slope]. */
private inline fun DrawScope.tilted(slope: Float, around: Offset, block: DrawScope.() -> Unit) = rotate(Math.toDegrees(atan(slope).toDouble()).toFloat(), around, block)

/** Ink flies a moment before a card has quite come to rest, because it lands softly. */
private const val TOUCH = 50L
/** The log and the timer, in dp: what lies between the table and the panel. */
private const val LOG = 82f
