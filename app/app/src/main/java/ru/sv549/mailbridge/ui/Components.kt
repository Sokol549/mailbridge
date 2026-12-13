package ru.sv549.mailbridge.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.EndAlignment
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun avatarGradient(seed: String): Brush {
    var h = 0
    for (c in seed) h = (h * 31 + c.code) and Int.MAX_VALUE
    val (a, b) = AvatarGradients[h % AvatarGradients.size]
    return Brush.linearGradient(listOf(a, b))
}

fun initials(name: String): String {
    val parts = name.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
    return when {
        parts.isEmpty() -> "?"
        parts.size == 1 -> parts[0].take(1).uppercase()
        else -> (parts[0].take(1) + parts[1].take(1)).uppercase()
    }
}

@Composable
fun AvatarBox(name: String, seed: String, sizeDp: Int) {
    Box(
        modifier = Modifier
            .size(sizeDp.dp)
            .background(avatarGradient(seed), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            initials(name),
            color = Color.White,
            fontSize = (sizeDp / 2.6).toInt().sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

private val timeFmt = SimpleDateFormat("HH:mm", Locale.getDefault())
private val dateFmt = SimpleDateFormat("d MMM", Locale("ru"))

fun formatTime(ms: Long): String = timeFmt.format(Date(ms))

fun formatChatTime(ms: Long): String {
    if (ms == 0L) return ""
    val todayKey = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(System.currentTimeMillis()))
    val thatKey = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(ms))
    return if (todayKey == thatKey) timeFmt.format(Date(ms)) else dateFmt.format(Date(ms))
}

@Composable
fun Bubble(text: String, time: Long, outgoing: Boolean, status: Int, tg: TgColors) {
    val shape = if (outgoing) {
        RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp, bottomStart = 16.dp, bottomEnd = 4.dp)
    } else {
        RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp, bottomStart = 4.dp, bottomEnd = 16.dp)
    }
    val bg = if (outgoing) tg.outgoing else tg.incoming
    val statusMark = when (status) {
        0 -> "⏳"
        1 -> "✓"
        2 -> "⚠"
        else -> ""
    }
    Surface(shape = shape, color = bg, shadowElevation = 1.dp) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)) {
            Text(
                text,
                color = if (outgoing) tg.outgoingText else tg.incomingText,
                fontSize = 16.sp,
            )
            Text(
                "${formatTime(time)} $statusMark",
                color = tg.textSecondary,
                fontSize = 11.sp,
                modifier = Modifier.align(Alignment.End),
            )
        }
    }
}
