package io.github.sokol549.mailbridge.lc

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

private const val TAG = "LcClient"

class LibreChatException(message: String) : Exception(message)

data class LcCredentials(
    val baseUrl: String,
    val email: String,
    val password: String,
)

/**
 * Minimal LibreChat REST client for onboarding-time login verification.
 * POST /api/auth/login {email,password} -> 200 {token} | 401/403 {message}
 */
class LcClient(private val creds: LcCredentials) {

    suspend fun verifyLogin(): LcVerifyResult = withContext(Dispatchers.IO) {
        val base = creds.baseUrl.trim().trimEnd('/')
        if (!base.startsWith("http")) {
            return@withContext LcVerifyResult.Error("Неверный адрес: $base")
        }
        val conn = try {
            val url = URL("$base/api/auth/login")
            (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15000
                readTimeout = 20000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Accept", "application/json")
            }
        } catch (e: Exception) {
            return@withContext LcVerifyResult.Error("Сервер недоступен: ${e.message}")
        }

        try {
            val body = JSONObject().apply {
                put("email", creds.email.trim())
                put("password", creds.password)
            }.toString()
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.use { it.readText() } ?: ""
            when (code) {
                200 -> {
                    val json = JSONObject(text)
                    if (json.optBoolean("twoFAPending")) {
                        LcVerifyResult.Error("На аккаунте включена 2FA — для моста её нужно отключить")
                    } else if (json.optString("token").isNotEmpty()) {
                        LcVerifyResult.Ok
                    } else {
                        LcVerifyResult.Error("Ответ сервера без токена")
                    }
                }
                401, 403 -> {
                    val msg = try { JSONObject(text).optString("message") } catch (_: Exception) { text }
                    LcVerifyResult.Error("Неверный логин или пароль: ${msg.take(120)}")
                }
                else -> LcVerifyResult.Error("HTTP $code: ${text.take(120)}")
            }
        } catch (e: Exception) {
            Log.w(TAG, "verifyLogin failed", e)
            LcVerifyResult.Error("Ошибка запроса: ${e.message}")
        } finally {
            conn.disconnect()
        }
    }
}

sealed class LcVerifyResult {
    object Ok : LcVerifyResult()
    data class Error(val message: String) : LcVerifyResult()
}
