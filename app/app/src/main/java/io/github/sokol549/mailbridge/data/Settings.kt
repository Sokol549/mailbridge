package io.github.sokol549.mailbridge.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "settings")

data class Account(
    val email: String,
    val password: String,
    val displayName: String,
    val botAddress: String?,
    val imapHost: String = "imap.yandex.ru",
    val smtpHost: String = "smtp.yandex.ru",
)

object MailProviders {
    val YANDEX = Provider("yandex", "Яндекс", "imap.yandex.ru", "smtp.yandex.ru")
    val MAILRU = Provider("mailru", "Mail.ru", "imap.mail.ru", "smtp.mail.ru")
    val all = listOf(YANDEX, MAILRU)

    data class Provider(val id: String, val label: String, val imap: String, val smtp: String)

    fun byId(id: String?): Provider = all.firstOrNull { it.id == id } ?: YANDEX
}

data class LcAccount(
    val baseUrl: String,
    val email: String,
    val password: String,
)

class Settings(private val context: Context) {
    private val kEmail = stringPreferencesKey("email")
    private val kPass = stringPreferencesKey("password")
    private val kName = stringPreferencesKey("display_name")
    private val kBot = stringPreferencesKey("bot_address")
    private val kLcUrl = stringPreferencesKey("lc_base_url")
    private val kLcEmail = stringPreferencesKey("lc_email")
    private val kLcPass = stringPreferencesKey("lc_password")
    private val kProvider = stringPreferencesKey("mail_provider")

    val accountFlow: Flow<Account?> = context.dataStore.data.map { p ->
        val email = p[kEmail] ?: return@map null
        val provider = MailProviders.byId(p[kProvider])
        Account(
            email = email,
            password = p[kPass] ?: "",
            displayName = p[kName] ?: "",
            botAddress = p[kBot]?.takeIf { it.isNotBlank() },
            imapHost = provider.imap,
            smtpHost = provider.smtp,
        )
    }

    val lcAccountFlow: Flow<LcAccount?> = context.dataStore.data.map { p ->
        val url = p[kLcUrl] ?: return@map null
        LcAccount(
            baseUrl = url,
            email = p[kLcEmail] ?: "",
            password = p[kLcPass] ?: "",
        )
    }

    suspend fun account(): Account? = accountFlow.first()

    suspend fun lcAccount(): LcAccount? = lcAccountFlow.first()

    suspend fun save(a: Account, providerId: String = "yandex") {
        context.dataStore.edit { p ->
            p[kEmail] = a.email
            p[kPass] = a.password
            p[kName] = a.displayName
            p[kBot] = a.botAddress ?: ""
            p[kProvider] = providerId
        }
    }

    suspend fun saveLc(a: LcAccount) {
        context.dataStore.edit { p ->
            p[kLcUrl] = a.baseUrl
            p[kLcEmail] = a.email
            p[kLcPass] = a.password
        }
    }
}
