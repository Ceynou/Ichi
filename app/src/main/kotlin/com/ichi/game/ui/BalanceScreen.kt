package com.ichi.game.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ichi.core.Findings
import com.ichi.core.GameConfig
import com.ichi.core.Simulation
import com.ichi.core.Tuning
import com.ichi.core.changesTo
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible

private const val GAMES = 400

/** What the last check said, and about which rules. */
class Checked(val config: GameConfig, val findings: Findings, val before: Int?)

/** Lets bots of different habits play many games with the rules. */
@Composable
internal fun BalanceScreen(config: GameConfig, last: Checked?, onChecked: (Checked) -> Unit, onBack: () -> Unit) = Page {
  BackHandler(onBack = onBack)
  var players by remember { mutableIntStateOf(last?.findings?.players ?: 4) }
  var progress by remember { mutableFloatStateOf(0f) }
  var job by remember { mutableStateOf<Job?>(null) }
  val scope = rememberCoroutineScope()
  Header("Balance check", onBack)
  Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
    Section("Let the bots try your rules") {
      Text("They play $GAMES games, each bot in its own way. If one way wins far more than the others, the rules favor it.", color = Muted, style = MaterialTheme.typography.bodyMedium)
      Stepper("Players", players, 2..8, job == null) { players = it }
      if (job != null) {
        LinearProgressIndicator({ progress }, Modifier.fillMaxWidth().padding(vertical = 14.dp).semantics { contentDescription = "Playing" })
        TextButton({ job?.cancel(); job = null }, Modifier.align(Alignment.CenterHorizontally)) { Text("Stop") }
      } else BigButton(if (last == null) "Play $GAMES games" else "Play $GAMES more games", {
        progress = 0f
        job = scope.launch {
          val f = runInterruptible(Dispatchers.Default) { Simulation.run(config, GAMES, players) { p -> if (p > progress) progress = p } }
          onChecked(Checked(config, f, last?.findings?.fairness?.takeIf { last.findings.players == players }))
          job = null
        }
      })
    }
    if (last != null) {
      val f = last.findings
      if (last.config != config) Text("You've changed the rules since this check.", color = MaterialTheme.colorScheme.error)
      Section("Balance: ${f.fairness} of 100") {
        val shown = animateFloatAsState(f.fairness / 100f, tween(700), label = "score")
        Bar({ shown.value }, if (f.fairness >= 75) Good else if (f.fairness >= 50) MaterialTheme.colorScheme.secondary else Vermilion)
        val weak = f.habits.filter { f.wins(it) < .6 }
        Text(when { f.fairness >= 75 && weak.isEmpty() -> "Well balanced"; f.fairness >= 75 -> "Fairly balanced, but not every way of playing pays"; f.fairness >= 50 -> "Playable, but lopsided"; else -> "Clearly out of balance" } + (last.before?.let { ". The check before said $it" } ?: ""), Modifier.padding(top = 8.dp))
        weak.forEach { Text("• The ${it.title.lowercase()} rarely wins", Modifier.padding(top = 4.dp), color = Muted) }
        f.parts.filter { it.value >= .34 }.entries.sortedByDescending { it.value }.forEach { Text("• ${it.key}", Modifier.padding(top = 4.dp), color = Muted) }
      }
      Section("Who wins with ${f.players} players") {
        Text("The line is an equal share. Differences of less than 15% can be luck.", color = Muted, style = MaterialTheme.typography.bodyMedium)
        val most = maxOf(2.0, f.habits.maxOf(f::wins))
        f.habits.sortedByDescending(f::wins).forEach { h ->
          val x = f.wins(h)
          val shown = animateFloatAsState((x / most).toFloat(), tween(700), label = "wins")
          val percent = ((x - 1) * 100).roundToInt()
          Column(Modifier.padding(top = 12.dp).semantics(mergeDescendants = true) {}) {
            Row { Text(h.title, Modifier.weight(1f), fontWeight = FontWeight.Bold); Text(if (percent == 0) "Equal share" else "${if (percent > 0) "+" else "−"}${kotlin.math.abs(percent)}%", fontWeight = FontWeight.Bold) }
            Text(h.words, color = Muted, style = MaterialTheme.typography.bodySmall)
            Bar({ shown.value }, if (x in .75..1.25) Good else if (x in .5..1.5) MaterialTheme.colorScheme.secondary else Vermilion, (1 / most).toFloat())
          }
        }
      }
      Section("What the games were like") {
        Fact("Turns each in a typical game", "${f.rounds.roundToInt()}")
        Fact("Contests that caught a bluff", "${(f.caughtShare * 100).roundToInt()}%")
        Fact("Cards played in stacks", "${(f.stackShare * 100).roundToInt()}%")
        Fact("Turns without a card", "${(f.idleShare * 100).roundToInt()}%")
        Fact("Games with a draw of 10 or more", "${(f.hugeShare * 100).roundToInt()}%")
        if (config.elimination.enabled) Fact("Players out per 10 games", "%.1f".format(f.out * 10.0 / maxOf(1, f.games)))
      }
      Text("Bots don't read faces. Trust your own games over these numbers.", color = Muted, style = MaterialTheme.typography.bodyMedium)
    }
  }
}

@Composable
private fun Fact(what: String, value: String) = Row(Modifier.fillMaxWidth().padding(vertical = 5.dp).semantics(mergeDescendants = true) {}) { Text(what, Modifier.weight(1f).padding(end = 12.dp)); Text(value, fontWeight = FontWeight.Bold) }

@Composable
private fun Bar(share: () -> Float, color: androidx.compose.ui.graphics.Color, line: Float? = null) = Canvas(Modifier.fillMaxWidth().padding(top = 6.dp).height(12.dp).clearAndSetSemantics {}) {
  val round = CornerRadius(size.height / 2)
  drawRoundRect(InkHigh, cornerRadius = round)
  drawRoundRect(color, size = Size(size.width * share().coerceIn(0f, 1f), size.height), cornerRadius = round)
  if (line != null) drawLine(Paper, Offset(size.width * line, -2.dp.toPx()), Offset(size.width * line, size.height + 2.dp.toPx()), 2.dp.toPx())
}

/** Three dials that move many numbers at once. They count from the rules as they were when first touched. */
@Composable
internal fun TuningDials(config: GameConfig, onChange: (GameConfig) -> Unit) {
  var base by remember { mutableStateOf(config) }
  var tuning by remember { mutableStateOf(Tuning()) }
  // Changed somewhere else: that is the new starting point.
  if (tuning.applyTo(base) != config) { base = config; tuning = Tuning() }
  fun turn(t: Tuning) { tuning = t; onChange(t.applyTo(base)) }
  Section("Quick tuning") {
    Text("Each dial changes several amounts at once.", color = Muted, style = MaterialTheme.typography.bodyMedium)
    Dial("Bluffing", tuning.bluffing) { turn(tuning.copy(bluffing = it)) }
    Dial("Contesting", tuning.contesting) { turn(tuning.copy(contesting = it)) }
    Dial("Playing it safe", tuning.patience) { turn(tuning.copy(patience = it)) }
    val changes = base.changesTo(config)
    Unfolding(changes.isNotEmpty()) {
      changes.forEach { (path, old, new) -> Text("${path.substringAfterLast('.').replace('_', ' ').replaceFirstChar(Char::uppercase)}: ${said(old)} → ${said(new)}", color = Muted, style = MaterialTheme.typography.bodySmall) }
      Row { TextButton({ turn(Tuning()) }) { Text("Undo") }; TextButton({ base = config; tuning = Tuning() }) { Text("Keep, and start from here") } }
    }
  }
}

private fun said(x: String) = when (x) { "true" -> "on"; "false" -> "off"; else -> x.replace('_', ' ') }

@Composable
private fun Dial(title: String, value: Int, onChange: (Int) -> Unit) = Column(Modifier.padding(top = 10.dp)) {
  val word = when (value) { -2 -> "Punished hard"; -1 -> "Punished"; 1 -> "Rewarded"; 2 -> "Rewarded well"; else -> "As it is" }
  Row { Text(title, Modifier.weight(1f), fontWeight = FontWeight.Bold); Text(word, color = if (value == 0) Muted else Paper) }
  Slider(value.toFloat(), { val n = it.roundToInt(); if (n != value) onChange(n) }, Modifier.semantics { contentDescription = "$title: $word" }, valueRange = -2f..2f, steps = 3)
}
