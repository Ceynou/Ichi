package com.ichi.game.ui

import com.ichi.game.Sounds
import com.ichi.game.Sounds.Sound
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.ichi.core.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow

/** Turns the game screen into a player for a recording, with its own controls where the actions would be. */
class Replaying(val panel: @Composable () -> Unit, val onExit: () -> Unit, /** Goes up whenever the recording is entered at another place. */ val jumps: Int)

/** Turns the game screen into a lesson: instructions replace the top bar, and [order] marks the cards to tap. */
class Coach(
  val step: Int,
  val steps: Int,
  val title: String,
  val text: String,
  /** Said after a move that isn't the one asked for. */
  val nudge: String?,
  val order: List<Int>,
  /** The task is solved; only [onNext] is left to do. */
  val done: Boolean,
  val onNext: () -> Unit,
  val onExit: () -> Unit,
  val onEffectRead: () -> Unit,
  /** How many wrong moves so far. */
  val misses: Int = 0,
)

@Composable
fun GameScreen(state: SessionState, problems: Flow<String>, act: (Action) -> Unit, onLeave: () -> Unit, onAgain: () -> Unit, onLobby: () -> Unit, coach: Coach? = null, replay: Replaying? = null, onReplay: (() -> Unit)? = null) =
  CompositionLocalProvider(LocalPalette provides (state.view?.table?.colors ?: LocalPalette.current)) { Game(state, problems, act, onLeave, onAgain, onLobby, coach, replay, onReplay) }

@Composable
private fun Game(state: SessionState, problems: Flow<String>, act: (Action) -> Unit, onLeave: () -> Unit, onAgain: () -> Unit, onLobby: () -> Unit, coach: Coach?, replay: Replaying?, onReplay: (() -> Unit)?) {
  val v = state.view ?: return
  val rules = remember(state.config) { Rules(state.config) }
  val still = LocalInspectionMode.current
  val stage = remember { Stage(still).also { it.replaying = replay != null } }
  val fx = rememberFx()
  // Before composition of the children, so they already know whether new cues are on their way.
  remember(v) { v.also(stage::update) }
  LaunchedEffect(stage) { stage.run() }
  /** Card IDs in tap order; the last one is the visible card. */
  val picked = remember { mutableStateListOf<Int>() }
  LaunchedEffect(v.hand) { picked.retainAll(v.hand.map { it.id }.toSet()) }
  var leaving by remember { mutableStateOf(false) }
  var history by remember { mutableStateOf(false) }
  var field by remember { mutableStateOf<ActiveEffect?>(null) }
  var problem by remember { mutableStateOf<String?>(null) }
  /** Counts them, because the same one can come twice in a row. */
  var refusals by remember { mutableIntStateOf(0) }
  val feel = rememberFeel()
  var settings by remember { mutableStateOf(false) }
  val zoom = remember { HandZoom() }
  /** Whose hand a spectator picked. Until then it is that of whoever's turn it is. */
  var watched by remember { mutableStateOf<Int?>(null) }
  val open = v.hands.isNotEmpty() && (replay != null || v.watching)
  val seen = if (!open) v.you else watched ?: if (replay != null) v.you else (listOfNotNull(actor(v.phase)) + v.players.map { it.id }).firstOrNull { v.player(it).playing } ?: v.you
  LaunchedEffect(problems) { problems.collect { problem = it; refusals++ } }
  LaunchedEffect(refusals) { if (refusals > 0) { feel.no(); Sounds.play(Sound.NO); delay(2_500); problem = null } }
  BackHandler { if (coach != null) coach.onExit() else if (replay != null) replay.onExit() else leaving = true }
  var help by remember { mutableStateOf(false) }
  /** Cards that just arrived in the hand. */
  var fresh by remember { mutableStateOf(emptySet<Int>()) }
  var known by remember { mutableStateOf<Set<Int>?>(null) }
  val ended = v.phase is Phase.Over
  LaunchedEffect(v.hand, ended) {
    // The next game uses the same ids for other cards.
    if (ended) { known = null; fresh = emptySet(); return@LaunchedEffect }
    val now = v.hand.map { it.id }.toSet()
    // After a swap the whole hand is new, and marking every card says nothing.
    val added = known?.let { old -> (now - old).takeIf { it.size < now.size } }.orEmpty()
    known = now
    if (added.isNotEmpty()) fresh = added
  }
  LaunchedEffect(fresh) { if (fresh.isNotEmpty()) { delay(6_000); fresh = emptySet() } }

  val myMove = replay == null && when (val p = v.phase) {
    is Phase.Turn -> p.player == v.you
    is Phase.Contest -> v.you in p.waitingFor
    is Phase.Ichi -> v.you in p.waitingFor
    is Phase.Guess -> v.you in p.waitingFor
    is Phase.Choice -> p.player == v.you
    is Phase.Over -> false
  }
  // Reading the guide must not cost anyone their turn.
  LaunchedEffect(v.phaseId) { if (myMove) { help = false; if (coach == null) { feel.call(); if (v.phase is Phase.Turn) Sounds.play(Sound.TURN) } } }
  fun send(a: Action) {
    if (a is Action.Play || a == Action.Contest || a == Action.CallIchi || a is Action.Guess) feel.done() else feel.tick()
    act(a)
  }
  val clock = rememberClock(v)
  val urgent by remember { derivedStateOf { clock.ticking && clock.left < .3f } }
  LaunchedEffect(urgent) { if (urgent && myMove) { feel.tick(); repeat(3) { Sounds.play(Sound.TICK); delay(500) } } }
  // Only the picture is swapped: the stage and the clock go on behind the guide.
  Changing(help, { _, open -> Slide(if (open) 1 else -1) }, Modifier.fillMaxSize()) { reading ->
    if (reading) {
      GuideScreen(state.config, onBack = { help = false })
      return@Changing
    }

    val over = (v.phase as? Phase.Over).takeIf { replay == null }
    var concluded by remember(over != null) { mutableStateOf(false) }
    Page(over = {
      Box(Modifier.fillMaxSize().stageRoot(stage)) {
        if (over != null) GameOver(v, over, stage, fx, state.isHost, { concluded = true }, onAgain, onLobby, onLeave, onReplay)
        EffectsLayer(stage, v, fx)
      }
      // With the game over, only its result is left to read.
    }, under = { Ambience(v.effects) }, modifier = Modifier.shaken(fx).then(if (concluded) Modifier.clearAndSetSemantics {} else Modifier)) {
      if (coach != null) CoachPanel(coach)
      if (coach == null || v.effects.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (replay != null) TextButton(replay.onExit) { Text("Close", color = Paper) }
        else if (coach == null) Box {
          var menu by remember { mutableStateOf(false) }
          TextButton({ menu = true }) { Text("Menu", color = Paper) }
          DropdownMenu(menu, { menu = false }) {
            DropdownMenuItem({ Text("What happened") }, { menu = false; history = true })
            DropdownMenuItem({ Text("Settings") }, { menu = false; settings = true })
            DropdownMenuItem({ Text("Leave game") }, { menu = false; leaving = true })
          }
        }
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)) {
          v.effects.forEach { a ->
            Surface({ field = a }, Modifier.spot(stage, Spot.Field(a.effect.id)), shape = RoundedCornerShape(12.dp), color = InkHigh, contentColor = Paper) {
              Text(a.effect.name + (a.turnsLeft?.let { " · $it" } ?: ""), Modifier.padding(horizontal = 10.dp, vertical = 8.dp), style = MaterialTheme.typography.labelMedium)
            }
          }
        }
        if (coach == null) {
          TextButton({ help = true }) { Text("Help", color = Paper) }
        }
      }
      val screen = LocalConfiguration.current
      // The guess form needs the room on a small screen.
      val cramped = v.phase is Phase.Guess && myMove && screen.screenHeightDp < 640
      // Large text needs as much room as a small screen lacks.
      val short = screen.screenHeightDp / screen.fontScale < 640
      if (!cramped) Opponents(v, stage, names = Look.names || coach != null, seen.takeIf { open }, if (open) ({ watched = if (watched == it) null else it }) else null)
      // Above the panel and the hand, because cards fly from there and a result may need more height than a small table has.
      Box(Modifier.weight(1f).fillMaxWidth().zIndex(1f).spot(stage, Middle), contentAlignment = Alignment.Center) {
        val turn = v.phase as? Phase.Turn
        val canDraw = replay == null && turn != null && turn.player == v.you && coach?.done != true && (!turn.hasDrawn || v.table.pendingDraw > 0)
        TableCenter(v, stage, if (canDraw) ({ picked.clear(); send(Action.Draw) }) else null)
        FlightLayer(stage)
        key(replay?.jumps) { RevealCard(v.reveal, stage, fx, hide = v.phase is Phase.Contest && myMove, over = v.phase is Phase.Over, stay = coach != null) }
      }
      if (coach == null) LogLines(v.log, v.players, v.reveal, problem, refusals, short, covered = short && v.phase is Phase.Contest && myMove)
      Spacer(Modifier.height(6.dp))
      if (coach == null && replay == null) TimerBar(clock)
      val lit by animateColorAsState(if (myMove) InkRaised else Ink, tween(280), label = "panel")
      Surface(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), shape = RoundedCornerShape(20.dp), color = lit, contentColor = Paper) {
        Box(Modifier.summons(myMove && coach?.done != true, topic(v))) {
          if (replay != null) replay.panel()
          else if (v.watching && v.phase !is Phase.Over) Watching(v, seen, state.isHost && v.players.none { it.playing && !it.isBot }, onAgain, onLeave)
          else ActionPanel(v, rules, picked, clock, if (coach?.done == true) (if (coach.step == coach.steps) "Finish" else "Next") else null, { coach?.onNext() }, ::send)
        }
      }
      val idle = myMove && (v.phase as? Phase.Turn)?.player == v.you && picked.isEmpty() && coach?.done != true
      val next = coach?.takeIf { !it.done }?.order?.firstOrNull { it !in picked }
      // On your turn, cards that can't be played alone step back until you start picking.
      if (open) Text(if (seen == v.you) "Your hand" else "${v.player(seen).name}'s hand", Modifier.padding(horizontal = 20.dp), color = banner(seen).bright, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
      if (!cramped) HandArea(v, stage, if (open) v.hands[seen].orEmpty() else v.hand, picked, faded = if (idle) v.hand.filterNot { rules.connects(it, v.table) }.map { it.id }.toSet() - setOfNotNull(next) else emptySet(), if (open) emptySet() else fresh, next, zoom, if (open) null else ({ card ->
        val ph = v.phase
        if (coach?.done == true) {}
        else if (ph is Phase.Choice && ph.player == v.you && ph.kind == ChoiceKind.DISCARD) send(Action.Choose(card = card.id))
        else { feel.tick(); if (!picked.remove(card.id)) picked += card.id }
      }))
    }
  }

  if (state.link != Link.ONLINE && replay == null) AlertDialog({}, confirmButton = { TextButton(onLeave) { Text("Leave") } },
    title = { Text("Reconnecting") }, text = { Text("A bot plays for you until you're back.") })
  if (leaving) AlertDialog({ leaving = false }, title = { Text("Leave the game?") },
    text = { Text(if (state.isHost) "You're the host, so this ends the game for everyone." else "A bot takes your seat.") },
    confirmButton = { TextButton(onLeave) { Text("Leave") } }, dismissButton = { TextButton({ leaving = false }) { Text("Stay") } })
  if (settings) SettingsDialog { settings = false }
  fun closeField() { field = null; coach?.onEffectRead() }
  field?.let { AlertDialog(::closeField, title = { Text(it.effect.name) }, text = { Text(it.effect.description.ifEmpty { describeEffect(it.effect) } + when (it.turnsLeft) { null -> ""; 1 -> "\n\n1 turn left."; else -> "\n\n${it.turnsLeft} turns left." }) },
    confirmButton = { TextButton(::closeField) { Text("OK") } }) }
  if (history) AlertDialog({ history = false }, title = { Text("What happened") }, confirmButton = { TextButton({ history = false }) { Text("Close") } }, text = {
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
      v.log.asReversed().forEach { Text(it.text, color = if (it.kind == LogKind.INFO) Muted else Paper) }
    }
  })
}

@Composable
private fun CoachPanel(c: Coach) = Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, bottom = 12.dp).neverShorter().semantics { liveRegion = LiveRegionMode.Polite }) {
  val feel = rememberFeel()
  val check = remember { Animatable(if (c.done) 1f else 0f) }
  LaunchedEffect(c.done) { if (c.done && check.value < 1f) { feel.done(); check.animateTo(1f, tween(420, 60, LinearEasing)) } }
  LaunchedEffect(c.misses) { if (c.misses > 0) feel.no() }
  Row(verticalAlignment = Alignment.CenterVertically) {
    Text("Step ${c.step} of ${c.steps}", color = Muted, style = MaterialTheme.typography.labelLarge)
    StepStrokes(c.step, c.steps, Modifier.weight(1f).padding(start = 14.dp, end = 4.dp)) { check.value }
    TextButton(c.onExit) { Text("Exit") }
  }
  Row(verticalAlignment = Alignment.CenterVertically) {
    Changing(c.title, { _, _ -> Roll() }, align = Alignment.CenterStart) { Text(it, fontSize = 22.sp, fontWeight = FontWeight.Black, color = if (c.done) Good else Paper) }
    if (c.done) Canvas(Modifier.padding(start = 10.dp).size(22.dp)) { inkCheck(Good, check.value) }
  }
  Changing(c.text, { _, _ -> Fade }, Modifier.padding(top = 4.dp, end = 12.dp), Alignment.TopStart) { Text(it, style = MaterialTheme.typography.bodyLarge) }
  if (!c.done) Unfolding(c.nudge != null, Modifier.refuses(c.misses)) {
    Text(c.nudge.orEmpty(), Modifier.padding(top = 4.dp, end = 12.dp), color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
  }
}

/** The player everyone is waiting on, if it is one person. */
internal fun actor(p: Phase) = when (p) {
  is Phase.Turn -> p.player
  is Phase.Contest -> p.owner
  is Phase.Ichi -> p.player
  is Phase.Guess -> p.target
  is Phase.Choice -> p.player
  is Phase.Over -> p.winner
}
