package com.ichi.game.ui

import com.ichi.game.Preset
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.ichi.core.*
import java.util.UUID

/** The rule sets saved on this phone, and what can be done with them. [current] is the one in use, maybe changed since. */
class Shelf(val saved: List<Preset> = emptyList(), val current: String? = null, val use: (String?) -> Unit = {}, val save: (String) -> Unit = {}, val rename: (String, String) -> Unit = { _, _ -> }, val delete: (String) -> Unit = {})

@Composable
fun RulesScreen(config: GameConfig, onChange: (GameConfig) -> Unit, onBack: () -> Unit, shelf: Shelf = Shelf()) {
  var checking by remember { mutableStateOf(false) }
  var checked by remember { mutableStateOf<Checked?>(null) }
  var json by remember { mutableStateOf(false) }
  var editing by remember { mutableStateOf<FieldEffect?>(null) }
  var combo by remember { mutableStateOf<ComboRule?>(null) }
  var replacingAll by remember { mutableStateOf(false) }
  val scroll = rememberScrollState()
  // Remembers which sections are open while another page is on top.
  val list = rememberSaveableStateHolder()
  Changing(if (json) 1 else if (editing != null) 2 else if (combo != null) 3 else if (checking) 4 else 0, { _, page -> Slide(if (page > 0) 1 else -1) }) { page ->
    when (page) {
      1 -> JsonPage(config, { json = false }) { onChange(it); json = false }
      2 -> CompositionLocalProvider(LocalPalette provides config.deck.palette) { EffectEditor(remember { editing!! }, config.modules.fieldEffects.catalogue, { editing = null }) { onChange(config.withEffect(it)); editing = null } }
      3 -> ComboEditor(remember { combo!! }, config.modules.fieldEffects, { combo = null }, { onChange(config.withCombo(it)); combo = null }, config.deck)
      4 -> BalanceScreen(config, checked, { checked = it }, { checking = false })
      else -> list.SaveableStateProvider("rules") {
        Page {
          Header("Rules", onBack, "Done") { TextButton({ json = true }) { Text("JSON") } }
          Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            RuleSetPicker(config, onChange, shelf)
            TuningDials(config, onChange)
            SecondButton(checked?.takeIf { it.config == config }?.let { "Balance: ${it.findings.fairness} of 100" } ?: "Check the balance with bots", { checking = true })
            RulesEditor(config, onChange, { combo = it }) { editing = it }
            TextButton({ replacingAll = true }, Modifier.align(Alignment.CenterHorizontally).padding(bottom = 24.dp)) { Text("Reset all rules") }
          }
        }
      }
    }
  }
  if (replacingAll) AlertDialog({ replacingAll = false }, title = { Text("Reset all rules?") }, text = { Text("This also deletes the effects and combos you made.") },
    confirmButton = { TextButton({ replacingAll = false; onChange(GameConfig()) }) { Text("Reset") } }, dismissButton = { TextButton({ replacingAll = false }) { Text("Cancel") } })
}

private enum class Naming { SAVE, CLONE, RENAME }

/** Built-in and saved rule sets in one row, and what can be done with the chosen one. */
@Composable
private fun RuleSetPicker(config: GameConfig, onChange: (GameConfig) -> Unit, shelf: Shelf) {
  val mine = shelf.saved.firstOrNull { it.name == shelf.current }
  val builtIn = if (mine == null) RuleSet.of(config) else null
  val changed = mine != null && mine.config != config
  val titles = RuleSet.entries.map { it.title } + shelf.saved.map { it.name }
  val chosen = if (mine != null) RuleSet.entries.size + shelf.saved.indexOf(mine) else RuleSet.entries.indexOf(builtIn)
  var replacing by remember { mutableStateOf<Int?>(null) }
  var naming by remember { mutableStateOf<Naming?>(null) }
  var deleting by remember { mutableStateOf(false) }
  fun choose(i: Int) {
    if (i < RuleSet.entries.size) { shelf.use(null); onChange(RuleSet.entries[i].applyTo(config)) } else shelf.use(shelf.saved[i - RuleSet.entries.size].name)
  }
  Section("Rule set") {
    Choices(titles.indices.toList(), chosen, { titles[it] }, true) { i -> if (i == chosen && !changed) {} else if (changed || mine == null && builtIn == null) replacing = i else choose(i) }
    Changing(when { changed -> "You've changed ${mine.name}."; mine != null -> "Your own rule set."; else -> builtIn?.summary ?: "You've changed the rules, so these are your own." },
      { _, _ -> Fade }, Modifier.animateContentSize(tween(280, easing = Landing)), Alignment.TopStart) { Text(it, Modifier.fillMaxWidth(), color = Muted, style = MaterialTheme.typography.bodyMedium) }
    FlowRow {
      if (changed) TextButton({ shelf.save(mine.name) }) { Text("Save changes") }
      if (changed || mine == null && builtIn == null) TextButton({ naming = Naming.SAVE }) { Text("Save as new") }
      else TextButton({ naming = Naming.CLONE }) { Text("Clone") }
      if (mine != null) { TextButton({ naming = Naming.RENAME }) { Text("Rename") }; TextButton({ deleting = true }) { Text("Delete") } }
    }
  }
  replacing?.let { i ->
    AlertDialog({ replacing = null }, title = { Text("Switch to ${titles[i]}?") }, text = { Text(if (i < RuleSet.entries.size) "This replaces your changes. Effects and combos you made stay." else "This replaces your changes. Save them first if you want to keep them.") },
      confirmButton = { TextButton({ replacing = null; choose(i) }) { Text("Switch") } }, dismissButton = { TextButton({ replacing = null }) { Text("Cancel") } })
  }
  naming?.let { why ->
    var name by remember { mutableStateOf(when (why) { Naming.SAVE -> ""; Naming.CLONE -> "${titles[chosen]} copy".take(24); Naming.RENAME -> mine!!.name }) }
    val taken = name.trim() in titles && !(why == Naming.RENAME && name.trim() == mine?.name)
    AlertDialog({ naming = null }, title = { Text(when (why) { Naming.SAVE -> "Save rule set"; Naming.CLONE -> "Clone ${titles[chosen]}"; Naming.RENAME -> "Rename" }) },
      text = { OutlinedTextField(name, { name = it.take(24) }, label = { Text("Name") }, singleLine = true, isError = taken, supportingText = if (taken) ({ Text("That name is taken") }) else null) },
      confirmButton = { TextButton({ naming = null; if (why == Naming.RENAME) shelf.rename(mine!!.name, name) else shelf.save(name) }, enabled = name.isNotBlank() && !taken) { Text("Save") } },
      dismissButton = { TextButton({ naming = null }) { Text("Cancel") } })
  }
  if (deleting && mine != null) AlertDialog({ deleting = false }, title = { Text("Delete ${mine.name}?") }, text = { Text("The rules stay as they are until you change them.") },
    confirmButton = { TextButton({ deleting = false; shelf.delete(mine.name) }) { Text("Delete") } }, dismissButton = { TextButton({ deleting = false }) { Text("Cancel") } })
}

private fun GameConfig.withCombo(r: ComboRule): GameConfig {
  val all = modules.customCombos
  return copy(modules = modules.copy(customCombos = if (all.any { it.id == r.id }) all.map { if (it.id == r.id) r else it } else all + r))
}

/** Replaces the effect with the same ID, or adds a new one to those that can appear. */
private fun GameConfig.withEffect(e: FieldEffect): GameConfig {
  val p = modules.fieldEffects
  val next = if (p.custom.any { it.id == e.id }) p.copy(custom = p.custom.map { if (it.id == e.id) e else it })
  else p.copy(custom = p.custom + e, pool = if (p.find(e.id) == null) p.pool + e.id else p.pool)
  return copy(modules = modules.copy(fieldEffects = next))
}

@Composable
private fun JsonPage(config: GameConfig, onClose: () -> Unit, onApply: (GameConfig) -> Unit) {
  var text by remember { mutableStateOf(ConfigJson.encode(config)) }
  var problem by remember { mutableStateOf<String?>(null) }
  BackHandler(onBack = onClose)
  Page {
    Header("Rules as JSON", onClose, "Cancel") {
      TextButton({
        try { onApply(ConfigJson.decode(text)) } catch (e: IllegalArgumentException) {
          problem = "Can't read this: ${e.message?.lineSequence()?.first()?.take(120)}"
        }
      }) { Text("Apply") }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
      Text(problem ?: "Copy this to share your rules, or paste someone else's.", color = if (problem != null) MaterialTheme.colorScheme.error else Muted)
      OutlinedTextField(text, { text = it; problem = null }, Modifier.fillMaxWidth().weight(1f).padding(vertical = 12.dp),
        textStyle = MaterialTheme.typography.bodySmall, isError = problem != null)
    }
  }
}

/** Guests can look, not touch. */
@Composable
fun RulesReadOnly(config: GameConfig, onClose: () -> Unit) {
  BackHandler(onBack = onClose)
  Page {
    Header("Rules", onClose)
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { RulesEditor(config, null, {}) {} }
  }
}

internal fun Enum<*>.words() = name.lowercase().replace('_', ' ').replaceFirstChar(Char::uppercase)

private val ReturnMode.text get() = when (this) {
  ReturnMode.ALL_TO_HAND -> "Takes all cards back, draws as many"
  ReturnMode.ACTION_STAYS -> "Action cards stay, draws the stack size"
  ReturnMode.ACTION_STAYS_BUT_DRAW -> "Action cards stay, draws one for each"
  ReturnMode.TOP_STAYS_REST_RETURN -> "Visible card stays, draws the stack size"
}
private val StackConnect.text get() = when (this) {
  StackConnect.ANY_CARD -> "Any card in it"; StackConnect.VISIBLE_CARD -> "The visible card"; StackConnect.BOTTOM_CARD -> "The bottom card"
}
private val CatchReward.text get() = when (this) {
  CatchReward.NONE -> "Nothing"; CatchReward.TAKE_TURN -> "Takes the turn"; CatchReward.DISCARD -> "Discards a card"; CatchReward.TAKE_TURN_AND_DISCARD -> "Both"
}
private val PlayAfterDraw.text get() = when (this) {
  PlayAfterDraw.ANY_CARD -> "Any card"; PlayAfterDraw.DRAWN_CARD -> "Only the drawn card"; PlayAfterDraw.NONE -> "Nothing, turn ends"
}
private val CapMode.text get() = when (this) {
  CapMode.UNCAPPED -> "No cap"; CapMode.CAPPED -> "Both capped"; CapMode.GAMBLER_EXEMPT_CAP -> "Only contestor capped"
}
private val ContestPenalty.text get() = when (this) {
  ContestPenalty.SAME_AS_DRAW_OR_FIXED -> "Draw stack or fixed"; ContestPenalty.STACK_SIZE -> "Stack size"; ContestPenalty.FIXED -> "Always fixed"
}
private val StraightPunishment.text get() = when (this) {
  StraightPunishment.CLAIMED_NEXT_RANK -> "Next rank"
  StraightPunishment.NEXT_RANK_PLUS_LEN -> "Top rank + length"
  StraightPunishment.MAX_CARD_IN_STACK -> "Highest card + 1"
  StraightPunishment.MISMATCH_COUNT_X_K -> "Wrong cards × factor"
  StraightPunishment.HAND_DUMP_TAX -> "Half the stack"
}

@Composable
private fun RulesEditor(c: GameConfig, set: ((GameConfig) -> Unit)?, onCombo: (ComboRule) -> Unit, onEdit: (FieldEffect) -> Unit) {
  val m = c.modules
  fun modules(f: Modules) { set?.invoke(c.copy(modules = f)) }
  val on = set != null

  Fold("Base game", "Starting hand, drawing, +2 and +4") {
    val b = c.baseRules
    fun up(n: BaseRules) { set?.invoke(c.copy(baseRules = n)) }
    Stepper("Starting hand", b.startingHand, 3..12, on) { up(b.copy(startingHand = it)) }
    Toggle("Stack draw cards", "Answer +2 and +4 with your own", b.drawStacking, on) { up(b.copy(drawStacking = it)) }
    Unfolding(b.drawStacking) { Toggle("+2 can answer +4", null, b.draw2OnDraw4, on) { up(b.copy(draw2OnDraw4 = it)) } }
    Toggle("Drawing the stack ends the turn", null, b.drawSkipsTurn, on) { up(b.copy(drawSkipsTurn = it)) }
    Stepper("Cards you draw", b.drawCount, 1..5, on) { up(b.copy(drawCount = it)) }
    Toggle("Play on after someone is done", "Until only one player still has cards", b.playOn, on) { up(b.copy(playOn = it)) }
    Unfolding(b.playOn || c.elimination.enabled) { Toggle("Whoever is done sees all hands", null, b.spectatorsSeeHands, on) { up(b.copy(spectatorsSeeHands = it)) } }
    Options("After drawing, you may play", PlayAfterDraw.entries, b.playAfterDraw, { it.text }, on) { up(b.copy(playAfterDraw = it)) }
    Stepper("Extra draw for contesting a real draw stack", b.contestorPoolBonus, 0..10, on) { up(b.copy(contestorPoolBonus = it)) }
    Stepper("Caught draw bluff multiplier", b.punishmentMultiplierOnStack, 1..5, on, "×") { up(b.copy(punishmentMultiplierOnStack = it)) }
    Stepper("Most cards from that penalty", b.drawStackPenaltyCap, 0..50, on, zero = "No limit") { up(b.copy(drawStackPenaltyCap = it)) }
  }
  Fold("Deck", "${c.deck.size} cards in ${c.deck.colors} colors. More colors and action cards") {
    val d = c.deck
    fun up(n: DeckRules) { set?.invoke(c.copy(deck = n)) }
    Stepper("Colors", d.colors, 4..7, on) { up(d.copy(colors = it)) }
    Row(Modifier.padding(vertical = 6.dp), Arrangement.spacedBy(8.dp)) { d.palette.forEach { CardFace(Card(0, it, Rank.N1), 30.dp) } }
    Text("Copies of each extra card, per color", color = Muted, style = MaterialTheme.typography.bodyMedium)
    ExtraCard(Rank.AGAIN, "Take another turn", d.again, on) { up(d.copy(again = it)) }
    ExtraCard(Rank.SHIELD, "Cancels a draw stack aimed at you", d.shield, on) { up(d.copy(shield = it)) }
    ExtraCard(Rank.DROP, "Discard one more card", d.drop, on) { up(d.copy(drop = it)) }
    ExtraCard(Rank.RAIN, "Everyone else draws 1", d.rain, on) { up(d.copy(rain = it)) }
    ExtraCard(Rank.SWAP, "Swap hands with someone", d.swap, on) { up(d.copy(swap = it)) }
    Unfolding(d.swap > 0) { Stepper("Your hand may be bigger by", c.baseRules.swapMaxGap, 0..30, on, zero = "Any") { set?.invoke(c.copy(baseRules = c.baseRules.copy(swapMaxGap = it))) } }
  }
  Fold("Too many cards", if (c.elimination.enabled) "More than ${c.elimination.maxHand} cards and you're out" else "Off. Can put players out") {
    val e = c.elimination
    fun up(n: Elimination) { set?.invoke(c.copy(elimination = n)) }
    Toggle("Too many cards put you out", null, e.enabled, on) { up(e.copy(enabled = it)) }
    Unfolding(e.enabled) {
      Stepper("Most cards in hand", e.maxHand, 10..60, on) { up(e.copy(maxHand = it)) }
      Options("With more than that", TooMany.entries, e.tooMany, { when (it) { TooMany.OUT -> "Out, cards go under the pile"; TooMany.GIVE_ACTIONS -> "Out, others get the action cards"; TooMany.RETURN_ACTIONS -> "Return action cards, lose a turn" } }, on) { up(e.copy(tooMany = it)) }
      if (e.tooMany == TooMany.RETURN_ACTIONS) Text("Whoever still has too many cards after that is out.", color = Muted, style = MaterialTheme.typography.bodySmall)
      Row(verticalAlignment = Alignment.CenterVertically) {
        CardFace(Card(0, null, Rank.TOTEM), 34.dp)
        Column(Modifier.weight(1f).padding(start = 12.dp)) { Toggle("Totem", "One card in the deck. It saves its holder once, but whoever is seen with it is out", c.deck.totem, on) { set?.invoke(c.copy(deck = c.deck.copy(totem = it))) } }
      }
      Unfolding(c.deck.totem) { Stepper("Cards the Totem leaves you", e.totemKeeps, 3..e.maxHand, on) { up(e.copy(totemKeeps = it)) } }
    }
  }
  Fold("Stacks and contests", "Bluffing and what it costs") {
    val s = m.stackBluffing
    fun up(n: StackBluffing) = modules(m.copy(stackBluffing = n))
    Toggle("Bluffing", "Off: stacks are open and must be real", s.enabled, on) { up(s.copy(enabled = it)) }
    Stepper("Largest stack", s.maxStackSize, 2..10, on) { up(s.copy(maxStackSize = it)) }
    Options("What must match the pile", StackConnect.entries, s.connect, { it.text }, on) { up(s.copy(connect = it)) }
    Unfolding(s.enabled) {
      Toggle("A stack that doesn't match is a bluff", "You can lie about matching too. Off: a true claim that doesn't match can't be played", s.mismatchIsBluff, on) { up(s.copy(mismatchIsBluff = it)) }
      Options("Reward for catching a bluff", CatchReward.entries, s.catchReward, { it.text }, on) { up(s.copy(catchReward = it)) }
      Options("When a bluffer is caught", ReturnMode.entries, s.returnMode, { it.text }, on) { up(s.copy(returnMode = it)) }
      Unfolding(s.returnMode == ReturnMode.ACTION_STAYS || s.returnMode == ReturnMode.ACTION_STAYS_BUT_DRAW) { Toggle("Action cards left behind take effect", null, s.caughtActionsTakeEffect, on) { up(s.copy(caughtActionsTakeEffect = it)) } }
      Stepper("Everything a caught bluffer draws", s.bluffPenaltyPercent, 25..400, on, "%", 25) { up(s.copy(bluffPenaltyPercent = it)) }
      Stepper("Caught bluffer draws at least", s.minCheaterDraw, 0..10, on) { up(s.copy(minCheaterDraw = it)) }
      Options("Wrong contest costs", ContestPenalty.entries, s.contestPenaltyMode, { it.text }, on) { up(s.copy(contestPenaltyMode = it)) }
      Unfolding(s.contestPenaltyMode != ContestPenalty.STACK_SIZE) { Stepper("Fixed contest draw", s.fixedContestDraw, 0..20, on) { up(s.copy(fixedContestDraw = it)) } }
      Options("Draw cap", CapMode.entries, s.capMode, { it.text }, on) { up(s.copy(capMode = it)) }
      Unfolding(s.capMode != CapMode.UNCAPPED) {
        Stepper("Cap", s.drawCap, 1..20, on) { up(s.copy(drawCap = it)) }
        Toggle("Cap covers combos too", "Straight, jackpot and draw stack penalties", s.capComboPenalties, on) { up(s.copy(capComboPenalties = it)) }
      }
      Options("Reward for surviving a contest", ValidStackReward.entries, s.validStackReward, { it.words() }, on) { up(s.copy(validStackReward = it)) }
    }
  }
  Fold("Your own combos", if (m.customCombos.isEmpty()) "Make up a stack nobody has seen before" else m.customCombos.joinToString { it.name }) {
    if (m.customCombos.isEmpty()) Text(if (on) "Choose which cards it takes, what it does, and what it costs to lie about it." else "None in this game.", color = Muted, style = MaterialTheme.typography.bodyMedium)
    fun up(n: List<ComboRule>) = modules(m.copy(customCombos = n))
    m.customCombos.forEach { r ->
      Column(Modifier.fillMaxWidth().padding(top = 10.dp)) {
        ComboSummary(r, m.fieldEffects, c.deck)
        Row(verticalAlignment = Alignment.CenterVertically) {
          Box(Modifier.weight(1f)) { Chip("In the game", r.enabled, on) { up(m.customCombos.map { if (it.id == r.id) r.copy(enabled = !r.enabled) else it }) } }
          if (on) TextButton({ onCombo(r) }) { Text("Edit") }
          if (on) TextButton({ up(m.customCombos.filter { it.id != r.id }) }) { Text("Delete") }
        }
      }
    }
    if (on) {
      fun fresh(r: ComboRule) = onCombo(r.copy(id = "combo_${UUID.randomUUID().toString().take(8)}"))
      TextButton({ fresh(ComboRule("", "", numbers = NumberPattern.SAME, results = listOf(EffectSpec()))) }) { Text("Create your own combo") }
      Text("Or change one of these", color = Muted, style = MaterialTheme.typography.bodyMedium)
      FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { ComboIdeas.all.forEach { idea -> Chip(idea.name, false, true) { fresh(idea) } } }
    }
  }
  Fold("Combos", "Same digit, color or action") {
    val k = m.combos
    fun up(n: Combos) = modules(m.copy(combos = n))
    Toggle("Same digit", null, k.sameDigit, on) { up(k.copy(sameDigit = it)) }
    Toggle("Same color", null, k.sameColor, on) { up(k.copy(sameColor = it)) }
    Toggle("Same action", null, k.sameAction, on) { up(k.copy(sameAction = it)) }
    Unfolding(k.sameAction) { Toggle("Same action adds up", "Off: only the visible card takes effect", k.sameActionMultiplies, on) { up(k.copy(sameActionMultiplies = it)) } }
    Toggle("Big stacks skip the next player", "Any true or unchallenged stack, even just one color", k.bigComboReward, on) { up(k.copy(bigComboReward = it)) }
    Unfolding(k.bigComboReward) { Stepper("Cards in a big combo", k.rewardMinCards, 2..10, on) { up(k.copy(rewardMinCards = it)) } }
  }
  Fold("Poker hands", "Straights and full house") {
    val p = m.pokerHands
    fun up(n: PokerHands) = modules(m.copy(pokerHands = n))
    Toggle("Poker hands", null, p.enabled, on) { up(p.copy(enabled = it)) }
    Unfolding(p.enabled) {
      Options("Reward", PokerReward.entries, p.reward, { it.words() }, on) { up(p.copy(reward = it)) }
      Stepper("Shortest straight", p.minCards, 3..6, on) { up(p.copy(minCards = it)) }
      Toggle("Four of a kind", "Like 4 × 6, but wilds and the pile card can be part of it", p.fourOfAKind, on) { up(p.copy(fourOfAKind = it)) }
      Toggle("The pile card can count", null, p.allowTopPileCard, on) { up(p.copy(allowTopPileCard = it)) }
      Toggle("Wilds are jokers", null, p.wildsAsJokers, on) { up(p.copy(wildsAsJokers = it)) }
      Options("Fake straight costs", StraightPunishment.entries, p.straightPunishmentMode, { it.text }, on) { up(p.copy(straightPunishmentMode = it)) }
      Unfolding(p.straightPunishmentMode == StraightPunishment.MISMATCH_COUNT_X_K) { Stepper("Factor", p.mismatchK, 1..10, on, "×") { up(p.copy(mismatchK = it)) } }
    }
  }
  Fold("Jackpot 7-7-7", "Reward and penalty") {
    val j = m.jackpot
    fun up(n: Jackpot) = modules(m.copy(jackpot = n))
    Toggle("Jackpot", null, j.enabled, on) { up(j.copy(enabled = it)) }
    Unfolding(j.enabled) {
      Options("Reward", JackpotReward.entries, j.reward, { it.words() }, on) { up(j.copy(reward = it)) }
      Stepper("Contest penalty", j.cheaterDraw, 0..20, on) { up(j.copy(cheaterDraw = it)) }
      Toggle("Both sides always draw", "Whoever was right", j.bothDrawOnContest, on) { up(j.copy(bothDrawOnContest = it)) }
      Toggle("Same penalty for both sides", null, j.symmetricOnContest, on) { up(j.copy(symmetricOnContest = it)) }
      Unfolding(!j.symmetricOnContest) { Stepper("Wrong contestor draws", j.contestorDraw, 0..20, on) { up(j.copy(contestorDraw = it)) } }
    }
  }
  Fold("Shapes", "Four 4s, five 5s, six 6s…") {
    val q = m.square
    fun up(n: Square) = modules(m.copy(square = n))
    Toggle("Shapes", "Losing a contest costs the size times itself", q.enabled, on) { up(q.copy(enabled = it)) }
    Unfolding(q.enabled) {
      Stepper("Smallest", q.smallest, 3..9, on) { up(q.copy(smallest = it, largest = maxOf(it, q.largest))) }
      Stepper("Largest", q.largest, 3..9, on) { up(q.copy(largest = it, smallest = minOf(it, q.smallest))) }
      Toggle("Any number", "Off: only four 4s, five 5s and so on", q.anyNumber, on) { up(q.copy(anyNumber = it)) }
      Options("Reward", JackpotReward.entries, q.reward, { if (it == JackpotReward.DISCARD_EXTRA) "Discard as many again" else it.words() }, on) { up(q.copy(reward = it)) }
      Stepper("Most cards to draw", q.maxDraw, 0..64, on, zero = "No limit", step = 4) { up(q.copy(maxDraw = it)) }
      Toggle("Wrong contest costs less", "Only the size: 6 for six 6s, not 36", q.lightContest, on) { up(q.copy(lightContest = it)) }
      Toggle("Both sides always draw", "Whoever was right", q.bothDrawOnContest, on) { up(q.copy(bothDrawOnContest = it)) }
    }
  }
  Fold("Ichi", "The last-card race and the guess") {
    val i = m.ichi
    fun up(n: IchiRules) = modules(m.copy(ichi = n))
    Toggle("Ichi call", "A race when someone reaches 1 card", i.enabled, on) { up(i.copy(enabled = it)) }
    Unfolding(i.enabled) {
      Stepper("Opponents draw", i.opponentDraw, 0..10, on) { up(i.copy(opponentDraw = it)) }
      Toggle("Guess challenge", "Opponents who call first guess the card", i.guessChallenge, on) { up(i.copy(guessChallenge = it)) }
      Unfolding(i.guessChallenge) {
        Options("Who guesses", GuessMode.entries, i.guessMode, { if (it == GuessMode.MAJORITY) "Everyone, majority wins" else "Only the caller" }, on) { up(i.copy(guessMode = it)) }
        Toggle("Skip, Reverse and +2 are \"action\"", "Off: only wilds are, and the others have a color", i.coloredActionsAreAction, on) { up(i.copy(coloredActionsAreAction = it)) }
        Stepper("Draw if both are right", i.bothRightDraw, 0..10, on) { up(i.copy(bothRightDraw = it)) }
        Stepper("Draw if one is right", i.oneRightDraw, 0..10, on) { up(i.copy(oneRightDraw = it)) }
      }
    }
  }
  Fold("Timers", "Time for turns, contests and guesses") {
    val t = c.timers
    fun up(n: Timers) { set?.invoke(c.copy(timers = n)) }
    Toggle("Timers", "Off: the game waits for everyone", t.enabled, on) { up(t.copy(enabled = it)) }
    Unfolding(t.enabled) {
      Stepper("Turn", t.turnSeconds, 5..120, on, " s", 5) { up(t.copy(turnSeconds = it)) }
      Stepper("Contest window", t.contestWindowSeconds, 2..30, on, " s") { up(t.copy(contestWindowSeconds = it)) }
      Stepper("Ichi window", t.ichiWindowSeconds, 2..15, on, " s") { up(t.copy(ichiWindowSeconds = it)) }
      Stepper("Guess", t.guessSeconds, 5..60, on, " s", 5) { up(t.copy(guessSeconds = it)) }
      Options("When a turn runs out", TimeoutAction.entries, t.timeoutAction, { if (it == TimeoutAction.AUTO_DRAW_AND_PASS) "Draw and pass" else "Play a random card" }, on) { up(t.copy(timeoutAction = it)) }
      Toggle("Speed blitz", "Turn time halves every ${t.blitzEveryRounds} rounds", t.speedBlitz, on) { up(t.copy(speedBlitz = it)) }
      Unfolding(t.speedBlitz) { Stepper("Rounds between cuts", t.blitzEveryRounds, 1..50, on) { up(t.copy(blitzEveryRounds = it)) } }
      Toggle("Sudden death", "Two timeouts in a row cost cards", t.suddenDeath, on) { up(t.copy(suddenDeath = it)) }
      Unfolding(t.suddenDeath) { Stepper("Sudden death draw", t.suddenDeathDraw, 1..10, on) { up(t.copy(suddenDeathDraw = it)) } }
    }
  }
  Fold("Field effects", "Rules that come and go. Make your own") {
    val p = m.fieldEffects
    fun up(n: FieldEffects) = modules(m.copy(fieldEffects = n))
    Toggle("Field effects", null, p.enabled, on) { up(p.copy(enabled = it)) }
    Unfolding(p.enabled) {
      Stepper("Main effects at once", p.maxActive, 1..4, on) { up(p.copy(maxActive = it)) }
      Toggle("Side effects can join in", "Those that take no slot", p.allowStacking, on) { up(p.copy(allowStacking = it)) }
      Toggle("Big hands bring a new effect", "Jackpot, shapes and four of a kind", p.comboBringsEffect, on) { up(p.copy(comboBringsEffect = it)) }
      Stepper("New effect every", p.rotateEveryTurns, 0..100, on, " turns", 2, "Never") { up(p.copy(rotateEveryTurns = it)) }
      p.catalogue.forEach { e ->
        val custom = p.custom.any { it.id == e.id }
        Column(Modifier.fillMaxWidth().padding(top = 10.dp)) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Text(e.name, Modifier.weight(1f), fontWeight = FontWeight.Bold)
            if (on) TextButton({ onEdit(e) }) { Text("Edit") }
            if (custom && on && Presets.all.any { it.id == e.id }) TextButton({ up(p.copy(custom = p.custom.filter { it.id != e.id })) }) { Text("Restore") }
            else if (custom && on) {
              TextButton({ up(p.copy(custom = p.custom.filter { it.id != e.id }, active = p.active - e.id, pool = p.pool - e.id)) }) { Text("Delete") }
            }
          }
          Text(e.description, color = Muted, style = MaterialTheme.typography.bodyMedium)
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("From the start", e.id in p.active, on) { up(p.copy(active = p.active.flip(e.id))) }
            Chip("Can appear", e.id in p.pool, on) { up(p.copy(pool = p.pool.flip(e.id))) }
          }
        }
      }
      if (on) TextButton({ onEdit(FieldEffect("custom_${UUID.randomUUID().toString().take(8)}", "", triggerHook = Hook.ON_CARD_PLAYED, effect = EffectSpec(), duration = EffectDuration(DurationMode.TURNS, 6))) }) { Text("Create your own effect") }
    }
  }
}

private fun List<String>.flip(id: String) = if (id in this) this - id else this + id

/** When nobody is in the middle of a play that a bonus turn could follow. */
private val noExtraTurn = setOf(Hook.ON_TURN_START, Hook.ON_WRONG_CONTEST)

/** Plain-language summary, also stored as the effect's description. */
fun describeEffect(e: FieldEffect): String {
  val parts = mutableListOf<String>()
  e.effect?.takeIf { e.triggerHook != Hook.NONE }?.let { s ->
    val card = listOfNotNull(e.condition.cardColor?.name?.lowercase(), when (e.condition.cardKind) { CardKind.ANY -> null; CardKind.NUMBER -> "number"; CardKind.ACTION -> "action" }, "card").joinToString(" ")
    val size = if (e.condition.minCards > 1) " in a stack of ${e.condition.minCards}+" else ""
    val what = describeResult(s, "that player")
    parts += when (e.triggerHook) {
      Hook.ON_CARD_PLAYED -> "Playing a $card$size: $what."
      Hook.ON_STACK_PLAYED -> "Stacking with a visible $card$size: $what."
      Hook.ON_CHEATER_CAUGHT -> "Getting caught bluffing: $what."
      Hook.ON_WRONG_CONTEST -> "Contesting a stack that was true: $what."
      Hook.ON_TURN_START -> "Starting a turn: $what."
      Hook.NONE -> ""
    }
  }
  val o = e.overrides
  if (o.contestsDisabled) parts += "No contests."
  if (o.onlyNextPlayerContests) parts += "Only the next player may contest."
  if (o.pairedColors) parts += "Red matches Blue, Green matches Yellow."
  if (o.swappedColors) parts += "Red goes only on Blue, Green only on Yellow, and the other way round."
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
fun EffectEditor(start: FieldEffect, others: List<FieldEffect> = Presets.all, onClose: () -> Unit, onSave: (FieldEffect) -> Unit) {
  BackHandler(onBack = onClose)
  var e by remember { mutableStateOf(start) }
  val summary = describeEffect(e)
  Page {
    Header("Your effect", onClose, "Cancel") {
      TextButton({ onSave(e.copy(name = e.name.trim(), description = summary)) }, enabled = e.name.isNotBlank() && summary.isNotEmpty()) { Text("Save") }
    }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      OutlinedTextField(e.name, { e = e.copy(name = it.take(24)) }, Modifier.fillMaxWidth(), label = { Text("Name") }, singleLine = true)
      Changing(summary, { _, _ -> Fade }, Modifier.animateContentSize(tween(220, easing = Landing)), Alignment.TopStart) {
        Text(it.ifEmpty { "Pick a trigger or a rule change." }, Modifier.fillMaxWidth(), color = if (it.isEmpty()) MaterialTheme.colorScheme.error else Paper)
      }
      Section("Trigger") {
        Options("When", Hook.entries, e.triggerHook, { when (it) { Hook.NONE -> "Never"; Hook.ON_CARD_PLAYED -> "Any play"; Hook.ON_STACK_PLAYED -> "Stack played"; Hook.ON_CHEATER_CAUGHT -> "Bluffer caught"; Hook.ON_WRONG_CONTEST -> "Wrong contest"; Hook.ON_TURN_START -> "Turn starts" } }, true) {
          e = e.copy(triggerHook = it, effect = e.effect ?: EffectSpec()).let { n -> if (it in noExtraTurn && n.effect?.action == EffectAction.EXTRA_TURN) n.copy(effect = EffectSpec()) else n }
        }
        Unfolding(e.triggerHook != Hook.NONE && e.triggerHook != Hook.ON_TURN_START) {
          val k = e.condition
          Options("Visible card color", listOf<CardColor?>(null) + LocalPalette.current, k.cardColor, { it?.label ?: "Any" }, true) { e = e.copy(condition = k.copy(cardColor = it)) }
          Options("Visible card type", CardKind.entries, k.cardKind, { it.words() }, true) { e = e.copy(condition = k.copy(cardKind = it)) }
          Stepper("Cards played, at least", k.minCards, 1..10, true) { e = e.copy(condition = k.copy(minCards = it)) }
        }
      }
      Unfolding(e.triggerHook != Hook.NONE) { Section("Result") {
        val s = e.effect ?: EffectSpec()
        ResultOptions(s, e.triggerHook !in noExtraTurn) { e = e.copy(effect = it) }
      } }
      Section("Rule changes while active") {
        val o = e.overrides
        fun up(n: Overrides) { e = e.copy(overrides = n) }
        Toggle("No contests", null, o.contestsDisabled, true) { up(o.copy(contestsDisabled = it)) }
        Toggle("Only the next player contests", null, o.onlyNextPlayerContests, true) { up(o.copy(onlyNextPlayerContests = it)) }
        Toggle("Paired colors", null, o.pairedColors, true) { up(o.copy(pairedColors = it)) }
        Toggle("Swapped colors", null, o.swappedColors, true) { up(o.copy(swappedColors = it)) }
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
      Section("Field") {
        Toggle("Main effect", "Replaces another one. Off: a side effect that joins in", e.type == FieldType.MAIN, true) { e = e.copy(type = if (it) FieldType.MAIN else FieldType.SIDE) }
        val turns = if (e.duration.mode == DurationMode.TURNS) e.duration.value else 0
        Stepper("Lasts", turns, 0..99, true, " turns", zero = "Until replaced") { e = e.copy(duration = if (it == 0) EffectDuration() else EffectDuration(DurationMode.TURNS, it)) }
        Unfolding(turns > 0) { Options("Then comes", listOf<FieldEffect?>(null) + others.filter { it.id != e.id }, others.firstOrNull { it.id == e.followedBy }, { it?.name ?: "Nothing" }, true) { e = e.copy(followedBy = it?.id) } }
      }
    }
  }
}

// ---- Rows ----

@Composable
internal fun Section(title: String, content: @Composable ColumnScope.() -> Unit) = Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), color = InkRaised, contentColor = Paper) {
  Column(Modifier.padding(16.dp)) {
    Text(title, Modifier.padding(bottom = 4.dp), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Black)
    content()
  }
}

/** A section that starts closed, so the page reads as a table of contents. */
@Composable
private fun ExtraCard(rank: Rank, does: String, copies: Int, on: Boolean, onChange: (Int) -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) {
  CardFace(Card(0, CardColor.BLUE, rank), 34.dp)
  Column(Modifier.weight(1f).padding(start = 12.dp, top = 4.dp, bottom = 4.dp)) {
    Stepper(rank.label, copies, 0..2, on, zero = "None", onChange = onChange)
    Text(does, color = Muted, style = MaterialTheme.typography.bodySmall)
  }
}

@Composable
private fun Fold(title: String, summary: String, content: @Composable ColumnScope.() -> Unit) = Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), color = InkRaised, contentColor = Paper) {
  var open by rememberSaveable(title) { mutableStateOf(false) }
  val turn = animateFloatAsState(if (open) 1f else 0f, spring(.55f, 420f), label = "chevron")
  Column {
    Row(Modifier.fillMaxWidth().clickable(onClickLabel = if (open) "Close" else "Open", role = Role.Button) { open = !open }.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
      Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Black)
        Text(summary, color = Muted, style = MaterialTheme.typography.bodyMedium)
      }
      Canvas(Modifier.padding(start = 16.dp, end = 4.dp).size(16.dp).graphicsLayer { rotationZ = 180 * turn.value }) {
        val tip = Offset(center.x, size.height * .72f)
        drawLine(Muted, Offset(0f, size.height * .3f), tip, 2.5.dp.toPx(), StrokeCap.Round)
        drawLine(Muted, tip, Offset(size.width, size.height * .3f), 2.5.dp.toPx(), StrokeCap.Round)
      }
    }
    Unfolding(open) { Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp), content = content) }
  }
}

@Composable
internal fun Toggle(title: String, detail: String?, value: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
  val haptics = LocalHapticFeedback.current
  Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).toggleable(value, enabled, Role.Switch) {
    haptics.performHapticFeedback(if (it) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff)
    onChange(it)
  }, verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f).padding(end = 12.dp)) {
      Text(title)
      if (detail != null) Text(detail, color = Muted, style = MaterialTheme.typography.bodySmall)
    }
    Switch(value, null, enabled = enabled)
  }
}

@Composable
internal fun Stepper(title: String, value: Int, range: IntRange, enabled: Boolean, unit: String = "", step: Int = 1, zero: String? = null, onChange: (Int) -> Unit) =
  Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
    Text(title, Modifier.weight(1f).padding(end = 8.dp))
    if (enabled) StepButton("−", "Less: $title", value > range.first) { onChange((value - step).coerceIn(range)) }
    Changing(value, { from, to -> Roll(if (to > from) 1 else -1) }) {
      Text(if (it == 0 && zero != null) zero else if (unit == "×") "×$it" else "$it$unit", Modifier.widthIn(min = 52.dp).padding(horizontal = 4.dp), textAlign = TextAlign.Center, fontWeight = FontWeight.Bold)
    }
    if (enabled) StepButton("+", "More: $title", value < range.last) { onChange((value + step).coerceIn(range)) }
  }

@Composable
private fun StepButton(sign: String, says: String, enabled: Boolean, onClick: () -> Unit) {
  val source = remember { MutableInteractionSource() }
  FilledTonalIconButton(onClick, Modifier.semantics { contentDescription = says }.squash(source), enabled = enabled, interactionSource = source) { Text(sign) }
}

@Composable
internal fun <T> Options(title: String, all: List<T>, value: T, label: (T) -> String, enabled: Boolean, onChange: (T) -> Unit) = Column(Modifier.padding(vertical = 6.dp)) {
  Text(title)
  Choices(all, all.indexOf(value), label, enabled, onChange)
}

/** One of several. The choice is marked by a slip of paper that moves from one to the other; with [chosen] at -1 there is none. */
@Composable
private fun <T> Choices(all: List<T>, chosen: Int, label: (T) -> String, enabled: Boolean, onChange: (T) -> Unit) {
  val places = remember { mutableStateMapOf<Int, Rect>() }
  val inset = with(LocalDensity.current) { 6.dp.toPx() }
  val slip = remember { Animatable(Rect.Zero, Rect.VectorConverter) }
  val shown = animateFloatAsState(if (chosen < 0) 0f else 1f, tween(180), label = "slip")
  val goal = places[chosen]
  LaunchedEffect(goal) { if (goal != null) if (slip.value == Rect.Zero || shown.value < .1f) slip.snapTo(goal) else slip.animateTo(goal, spring(.72f, 520f)) }
  FlowRow(Modifier.selectableGroup().drawBehind {
    val at = slip.value.takeIf { it != Rect.Zero } ?: goal ?: return@drawBehind
    drawRoundRect(Paper, at.topLeft, at.size, CornerRadius(10.dp.toPx()), alpha = shown.value * if (enabled) 1f else .7f)
  }, Arrangement.spacedBy(8.dp)) {
    all.forEachIndexed { i, option ->
      val source = remember { MutableInteractionSource() }
      val ink by animateColorAsState(if (i == chosen) Ink else Muted, tween(160), label = "option")
      val shape = RoundedCornerShape(10.dp)
      Box(Modifier.onPlaced { places[i] = it.boundsInParent().run { copy(top = top + inset, bottom = bottom - inset) } }
        .heightIn(min = 48.dp).selectable(i == chosen, source, null, enabled, Role.RadioButton) { onChange(option) }.padding(vertical = 6.dp).squash(source)
        .border(1.dp, InkHigh, shape).clip(shape).indication(source, LocalIndication.current).padding(horizontal = 14.dp, vertical = 4.dp), contentAlignment = Alignment.Center) {
        Text(label(option), color = ink, style = MaterialTheme.typography.labelLarge)
      }
    }
  }
}

/** Something that is on or off by itself. */
@Composable
internal fun Chip(text: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
  val check = animateFloatAsState(if (selected) 1f else 0f, tween(if (selected) 320 else 120, easing = LinearEasing), label = "check")
  FilterChip(selected, { if (enabled) onClick() }, { Text(text) }, Modifier.animateContentSize(tween(220, easing = Landing)), enabled = enabled || selected,
    leadingIcon = if (selected) ({ Canvas(Modifier.size(14.dp)) { inkCheck(Good, check.value) } }) else null)
}
