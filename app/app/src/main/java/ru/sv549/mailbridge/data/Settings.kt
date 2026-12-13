package ru.sv549.mailbridge.data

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
)

class Settings(private val context: Context) {
    private val kEmail = stringPreferencesKey("email")
    private val kPass = stringPreferencesKey("password")
    private val kName = stringPreferencesKey("display_name")
    private val kBot = stringPreferencesKey("bot_address")

    val accountFlow: Flow<Account?> = context.dataStore.data.map { p ->
        val email = p[kEmail] ?: return@map null
        Account(
            email = email,
            password = p[kPass] ?: "",
            displayName = p[kName] ?: "",
            botAddress = p[kBot]?.takeIf { it.isNotBlank() },
        )
    }

    suspend fun account(): Account? = accountFlow.first()

    suspend fun save(a: Account) {
        context.dataStore.edit { p ->
            p[kEmail] = a.email
            p[kPass] = a.password
            p[kName] = a.displayName
            p[kBot] = a.botAddress ?: ""
        }
    }
}
