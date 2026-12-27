package com.ichi.game

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import com.ichi.game.ui.IchiApp
import com.ichi.game.ui.IchiTheme
import com.ichi.game.ui.setMovingContent

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge(SystemBarStyle.dark(0), SystemBarStyle.dark(0))
    setMovingContent { IchiTheme { IchiApp() } }
  }
}
