package com.ytmrs.mobile.ui.theme

import androidx.compose.ui.graphics.Color

val YtmRed = Color(0xFFFF4E45)

val DarkBackground = Color(0xFF0B0910)
val DarkSurface = Color(0xFF121016)
val DarkSurfaceVariant = Color(0xFF211D29)
val DarkOnBackground = Color(0xFFF5F2F8)
val DarkOnSurfaceVariant = Color(0xFFB2ACBA)
val DarkOutline = Color(0xFF4A4454)

val LightBackground = Color(0xFFFAF8FC)
val LightSurface = Color(0xFFFFFFFF)
val LightSurfaceVariant = Color(0xFFF0ECF5)
val LightOnBackground = Color(0xFF17141C)
val LightOnSurfaceVariant = Color(0xFF5C5666)
val LightOutline = Color(0xFFCFC8D8)

data class AccentOption(val name: String, val hex: String)

val AccentOptions = listOf(
    AccentOption("ytm-rs", "#FF4E45"),
    AccentOption("Atardecer", "#FF8A4C"),
    AccentOption("Lila", "#C77DFF"),
    AccentOption("Océano", "#4EA8FF"),
    AccentOption("Menta", "#4ED8A0"),
    AccentOption("Rosa", "#FF5C8A"),
)
