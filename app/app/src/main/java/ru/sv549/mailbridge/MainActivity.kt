package ru.sv549.mailbridge

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import ru.sv549.mailbridge.sync.AppRepository
import ru.sv549.mailbridge.sync.SyncWorker
import ru.sv549.mailbridge.ui.ChatListScreen
import ru.sv549.mailbridge.ui.ChatScreen
import ru.sv549.mailbridge.ui.MailBridgeTheme
import ru.sv549.mailbridge.ui.OnboardingScreen
import java.util.concurrent.TimeUnit

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val repo = AppRepository.get(applicationContext)
        repo.start()
        WorkManager.getInstance(applicationContext).enqueueUniquePeriodicWork(
            "e2e-sync",
            ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES).build(),
        )

        setContent {
            MailBridgeTheme {
                val onboarded by repo.onboarded.collectAsState()
                var openChat by remember { mutableStateOf<String?>(null) }
                if (!onboarded) {
                    OnboardingScreen(repo)
                } else {
                    val chat = openChat
                    if (chat == null) {
                        ChatListScreen(repo, onOpen = { openChat = it })
                    } else {
                        ChatScreen(repo, chatEmail = chat, onBack = {
                            repo.openChat(null)
                            openChat = null
                        })
                    }
                }
            }
        }
    }
}
