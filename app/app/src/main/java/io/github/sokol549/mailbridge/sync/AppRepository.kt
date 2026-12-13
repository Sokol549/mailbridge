package io.github.sokol549.mailbridge.sync

import android.content.Context
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import io.github.sokol549.mailbridge.R
import io.github.sokol549.mailbridge.data.Account
import io.github.sokol549.mailbridge.data.LcAccount
import io.github.sokol549.mailbridge.data.ChatRow
import io.github.sokol549.mailbridge.data.Contact
import io.github.sokol549.mailbridge.data.Db
import io.github.sokol549.mailbridge.data.Msg
import io.github.sokol549.mailbridge.data.Settings
import io.github.sokol549.mailbridge.crypto.Pgp
import io.github.sokol549.mailbridge.mail.MailAccount
import io.github.sokol549.mailbridge.mail.MailClient
import org.bouncycastle.openpgp.PGPSecretKeyRing
import java.io.File

private const val TAG = "AppRepository"

class AppRepository private constructor(context: Context) {

    private val appContext = context.applicationContext
    val db = Db(appContext)
    private val settings = Settings(appContext)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val syncMutex = Mutex()

    @Volatile private var account: Account? = null
    @Volatile private var secretKey: PGPSecretKeyRing? = null

    private val _onboarded = MutableStateFlow(false)
    val onboarded: StateFlow<Boolean> = _onboarded

    private val _chats = MutableStateFlow<List<ChatRow>>(emptyList())
    val chats: StateFlow<List<ChatRow>> = _chats

    private val _openChat = MutableStateFlow<String?>(null)
    val openChat: StateFlow<String?> = _openChat

    private val _openMessages = MutableStateFlow<List<Msg>>(emptyList())
    val openMessages: StateFlow<List<Msg>> = _openMessages

    private val _syncing = MutableStateFlow(false)
    val syncing: StateFlow<Boolean> = _syncing

    private val _ownFingerprint = MutableStateFlow<String?>(null)
    val ownFingerprintFlow: StateFlow<String?> = _ownFingerprint

    private val secretFile: File get() = File(appContext.filesDir, "secret.asc")

    companion object {
        @Volatile private var instance: AppRepository? = null
        fun get(context: Context): AppRepository =
            instance ?: synchronized(this) {
                instance ?: AppRepository(context.applicationContext).also { instance = it }
            }
    }

    // -- lifecycle --------------------------------------------------------------
    fun start() {
        scope.launch {
            account = settings.account()
            if (account != null) {
                ensureSecretKey()
                _onboarded.value = true
                refreshChats()
                syncLoop()
            }
        }
    }

    private suspend fun syncLoop() {
        // Chat-like freshness while the app process is alive: poll every 10s.
        // When the process is killed, WorkManager keeps 15-minute background sync.
        while (true) {
            try { syncOnce() } catch (e: Exception) { Log.w(TAG, "sync failed", e) }
            delay(10_000)
        }
    }

    /** Catch the reply fast right after sending: 4s, then 12s, then 30s. */
    private fun scheduleReplyCatchUp() {
        scope.launch {
            for (delayMs in longArrayOf(4_000, 12_000, 30_000)) {
                delay(delayMs)
                try { syncOnce() } catch (_: Exception) { }
            }
        }
    }

    private fun ensureSecretKey() {
        if (secretKey != null) return
        val acc = account ?: return
        secretKey = if (secretFile.exists()) {
            Pgp.parseSecretKey(secretFile.readText())
        } else {
            Log.i(TAG, "generating new PGP key for ${acc.email}")
            Pgp.generateKeyPair(acc.displayName, acc.email).also {
                secretFile.writeText(Pgp.exportSecretKey(it))
            }
        }
        _ownFingerprint.value = try {
            Pgp.importPublicKey(Pgp.exportPublicKey(secretKey!!))?.fingerprint
                ?.takeLast(8)?.uppercase()
        } catch (_: Exception) { null }
    }

    suspend fun setupAccount(email: String, password: String, displayName: String,
                             botAddress: String?, providerId: String = "yandex") {
        val provider = io.github.sokol549.mailbridge.data.MailProviders.byId(providerId)
        val acc = Account(
            email = email.trim().lowercase(),
            password = password,
            displayName = displayName.ifBlank { email.substringBefore('@') },
            botAddress = botAddress?.trim()?.lowercase()?.takeIf { it.isNotBlank() },
            imapHost = provider.imap,
            smtpHost = provider.smtp,
        )
        settings.save(acc, providerId)
        account = acc
        ensureSecretKey()
        if (acc.botAddress != null) {
            ensureContact(acc.botAddress, name = "🤖 LibreChat", isBot = true)
            // queue LibreChat credentials as a pending encrypted message:
            // it will be sent automatically once the bridge key arrives
            val lc = settings.lcAccount()
            if (lc != null && lc.email.isNotBlank() && lc.password.isNotBlank()) {
                val cfgText = "LC-CONFIG " + org.json.JSONObject().apply {
                    put("baseUrl", lc.baseUrl)
                    put("email", lc.email)
                    put("password", lc.password)
                }.toString()
                db.insertMessage(
                    acc.botAddress, outgoing = true, text = cfgText,
                    time = System.currentTimeMillis(), status = 0
                )
            }
            sendHandshake(acc.botAddress)
        }
        _onboarded.value = true
        refreshChats()
        scope.launch { syncLoop() }
    }

    suspend fun saveLcAccount(a: LcAccount) {
        settings.saveLc(a)
    }

    // -- chats --------------------------------------------------------------------
    fun openChat(email: String?) {
        _openChat.value = email
        if (email != null) {
            loadMessages(email)
            db.resetUnread(email)
            refreshChats()
            // immediate freshness on open
            scope.launch {
                try { syncOnce() } catch (_: Exception) { }
            }
        }
    }

    private fun loadMessages(email: String) {
        _openMessages.value = db.messages(email)
    }

    fun refreshChats() {
        _chats.value = db.listChats()
    }

    fun fingerprint8(email: String): String? =
        db.getContact(email)?.fingerprint?.takeLast(8)?.uppercase()

    fun ownFingerprint(): String? = try {
        secretKey?.let { Pgp.exportPublicKey(it) }?.let { block ->
            Pgp.importPublicKey(block)?.fingerprint?.takeLast(8)?.uppercase()
        }
    } catch (_: Exception) { null }

    fun ensureContact(email: String, name: String? = null, isBot: Boolean = false) {
        if (db.getContact(email) == null) {
            db.upsertContact(
                Contact(
                    email = email,
                    name = name ?: email.substringBefore('@'),
                    fingerprint = null,
                    pubkey = null,
                    repliedHandshake = false,
                    isBot = isBot,
                )
            )
        }
    }

    // -- sending --------------------------------------------------------------------
    fun send(chatEmail: String, text: String) {
        val acc = account ?: return
        val contact = db.getContact(chatEmail)
            ?: run {
                ensureContact(chatEmail)
                db.getContact(chatEmail)!!
            }
        val id = db.insertMessage(chatEmail, outgoing = true, text = text,
            time = System.currentTimeMillis(), status = 0)
        if (_openChat.value == chatEmail) loadMessages(chatEmail)
        refreshChats()
        scope.launch {
            if (contact.pubkey == null) {
                sendHandshake(chatEmail)
                // message stays pending until the key arrives
            } else {
                sendEncrypted(acc, contact, text, id)
            }
            scheduleReplyCatchUp()
        }
    }

    private suspend fun sendEncrypted(acc: Account, contact: Contact, text: String, msgId: Long) {
        val sk = secretKey ?: return
        try {
            val armored = Pgp.encrypt(contact.pubkey!!, text)
            mailClient(acc).send(
                contact.email, "E2E ${tagFor(contact.email)}", armored
            )
            db.setMessageStatus(msgId, 1)
        } catch (e: Exception) {
            Log.w(TAG, "send to ${contact.email} failed", e)
            db.setMessageStatus(msgId, 2)
        }
        if (_openChat.value == contact.email) loadMessages(contact.email)
        refreshChats()
    }

    private fun tagFor(email: String): String = "main"

    private suspend fun sendHandshake(to: String) {
        val acc = account ?: return
        val sk = secretKey ?: return
        try {
            val body = "E2E handshake\n\n" + Pgp.exportPublicKey(sk) + "\n"
            mailClient(acc).send(to, "E2E-KEY-EXCHANGE", body)
            db.markHandshakeReplied(to)
        } catch (e: Exception) {
            Log.w(TAG, "handshake to $to failed", e)
        }
    }

    // -- receiving --------------------------------------------------------------------
    suspend fun syncOnce() {
        syncMutex.withLock {
            val acc = account ?: return
            _syncing.value = true
            try {
                val incoming = mailClient(acc).fetchE2E()
                var changed = false
                for (m in incoming) {
                    val subject = m.subject.uppercase().replaceFirst("RE:", "").trim()
                    if (subject.startsWith("E2E-KEY-EXCHANGE")) {
                        handleHandshake(m); changed = true
                    } else {
                        changed = handleEncrypted(m) || changed
                    }
                }
                flushPending(acc)
                refreshChats()
                _openChat.value?.let { loadMessages(it) }
            } finally {
                _syncing.value = false
            }
        }
    }

    private suspend fun handleHandshake(m: io.github.sokol549.mailbridge.mail.MailMsg) {
        val block = Pgp.extractPublicKeyBlock(m.body) ?: run {
            Log.w(TAG, "handshake from ${m.from} without key block")
            return
        }
        val imported = Pgp.importPublicKey(block) ?: run {
            Log.w(TAG, "handshake from ${m.from}: bad key")
            return
        }
        val existing = db.getContact(m.from)
        if (existing == null) {
            db.upsertContact(
                Contact(m.from, m.from.substringBefore('@'), imported.fingerprint,
                    imported.armored, repliedHandshake = false, isBot = false)
            )
        } else {
            db.setContactKey(m.from, imported.fingerprint, imported.armored)
        }
        Log.i(TAG, "stored key for ${m.from} (${imported.fingerprint.takeLast(8)})")
        val nowReplied = existing?.repliedHandshake == true
        if (!nowReplied) sendHandshake(m.from)
    }

    private suspend fun handleEncrypted(m: io.github.sokol549.mailbridge.mail.MailMsg): Boolean {
        val contact = db.getContact(m.from)
        val sk = secretKey
        if (contact?.pubkey == null || sk == null) {
            Log.w(TAG, "encrypted mail from ${m.from} but no key yet")
            return false
        }
        val plain = Pgp.decrypt(sk, m.body)
        if (plain == null) {
            Log.w(TAG, "decrypt failed for mail from ${m.from}")
            return false
        }
        db.insertMessage(m.from, outgoing = false, text = plain.trim(),
            time = m.date, status = 3)
        if (_openChat.value == m.from) {
            db.resetUnread(m.from)
        } else {
            db.addUnread(m.from)
        }
        notifyIncoming(m.from, contact.name, plain.trim())
        return true
    }

    private suspend fun flushPending(acc: Account) {
        val contacts = db.listContacts()
        for (contact in contacts) {
            val pending = db.pendingMessages(contact.email)
            if (pending.isEmpty()) continue
            if (contact.pubkey == null) {
                if (!contact.repliedHandshake) sendHandshake(contact.email)
                continue
            }
            for (msg in pending) {
                sendEncrypted(acc, contact, msg.text, msg.id)
            }
        }
    }

    private fun mailClient(acc: Account) = MailClient(
        MailAccount(
            email = acc.email,
            password = acc.password,
            displayName = acc.displayName,
            imapHost = acc.imapHost,
            smtpHost = acc.smtpHost,
        )
    )

    // -- for the foreground service -------------------------------------------
    fun currentAccount(): Account? = account

    suspend fun idleWait(seconds: Int): Boolean {
        val acc = account ?: return false
        return mailClient(acc).idleWait(seconds)
    }

    private fun notifyIncoming(chatEmail: String, name: String, text: String) {
        if (_openChat.value == chatEmail) return
        if (Build.VERSION.SDK_INT >= 33 &&
            appContext.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
            != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) return
        NotificationChannels.ensure(appContext)
        val n = NotificationCompat.Builder(appContext, NotificationChannels.MESSAGES)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle(name)
            .setContentText(text.take(120).replace("\n", " "))
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(appContext).notify(chatEmail.hashCode(), n)
        } catch (_: SecurityException) { }
    }
}
