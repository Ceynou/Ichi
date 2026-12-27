package com.ichi.game.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.ichi.core.CardColor

val Ink = Color(0xFF1D1729)
val InkRaised = Color(0xFF2B2340)
val InkHigh = Color(0xFF3B3155)
val Paper = Color(0xFFFFF6E6)
val Muted = Color(0xFFB9AECB)
val Vermilion = Color(0xFFF0573F)
/** Truth, success. */
val Good = Color(0xFF7FD9A8)
val WildInk = Color(0xFF120D1C)

val CardColor?.paint: Color
  get() = when (this) {
    CardColor.RED -> Color(0xFFD93A3F)
    CardColor.BLUE -> Color(0xFF2F6FE4)
    CardColor.GREEN -> Color(0xFF23895A)
    CardColor.YELLOW -> Color(0xFFF2B631)
    CardColor.ORANGE -> Color(0xFFF07F2A)
    CardColor.VIOLET -> Color(0xFFAE42BE)
    CardColor.INDIGO -> Color(0xFF4C3FB8)
    null -> WildInk
  }

/** Text and symbols on top of [paint]. */
val CardColor?.onPaint: Color get() = if (this == CardColor.YELLOW || this == CardColor.ORANGE) Ink else Paper

val CardColor.label get() = name.lowercase().replaceFirstChar(Char::uppercase)

@Composable
fun IchiTheme(content: @Composable () -> Unit) = MaterialTheme(
  colorScheme = darkColorScheme(
    primary = Vermilion, onPrimary = Ink, primaryContainer = Color(0xFF7A2618), onPrimaryContainer = Paper,
    secondary = Color(0xFFF2B631), onSecondary = Ink, secondaryContainer = InkHigh, onSecondaryContainer = Paper,
    background = Ink, onBackground = Paper, surface = Ink, onSurface = Paper, onSurfaceVariant = Muted,
    surfaceVariant = InkRaised, surfaceContainer = InkRaised, surfaceContainerHigh = InkRaised, surfaceContainerHighest = InkHigh,
    surfaceContainerLow = InkRaised, outline = Color(0xFF7D7193), outlineVariant = InkHigh, error = Color(0xFFFF8A78), onError = Ink,
  ),
  content = content,
)
