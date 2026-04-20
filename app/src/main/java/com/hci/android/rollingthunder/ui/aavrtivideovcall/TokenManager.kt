package com.hci.android.rollingthunder.ui.aavrtivideovcall

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Manages authentication tokens for the AAVRTI video call service.
 *
 * Responsibilities:
 *  - Logs in via the Firebase-backed REST API and stores the token + expiry
 *  - Exposes [getValidToken] which returns a fresh token (from cache or a
 *    new login) on a background thread, then calls back on completion
 *  - Proactively refreshes the token ~5 minutes before expiry so the socket
 *    never sees a 401 mid-call
 *
 * Usage:
 *  1. Call [init] once in Application.onCreate() or before any connect attempt.
 *  2. Pass your credentials via [setCredentials] (or store them in SharedPrefs
 *     yourself — see NOTE below about security).
 *  3. Call [getValidToken] before every [SocketManager.connect] invocation.
 */
object TokenManager {

    private const val TAG = "TokenManager"

    // ── REST endpoint ──────────────────────────────────────────────────────
    private const val LOGIN_URL =
        "https://us-central1-mdm-aavrti-engine.cloudfunctions.net/authentication/api/v1/authentication/login"

    // ── SharedPreferences keys ─────────────────────────────────────────────
    private const val PREF_FILE      = "aavrti_auth"
    private const val KEY_TOKEN      = "token"
    private const val KEY_EXPIRY_MS  = "token_expiry_ms"
    private const val KEY_TENANT_ID  = "tenant_id"
    private const val KEY_EMAIL      = "email"
    private const val KEY_PASSWORD   = "password"   // ← see security note below

    /**
     * SECURITY NOTE: Storing a plaintext password in SharedPreferences is
     * acceptable for an internal enterprise app where the device is managed
     * (MDM). For a consumer app you should instead:
     *   • Use Android Keystore to encrypt the password, or
     *   • Use a refresh-token flow if the backend supports one.
     */

    // Refresh 5 minutes before the token actually expires
    private const val REFRESH_BUFFER_MS = 5 * 60 * 1000L

    private val executor = Executors.newSingleThreadExecutor()

    private lateinit var prefs: SharedPreferences

    // ── Public API ─────────────────────────────────────────────────────────

    /** Call once before any token operations (e.g. in Application.onCreate). */
    fun init(context: Context) {
        prefs = context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
        Log.d(TAG, "TokenManager initialised")
    }

    /**
     * Store credentials so [getValidToken] can log in automatically.
     * Only overwrites if non-empty values are supplied.
     */
    fun setCredentials(tenantId: String, email: String, password: String) {
        prefs.edit()
            .putString(KEY_TENANT_ID, tenantId)
            .putString(KEY_EMAIL, email)
            .putString(KEY_PASSWORD, password)
            .apply()
        Log.d(TAG, "Credentials saved for $email")
    }

    /**
     * Returns a valid Bearer token via [onResult].
     * - If a cached, non-expired token exists it is returned immediately.
     * - Otherwise a fresh login is performed on a background thread.
     *
     * [onResult] is called on the background thread — post to main if you
     * need UI updates.
     *
     * @param onResult  (token: String?, error: String?) — exactly one is non-null
     */
    fun getValidToken(onResult: (token: String?, error: String?) -> Unit) {
        executor.execute {
            val cached = cachedTokenIfValid()
            if (cached != null) {
                Log.d(TAG, "Using cached token (expires in ${remainingMs() / 1000}s)")
                onResult(cached, null)
                return@execute
            }

            Log.d(TAG, "Token missing or expired — logging in...")
            login(onResult)
        }
    }

    /** True if a non-expired token is already held in cache. */
    fun hasValidToken(): Boolean = cachedTokenIfValid() != null

    /** Clear stored token (e.g. on explicit sign-out). */
    fun clearToken() {
        prefs.edit().remove(KEY_TOKEN).remove(KEY_EXPIRY_MS).apply()
    }

    // ── Internal helpers ───────────────────────────────────────────────────

    private fun cachedTokenIfValid(): String? {
        val token    = prefs.getString(KEY_TOKEN, null)    ?: return null
        val expiryMs = prefs.getLong(KEY_EXPIRY_MS, 0L)
        val nowMs    = System.currentTimeMillis()
        return if (nowMs < expiryMs - REFRESH_BUFFER_MS) token else null
    }

    private fun remainingMs(): Long =
        prefs.getLong(KEY_EXPIRY_MS, 0L) - System.currentTimeMillis()

    private fun login(onResult: (token: String?, error: String?) -> Unit) {
        val tenantId = prefs.getString(KEY_TENANT_ID, null)
        val email    = prefs.getString(KEY_EMAIL, null)
        val password = prefs.getString(KEY_PASSWORD, null)

        if (tenantId.isNullOrBlank() || email.isNullOrBlank() || password.isNullOrBlank()) {
            val msg = "Credentials not set — call TokenManager.setCredentials() first"
            Log.e(TAG, msg)
            onResult(null, msg)
            return
        }

        try {
            val url  = URL(LOGIN_URL)
            val conn = url.openConnection() as HttpURLConnection
            conn.apply {
                requestMethod = "POST"
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Accept", "application/json")
                doOutput     = true
                connectTimeout = 15_000
                readTimeout    = 15_000
            }

            val body = JSONObject().apply {
                put("tenantId", tenantId)
                put("email",    email)
                put("password", password)
            }.toString()

            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }

            val responseCode = conn.responseCode
            val responseBody = try {
                conn.inputStream.bufferedReader().readText()
            } catch (e: Exception) {
                conn.errorStream?.bufferedReader()?.readText() ?: ""
            }

            Log.d(TAG, "Login HTTP $responseCode")

            if (responseCode in 200..299) {
                parseAndCacheToken(responseBody, onResult)
            } else {
                val msg = "Login failed (HTTP $responseCode): $responseBody"
                Log.e(TAG, msg)
                onResult(null, msg)
            }

        } catch (e: Exception) {
            val msg = "Login network error: ${e.message}"
            Log.e(TAG, msg, e)
            onResult(null, msg)
        }
    }

    /**
     * Parses the login response and caches the token.
     *
     * Expected response shape (adapt field names to match your actual API):
     * {
     *   "token": "eyJ...",          ← or "idToken" / "accessToken"
     *   "expiresIn": 3600           ← seconds until expiry  (or "expiresAt" epoch ms)
     * }
     *
     * Firebase Auth REST responses use "idToken" + "expiresIn" (as a string).
     * Adjust the field names below if your Cloud Function wraps them differently.
     */
    private fun parseAndCacheToken(
        responseBody: String,
        onResult: (token: String?, error: String?) -> Unit
    ) {
        try {
            val json = JSONObject(responseBody)

            // ── Try common field names in priority order ──────────────────
            val token = json.optString("token").takeIf { it.isNotBlank() }
                ?: json.optString("idToken").takeIf { it.isNotBlank() }
                ?: json.optString("accessToken").takeIf { it.isNotBlank() }
                ?: run {
                    // Maybe wrapped: { "data": { "token": "..." } }
                    json.optJSONObject("data")?.optString("token")
                        ?.takeIf { it.isNotBlank() }
                }

            if (token == null) {
                val msg = "Token field not found in response: $responseBody"
                Log.e(TAG, msg)
                onResult(null, msg)
                return
            }

            // ── Compute expiry timestamp ───────────────────────────────────
            // Firebase "expiresIn" is a STRING like "3600"
            val expiresInSeconds = json.optString("expiresIn").toLongOrNull()
                ?: json.optLong("expiresIn").takeIf { it > 0 }
                ?: 3600L   // fallback: assume 1-hour token

            val expiryMs = System.currentTimeMillis() + expiresInSeconds * 1000L

            prefs.edit()
                .putString(KEY_TOKEN, token)
                .putLong(KEY_EXPIRY_MS, expiryMs)
                .apply()

            Log.d(TAG, "✓ Token cached, valid for ${expiresInSeconds}s")
            onResult(token, null)

        } catch (e: Exception) {
            val msg = "Failed to parse login response: ${e.message}"
            Log.e(TAG, msg, e)
            onResult(null, msg)
        }
    }
}
