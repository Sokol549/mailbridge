package io.github.sokol549.mailbridge.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import io.github.sokol549.mailbridge.data.LcAccount
import io.github.sokol549.mailbridge.data.MailProviders
import io.github.sokol549.mailbridge.lc.LcClient
import io.github.sokol549.mailbridge.lc.LcCredentials
import io.github.sokol549.mailbridge.lc.LcVerifyResult
import io.github.sokol549.mailbridge.sync.AppRepository

@Composable
fun OnboardingScreen(repo: AppRepository) {
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var displayName by remember { mutableStateOf("") }
    var botAddress by remember { mutableStateOf("") }
    var provider by remember { mutableStateOf(MailProviders.YANDEX) }

    var lcUrl by remember { mutableStateOf("") }
    var lcEmail by remember { mutableStateOf("") }
    var lcPass by remember { mutableStateOf("") }

    var checking by remember { mutableStateOf(false) }
    var lcStatus by remember { mutableStateOf<String?>(null) }
    var lcOk by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val tg = tgColors()

    fun checkLc() {
        if (!lcUrl.contains("http")) {
            lcStatus = "Укажи адрес сервера, например https://chat.example.com"
            lcOk = false
            return
        }
        if (!lcEmail.contains("@") || lcPass.isBlank()) {
            lcStatus = "Введи логин и пароль LibreChat"
            lcOk = false
            return
        }
        checking = true
        lcStatus = null
        scope.launch {
            val res = LcClient(LcCredentials(lcUrl, lcEmail, lcPass)).verifyLogin()
            when (res) {
                is LcVerifyResult.Ok -> {
                    lcStatus = "✅ Вход в LibreChat выполнен"
                    lcOk = true
                }
                is LcVerifyResult.Error -> {
                    lcStatus = "⚠️ ${res.message}"
                    lcOk = false
                }
            }
            checking = false
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text("E2E Mail", fontSize = 32.sp, fontWeight = FontWeight.Bold, color = tg.accent)
        Spacer(Modifier.height(8.dp))
        Text(
            "Чат через почту (Яндекс или Mail.ru),\nвсё содержимое — под PGP",
            fontSize = 14.sp,
            color = tg.textSecondary,
        )
        Spacer(Modifier.height(24.dp))

        Text("Почтовый провайдер", fontSize = 13.sp, color = tg.textSecondary)
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MailProviders.all.forEach { p ->
                FilterChip(
                    selected = provider == p,
                    onClick = { provider = p },
                    label = { Text(p.label) },
                )
            }
        }
        Spacer(Modifier.height(12.dp))

        OutlinedTextField(
            value = email,
            onValueChange = { email = it },
            label = { Text(if (provider == MailProviders.MAILRU) "Почта (@mail.ru)" else "Почта (@yandex.ru)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text("Пароль приложения") },
            visualTransformation = PasswordVisualTransformation(),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = displayName,
            onValueChange = { displayName = it },
            label = { Text("Твоё имя в чатах") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = botAddress,
            onValueChange = { botAddress = it },
            label = { Text("Адрес бота-моста (необязательно)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        Text(
            "Пароль приложения создаётся в настройках безопасности почты "
                + if (provider == MailProviders.MAILRU) "(Mail.ru → «Пароли приложений»)"
                else "(Яндекс → Безопасность → Пароли приложений)",
            fontSize = 11.sp,
            color = tg.textSecondary,
        )

        Spacer(Modifier.height(20.dp))
        HorizontalDivider()
        Spacer(Modifier.height(16.dp))
        Text("LibreChat (для чата с ИИ)", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = tg.text)
        Spacer(Modifier.height(12.dp))

        OutlinedTextField(
            value = lcUrl,
            onValueChange = { lcUrl = it },
            label = { Text("Адрес сервера") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = lcEmail,
            onValueChange = { lcEmail = it },
            label = { Text("Логин LibreChat (email)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = lcPass,
            onValueChange = { lcPass = it },
            label = { Text("Пароль LibreChat") },
            visualTransformation = PasswordVisualTransformation(),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(12.dp))
        OutlinedButton(
            onClick = { checkLc() },
            enabled = !checking,
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (checking) CircularProgressIndicator(Modifier.height(20.dp)) else Text("Проверить вход")
        }
        lcStatus?.let {
            Spacer(Modifier.height(8.dp))
            Text(it, fontSize = 13.sp, color = if (lcOk) tg.accent else MaterialTheme.colorScheme.error)
        }

        Spacer(Modifier.height(24.dp))
        error?.let {
            Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
            Spacer(Modifier.height(8.dp))
        }

        Button(
            onClick = {
                if (!email.contains("@") || password.isBlank()) {
                    error = "Введи почту и пароль приложения"
                } else {
                    error = null
                    busy = true
                    scope.launch {
                        try {
                            val hasLc = lcEmail.contains("@") && lcPass.isNotBlank()
                            if (hasLc) {
                                repo.saveLcAccount(
                                    LcAccount(
                                        baseUrl = lcUrl.trim().trimEnd('/'),
                                        email = lcEmail.trim(),
                                        password = lcPass,
                                    )
                                )
                            }
                            repo.setupAccount(email, password, displayName, botAddress, provider.id)
                        } catch (e: Exception) {
                            error = "Ошибка: ${e.message}"
                        }
                        busy = false
                    }
                }
            },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth().height(52.dp),
        ) {
            if (busy) CircularProgressIndicator(color = tg.accent) else Text("Начать")
        }
    }
}
