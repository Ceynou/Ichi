package com.ichi.game.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ichi.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

fun describeResult(s: EffectSpec, self: String): String {
  val whom = when (s.target) {
    EffectTarget.SELF -> self; EffectTarget.NEXT_PLAYER -> "the next player"; EffectTarget.PREVIOUS_PLAYER -> "the previous player"
    EffectTarget.RANDOM_OPPONENT -> "a random opponent"; EffectTarget.ALL_OPPONENTS -> "everyone else"; EffectTarget.EVERYONE -> "everyone"
  }
  return when (s.action) {
    EffectAction.DRAW -> "$whom draws ${s.value}"
    EffectAction.DISCARD -> "$whom may discard ${s.value}"
    EffectAction.SKIP -> "$whom misses ${if (s.value == 1) "a turn" else "${s.value} turns"}"
    EffectAction.TAKE_CARD -> "$whom may take ${if (s.value == 1) "any card" else "any ${s.value} cards"} from the deck"
    EffectAction.EXTRA_TURN -> "$self goes again"
    EffectAction.REVERSE -> "play changes direction"
    EffectAction.SWAP_HANDS -> "$self may swap hands with someone"
  }
}

/** Which cards a combo takes, in words. */
fun describeCards(r: ComboRule): String {
  if (r.exact.isNotEmpty()) return "Exactly ${r.exact.size} cards: " + r.exact.joinToString { s -> listOfNotNull(s.color?.name?.lowercase(), s.rank?.label ?: "any card".takeIf { s.color == null } ?: "card").joinToString(" ") }
  val kind = when (r.kind) { CardKind.ANY -> ""; CardKind.NUMBER -> "number "; CardKind.ACTION -> "action " }
  val size = r.sizes.run { if (first == last) "$first" else "$first to $last" }
  return listOfNotNull("$size ${kind}cards", when (r.numbers) {
    NumberPattern.ANY -> null
    NumberPattern.SAME -> "all the same number or symbol"
    NumberPattern.DIFFERENT -> "no two the same number or symbol"
    NumberPattern.RUN -> if (r.step == 1) "numbers in a row" else "numbers going up by ${r.step}"
    NumberPattern.PAIRS -> "made of pairs"
    NumberPattern.EVEN -> "all even"
    NumberPattern.ODD -> "all odd"
    NumberPattern.ALTERNATING -> "even and odd taking turns"
    NumberPattern.SETS -> "sets of equal cards: ${r.sets.joinToString(" + ")}"
  }, when (r.colors) {
    ColorPattern.ANY -> null
    ColorPattern.SAME -> "all one color"
    ColorPattern.DIFFERENT -> "no two the same color"
    ColorPattern.ALTERNATING -> "two colors taking turns"
    ColorPattern.SEQUENCE -> r.colorSequence.joinToString(", ") { it.name.lowercase() }.ifEmpty { null }?.let { "colored $it" + if (r.colorSequence.size < r.sizes.last) " and so on" else "" }
  }, when (r.sum) {
    SumRule.NONE -> null
    SumRule.EXACTLY -> "adding up to ${r.sumValue}"
    SumRule.AT_LEAST -> "adding up to ${r.sumValue} or more"
    SumRule.AT_MOST -> "adding up to ${r.sumValue} or less"
  }).joinToString(", ")
}

/** The whole combo in plain words. */
fun describeCombo(r: ComboRule, fields: FieldEffects): String = listOfNotNull(
  describeCards(r) + if (r.wildsFit) ". Wilds stand in for any card" else "",
  "Goes on any pile".takeIf { r.onAnything },
  (r.results.map { describeResult(it, "whoever plays it") } + listOfNotNull(r.startsEffect?.let(fields::find)?.let { "${it.name} starts" })).takeIf { it.isNotEmpty() }?.joinToString(", ")?.replaceFirstChar(Char::uppercase),
  "Bluffing costs ${r.bluffDraw}, a wrong contest ${r.contestDraw}",
).joinToString(". ") + "."

/** Example cards, looked for in the background. Null while looking, empty if there seem to be none. */
@Composable
private fun rememberExample(r: ComboRule, deck: DeckRules): List<Card>? {
  // Only what decides which cards fit, so typing a name doesn't start a new search.
  val key = r.copy(id = "", name = "", description = "", results = emptyList(), startsEffect = null, bluffDraw = 0, contestDraw = 0)
  val example by produceState<List<Card>?>(null, key, deck) { value = withContext(Dispatchers.Default) { key.sanitized().example(deck).orEmpty() } }
  return example
}

@Composable
private fun CardRow(cards: List<Card>) = FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { cards.forEach { CardFace(it, 40.dp) } }

@Composable
internal fun ComboSummary(r: ComboRule, fields: FieldEffects, deck: DeckRules) = Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
  Text(r.name, fontWeight = FontWeight.Bold)
  rememberExample(r, deck)?.let { CardRow(it) }
  Text(describeCombo(r, fields), color = Muted, style = MaterialTheme.typography.bodyMedium)
}

/** What happens, to whom and how often. */
@Composable
internal fun ResultOptions(s: EffectSpec, extraTurn: Boolean, onChange: (EffectSpec) -> Unit) = Column {
  Options("What", EffectAction.entries.filter { it != EffectAction.EXTRA_TURN || extraTurn }, s.action, { it.words() }, true) { onChange(s.copy(action = it, target = if (it.hasTarget) s.target else EffectTarget.SELF)) }
  Unfolding(s.action.hasTarget) {
    Options("Who", EffectTarget.entries, s.target, { when (it) { EffectTarget.SELF -> "The player"; EffectTarget.ALL_OPPONENTS -> "Everyone else"; else -> it.words() } }, true) { onChange(s.copy(target = it)) }
    Stepper("How many", s.value, 1..10, true) { onChange(s.copy(value = it)) }
  }
}

@Composable
fun ComboEditor(start: ComboRule, fields: FieldEffects, onClose: () -> Unit, onSave: (ComboRule) -> Unit, deck: DeckRules = DeckRules()) {
  BackHandler(onBack = onClose)
  var r by remember { mutableStateOf(start) }
  /** The card of an exact combo that is being changed. */
  var slot by remember { mutableIntStateOf(0) }
  val example = rememberExample(r, deck)
  Page {
    Header("Your combo", onClose, "Cancel") {
      TextButton({ onSave(r.copy(name = r.name.trim(), description = describeCombo(r, fields)).sanitized()) }, enabled = r.name.isNotBlank() && example?.isEmpty() != true) { Text("Save") }
    }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      OutlinedTextField(r.name, { r = r.copy(name = it.take(24)) }, Modifier.fillMaxWidth(), label = { Text("Name") }, singleLine = true)
      Column(Modifier.fillMaxWidth().animateContentSize(tween(220, easing = Landing)), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (example?.isEmpty() == true) Text("No cards in the deck can make this. Change something below.", color = MaterialTheme.colorScheme.error)
        else { Text("For example", color = Muted, style = MaterialTheme.typography.labelLarge); CardRow(example.orEmpty()) }
        Text(describeCombo(r, fields))
      }
      Section("Cards") {
        val exact = r.exact.isNotEmpty()
        Options("Made of", listOf(false, true), exact, { if (it) "Exact cards" else "A pattern" }, true) {
          slot = 0
          r = r.copy(exact = if (it) List(3) { CardSlot() } else emptyList())
        }
        Unfolding(exact) { ExactCards(r.exact, deck, slot, { slot = it }) { r = r.copy(exact = it) } }
        Unfolding(!exact) {
          Unfolding(r.numbers != NumberPattern.SETS) {
            Stepper("At least", r.minCards, 2..10, true, " cards") { r = r.copy(minCards = it, maxCards = maxOf(it, r.maxCards)) }
            Stepper("At most", r.maxCards, 2..10, true, " cards") { r = r.copy(maxCards = it, minCards = minOf(it, r.minCards)) }
          }
          Options("Type", CardKind.entries, r.kind, { it.words() }, true) { r = r.copy(kind = it) }
          Options("Numbers", NumberPattern.entries, r.numbers, { when (it) { NumberPattern.RUN -> "In a row"; NumberPattern.ALTERNATING -> "Even, odd, even…"; NumberPattern.DIFFERENT -> "All different"; NumberPattern.SETS -> "Sets"; else -> it.words() } }, true) { r = r.copy(numbers = it) }
          Unfolding(r.numbers == NumberPattern.SETS) {
            r.sets.forEachIndexed { i, n -> Stepper("Set ${i + 1}", n, 0..5, true, " equal cards", zero = "Remove") { x -> r = r.copy(sets = r.sets.mapIndexedNotNull { k, old -> if (k != i) old else x.takeIf { it > 0 } }.ifEmpty { listOf(2) }) } }
            if (r.sets.size < 5 && r.sets.sum() < 10) TextButton({ r = r.copy(sets = r.sets + 1) }) { Text("Add a set") }
          }
          Unfolding(r.numbers == NumberPattern.RUN) { Stepper("Going up by", r.step, 1..4, true) { r = r.copy(step = it) } }
          Options("Colors", ColorPattern.entries, r.colors, { when (it) { ColorPattern.ALTERNATING -> "Two taking turns"; ColorPattern.SEQUENCE -> "My own order"; ColorPattern.DIFFERENT -> "All different"; else -> it.words() } }, true) {
            r = r.copy(colors = it, colorSequence = r.colorSequence.ifEmpty { listOf(CardColor.RED, CardColor.GREEN) })
          }
          Unfolding(r.colors == ColorPattern.SEQUENCE) { ColorOrder(r.colorSequence, deck.palette) { r = r.copy(colorSequence = it) } }
          Options("The numbers add up to", SumRule.entries, r.sum, { if (it == SumRule.NONE) "Anything" else it.words() }, true) { r = r.copy(sum = it) }
          Unfolding(r.sum != SumRule.NONE) { Stepper("Total", r.sumValue, 0..90, true) { r = r.copy(sumValue = it) } }
        }
        Toggle("Wilds stand in for any card", null, r.wildsFit, true) { r = r.copy(wildsFit = it) }
        Toggle("Goes on any pile", "Off: one card must match, like other stacks", r.onAnything, true) { r = r.copy(onAnything = it) }
      }
      Section("What it does") {
        r.results.forEachIndexed { i, s ->
          Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(describeResult(s, "whoever plays it").replaceFirstChar(Char::uppercase), Modifier.weight(1f), fontWeight = FontWeight.Bold)
            TextButton({ r = r.copy(results = r.results.filterIndexed { n, _ -> n != i }) }) { Text("Remove") }
          }
          ResultOptions(s, true) { n -> r = r.copy(results = r.results.mapIndexed { k, old -> if (k == i) n else old }) }
        }
        if (r.results.size < 5) TextButton({ r = r.copy(results = r.results + EffectSpec()) }) { Text(if (r.results.isEmpty()) "Add a result" else "Add another result") }
        if (fields.enabled) Options("Field effect it brings in", listOf<FieldEffect?>(null) + fields.catalogue, r.startsEffect?.let(fields::find), { it?.name ?: "None" }, true) { r = r.copy(startsEffect = it?.id) }
      }
      Section("If it's contested") {
        Stepper("Caught bluffer draws", r.bluffDraw, 0..30, true) { r = r.copy(bluffDraw = it) }
        Stepper("Wrong contestor draws", r.contestDraw, 0..30, true) { r = r.copy(contestDraw = it) }
      }
    }
  }
}

@Composable
private fun ColorOrder(order: List<CardColor>, palette: List<CardColor>, onChange: (List<CardColor>) -> Unit) = Column(Modifier.padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
  Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
    order.forEach { c -> Box(Modifier.size(24.dp).clip(RoundedCornerShape(6.dp)).background(c.paint).semantics { contentDescription = c.label }) }
  }
  Text("From the lowest card up. It starts over at the end.", color = Muted, style = MaterialTheme.typography.bodySmall)
  FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    if (order.size < 10) palette.forEach { c -> Chip("+ ${c.label}", false, true) { onChange(order + c) } }
    if (order.size > 1) Chip("Remove last", false, true) { onChange(order.dropLast(1)) }
  }
}

@Composable
private fun ExactCards(slots: List<CardSlot>, deck: DeckRules, chosen: Int, onChoose: (Int) -> Unit, onChange: (List<CardSlot>) -> Unit) = Column {
  // It is still drawn while it folds away.
  val s = slots.getOrNull(chosen) ?: slots.firstOrNull() ?: return@Column
  fun change(n: CardSlot) = onChange(slots.mapIndexed { i, old -> if (i == chosen) n else old })
  Text("Tap a card to change it", color = Muted, style = MaterialTheme.typography.bodyMedium)
  FlowRow(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    slots.forEachIndexed { i, it ->
      val shape = RoundedCornerShape(8.dp)
      val says = "Card ${i + 1}: ${it.color?.label ?: "any color"}, ${it.rank?.label ?: "any number"}"
      Box(Modifier.size(48.dp, 68.dp).clip(shape).background(if (it.color == null) InkHigh else it.color.paint).border(if (i == chosen) 3.dp else 1.dp, if (i == chosen) Paper else Muted, shape)
        .clickable { onChoose(i) }.semantics { contentDescription = says }, contentAlignment = Alignment.Center) {
        Text(it.rank?.label ?: "Any", color = if (it.color == null) Paper else it.color.onPaint, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge, maxLines = 1, softWrap = false, autoSize = ShrinkToFit)
      }
    }
  }
  Row {
    if (slots.size < 10) TextButton({ onChange(slots + CardSlot()); onChoose(slots.size) }) { Text("Add a card") }
    if (slots.size > 2) TextButton({ onChange(slots.filterIndexed { i, _ -> i != chosen }); onChoose((chosen - 1).coerceAtLeast(0)) }) { Text("Remove this card") }
  }
  Options("Color", listOf<CardColor?>(null) + deck.palette, s.color, { it?.label ?: "Any" }, true) { change(s.copy(color = it, rank = s.rank.takeUnless { r -> it != null && r?.isWild == true })) }
  Options("Number or symbol", listOf<Rank?>(null) + deck.ranks, s.rank, { it?.label ?: "Any" }, true) { change(s.copy(rank = it, color = s.color.takeUnless { _ -> it?.isWild == true })) }
}
