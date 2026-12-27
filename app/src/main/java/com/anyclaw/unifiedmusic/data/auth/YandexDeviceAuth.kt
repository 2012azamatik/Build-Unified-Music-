package com.anyclaw.unifiedmusic.data.auth

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.UUID

class YandexDeviceAuth(
    private val clientId: String,
    private val clientSecret: String = "53bc75238f0c4d08a118e51fe9203300"
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile private var workerThread: Thread? = null

    fun cancel() {
        workerThread?.interrupt()
        workerThread = null
    }

    fun start(
        onCode: (String, String) -> Unit,
        onStatus: (String) -> Unit,
        onSuccess: (String) -> Unit,
        onError: (String) -> Unit
    ) {
        cancel()
        val thread = Thread {
            try {
                val deviceId = UUID.randomUUID().toString()
                onMain { onStatus("Подключаемся к Яндексу…") }

                val codeResponseStr = post(
                    "https://oauth.yandex.ru/device/code",
                    form(
                        "client_id" to clientId,
                        "device_id" to deviceId,
                        "device_name" to "Unified Music Android"
                    )
                )

                val codeJson = JSONObject(codeResponseStr)
                val deviceCode = codeJson.optString("device_code")
                val userCode = codeJson.optString("user_code")
                val verificationUrl = codeJson.optString("verification_url", "https://oauth.yandex.ru/device")
                val interval = codeJson.optLong("interval", 5L).coerceIn(2L, 60L)
                val expiresIn = codeJson.optLong("expires_in", 600L).coerceIn(60L, 3600L)

                if (deviceCode.isBlank() || userCode.isBlank()) {
                    val err = codeJson.optString("error_description", "Не удалось получить код от Яндекса")
                    throw IllegalStateException(err)
                }

                onMain {
                    onCode(userCode, verificationUrl)
                    onStatus("Ожидаем подтверждения входа в Яндексе…")
                }

                val maxAttempts = (expiresIn / interval).toInt().coerceIn(10, 150)
                var pollInterval = interval

                for (i in 0 until maxAttempts) {
                    if (Thread.currentThread().isInterrupted) return@Thread
                    Thread.sleep(pollInterval * 1000L)
                    if (Thread.currentThread().isInterrupted) return@Thread

                    val tokenResponseStr = try {
                        post(
                            "https://oauth.yandex.ru/token",
                            form(
                                "grant_type" to "device_code",
                                "code" to deviceCode,
                                "client_id" to clientId,
                                "client_secret" to clientSecret
                            )
                        )
                    } catch (_: Exception) {
                        continue
                    }

                    val tokenJson = try { JSONObject(tokenResponseStr) } catch (_: Exception) { JSONObject() }
                    val token = tokenJson.optString("access_token")

                    if (token.isNotBlank() && token != "null") {
                        onMain { onSuccess(token) }
                        return@Thread
                    }

                    val error = tokenJson.optString("error")
                    if (error == "slow_down") {
                        pollInterval = (pollInterval + 5L).coerceAtMost(30L)
                        onMain { onStatus("Яндекс просит подождать…") }
                    } else if (error != "authorization_pending" && error.isNotBlank()) {
                        val desc = tokenJson.optString("error_description", error)
                        throw IllegalStateException(desc)
                    }
                }

                throw IllegalStateException("Время ожидания входа истекло")
            } catch (_: InterruptedException) {
            } catch (e: Exception) {
                val msg = when {
                    e.message?.contains("Unable to resolve host") == true -> "Нет подключения к интернету"
                    e.message?.contains("timeout") == true -> "Сервер не ответил вовремя. Попробуйте ещё раз"
                    else -> e.message ?: "Ошибка авторизации"
                }
                onMain { onError(msg) }
            }
        }
        workerThread = thread
        thread.start()
    }

    private fun post(address: String, body: String): String {
        val conn = URL(address).openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.connectTimeout = 40_000
        conn.readTimeout = 40_000
        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
        conn.setRequestProperty("Accept", "application/json")

        conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }

        val stream = if (conn.responseCode in 200..299) conn.inputStream else (conn.errorStream ?: conn.inputStream)
        return stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
    }

    private fun form(vararg values: Pair<String, String>): String {
        return values.joinToString("&") {
            URLEncoder.encode(it.first, "UTF-8") + "=" + URLEncoder.encode(it.second, "UTF-8")
        }
    }

    private fun onMain(block: () -> Unit) {
        mainHandler.post(block)
    }

    /** Clear cached Yandex OAuth token from the secure token store. */
    fun clearCache(context: Context) {
        val store = YandexTokenStore(context)
        store.clear()
    }
}
