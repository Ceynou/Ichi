package com.ichi.game.ui

import android.content.SharedPreferences
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.unit.Dp
import androidx.core.content.edit
import com.ichi.game.Sounds
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** What each player likes to see and hear. Kept on this phone. */
object Look {
  private var prefs: SharedPreferences? = null
  private var _names by mutableStateOf(false)
  private var _ambience by mutableStateOf(true)
  private var _sound by mutableStateOf(false)

  /** Names in the players' boxes. */
  var names get() = _names; set(x) { _names = x; keep("names", x) }
  /** A moving background for each field effect. */
  var ambience get() = _ambience; set(x) { _ambience = x; keep("ambience", x) }
  var sound get() = _sound; set(x) { _sound = x; Sounds.on = x; keep("sounds", x) }

  fun load(from: SharedPreferences) {
    prefs = from
    _names = from.getBoolean("names", false); _ambience = from.getBoolean("ambience", true); _sound = from.getBoolean("sounds", false)
    Sounds.on = _sound
  }
  private fun keep(key: String, x: Boolean) { prefs?.edit { putBoolean(key, x) } }
}

@Composable
internal fun SettingsDialog(onClose: () -> Unit) = AlertDialog(onClose, title = { Text("Settings") }, confirmButton = { TextButton(onClose) { Text("Done") } }, text = {
  Column {
    Toggle("Sounds", null, Look.sound, true) { Look.sound = it }
    Toggle("Field effect backgrounds", null, Look.ambience, true) { Look.ambience = it }
    Toggle("Player names", "Off: tap a box to see the name", Look.names, true) { Look.names = it }
  }
})

/** A player's colors: [deep] fills their box, [bright] is for their name on dark ground. Kept apart from the cards' colors. */
internal class Banner(val deep: Color, val dark: Color, val bright: Color)

private val banners = listOf(
  Banner(Color(0xFF1F7D78), Color(0xFF134F54), Color(0xFF6FD6CC)), Banner(Color(0xFF97436F), Color(0xFF5E2850), Color(0xFFF29AC4)),
  Banner(Color(0xFF9B6C22), Color(0xFF634019), Color(0xFFE9BF6C)), Banner(Color(0xFF5D7D31), Color(0xFF3A5226), Color(0xFFB5D97F)),
  Banner(Color(0xFF41689B), Color(0xFF29406B), Color(0xFF9CC3F2)), Banner(Color(0xFFA0503A), Color(0xFF653027), Color(0xFFF5A48D)),
  Banner(Color(0xFF6D54A8), Color(0xFF433471), Color(0xFFC2ADF5)), Banner(Color(0xFF5F6879), Color(0xFF3B414F), Color(0xFFC3CCDC)),
)
/** Everyone at the table sees the same colors for the same player. */
internal fun banner(player: Int) = banners[player.mod(banners.size)]

/** A player's crest, one for each banner, in the style of a family seal. */
@Composable
internal fun Crest(player: Int, size: Dp, modifier: Modifier = Modifier, tint: Color = Paper) = Canvas(modifier.size(size)) { crest(player, tint) }

internal fun DrawScope.crest(player: Int, ink: Color) {
  val r = size.minDimension / 2
  val c = center
  val line = Stroke(r * .16f, cap = StrokeCap.Round)
  fun at(x: Float, y: Float) = Offset(c.x + x * r, c.y + y * r)
  fun poly(p: List<Offset>) = Path().apply { moveTo(p[0].x, p[0].y); p.drop(1).forEach { lineTo(it.x, it.y) }; close() }
  fun around(n: Int, i: Int, d: Float) = (2 * PI.toFloat() * i / n - PI.toFloat() / 2).let { at(cos(it) * d, sin(it) * d) }
  val disc = Path().apply { addOval(Rect(c, r * .92f)) }
  drawCircle(ink, r * .92f, c, style = line)
  when (player.mod(banners.size)) {
    // Waves
    0 -> clipPath(disc) { for (row in 0..2) for (n in -1..1) for (k in 1..2) drawCircle(ink, r * .28f * k, at(n * .75f + if (row % 2 == 0) 0f else .37f, .05f + row * .42f), style = Stroke(r * .1f)) }
    // Blossom
    1 -> { repeat(5) { drawCircle(ink, r * .27f, around(5, it, .42f)) } }
    // Sun
    2 -> { drawCircle(ink, r * .3f, c); repeat(8) { drawLine(ink, around(8, it, .46f), around(8, it, .66f), r * .13f, StrokeCap.Round) } }
    // Leaf
    3 -> { drawPath(Path().apply { moveTo(c.x, c.y - r * .68f); quadraticTo(c.x + r * .82f, c.y, c.x, c.y + r * .62f); quadraticTo(c.x - r * .82f, c.y, c.x, c.y - r * .68f) }, ink) }
    // Mountain
    4 -> clipPath(disc) { drawPath(poly(listOf(at(-.9f, .6f), at(-.2f, -.5f), at(.15f, .05f), at(.4f, -.25f), at(.95f, .6f))), ink) }
    // Three scales
    5 -> listOf(0f to -.32f, -.32f to .26f, .32f to .26f).forEach { (x, y) -> drawPath(poly(listOf(at(x, y - .3f), at(x + .32f, y + .26f), at(x - .32f, y + .26f))), ink) }
    // Moon
    6 -> drawPath(Path.combine(androidx.compose.ui.graphics.PathOperation.Difference, Path().apply { addOval(Rect(c, r * .62f)) }, Path().apply { addOval(Rect(at(.3f, -.14f), r * .52f)) }), ink)
    // Bamboo
    else -> for (x in listOf(-.38f, 0f, .38f)) for (y in 0..1) drawRect(ink, at(x - .11f, -.55f + y * .58f + if (x == 0f) .06f else 0f), Size(r * .22f, r * .48f))
  }
}
