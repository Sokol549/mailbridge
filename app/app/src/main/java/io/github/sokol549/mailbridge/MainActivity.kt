package io.github.sokol549.mailbridge

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import io.github.sokol549.mailbridge.sync.AppRepository
import io.github.sokol549.mailbridge.sync.SyncService
import io.github.sokol549.mailbridge.sync.SyncWorker
import io.github.sokol549.mailbridge.ui.ChatListScreen
import io.github.sokol549.mailbridge.ui.ChatScreen
import io.github.sokol549.mailbridge.ui.MailBridgeTheme
import io.github.sokol549.mailbridge.ui.OnboardingScreen
import java.util.concurrent.TimeUnit

class MainActivity : ComponentActivity() {

    private val notifPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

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

        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        setContent {
            MailBridgeTheme {
                val onboarded by repo.onboarded.collectAsState()
                var openChat by remember { mutableStateOf<String?>(null) }

                LaunchedEffect(onboarded) {
                    if (onboarded) SyncService.start(applicationContext)
                }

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
