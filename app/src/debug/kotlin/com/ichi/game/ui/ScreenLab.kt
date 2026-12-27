package com.ichi.game.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.ichi.core.GameConfig
import com.ichi.core.Link
import com.ichi.core.LobbyPlayer
import com.ichi.core.SessionState
import com.ichi.game.FoundTable
import kotlinx.coroutines.delay

/** Loops what the pages around the game do when other people come and go, which is hard to stage with one phone. */
class ScreenLabActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    val scene = intent.getStringExtra("scene")
    Motion.wanted = true
    setMovingContent {
      IchiTheme {
        when (scene) {
          "join" -> Join()
          "lobby" -> Lobby(host = true)
          "guest" -> Lobby(host = false)
          else -> { var round by remember { mutableIntStateOf(0) }; key(round) { Ready({ round++ }, { round++ }, { round++ }) } }
        }
      }
    }
  }
}

/** Goes through [steps] over and over, showing each for [ms]. */
@Composable
private fun <T> loop(ms: Long, vararg steps: T) = produceState(steps[0]) { while (true) for (s in steps) { value = s; delay(ms) } }

@Composable
private fun Join() {
  val mika = FoundTable("Mika's table", listOf("192.168.1.20"), 47474)
  val jo = FoundTable("Jo's table", listOf("192.168.1.21"), 47474)
  val found by loop(1_500, emptyList(), listOf(mika), listOf(mika, jo), listOf(jo))
  JoinScreen(found, {}, {}, { false })
}

@Composable
private fun Lobby(host: Boolean) {
  fun state(vararg names: String, link: Link = Link.ONLINE) = SessionState(if (host) 0 else 1, host, names.map { LobbyPlayer("Mika Jo Kuma Neko".split(' ').indexOf(it), it, it == "Kuma" || it == "Neko") }, GameConfig(), link = link)
  val now by if (host) loop(1_500, state("Mika") to null, state("Mika") to "192.168.1.20:47474", state("Mika", "Jo") to "192.168.1.20:47474", state("Mika", "Jo", "Neko") to "192.168.1.31:47474", state("Mika", "Neko") to "", state("Mika") to "")
  else loop(1_800, state(link = Link.CONNECTING) to null, state("Mika", "Jo", "Neko") to null, state("Mika", "Jo", "Neko", link = Link.LOST) to null, state("Mika", "Jo") to null)
  LobbyScreen(now.first, now.second, {}, {}, {}, {}, {}, {}, {})
}
