package com.ichi.game.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ichi.core.*

/** When nobody is in the middle of a play that a bonus turn could follow. */
private val noExtraTurn = setOf(Hook.ON_TURN_START, Hook.ON_WRONG_CONTEST, Hook.ON_DRAW)
/** When there is a card to look at. */
private val withCard = setOf(Hook.ON_CARD_PLAYED, Hook.ON_STACK_PLAYED, Hook.ON_CHEATER_CAUGHT, Hook.ON_WRONG_CONTEST)

private fun describeTrigger(x: Trigger): String {
  val k = x.condition
  val card = k.cardRank?.let { listOfNotNull(k.cardColor?.name?.lowercase(), it.label).joinToString(" ") }
    ?: listOfNotNull(k.cardColor?.name?.lowercase(), when (k.cardKind) { CardKind.ANY -> null; CardKind.NUMBER -> "number"; CardKind.ACTION -> "action" }, "card").joinToString(" ")
  val a = if (card[0] in "aeio8") "an" else "a"
  val size = if (k.minCards > 1) " in a stack of ${k.minCards}+" else ""
  val what = describeResult(x.effect, "that player")
  return when (x.hook) {
    Hook.ON_CARD_PLAYED -> "Playing $a $card$size: $what."
    Hook.ON_STACK_PLAYED -> "Stacking with $a visible $card$size: $what."
    Hook.ON_CHEATER_CAUGHT -> "Getting caught bluffing${if (k == EffectCondition()) "" else " with $a visible $card$size"}: $what."
    Hook.ON_WRONG_CONTEST -> "Contesting a stack that was true${if (k == EffectCondition()) "" else ", with $a visible $card$size"}: $what."
    Hook.ON_TURN_START -> "Starting a turn: $what."
    Hook.ON_DRAW -> "Drawing instead of playing: $what."
    Hook.NONE -> ""
  }
}

private fun or(all: List<String>) = if (all.size < 2) all.joinToString() else all.dropLast(1).joinToString() + " or " + all.last()

/** What goes on the pile, in words. Colors that aren't in the game may be left out with [palette]. */
internal fun describeMatching(m: Matching, palette: List<CardColor> = CardColor.entries): List<String> = buildList {
  val changed = m.colors.filterKeys { it in palette }.mapValues { (_, those) -> those.filter { it in palette } }.filterValues { it.isNotEmpty() }
  // "Red and Blue go on each other" says it in half the words.
  val told = mutableSetOf<CardColor>()
  changed.forEach { (on, those) ->
    if (on in told) return@forEach
    val other = those.singleOrNull { it != on }
    if (other != null && changed[other]?.toSet() == (if (on in those) those.toSet() else setOf(on))) {
      told += other
      add(if (on in those) "${on.label} and ${other.label} match each other." else "${on.label} goes only on ${other.label}, and ${other.label} on ${on.label}.")
    } else add("On ${on.label} ${if (those.size == palette.size) "any color goes" else "go${if (those.size == 1) "es" else ""} ${or(those.map { it.label })}"}.")
  }
  when (m.numbers) {
    NumberMatch.SAME -> {}
    NumberMatch.NEIGHBOR -> add("Numbers also match if they are one apart.")
    NumberMatch.HIGHER -> add("Numbers match if they are the same or higher.")
    NumberMatch.LOWER -> add("Numbers match if they are the same or lower.")
    NumberMatch.PARITY -> add("Even matches even, odd matches odd.")
    NumberMatch.SUM -> add("Numbers match if they add up to ${m.sum}.")
    NumberMatch.ANY -> add("Any number matches any number.")
    NumberMatch.NONE -> add("Only the color counts, not the number or symbol.")
  }
  if (m.both) add("Color and number must both match.")
}

/** Plain-language summary, also stored as the effect's description. */
fun describeEffect(e: FieldEffect): String {
  val parts = e.triggers.map(::describeTrigger).toMutableList()
  val o = e.overrides
  o.matching?.let { parts += describeMatching(it) }
  if (o.contestsDisabled) parts += "No contests."
  if (o.onlyNextPlayerContests) parts += "Only the next player may contest."
  if (o.bluffMultiplier > 1) parts += "Caught bluffers draw ${if (o.bluffMultiplier == 2) "twice" else "${o.bluffMultiplier} times"} as many cards."
  if (o.turnTimePercent != 100) parts += "Turns last ${when (o.turnTimePercent) { 50 -> "half"; 200 -> "twice"; else -> "${o.turnTimePercent}% of" }} the usual time."
  o.maxStack?.let { parts += if (it == 1) "No stacks." else "Stacks hold $it cards at most." }
  if (o.ichiDisabled) parts += "Nobody can call Ichi."
  if (o.skipGrantsBonusTurn) parts += "Skip gives a bonus turn."
  if (o.revealHighestDigit) parts += "Highest number cards are shown."
  o.penaltyCap?.let { parts += if (o.capLimitsDrawStacks) "Contest penalties and draw stacks stop at $it." else "Contest penalties stop at $it." }
  return parts.joinToString(" ")
}

@Composable
fun EffectEditor(start: FieldEffect, others: List<FieldEffect> = Presets.all, ranks: List<Rank> = Rank.entries - Rank.TOTEM, onClose: () -> Unit, onSave: (FieldEffect) -> Unit) {
  BackHandler(onBack = onClose)
  var e by remember { mutableStateOf(start) }
  val clean = e.sanitized()
  val summary = describeEffect(clean)
  Page {
    Header("Your effect", onClose, "Cancel") {
      TextButton({ onSave(clean.copy(name = e.name.trim(), description = summary)) }, enabled = e.name.isNotBlank() && summary.isNotEmpty()) { Text("Save") }
    }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      OutlinedTextField(e.name, { e = e.copy(name = it.take(24)) }, Modifier.fillMaxWidth(), label = { Text("Name") }, singleLine = true)
      Changing(summary, { _, _ -> Fade }, Modifier.animateContentSize(tween(220, easing = Landing)), Alignment.TopStart) {
        Text(it.ifEmpty { "Add something that happens, or change a rule." }, Modifier.fillMaxWidth(), color = if (it.isEmpty()) MaterialTheme.colorScheme.error else Paper)
      }
      val all = e.triggers
      all.forEachIndexed { i, x ->
        fun up(n: Trigger) { e = e.with(all.mapIndexed { k, old -> if (k == i) n else old }) }
        Section(if (all.size == 1) "What happens" else "What happens, ${i + 1}") {
          TriggerOptions(x, ranks, ::up)
          TextButton({ e = e.with(all.filterIndexed { k, _ -> k != i }) }) { Text("Remove") }
        }
      }
      if (all.size < 5) SecondButton(if (all.isEmpty()) "Make something happen" else "Make something else happen", { e = e.with(all + Trigger(Hook.ON_CARD_PLAYED)) })
      Section("What goes on the pile") { MatchingOptions(e.overrides.matching) { e = e.copy(overrides = e.overrides.copy(matching = it)) } }
      Section("Other rules while it's active") {
        val o = e.overrides
        fun up(n: Overrides) { e = e.copy(overrides = n) }
        Toggle("No contests", null, o.contestsDisabled, true) { up(o.copy(contestsDisabled = it)) }
        Toggle("Only the next player contests", null, o.onlyNextPlayerContests, true) { up(o.copy(onlyNextPlayerContests = it)) }
        Stepper("Caught bluffers draw", o.bluffMultiplier, 1..5, true, "×") { up(o.copy(bluffMultiplier = it)) }
        Options("Time for a turn", listOf(50, 100, 200), o.turnTimePercent, { when (it) { 50 -> "Half"; 100 -> "As usual"; else -> "Double" } }, true) { up(o.copy(turnTimePercent = it)) }
        Stepper("Largest stack", o.maxStack ?: 0, 0..10, true, zero = "As usual") { up(o.copy(maxStack = it.takeIf { n -> n > 0 })) }
        Toggle("No Ichi calls", null, o.ichiDisabled, true) { up(o.copy(ichiDisabled = it)) }
        Toggle("Skip gives a bonus turn", null, o.skipGrantsBonusTurn, true) { up(o.copy(skipGrantsBonusTurn = it)) }
        Toggle("Show highest number card", null, o.revealHighestDigit, true) { up(o.copy(revealHighestDigit = it)) }
        Toggle("Cap contest penalties", null, o.penaltyCap != null, true) { up(o.copy(penaltyCap = if (it) 2 else null)) }
        Unfolding(o.penaltyCap != null) {
          Stepper("Cap", o.penaltyCap ?: 2, 0..20, true) { up(o.copy(penaltyCap = it)) }
          Toggle("Cap +2 and +4 draws too", null, o.capLimitsDrawStacks, true) { up(o.copy(capLimitsDrawStacks = it)) }
        }
      }
      Section("How long it lasts") {
        val turns = if (e.duration.mode == DurationMode.TURNS) e.duration.value else 0
        Stepper("Lasts", turns, 0..99, true, " turns", zero = "Until replaced") { e = e.copy(duration = if (it == 0) EffectDuration() else EffectDuration(DurationMode.TURNS, it)) }
        Unfolding(turns > 0) { Options("Then comes", listOf<FieldEffect?>(null) + others.filter { it.id != e.id }, others.firstOrNull { it.id == e.followedBy }, { it?.name ?: "Nothing" }, true) { e = e.copy(followedBy = it?.id) } }
        Toggle("Main effect", "Replaces another one. Off: a side effect that joins in", e.type == FieldType.MAIN, true) { e = e.copy(type = if (it) FieldType.MAIN else FieldType.SIDE) }
        Text("For a rule that always counts, let it last until replaced, make it a side effect, and choose \"From the start\" in the list.", color = Muted, style = MaterialTheme.typography.bodySmall)
      }
    }
  }
}

@Composable
private fun TriggerOptions(x: Trigger, ranks: List<Rank>, onChange: (Trigger) -> Unit) = Column {
  Options("When", Hook.entries - Hook.NONE, x.hook, { when (it) { Hook.NONE -> "Never"; Hook.ON_CARD_PLAYED -> "Any play"; Hook.ON_STACK_PLAYED -> "Stack played"; Hook.ON_CHEATER_CAUGHT -> "Bluffer caught"; Hook.ON_WRONG_CONTEST -> "Wrong contest"; Hook.ON_TURN_START -> "Turn starts"; Hook.ON_DRAW -> "Someone draws" } }, true) {
    onChange(x.copy(hook = it, condition = if (it in withCard) x.condition else EffectCondition(), effect = if (it in noExtraTurn && x.effect.action == EffectAction.EXTRA_TURN) EffectSpec() else x.effect))
  }
  Unfolding(x.hook in withCard) {
    val k = x.condition
    fun up(n: EffectCondition) = onChange(x.copy(condition = n))
    Options("Visible card", listOf<Rank?>(null) + ranks, k.cardRank, { it?.label ?: "Any" }, true) { up(k.copy(cardRank = it, cardKind = CardKind.ANY, cardColor = k.cardColor.takeUnless { _ -> it?.isWild == true })) }
    Unfolding(k.cardRank == null) { Options("Its type", CardKind.entries, k.cardKind, { it.words() }, true) { up(k.copy(cardKind = it)) } }
    Unfolding(k.cardRank?.isWild != true) { Options("Its color", listOf<CardColor?>(null) + LocalPalette.current, k.cardColor, { it?.label ?: "Any" }, true) { up(k.copy(cardColor = it)) } }
    Stepper("Cards played, at least", k.minCards, 1..10, true) { up(k.copy(minCards = it)) }
  }
  ResultOptions(x.effect, x.hook !in noExtraTurn) { onChange(x.copy(effect = it)) }
}

/** What goes on each color, and which numbers go together. Null is the usual way. */
@Composable
private fun MatchingOptions(m: Matching?, onChange: (Matching?) -> Unit) = Column {
  val palette = LocalPalette.current
  Toggle("Change what matches", "Usually the same color, number or symbol", m != null, true) { onChange(if (it) Matching() else null) }
  Unfolding(m != null) {
    val now = m ?: Matching()
    Text("Tap the colors that go on each color", Modifier.padding(top = 6.dp, bottom = 2.dp))
    palette.forEach { on ->
      val those = now.colors[on] ?: setOf(on)
      Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), Arrangement.spacedBy(5.dp), Alignment.CenterVertically) {
        Text("On ${on.label}", Modifier.width(84.dp), fontWeight = FontWeight.Bold, maxLines = 1)
        palette.forEach { c ->
          val chosen = c in those
          val shape = RoundedCornerShape(10.dp)
          // At least one color must go on it, or the game could get stuck.
          Box(Modifier.weight(1f).height(44.dp).clip(shape).background(if (chosen) c.paint else InkHigh).border(if (chosen) 2.dp else 1.dp, if (chosen) Paper else Muted.copy(alpha = .4f), shape)
            .toggleable(chosen, enabled = !(chosen && those.size == 1), role = Role.Checkbox) { onChange(now.copy(colors = now.colors + (on to if (it) those + c else those - c))) }
            .semantics { contentDescription = "${c.label} goes on ${on.label}" }, Alignment.Center) { SuitIcon(c, 16.dp, if (chosen) c.onPaint else c.paint) }
        }
      }
    }
    Options("Numbers that match", NumberMatch.entries, now.numbers, { when (it) { NumberMatch.SAME -> "The same"; NumberMatch.NEIGHBOR -> "Up to 1 apart"; NumberMatch.HIGHER -> "Same or higher"; NumberMatch.LOWER -> "Same or lower"
      NumberMatch.PARITY -> "Both even or odd"; NumberMatch.SUM -> "A total"; NumberMatch.ANY -> "Any"; NumberMatch.NONE -> "None, only colors" } }, true) { onChange(now.copy(numbers = it, sum = 10)) }
    Unfolding(now.numbers == NumberMatch.SUM) { Stepper("Adding up to", now.sum, 0..18, true) { onChange(now.copy(sum = it)) } }
    Unfolding(now.numbers != NumberMatch.NONE && now.numbers != NumberMatch.ANY) { Toggle("Color and number must both match", null, now.both, true) { onChange(now.copy(both = it)) } }
    val clean = now.sanitized()
    listOf(Card(0, palette[0], Rank.N6), Card(1, palette[2 % palette.size], Rank.N3)).forEach { top ->
      Row(Modifier.padding(top = 10.dp).alpha(.95f), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        CardFace(top, 34.dp)
        Text("On this goes ${Table(top, top.color!!, 0, listOf(Overrides(matching = clean)), palette).matchText}", Modifier.weight(1f), color = Muted)
      }
    }
  }
}
