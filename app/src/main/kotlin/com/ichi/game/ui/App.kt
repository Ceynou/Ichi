package com.ichi.game.ui

import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import com.ichi.game.NearbyTable
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ichi.core.Card
import com.ichi.core.CardColor
import com.ichi.core.GameEngine
import com.ichi.core.HostSession
import com.ichi.core.Link
import com.ichi.core.LobbyPlayer
import com.ichi.core.Rank
import com.ichi.core.DeckRules
import com.ichi.core.RuleSet
import com.ichi.core.Session
import com.ichi.core.SessionState
import com.ichi.game.AppModel
import com.ichi.game.FoundTable
import com.ichi.game.Screen
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random

/** Centers phone-width content on wide screens and keeps it clear of system bars and the keyboard. */
@Composable
fun Page(modifier: Modifier = Modifier, over: @Composable () -> Unit = {}, under: @Composable () -> Unit = {}, content: @Composable ColumnScope.() -> Unit) = Surface(Modifier.fillMaxSize()) {
  under()
  Box(Modifier.fillMaxSize().safeDrawingPadding().imePadding(), contentAlignment = Alignment.TopCenter) {
    Column(modifier.widthIn(max = 560.dp).fillMaxSize(), content = content)
  }
  // Covers the whole window, so effects can reach its edges.
  over()
}

@Composable
fun Header(title: String, onBack: () -> Unit, backLabel: String = "Back", trailing: @Composable () -> Unit = {}) =
  Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
    TextButton(onBack) { Text(backLabel) }
    Text(title, Modifier.weight(1f).padding(horizontal = 8.dp), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    trailing()
  }

/** One page of the app. A table is part of it, so that the page keeps its own until it is gone. */
private data class Place(val screen: Screen, val seat: Seat? = null, val playing: Boolean = false) {
  val depth get() = when (screen) {
    Screen.HOME -> 0
    Screen.JOIN, Screen.WALKTHROUGH, Screen.REPLAYS -> 1
    Screen.REPLAY -> 5
    Screen.TABLE -> if (playing) 3 else 2
    Screen.RULES, Screen.GUIDE -> 4
  }
}

private data class Seat(val session: Session, val state: State<SessionState>)

private fun turnPage(from: Place, to: Place) = when {
  to.playing && from.screen == Screen.TABLE -> InkOpening
  from.screen == Screen.GUIDE && to.screen == Screen.WALKTHROUGH -> Slide(1)
  else -> Slide(if (to.depth > from.depth) 1 else -1)
}

@Composable
fun IchiApp(model: AppModel = viewModel()) {
  val screen by model.screen.collectAsStateWithLifecycle()
  val session by model.session.collectAsStateWithLifecycle()
  val config by model.config.collectAsStateWithLifecycle()
  val notice by model.notice.collectAsStateWithLifecycle()

  var afterPermission by remember { mutableStateOf<(() -> Unit)?>(null) }
  val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
    if (granted) afterPermission?.invoke()
    else model.notice.value = "Ichi needs local network access to play with nearby phones. You can allow it in Settings, or play with bots."
    afterPermission = null
  }
  fun withNetwork(block: () -> Unit) {
    val missing = model.lan.missingPermission()
    if (missing == null) block() else { afterPermission = block; ask.launch(missing) }
  }

  var afterBluetooth by remember { mutableStateOf<(() -> Unit)?>(null) }
  val turnOn = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { if (model.nearby.isOn) afterBluetooth?.invoke(); afterBluetooth = null }
  fun poweredBluetooth(block: () -> Unit) {
    if (model.nearby.isOn) block()
    else { afterBluetooth = block; try { turnOn.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) } catch (_: RuntimeException) { afterBluetooth = null; model.notice.value = "Turn on Bluetooth first." } }
  }
  val askBluetooth = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
    val block = afterBluetooth
    afterBluetooth = null
    if (granted.values.all { it }) block?.let(::poweredBluetooth) else model.notice.value = "Ichi needs Bluetooth access for that. You can allow it in Settings."
  }
  fun withBluetooth(block: () -> Unit) {
    val missing = model.nearby.missingPermissions()
    if (missing.isEmpty()) poweredBluetooth(block) else { afterBluetooth = block; askBluetooth.launch(missing.toTypedArray()) }
  }

  val seat = key(session) { session?.let { s -> s.state.collectAsStateWithLifecycle().let { remember { Seat(s, it) } } } }
  val playing by remember(seat) { derivedStateOf { seat?.state?.value?.view != null } }
  val shown = remember { arrayOf(Place(Screen.HOME)) }
  // Leaving a table clears the session just before the screen changes; the page stays as it is in between.
  if (screen != Screen.TABLE) shown[0] = Place(screen) else if (seat != null) shown[0] = Place(screen, seat, playing)
  /** Players in the lobby whose card has been dealt. */
  val dealt = remember(seat) { mutableSetOf<Int>() }
  var greeted by rememberSaveable { mutableStateOf(false) }

  Changing(shown[0], ::turnPage, Modifier.fillMaxSize()) { place ->
    when (place.screen) {
      Screen.HOME -> {
        val name by model.name.collectAsStateWithLifecycle()
        val learned by model.learned.collectAsStateWithLifecycle()
        LaunchedEffect(Unit) { greeted = true }
        HomeScreen(name, model::setName, learned, onLearn = { model.screen.value = Screen.WALKTHROUGH }, onGuide = { model.screen.value = Screen.GUIDE },
          onBots = { model.hostTable(3, false) },
          onHost = { withNetwork { model.hostTable(0, true) } },
          onJoin = { withNetwork { model.screen.value = Screen.JOIN } },
          onRules = { model.screen.value = Screen.RULES }, greet = !greeted, onMotion = model::setMotion, onReplays = { model.screen.value = Screen.REPLAYS })
      }
      Screen.JOIN -> {
        BackHandler { model.screen.value = Screen.HOME }
        DisposableEffect(Unit) { model.lan.search(); onDispose { model.lan.stopSearching() } }
        val found by model.lan.found.collectAsStateWithLifecycle()
        val near by model.nearby.found.collectAsStateWithLifecycle()
        var bluetooth by remember { mutableStateOf(model.nearby.available && model.nearby.isOn && model.nearby.missingPermissions().isEmpty()) }
        if (bluetooth) DisposableEffect(Unit) { model.nearby.search(); onDispose { model.nearby.stopSearching() } }
        JoinScreen(found, onBack = { model.screen.value = Screen.HOME }, onJoin = { model.join(it.hosts, it.port) }, onAddress = model::joinByAddress,
          near = near, onNear = model::joinNearby, onBluetooth = if (model.nearby.available && !bluetooth) ({ withBluetooth { bluetooth = true } }) else null)
      }
      Screen.RULES -> {
        val back = { model.screen.value = if (session == null) Screen.HOME else Screen.TABLE }
        BackHandler(onBack = back)
        val presets by model.presets.collectAsStateWithLifecycle()
        val preset by model.preset.collectAsStateWithLifecycle()
        RulesScreen(config, model::setConfig, back, Shelf(presets, preset, model::usePreset, model::savePreset, model::renamePreset, model::deletePreset))
      }
      Screen.REPLAYS -> {
        val games by model.replays.list.collectAsStateWithLifecycle()
        ReplaysScreen(games, { model.screen.value = Screen.HOME }, model::openReplay, model::deleteReplay)
      }
      Screen.REPLAY -> remember { model.replay.value }?.let { ReplayScreen(it, model::closeReplay) }
      Screen.GUIDE -> GuideScreen(config, onBack = { model.screen.value = if (session == null) Screen.HOME else Screen.TABLE },
        onWalkthrough = if (session == null) ({ model.screen.value = Screen.WALKTHROUGH }) else null)
      Screen.WALKTHROUGH -> WalkthroughScreen(
        onPlay = { model.setLearned(); model.hostTable(3, false) },
        onGuide = { model.setLearned(); model.screen.value = Screen.GUIDE },
        onExit = { model.setLearned(); model.screen.value = Screen.HOME })
      Screen.TABLE -> place.seat?.let { (s, live) ->
        val state by live
        val address by model.address.collectAsStateWithLifecycle()
        val host = s as? HostSession
        val recording by s.recording.collectAsStateWithLifecycle()
        val bluetooth by model.nearby.open.collectAsStateWithLifecycle()
        val root = LocalView.current
        DisposableEffect(Unit) { root.keepScreenOn = true; onDispose { root.keepScreenOn = false } }
        LaunchedEffect(state.ended) { state.ended?.let { model.notice.value = it; model.leaveTable() } }
        if (place.playing) {
          GameScreen(state, s.problems, s::act, onLeave = model::leaveTable, onAgain = { host?.startGame() }, onLobby = { host?.backToLobby() },
            onReplay = recording?.let { r -> { model.show(r) } })
        } else {
          BackHandler(onBack = model::leaveTable)
          LobbyScreen(state, address, onLeave = model::leaveTable, onAddBot = { host?.addBot() }, onRemove = { host?.remove(it) },
            onOpen = { withNetwork(model::openToWifi) }, onRules = { model.screen.value = Screen.RULES }, onGuide = { model.screen.value = Screen.GUIDE }, onStart = { host?.startGame() }, dealt,
            bluetooth = bluetooth, onBluetooth = if (model.nearby.available) ({ withBluetooth(model::openToBluetooth) }) else null,
            rules = if (host != null) model.presets.value.firstOrNull { it.name == model.preset.value && it.config == state.config }?.name else null)
        }
      }
    }
  }
  notice?.let { text ->
    AlertDialog(onDismissRequest = { model.notice.value = null }, text = { Text(text) },
      confirmButton = { TextButton({ model.notice.value = null }) { Text("OK") } })
  }
}

/** Plays the welcome only if [greet] is true at first: when the app opens, not on every way back here. */
@Composable
fun HomeScreen(name: String, onName: (String) -> Unit, learned: Boolean, onLearn: () -> Unit, onGuide: () -> Unit, onBots: () -> Unit, onHost: () -> Unit, onJoin: () -> Unit, onRules: () -> Unit, greet: Boolean = false, onMotion: (Boolean) -> Unit = {}, onReplays: () -> Unit = {}) = Page {
  var settings by remember { mutableStateOf(false) }
  if (settings) SettingsDialog { settings = false }
  val welcome = remember { Animatable(if (greet && Stage.motionOn) 0f else 1f) }
  // The system's splash screen still covers the first moments.
  LaunchedEffect(Unit) { if (welcome.value < 1f) { delay(140); welcome.animateTo(1f, tween(1_250, easing = LinearEasing)) } }
  fun Modifier.arrive(place: Int) = arriving(.3f + .06f * place, .58f + .06f * place) { welcome.value }
  Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
    HomeCards(Modifier.padding(top = 16.dp)) { welcome.value }
    val stroke = remember { InkStroke(4) }
    Text("Ichi", Modifier.arriving(.12f, .4f) { welcome.value }.drawBehind {
      with(stroke) { paint(Vermilion, Offset(-size.width * .16f, size.height * .84f), Size(size.width * 1.32f, 15.dp.toPx()), Landing.transform(part(welcome.value, .34f, .8f))) }
    }, fontSize = 64.sp, fontWeight = FontWeight.Black)
    Text("Stack them. Lie about it. Don't get caught.", Modifier.arrive(0), color = Muted, textAlign = TextAlign.Center)
    Spacer(Modifier.height(8.dp))
    if (Motion.offOnPhone && Motion.wanted == null) Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = InkRaised, contentColor = Paper) {
      Column(Modifier.padding(start = 16.dp, top = 14.dp, end = 8.dp, bottom = 4.dp)) {
        Text("Your phone has animations turned off, so cards won't move.", Modifier.padding(end = 8.dp))
        Row(Modifier.align(Alignment.End)) {
          TextButton({ onMotion(false) }) { Text("Keep off") }
          TextButton({ onMotion(true) }) { Text("Turn on in Ichi", fontWeight = FontWeight.Bold) }
        }
      }
    }
    // Newcomers are pointed at the walkthrough until they have seen it.
    if (learned) BigButton("Play with bots", onBots, Modifier.arrive(1))
    else {
      BigButton("Learn to play", onLearn, Modifier.arrive(1))
      SecondButton("Play with bots", onBots, Modifier.arrive(2))
    }
    Text("With friends nearby", Modifier.arrive(3).fillMaxWidth().padding(top = 12.dp), fontWeight = FontWeight.Bold)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      SecondButton("Host a table", onHost, Modifier.weight(1f).arrive(4))
      SecondButton("Join a table", onJoin, Modifier.weight(1f).arrive(4))
    }
    OutlinedTextField(name, onName, Modifier.arrive(5).fillMaxWidth(), label = { Text("Your name") }, placeholder = { Text("Player") }, singleLine = true)
    FlowRow(Modifier.arrive(6), horizontalArrangement = Arrangement.Center) {
      TextButton(onRules) { Text("Edit rules") }
      TextButton(onGuide) { Text("How to play") }
      TextButton(onReplays) { Text("Replays") }
      TextButton({ settings = true }) { Text("Settings") }
    }
    if (Motion.offOnPhone) Motion.wanted?.let { on -> TextButton({ onMotion(!on) }) { Text(if (on) "Turn animations off" else "Turn animations on") } }
  }
}

/** Two cards and a hidden one between them. Tapping turns them over: decoration, so screen readers skip it. */
@Composable
private fun HomeCards(modifier: Modifier, welcome: () -> Float) {
  val shown = remember { mutableStateListOf(Card(0, CardColor.YELLOW, Rank.N7), null, Card(1, CardColor.BLUE, Rank.REVERSE)) }
  val turns = remember { List(3) { Animatable(0f) } }
  val jobs = remember { arrayOfNulls<Job>(3) }
  val scope = rememberCoroutineScope()
  val haptics = LocalHapticFeedback.current

  fun turn(i: Int, to: Card?, after: Long) {
    if (!Stage.motionOn) { shown[i] = to; return }
    jobs[i]?.cancel()
    jobs[i] = scope.launch {
      delay(after)
      turns[i].animateTo(90f, tween(120, easing = FastOutLinearInEasing))
      shown[i] = to
      turns[i].snapTo(-90f)
      turns[i].animateTo(0f, spring(.5f, 320f))
    }
  }

  fun tap(i: Int) {
    haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
    val colors = DeckRules().palette - shown.filterIndexed { j, _ -> j != i }.mapNotNull { it?.color }.toSet()
    val new = if (Random.nextInt(6) == 0) Card(0, null, listOf(Rank.WILD, Rank.WILD4).random()) else Card(0, colors.random(), DeckRules().ranks.filter { !it.isWild }.random())
    // There is always exactly one card you can't see.
    if (shown[i] == null) turn((0..2).filter { it != i }.random(), null, 90)
    turn(i, new, 0)
  }

  Box(modifier.size(208.dp, 146.dp).clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
    repeat(3) { i ->
      val side = i - 1
      Box(Modifier.graphicsLayer {
        val t = welcome()
        val rise = Landing.transform(part(t, 0f, .26f))
        val fan = Snap.transform(part(t, .14f, .5f))
        val lift = abs(turns[i].value) / 90
        alpha = part(t, 0f, .1f)
        translationX = side * 54.dp.toPx() * fan
        translationY = abs(side) * 6.dp.toPx() * fan + (1 - rise) * 60.dp.toPx() - lift * 14.dp.toPx() - 3.dp.toPx()
        rotationZ = side * 14f * fan
        rotationY = turns[i].value
        cameraDistance = 14f
        scaleX = 1 + .08f * lift; scaleY = scaleX
      }.pointerInput(Unit) { detectTapGestures { tap(i) } }) { shown[i].let { if (it == null) CardBack(84.dp) else CardFace(it, 84.dp) } }
    }
  }
}

@Composable
fun SecondButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
  val source = remember { MutableInteractionSource() }
  FilledTonalButton(onClick, modifier.squash(source).fillMaxWidth().heightIn(min = 56.dp), shape = RoundedCornerShape(16.dp), contentPadding = PaddingValues(horizontal = 12.dp), interactionSource = source) {
    Changing(text, { _, _ -> Roll() }) { Text(it, fontSize = 17.sp, textAlign = TextAlign.Center) }
  }
}

/** When it becomes available, the color is brushed on. */
@Composable
fun BigButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
  val source = remember { MutableInteractionSource() }
  val shape = RoundedCornerShape(16.dp)
  val paint = remember { Animatable(if (enabled) 1f else 0f) }
  LaunchedEffect(enabled) { paint.animateTo(if (enabled) 1f else 0f, if (enabled) tween(420, easing = Landing) else tween(180)) }
  val scheme = MaterialTheme.colorScheme
  val content by animateColorAsState(if (enabled) scheme.onPrimary else Muted, tween(160), label = "button text")
  Button(onClick, modifier.squash(source).graphicsLayer {
    val jump = if (paint.targetValue == 1f) .035f * sin(PI.toFloat() * paint.value) else 0f
    scaleX = 1 + jump; scaleY = 1 + 2 * jump
  }.fillMaxWidth().height(56.dp).clip(shape).drawBehind { drawRect(InkRaised); inkFill(Vermilion, paint.value) },
    enabled = enabled, shape = shape, contentPadding = PaddingValues(horizontal = 16.dp), interactionSource = source,
    colors = ButtonDefaults.buttonColors(Color.Transparent, content, Color.Transparent, content)) {
    Changing(text, { _, _ -> Roll() }) { Text(it, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis) }
  }
}

@Composable
fun JoinScreen(found: List<FoundTable>, onBack: () -> Unit, onJoin: (FoundTable) -> Unit, onAddress: (String) -> Boolean,
  near: List<NearbyTable> = emptyList(), onNear: (NearbyTable) -> Unit = {}, onBluetooth: (() -> Unit)? = null) = Page {
  var text by remember { mutableStateOf("") }
  var wrong by remember { mutableStateOf(false) }
  val seen = remember { mutableSetOf<String>() }
  val ripples by animateDpAsState(if (found.isEmpty() && near.isEmpty()) 300.dp else 190.dp, tween(360, easing = Landing), label = "searching")
  Header("Join a table", onBack)
  LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
    item("search") {
      Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Calling(ripples, 28.dp, Modifier.padding(top = 4.dp, bottom = 10.dp))
        Changing(if (found.isEmpty() && near.isEmpty()) "Looking for tables nearby" else "Looking for more tables", { _, _ -> Roll() }) { Text(it, color = Muted) }
      }
    }
    items(found, { it.name }) { t ->
      val source = remember { MutableInteractionSource() }
      val arrival = remember { Animatable(if (seen.add(t.name) && Stage.motionOn) 0f else 1f) }
      LaunchedEffect(Unit) { arrival.animateTo(1f, spring(.6f, 280f)) }
      // Tables surface out of the ripples.
      Surface({ onJoin(t) }, Modifier.animateItem(fadeInSpec = null).graphicsLayer {
        val a = arrival.value
        alpha = part(a, 0f, .5f); translationY = (a - 1) * 64.dp.toPx(); scaleX = .8f + .2f * a; scaleY = scaleX
      }.squash(source).fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = InkRaised, contentColor = Paper, interactionSource = source) {
        Row(Modifier.padding(16.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
          CardBack(24.dp)
          Column {
            Text(t.name, fontWeight = FontWeight.Bold)
            Text("Tap to join", color = Muted, style = MaterialTheme.typography.bodyMedium)
          }
        }
      }
    }
    items(near, { "near ${it.id}" }) { t ->
      Surface({ onNear(t) }, Modifier.animateItem().fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = InkRaised, contentColor = Paper) {
        Row(Modifier.padding(16.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
          CardBack(24.dp)
          Column {
            Text(t.name, fontWeight = FontWeight.Bold)
            Text(if (t.hops == 0) "Over Bluetooth. Tap to join" else "Over Bluetooth, through ${if (t.hops == 1) "another phone" else "${t.hops} other phones"}. Tap to join", color = Muted, style = MaterialTheme.typography.bodyMedium)
          }
        }
      }
    }
    if (onBluetooth != null) item("bluetooth") { SecondButton("Also look over Bluetooth", onBluetooth, Modifier.animateItem()) }
    item("address") {
      Column(Modifier.animateItem().padding(bottom = 16.dp), Arrangement.spacedBy(12.dp)) {
        Text("Not showing up? Check that both phones are on the same Wi-Fi, or type the address from the host's screen.", Modifier.padding(top = 4.dp))
        OutlinedTextField(text, { text = it; wrong = false }, Modifier.fillMaxWidth(), label = { Text("Address") }, placeholder = { Text("192.168.1.20:47474") },
          singleLine = true, isError = wrong, supportingText = if (wrong) ({ Text("That isn't an address") }) else null,
          // The keyboard covers the button, so its own key joins as well.
          keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go), keyboardActions = KeyboardActions(onGo = { if (text.isNotBlank()) wrong = !onAddress(text) }))
        BigButton("Join", { wrong = !onAddress(text) }, enabled = text.isNotBlank())
      }
    }
  }
}

/** [dealt] holds the players who already have their card, so that only newcomers are dealt one. */
@Composable
fun LobbyScreen(state: SessionState, address: String?, onLeave: () -> Unit, onAddBot: () -> Unit, onRemove: (Int) -> Unit, onOpen: () -> Unit, onRules: () -> Unit, onGuide: () -> Unit, onStart: () -> Unit, dealt: MutableSet<Int> = remember { mutableSetOf() }, bluetooth: Boolean = false, onBluetooth: (() -> Unit)? = null, rules: String? = null) {
  var showRules by remember { mutableStateOf(false) }
  Changing(showRules, { _, open -> Slide(if (open) 1 else -1) }) { open ->
    if (open) RulesReadOnly(state.config) { showRules = false }
    else LobbyPage(state, address, dealt, onLeave, onAddBot, onRemove, onOpen, if (state.isHost) onRules else ({ showRules = true }), onGuide, onStart, bluetooth, onBluetooth, rules)
  }
}

@Composable
private fun LobbyPage(state: SessionState, address: String?, dealt: MutableSet<Int>, onLeave: () -> Unit, onAddBot: () -> Unit, onRemove: (Int) -> Unit, onOpen: () -> Unit, onRules: () -> Unit, onGuide: () -> Unit, onStart: () -> Unit, bluetooth: Boolean, onBluetooth: (() -> Unit)?, rules: String?) = Page {
  Header("Table", onLeave, "Leave") { TextButton(onGuide) { Text("How to play") } }
  Changing(state.link == Link.ONLINE, { _, _ -> Fade }, Modifier.fillMaxSize()) { online ->
    if (!online) Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) {
      Calling(300.dp, 34.dp)
      Text(if (state.link == Link.CONNECTING) "Connecting" else "Reconnecting", Modifier.padding(16.dp), color = Muted)
    } else Column {
      // Whoever is there from the start is dealt in one after the other.
      val first = remember { if (dealt.isEmpty()) state.lobby.map { it.id } else emptyList() }
      LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (state.isHost) item("door") { Column { Door(address, onOpen); if (onBluetooth != null) BluetoothDoor(bluetooth, onBluetooth) } }
        else if (bluetooth) item("relay") { Text("Phones near you can join through yours.", Modifier.padding(vertical = 8.dp), color = Muted) }
        items(state.lobby, { it.id }) { p ->
          PlayerRow(p, if (p.id in first) 140L + 80 * first.indexOf(p.id) else 60, !p.isBot && p.id !in first, dealt, Modifier.animateItem(fadeInSpec = null, placementSpec = spring(.8f, 500f, IntOffset.VisibilityThreshold), fadeOutSpec = tween(160))) {
            when {
              p.id == state.you -> Text("You", color = Muted)
              state.isHost -> TextButton({ onRemove(p.id) }) { Text("Remove") }
              p.isBot -> Text("Bot", color = Muted)
            }
          }
        }
        if (state.isHost && state.lobby.size < GameEngine.MAX_PLAYERS) item("bot") { Box(Modifier.animateItem()) { TextButton(onAddBot) { Text("Add a bot") } } }
      }
      Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SecondButton("Rules: ${rules ?: RuleSet.of(state.config)?.title ?: "Custom"}", onRules)
        if (state.isHost) BigButton(if (state.lobby.size < 2) "Waiting for players" else "Start with ${state.lobby.size} players", onStart, enabled = state.lobby.size >= 2)
        else Text("The host starts the game", Modifier.align(Alignment.CenterHorizontally), color = Muted)
      }
    }
  }
}

/** Whether others can join, and how. An empty [address] means there is no network, none that the table is closed. */
@Composable
private fun Door(address: String?, onOpen: () -> Unit) = Surface(Modifier.fillMaxWidth().padding(bottom = 4.dp), shape = RoundedCornerShape(16.dp), color = InkRaised, contentColor = Paper) {
  Changing(address?.isEmpty(), { _, _ -> Fade }, Modifier.animateContentSize(tween(300, easing = Landing)), Alignment.TopStart) { offline ->
    when (offline) {
      true -> Column(Modifier.padding(16.dp)) {
        Text("No Wi-Fi", fontWeight = FontWeight.Bold)
        Text("Connect to Wi-Fi or turn on your hotspot so others can join.", color = Muted, style = MaterialTheme.typography.bodyMedium)
      }
      false -> Column(Modifier.padding(start = 16.dp, end = 12.dp, top = 6.dp, bottom = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Text("Open on this Wi-Fi", Modifier.weight(1f), fontWeight = FontWeight.Bold)
          Calling(72.dp, 13.dp)
        }
        Text("Others tap Join a table. If your table doesn't show up, they can type:", color = Muted, style = MaterialTheme.typography.bodyMedium)
        Changing(address.orEmpty(), { _, _ -> Roll() }, Modifier.padding(top = 6.dp), Alignment.CenterStart) { Text(it, fontSize = 20.sp, fontWeight = FontWeight.Bold) }
      }
      null -> Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Only you and bots", Modifier.weight(1f), color = Muted)
        TextButton(onOpen) { Text("Open to Wi-Fi") }
      }
    }
  }
}

@Composable
private fun BluetoothDoor(open: Boolean, onOpen: () -> Unit) = Surface(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 4.dp), shape = RoundedCornerShape(16.dp), color = InkRaised, contentColor = Paper) {
  if (open) Column(Modifier.padding(16.dp)) {
    Text("Open over Bluetooth", fontWeight = FontWeight.Bold)
    Text("Works without Wi-Fi. Everyone who joins this way also takes in phones near them.", color = Muted, style = MaterialTheme.typography.bodyMedium)
  } else Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
    Text("No Wi-Fi around?", Modifier.weight(1f), color = Muted)
    TextButton(onOpen) { Text("Open to Bluetooth") }
  }
}

@Composable
private fun PlayerRow(p: LobbyPlayer, wait: Long, buzz: Boolean, dealt: MutableSet<Int>, modifier: Modifier, trailing: @Composable () -> Unit) {
  val haptics = LocalHapticFeedback.current
  val deal = remember { Animatable(if (dealt.add(p.id) && Stage.motionOn) 0f else 1f) }
  LaunchedEffect(Unit) {
    if (deal.value == 1f) return@LaunchedEffect
    delay(wait)
    if (buzz) haptics.performHapticFeedback(HapticFeedbackType.Confirm)
    deal.animateTo(1f, tween(480, easing = LinearEasing))
  }
  Row(modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
    CardBack(24.dp, Modifier.graphicsLayer {
      val far = 1 - Landing.transform(part(deal.value, 0f, .85f))
      alpha = part(deal.value, 0f, .12f)
      translationX = far * 250.dp.toPx(); translationY = far * -110.dp.toPx()
      rotationZ = far * 300; scaleX = 1 + far; scaleY = scaleX
    })
    Row(Modifier.weight(1f).graphicsLayer {
      val go = part(deal.value, .4f, 1f)
      alpha = go; translationX = (1 - Landing.transform(go)) * 24.dp.toPx()
    }, verticalAlignment = Alignment.CenterVertically) {
      Text(p.name, Modifier.weight(1f).padding(start = 14.dp), fontWeight = FontWeight.Bold)
      trailing()
    }
  }
}
