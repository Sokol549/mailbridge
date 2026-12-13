package io.github.sokol549.mailbridge.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** Telegram-style palette. */
data class TgColors(
    val background: Color,
    val chatBackground: Color,
    val topBar: Color,
    val incoming: Color,
    val outgoing: Color,
    val accent: Color,
    val text: Color,
    val textSecondary: Color,
    val incomingText: Color,
    val outgoingText: Color,
    val inputField: Color,
)

val LightTg = TgColors(
    background = Color(0xFFFFFFFF),
    chatBackground = Color(0xFFE7EBEE),
    topBar = Color(0xFFFFFFFF),
    incoming = Color(0xFFFFFFFF),
    outgoing = Color(0xFFEFFDDE),
    accent = Color(0xFF3390EC),
    text = Color(0xFF000000),
    textSecondary = Color(0xFF707579),
    incomingText = Color(0xFF000000),
    outgoingText = Color(0xFF000000),
    inputField = Color(0xFFF1F1F3),
)

val DarkTg = TgColors(
    background = Color(0xFF17212B),
    chatBackground = Color(0xFF0E1621),
    topBar = Color(0xFF17212B),
    incoming = Color(0xFF182533),
    outgoing = Color(0xFF2B5278),
    accent = Color(0xFF64B5EF),
    text = Color(0xFFFFFFFF),
    textSecondary = Color(0xFF8C99A6),
    incomingText = Color(0xFFFFFFFF),
    outgoingText = Color(0xFFFFFFFF),
    inputField = Color(0xFF242F3D),
)

private val LightScheme = lightColorScheme(
    primary = LightTg.accent,
    background = LightTg.background,
    surface = LightTg.topBar,
    onPrimary = Color.White,
)

private val DarkScheme = darkColorScheme(
    primary = DarkTg.accent,
    background = DarkTg.background,
    surface = DarkTg.topBar,
    onPrimary = Color.White,
)

@Composable
fun tgColors(): TgColors = if (isSystemInDarkTheme()) DarkTg else LightTg

@Composable
fun MailBridgeTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    MaterialTheme(
        colorScheme = if (dark) DarkScheme else LightScheme,
        content = content,
    )
}

/** Telegram avatar gradient pairs. */
val AvatarGradients = listOf(
    Color(0xFFFF885E) to Color(0xFFFF516A),
    Color(0xFFFFCD6A) to Color(0xFFFFA85C),
    Color(0xFF82B1FF) to Color(0xFF665FFF),
    Color(0xFFA0DE7E) to Color(0xFF54CB68),
    Color(0xFF53EDD6) to Color(0xFF28C3B3),
    Color(0xFF72D5FD) to Color(0xFF2AABEE),
    Color(0xFFE0A2F3) to Color(0xFFD669ED),
)
