package io.github.sokol549.mailbridge.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.sokol549.mailbridge.data.ChatRow
import io.github.sokol549.mailbridge.sync.AppRepository

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatListScreen(repo: AppRepository, onOpen: (String) -> Unit) {
    val chats by repo.chats.collectAsState()
    val ownFp by repo.ownFingerprintFlow.collectAsState()
    val tg = tgColors()
    var query by remember { mutableStateOf("") }
    var showNewChat by remember { mutableStateOf(false) }

    Scaffold(
        containerColor = tg.background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("E2E Mail", fontWeight = FontWeight.Bold, fontSize = 20.sp, color = tg.text)
                        Text(
                            ownFp?.let { "PGP …$it" } ?: "ключ генерируется…",
                            fontSize = 11.sp,
                            color = tg.textSecondary,
                        )
                    }
                },
                actions = {
                    Icon(
                        Icons.Filled.Search,
                        contentDescription = null,
                        tint = tg.textSecondary,
                        modifier = Modifier.padding(end = 16.dp),
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = tg.topBar),
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = { showNewChat = true },
                containerColor = tg.accent,
                contentColor = Color.White,
            ) {
                Icon(Icons.Outlined.Edit, contentDescription = "Новый чат")
            }
        },
    ) { padding ->
        Column(modifier = Modifier.padding(padding)) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Поиск", color = tg.textSecondary) },
                singleLine = true,
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            )
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                val filtered = chats.filter {
                    it.contact.name.contains(query, true) || it.contact.email.contains(query, true)
                }
                items(filtered, key = { it.contact.email }) { chat ->
                    ChatListRow(chat, tg) { onOpen(chat.contact.email) }
                }
                if (filtered.isEmpty()) {
                    item {
                        Box(Modifier.fillMaxWidth().padding(top = 64.dp), Alignment.Center) {
                            Text("Нет чатов.\nДобавь собеседника или бота кнопкой ✏️",
                                color = tg.textSecondary, fontSize = 14.sp,
                                lineHeight = 20.sp)
                        }
                    }
                }
            }
        }
    }

    if (showNewChat) {
        NewChatDialog(repo, onClose = { showNewChat = false })
    }
}

@Composable
private fun ChatListRow(chat: ChatRow, tg: TgColors, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AvatarBox(chat.contact.name, chat.contact.email, 48)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(chat.contact.name, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = tg.text)
            val prefix = if (chat.outgoing) "Ты: " else ""
            val preview = chat.lastText.replace("\n", " ").take(48)
            Text(
                preview.let { if (it.isEmpty()) "…" else prefix + it },
                fontSize = 14.sp,
                color = tg.textSecondary,
                maxLines = 1,
            )
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(formatChatTime(chat.lastTime), fontSize = 12.sp, color = tg.textSecondary)
            if (chat.unread > 0) {
                Spacer(Modifier.height(4.dp))
                Box(
                    modifier = Modifier
                        .background(tg.accent, CircleShape)
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text(
                        chat.unread.toString(),
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
    }
}

@Composable
private fun NewChatDialog(repo: AppRepository, onClose: () -> Unit) {
    var email by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Новый чат") },
        text = {
            Column {
                OutlinedTextField(
                    value = email,
                    onValueChange = { email = it },
                    label = { Text("Адрес почты") },
                    singleLine = true,
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Имя (необязательно)") },
                    singleLine = true,
                )
                Text(
                    "Первое сообщение начнёт обмен ключами (PGP handshake).",
                    fontSize = 12.sp,
                    color = tgColors().textSecondary,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val e = email.trim().lowercase()
                if (e.contains("@")) {
                    repo.ensureContact(e, name.ifBlank { null })
                    repo.refreshChats()
                    onClose()
                }
            }) { Text("Создать") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Отмена") } },
    )
}
