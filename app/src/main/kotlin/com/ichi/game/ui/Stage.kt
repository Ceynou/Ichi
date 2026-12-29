package com.ichi.game.ui

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import com.ichi.core.GameView
import com.ichi.core.What
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** A place on the game screen that cards and effects travel between. */
sealed interface Spot {
  data object Deck : Spot
  data object Pile : Spot
  /** The stack waiting to be contested. */
  data object Waiting : Spot
  /** Your whole hand; also your "seat". */
  data object Hand : Spot
  data class HandCard(val id: Int) : Spot
  /** An opponent's tile. */
  data class Seat(val player: Int) : Spot
  /** The chip of an active field effect. */
  data class Field(val effectId: String) : Spot
  /** The little card on an opponent's tile. */
  data class TileCard(val player: Int) : Spot
  /** One card of the waiting stack, counted from the bottom. */
  data class WaitingCard(val index: Int) : Spot
  /** See [Stage.air]. */
  data object Air : Spot
}

/**
 * Connects what happens in the game to what moves on the screen. The view is always up to date at once; the stage only
 * paces the [cues] so that several happenings from one update play one after the other. Nothing on it may delay input.
 */
@Stable
class Stage(private val still: Boolean = false) {
  private var root: LayoutCoordinates? = null
  private val spots = HashMap<Spot, Rect>()
  private val early = HashMap<Spot, LayoutCoordinates>()
  private val _cues = MutableSharedFlow<What>(extraBufferCapacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)
  private val backlog = MutableStateFlow<List<Act>>(emptyList())
  private var view: GameView? = null
  private var seen = 0
  /** False if everything should just be in its place, as in a preview. */
  internal val moving get() = motionOn && !still
  internal val cards = CardMotion(this)
  /** A recording that is entered halfway, or wound back, shows the table without dealing it. */
  internal var replaying = false

  /** Happenings, each emitted at the moment its animation should start. */
  val cues: SharedFlow<What> = _cues
  /** The layer that cards fly in. Observed, because cards waiting to take off stay put when a lesson's text moves the table. */
  internal var air by mutableStateOf<Rect?>(null)
    private set
  /** True while cues are still being played out. */
  var busy by mutableStateOf(false)
    private set

  /** Last known bounds of [spot] in the stage's own coordinates. Kept after the thing itself is gone. */
  fun bounds(spot: Spot): Rect? = spots[spot]
  /** A player's place: their tile, or your hand. */
  fun seat(player: Int, v: GameView): Rect? = bounds(if (player == v.you) Spot.Hand else Spot.Seat(player))

  internal fun setRoot(c: LayoutCoordinates) {
    root = c
    early.forEach { (spot, at) -> place(spot, at) }
    early.clear()
  }
  internal fun place(spot: Spot, c: LayoutCoordinates) {
    // Whenever the screen appears, the table is placed before the root is.
    if (root?.isAttached != true) early[spot] = c
    val r = root?.takeIf { it.isAttached && c.isAttached } ?: return
    val at = Rect(r.localPositionOf(c, Offset.Zero), Size(c.size.width.toFloat(), c.size.height.toFloat()))
    if (spot == Spot.Air) air = at else spots[spot] = at
  }

  /** Queues what is new in [v]. The first view deals the cards; one after a long absence only sets the starting point. */
  fun update(v: GameView) {
    val old = view
    val before = seen
    view = v
    seen = v.happenings.lastOrNull()?.seq ?: 0
    // A lower number is a new game.
    if (old == null || seen < before) { cards.reset(); busy = false; backlog.value = if (replaying && v.happenings.isNotEmpty()) { cards.sync(v); emptyList() } else listOfNotNull(cards.deal(v)); return }
    val fresh = v.happenings.filter { it.seq > before }
    // Moves come one at a time, unless the app was in the background or the connection was gone.
    val missed = fresh.isNotEmpty() && fresh.first().seq > before + 1 || fresh.count { it.what is What.Played } > 1
    if (missed || backlog.value.sumOf { it.lead } + fresh.sumOf { lead(it.what) } > TOO_LATE) { cards.reset(); busy = false; backlog.value = emptyList(); cards.sync(v); return }
    if (fresh.isNotEmpty()) busy = true
    backlog.value += cards.plan(old, v, fresh.map { it.what })
  }

  /** Plays the queue. Runs for as long as the game screen is shown. */
  suspend fun run() = coroutineScope {
    while (true) {
      val act = backlog.first { it.isNotEmpty() }.first()
      backlog.value = backlog.value.drop(1)
      act.cue?.let { _cues.emit(it) }
      act.job = launch { cards.perform(act) }
      // Falling behind the real game is worse than a rushed animation.
      val rush = if (backlog.value.size > 6) .4f else 1f
      if (moving) delay((act.lead * rush).toLong())
      if (backlog.value.isEmpty()) busy = false
    }
  }

  companion object {
    /** Someone who was away wants to see the table as it is, not a replay. In ms; no single move takes that long. */
    private const val TOO_LATE = 7_000L

    val motionOn get() = Motion.on

    /** How long [what] has the stage before the next cue. Its own animation may run a little longer. */
    fun lead(what: What): Long = when (what) {
      // The next cue comes as the last card lands.
      is What.Played -> FLY + spread(what.count, STACK_GAP)
      is What.Settled -> SLIDE + spread(what.count, SLIDE_GAP)
      is What.Revealed -> verdictAt(what.cards.size) + 350
      is What.TookBack -> FLY + spread(what.count, STACK_GAP)
      is What.Drew -> 260 + spread(what.count, DRAW_GAP)
      is What.PoolGrew -> 300
      is What.Skipped, is What.Reversed, is What.GoesAgain, is What.TookTurn, is What.Shielded -> 420
      is What.IchiCalled -> 800
      is What.Guessed -> if (what.card == null) 700 else verdictAt(1) + 250
      is What.FieldStarted -> 700
      is What.FieldTriggered -> 280
      is What.FieldFaded -> 150
      is What.Swapped -> 650
      is What.Discarded, is What.Took -> 350
      is What.TimedOut -> 350
      What.Reshuffled -> 480
      is What.Out -> 900
      is What.Saved -> 800
      is What.Finished -> 700
      is What.Inherited -> 260 + spread(what.count, DRAW_GAP)
      is What.Won -> 0
    }
  }
}

fun Modifier.stageRoot(stage: Stage) = onGloballyPositioned { stage.setRoot(it) }
fun Modifier.spot(stage: Stage, spot: Spot) = onGloballyPositioned { stage.place(spot, it) }
