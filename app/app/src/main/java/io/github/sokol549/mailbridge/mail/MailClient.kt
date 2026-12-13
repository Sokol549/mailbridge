package io.github.sokol549.mailbridge.mail

import android.util.Log
import jakarta.mail.Authenticator
import jakarta.mail.Flags
import jakarta.mail.Folder
import jakarta.mail.Message
import jakarta.mail.Multipart
import jakarta.mail.PasswordAuthentication
import jakarta.mail.Session
import jakarta.mail.Transport
import jakarta.mail.internet.InternetAddress
import jakarta.mail.internet.MimeMessage
import jakarta.mail.internet.MimeUtility
import jakarta.mail.search.FlagTerm
import java.util.Date
import java.util.Properties

private const val TAG = "MailClient"

data class MailMsg(
    val from: String,
    val subject: String,
    val body: String,
    val messageId: String,
    val date: Long,
)

data class MailAccount(
    val email: String,
    val password: String,
    val displayName: String,
    val imapHost: String = "imap.yandex.ru",
    val imapPort: Int = 993,
    val smtpHost: String = "smtp.yandex.ru",
    val smtpPort: Int = 465,
)

/** Jakarta Mail client: fetch unseen E2E mails over IMAP (archiving them to
 *  a dedicated folder so the general inbox stays clean), send over SMTP. */
class MailClient(private val acct: MailAccount) {

    private companion object {
        const val ARCHIVE_FOLDER = "E2E"
    }

    private fun imapProps(): Properties = Properties().apply {
        put("mail.store.protocol", "imap")
        put("mail.imap.host", acct.imapHost)
        put("mail.imap.port", acct.imapPort.toString())
        put("mail.imap.ssl.enable", "true")
        put("mail.imap.connectiontimeout", "15000")
        put("mail.imap.timeout", "30000")
        put("mail.mime.address.strict", "false")
    }

    private fun smtpProps(): Properties = Properties().apply {
        put("mail.transport.protocol", "smtp")
        put("mail.smtp.host", acct.smtpHost)
        put("mail.smtp.port", acct.smtpPort.toString())
        put("mail.smtp.ssl.enable", "true")
        put("mail.smtp.auth", "true")
        put("mail.smtp.connectiontimeout", "15000")
        put("mail.smtp.timeout", "30000")
    }

    private fun auth() = object : Authenticator() {
        override fun getPasswordAuthentication() =
            PasswordAuthentication(acct.email, acct.password)
    }

    fun fetchE2E(): List<MailMsg> {
        val out = mutableListOf<MailMsg>()
        val session = Session.getInstance(imapProps(), auth())
        val store = session.getStore("imap")
        store.connect(acct.email, acct.password)
        try {
            val inbox = store.getFolder("INBOX")
            inbox.open(Folder.READ_WRITE)
            try {
                val unseen = inbox.search(FlagTerm(Flags(Flags.Flag.SEEN), false))
                val toArchive = mutableListOf<Message>()
                for (m in unseen) {
                    try {
                        val subj = decodeSubject(m)
                        if (!subj.uppercase().replaceFirst("RE:", "").trim().startsWith("E2E")) continue
                        val from = (m.from?.firstOrNull() as? InternetAddress)?.address
                            ?: continue
                        val body = bodyText(m) ?: ""
                        val date = m.sentDate?.time ?: m.receivedDate?.time ?: System.currentTimeMillis()
                        out += MailMsg(
                            from = from.lowercase(),
                            subject = subj,
                            body = body,
                            messageId = m.getHeader("Message-ID")?.firstOrNull() ?: "",
                            date = date,
                        )
                        m.setFlag(Flags.Flag.SEEN, true)
                        toArchive += m
                    } catch (e: Exception) {
                        Log.w(TAG, "parse message failed", e)
                    }
                }
                if (toArchive.isNotEmpty()) archive(store, inbox, toArchive)
            } finally {
                inbox.close(false)
            }
        } finally {
            store.close()
        }
        return out
    }

    /** Move processed E2E messages out of INBOX into the E2E folder. */
    private fun archive(store: jakarta.mail.Store, inbox: Folder, msgs: List<Message>) {
        try {
            val dest = store.getFolder(ARCHIVE_FOLDER)
            if (!dest.exists()) dest.create(Folder.HOLDS_MESSAGES)
            dest.open(Folder.READ_WRITE)
            try {
                (inbox as org.eclipse.angus.mail.imap.IMAPFolder)
                    .moveMessages(msgs.toTypedArray(), dest as org.eclipse.angus.mail.imap.IMAPFolder)
            } finally {
                dest.close(false)
            }
        } catch (e: Exception) {
            Log.w(TAG, "archive move failed: ${e.message}")
        }
    }

    private fun decodeSubject(m: Message): String = try {
        MimeUtility.decodeText(m.subject ?: "")
    } catch (_: Exception) {
        m.subject ?: ""
    }

    private fun bodyText(part: jakarta.mail.Part): String? {
        return try {
            when {
                part.isMimeType("text/plain") -> part.content as? String
                part.isMimeType("multipart/*") -> {
                    val mp = part.content as Multipart
                    (0 until mp.count).firstNotNullOfOrNull { bodyText(mp.getBodyPart(it)) }
                }
                else -> null
            }
        } catch (_: Exception) {
            null
        }
    }

    fun send(to: String, subject: String, body: String, inReplyTo: String? = null) {
        val session = Session.getInstance(smtpProps(), auth())
        val msg = MimeMessage(session)
        msg.setFrom(InternetAddress(acct.email, acct.displayName))
        msg.setRecipient(Message.RecipientType.TO, InternetAddress(to))
        msg.subject = subject
        msg.setText(body, "UTF-8")
        msg.sentDate = Date()
        inReplyTo?.let {
            msg.setHeader("In-Reply-To", it)
            msg.setHeader("References", it)
        }
        Transport.send(msg)
    }

    /**
     * IMAP IDLE: block up to [timeoutSeconds] waiting for a server push event
     * (new mail). Returns when the server sends an event or the timeout expires.
     */
    fun idleWait(timeoutSeconds: Int): Boolean {
        val session = Session.getInstance(imapProps(), auth())
        val store = session.getStore("imap")
        store.connect(acct.email, acct.password)
        var woke = false
        try {
            val inbox = store.getFolder("INBOX") as org.eclipse.angus.mail.imap.IMAPFolder
            inbox.open(Folder.READ_ONLY)
            val t = Thread {
                try { inbox.idle(); woke = true } catch (_: Exception) { }
            }
            t.isDaemon = true
            t.start()
            t.join(timeoutSeconds * 1000L)
            if (t.isAlive) {
                // closing the store interrupts a hanging idle()
                try { store.close() } catch (_: Exception) { }
                t.join(3000)
            } else {
                try { store.close() } catch (_: Exception) { }
            }
        } catch (e: Exception) {
            Log.w(TAG, "idle wait failed: ${e.message}")
            try { store.close() } catch (_: Exception) { }
        }
        return woke
    }
}
