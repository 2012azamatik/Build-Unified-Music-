package com.anyclaw.unifiedmusic.data.auth

import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.UUID

/** Yandex OAuth Device Flow (official /device/code and /token endpoints). */
class YandexDeviceAuth(
    private val clientId: String,
    private val clientSecret: String = "53bc75238f0c4d08a118e51fe9203300"
) {
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile private var workerThread: Thread? = null
    @Volatile private var cancelled = false

    fun cancel() {
        cancelled = true
        workerThread?.interrupt()
        workerThread = null
    }

    fun start(
        onCode: (userCode: String, verificationUrl: String) -> Unit,
        onStatus: (String) -> Unit,
        onSuccess: (String) -> Unit,
        onError: (String) -> Unit
    ) {
        cancel()
        cancelled = false
        val thread = Thread {
            try {
                onMain { onStatus("Запрашиваем код устройства…") }
                val deviceId = UUID.randomUUID().toString()
                val codePair = post(
                    "https://oauth.yandex.ru/device/code",
                    form(
                        "client_id" to clientId,
                        "device_id" to deviceId,
                        "device_name" to "Muzon Android"
                    )
                )
                val codeJson = JSONObject(codePair.second)
                val deviceCode = codeJson.optString("device_code")
                val userCode = codeJson.optString("user_code")
                val verificationUrl = codeJson.optString("verification_url", "https://oauth.yandex.ru/device")
                val intervalSec = codeJson.optLong("interval", 5L).coerceIn(2L, 60L)
                val expiresIn = codeJson.optLong("expires_in", 600L).coerceIn(60L, 1800L)

                if (deviceCode.isBlank() || userCode.isBlank()) {
                    throw IllegalStateException(errorMessage(codeJson, "Не удалось получить код устройства"))
                }
                if (cancelled || Thread.currentThread().isInterrupted) return@Thread
                onMain { onCode(userCode, verificationUrl) }

                var pollSec = intervalSec
                val deadline = System.currentTimeMillis() + expiresIn * 1000L
                while (System.currentTimeMillis() < deadline) {
                    Thread.sleep(pollSec * 1000L)
                    if (cancelled || Thread.currentThread().isInterrupted) return@Thread

                    val tokenPair = post(
                        "https://oauth.yandex.ru/token",
                        form(
                            "grant_type" to "device_code",
                            "code" to deviceCode,
                            "client_id" to clientId,
                            "client_secret" to clientSecret
                        )
                    )
                    val tokenJson = runCatching { JSONObject(tokenPair.second) }.getOrNull() ?: JSONObject()
                    val token = tokenJson.optString("access_token")
                    if (token.isNotBlank() && token != "null") {
                        if (!cancelled) onMain { onSuccess(token) }
                        return@Thread
                    }

                    when (val error = tokenJson.optString("error")) {
                        "authorization_pending", "slow_down" -> {
                            if (error == "slow_down") pollSec = (pollSec + 5L).coerceAtMost(30L)
                            onMain { onStatus("Ожидаем подтверждения кода… Введите его на странице Яндекса") }
                        }
                        "expired_token", "invalid_grant" -> throw IllegalStateException("Код истёк. Нажмите «Новый код», чтобы получить свежий")
                        else -> throw IllegalStateException(errorMessage(tokenJson, "Ошибка входа: $error"))
                    }
                }
                throw IllegalStateException("Время действия кода истекло. Запросите новый код")
            } catch (_: InterruptedException) {
                // Cancelled by user — nothing to report.
            } catch (e: Exception) {
                if (!cancelled) {
                    val msg = when {
                        e.message?.contains("Unable to resolve host", true) == true -> "Нет подключения к интернету"
                        e.message?.contains("timeout", true) == true -> "Яндекс не ответил вовремя. Проверьте сеть и попробуйте ещё раз"
                        !e.message.isNullOrBlank() -> e.message!!
                        else -> "Не удалось выполнить вход по коду"
                    }
                    onMain { onError(msg) }
                }
            }
        }
        workerThread = thread
        thread.start()
    }

    private fun errorMessage(json: JSONObject, fallback: String): String {
        val desc = json.optString("error_description")
        val err = json.optString("error")
        return when {
            desc.isNotBlank() && desc != "null" -> desc
            err.isNotBlank() -> "$fallback ($err)"
            else -> fallback
        }
    }

    private fun post(address: String, body: String): Pair<Int, String> {
        val conn = URL(address).openConnection() as HttpURLConnection
        return try {
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.connectTimeout = 20_000
            conn.readTimeout = 20_000
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
            conn.setRequestProperty("Accept", "application/json")
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            code to text
        } finally {
            conn.disconnect()
        }
    }

    private fun form(vararg values: Pair<String, String>): String =
        values.joinToString("&") {
            URLEncoder.encode(it.first, "UTF-8") + "=" + URLEncoder.encode(it.second, "UTF-8")
        }

    private fun onMain(block: () -> Unit) {
        mainHandler.post(block)
    }
}
