package com.ichi.game.ui

import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ichi.core.Phase
import com.ichi.core.Recording
import com.ichi.core.SessionState
import com.ichi.game.Replays
import com.ichi.game.SavedGame
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.emptyFlow

@Composable
fun ReplaysScreen(games: List<SavedGame>, onBack: () -> Unit, onOpen: (Long) -> Unit, onDelete: (Long) -> Unit) = Page {
  BackHandler(onBack = onBack)
  var deleting by remember { mutableStateOf<SavedGame?>(null) }
  Header("Replays", onBack)
  if (games.isEmpty()) Box(Modifier.fillMaxSize().padding(32.dp), Alignment.Center) { Text("Every game you play is kept here, so you can watch it again with all hands open.", color = Muted, textAlign = TextAlign.Center) }
  else LazyColumn(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
    items(games, { it.startedAt }) { g ->
      Surface({ onOpen(g.startedAt) }, Modifier.animateItem().fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = InkRaised, contentColor = Paper) {
        Row(Modifier.padding(start = 16.dp, top = 10.dp, bottom = 10.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
          Column(Modifier.weight(1f)) {
            Text(if (g.winner == null) "Left early" else if (g.place == 1) "You won" else "${g.winner} won", fontWeight = FontWeight.Bold)
            Text(g.names.joinToString(), color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
            Text("${DateUtils.getRelativeTimeSpanString(g.startedAt)} · ${g.turns} turns" + if (g.place != null && g.place > 1) " · you came in ${ordinal(g.place)}" else "", color = Muted, style = MaterialTheme.typography.bodyMedium)
          }
          TextButton({ deleting = g }) { Text("Delete") }
        }
      }
    }
    item { Text("The last ${Replays.MOST} games are kept.", Modifier.fillMaxWidth().padding(8.dp), color = Muted, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodySmall) }
  }
  deleting?.let { g -> AlertDialog({ deleting = null }, title = { Text("Delete this game?") }, confirmButton = { TextButton({ deleting = null; onDelete(g.startedAt) }) { Text("Delete") } }, dismissButton = { TextButton({ deleting = null }) { Text("Keep") } }) }
}

/** How long frame [i] stays: long enough to see what moved, and no longer than people really took. */
private fun Recording.pause(i: Int): Long {
  val f = frames[i]
  val moving = f.view.happenings.sumOf { Stage.lead(it.what) }
  if (f.view.happenings.isEmpty() && f.view.log.isEmpty()) return 90
  return maxOf(moving + 450, minOf(frames[i + 1].atMs - f.atMs, 1_500))
}

@Composable
fun ReplayScreen(r: Recording, onExit: () -> Unit) {
  var at by remember { mutableIntStateOf(0) }
  var playing by remember { mutableStateOf(true) }
  var speed by remember { mutableIntStateOf(1) }
  var jumps by remember { mutableIntStateOf(0) }
  val last = r.frames.lastIndex
  val view = remember(at) { r.view(at) }
  LaunchedEffect(at, playing, speed) {
    if (!playing) return@LaunchedEffect
    if (at >= last) { playing = false; return@LaunchedEffect }
    delay(r.pause(at) / speed)
    at++
  }
  fun jump(to: Int) { val i = to.coerceIn(0, last); if (i != at) { at = i; jumps++ } }
  GameScreen(SessionState(r.seat, false, emptyList(), r.config, view), remember { emptyFlow() }, {}, onExit, {}, {}, replay = Replaying({
    Column(Modifier.fillMaxWidth().heightIn(min = PANEL).padding(horizontal = 12.dp, vertical = 6.dp), Arrangement.Center, Alignment.CenterHorizontally) {
      val over = view.phase as? Phase.Over
      Text(when { over != null -> "${view.player(over.winner).name} wins"; at == last -> "The game was left here"; else -> "Turn ${view.turn} of ${r.turns}" }, fontWeight = FontWeight.Bold)
      Slider(at.toFloat(), { jump(it.roundToInt()) }, Modifier.semantics { contentDescription = "Position in the game" }, valueRange = 0f..maxOf(1, last).toFloat())
      Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        TextButton({ jump(r.frames.indexOfFirst { it.view.turn >= view.turn - if (r.frames.getOrNull(at - 1)?.view?.turn == view.turn) 0 else 1 }.coerceAtLeast(0)) }) { Text("Back") }
        FilledTonalButton({ if (at >= last) jump(0); playing = !playing }) { Text(if (playing) "Pause" else if (at >= last) "Watch again" else "Play") }
        TextButton({ jump(r.frames.indexOfFirst { it.view.turn > view.turn }.let { if (it < 0) last else it }) }) { Text("Next") }
        TextButton({ speed = if (speed == 4) 1 else speed * 2 }, Modifier.semantics { contentDescription = "Speed $speed times" }) { Text("$speed×") }
      }
    }
  }, onExit, jumps))
}
