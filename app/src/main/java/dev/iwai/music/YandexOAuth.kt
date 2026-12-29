package dev.iwai.music

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Base64
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Yandex ID Authorization Code + PKCE.
 * Register the exact redirect URI iwai://oauth/callback in the Yandex OAuth app.
 * Supply the public client ID via -PYANDEX_CLIENT_ID=... (never commit a client secret).
 */
data class YandexProfile(
    val id: String,
    val login: String,
    val displayName: String?,
    val avatarUrl: String?
)

object YandexOAuth {
    private const val PREFS = "iwai_oauth_flow"
    private const val REDIRECT_URI = "iwai://oauth/callback"
    private const val AUTHORIZE_URL = "https://oauth.yandex.ru/authorize"
    private const val TOKEN_URL = "https://oauth.yandex.ru/token"

    fun begin(context: Context, clientId: String): Boolean {
        if (clientId.isBlank()) return false
        val verifierBytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val verifier = Base64.encodeToString(verifierBytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        val challenge = Base64.encodeToString(
            MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()),
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        )
        val stateBytes = ByteArray(24).also { SecureRandom().nextBytes(it) }
        val state = Base64.encodeToString(stateBytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("verifier", verifier).putString("state", state).apply()
        val uri = Uri.parse(AUTHORIZE_URL).buildUpon()
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("client_id", clientId)
            .appendQueryParameter("scope", "login:info login:avatar")
            .appendQueryParameter("redirect_uri", REDIRECT_URI)
            .appendQueryParameter("state", state)
            .appendQueryParameter("code_challenge", challenge)
            .appendQueryParameter("code_challenge_method", "S256")
            .build()
        context.startActivity(Intent(Intent.ACTION_VIEW, uri))
        return true
    }

    suspend fun complete(context: Context, callback: Uri, clientId: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            require(callback.scheme == "iwai" && callback.host == "oauth" && callback.path == "/callback") {
                "Неизвестный адрес возврата авторизации"
            }
            callback.getQueryParameter("error")?.let { error("Яндекс OAuth: $it") }
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val expectedState = prefs.getString("state", null) ?: error("Сессия входа истекла")
            require(callback.getQueryParameter("state") == expectedState) { "Проверка state не пройдена" }
            val verifier = prefs.getString("verifier", null) ?: error("PKCE verifier отсутствует")
            val code = callback.getQueryParameter("code") ?: error("Яндекс не вернул код авторизации")
            val body = listOf(
                "grant_type" to "authorization_code",
                "code" to code,
                "client_id" to clientId,
                "redirect_uri" to REDIRECT_URI,
                "code_verifier" to verifier
            ).joinToString("&") { (k, v) ->
                "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
            }
            val connection = (URL(TOKEN_URL).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 15000
                readTimeout = 15000
                setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            }
            val response = try {
                connection.outputStream.use { stream -> stream.write(body.toByteArray()) }
                val input = if (connection.responseCode in 200..299) connection.inputStream else connection.errorStream
                input.bufferedReader().use { reader -> reader.readText() }
            } finally {
                connection.disconnect()
            }
            val json = JSONObject(response)
            val token = json.optString("access_token")
            require(token.isNotBlank()) { json.optString("error_description", "Не удалось получить токен") }
            SecureTokenStore.save(context, token)
            prefs.edit().clear().apply()
        }
    }

    /**
     * Fetches the signed-in Yandex ID profile using the documented /info endpoint.
     * Only fields granted to the OAuth application are returned by Yandex.
     */
    suspend fun fetchProfile(context: Context): Result<YandexProfile> = withContext(Dispatchers.IO) {
        runCatching {
            val token = SecureTokenStore.read(context) ?: error("Аккаунт Яндекса не подключён")
            val connection = (URL("https://login.yandex.ru/info?format=json").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 12000
                readTimeout = 12000
                setRequestProperty("Authorization", "OAuth $token")
                setRequestProperty("Accept", "application/json")
            }
            val response = try {
                val status = connection.responseCode
                val stream = if (status in 200..299) connection.inputStream else connection.errorStream
                val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                if (status == 401 || status == 403) error("Яндекс отклонил авторизацию. Переподключи аккаунт.")
                if (status !in 200..299) error("Яндекс ID вернул HTTP $status")
                JSONObject(body)
            } finally {
                connection.disconnect()
            }
            val id = response.optString("id")
            val login = response.optString("login")
            require(id.isNotBlank() && login.isNotBlank()) { "Яндекс не вернул идентификатор или логин профиля" }
            val avatarId = response.optString("default_avatar_id").takeIf {
                it.isNotBlank() && !response.optBoolean("is_avatar_empty", false)
            }
            YandexProfile(
                id = id,
                login = login,
                displayName = response.optString("display_name").takeIf { it.isNotBlank() }
                    ?: response.optString("real_name").takeIf { it.isNotBlank() },
                avatarUrl = avatarId?.let { "https://avatars.yandex.net/get-yapic/$it/islands-200" }
            )
        }
    }
}

object SecureTokenStore {
    private const val PREFS = "iwai_secure_tokens"
    private const val KEY_ALIAS = "iwai_yandex_token_key"
    private const val TOKEN_KEY = "access_token"
    private const val IV_KEY = "access_token_iv"

    private fun secretKey(): javax.crypto.SecretKey {
        val keyStore = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? javax.crypto.SecretKey)?.let { return it }
        val generator = javax.crypto.KeyGenerator.getInstance(
            android.security.keystore.KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore"
        )
        generator.init(
            android.security.keystore.KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                android.security.keystore.KeyProperties.PURPOSE_ENCRYPT or android.security.keystore.KeyProperties.PURPOSE_DECRYPT
            ).setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true).build()
        )
        return generator.generateKey()
    }

    fun save(context: Context, token: String) {
        val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(javax.crypto.Cipher.ENCRYPT_MODE, secretKey())
        val encrypted = cipher.doFinal(token.toByteArray(Charsets.UTF_8))
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(TOKEN_KEY, Base64.encodeToString(encrypted, Base64.NO_WRAP))
            .putString(IV_KEY, Base64.encodeToString(cipher.iv, Base64.NO_WRAP)).apply()
    }

    fun read(context: Context): String? = runCatching {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val encrypted = Base64.decode(prefs.getString(TOKEN_KEY, null), Base64.NO_WRAP)
        val iv = Base64.decode(prefs.getString(IV_KEY, null), Base64.NO_WRAP)
        val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(javax.crypto.Cipher.DECRYPT_MODE, secretKey(), javax.crypto.spec.GCMParameterSpec(128, iv))
        String(cipher.doFinal(encrypted), Charsets.UTF_8)
    }.getOrNull()

    fun hasToken(context: Context): Boolean = read(context) != null

    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
        runCatching {
            java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry(KEY_ALIAS) }
        }
    }
}
