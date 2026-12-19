package com.anyclaw.unifiedmusic.data.auth

import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.UUID

class YandexDeviceAuth(
    private val clientId: String
) {
    private val mainHandler = Handler(Looper.getMainLooper())

    fun start(
        onCode: (String, String) -> Unit,
        onStatus: (String) -> Unit,
        onSuccess: (String) -> Unit,
        onError: (String) -> Unit
    ) {
        Thread {
            try {
                val deviceId = UUID.randomUUID().toString()

                val codeJson = post(
                    "https://build-unified-music.onrender.com/token",
                    mapOf(
                        "client_id" to clientId,
                        "device_id" to deviceId,
                        "device_name" to "Unified Music Android"
                    )
                )

                val codeObject = JSONObject(codeJson)

                val deviceCode = codeObject.optString("device_code")
                val userCode = codeObject.optString("user_code")
                val verificationUrl = codeObject.optString(
                    "verification_url",
                    "https://oauth.yandex.ru/device"
                )
                val interval = codeObject.optLong("interval", 5L)
                val expiresIn = codeObject.optLong("expires_in", 300L)

                if (deviceCode.isEmpty() || userCode.isEmpty()) {
                    throw Exception(
                        codeObject.optString(
                            "error_description",
                            "Яндекс не выдал код"
                        )
                    )
                }

                main {
                    onCode(userCode, verificationUrl)
                    onStatus("Ожидаем подтверждения в Яндексе…")
                }

                var token: String? = null
                val attempts = (expiresIn / interval).toInt()

                repeat(attempts) {
                    if (token != null) return@repeat

                    Thread.sleep(interval * 1000L)

                    val tokenJson = post(
                        "https://oauth.yandex.ru/token",
                        mapOf(
                            "grant_type" to "device_code",
                            "code" to deviceCode,
                            "client_id" to clientId
                        )
                    )

                    val tokenObject = JSONObject(tokenJson)
                    val receivedToken =
                        tokenObject.optString("access_token")

                    if (receivedToken.isNotEmpty()) {
                        token = receivedToken
                        return@repeat
                    }

                    val error = tokenObject.optString("error")

                    if (
                        error.isNotEmpty() &&
                        error != "authorization_pending" &&
                        error != "slow_down"
                    ) {
                        throw Exception(
                            tokenObject.optString(
                                "error_description",
                                "Ошибка получения токена"
                            )
                        )
                    }
                }

                if (token.isNullOrEmpty()) {
                    throw Exception("Время входа истекло")
                }

                main {
                    onSuccess(token!!)
                }
            } catch (error: Exception) {
                main {
                    onError(
                        error.message ?: "Ошибка авторизации"
                    )
                }
            }
        }.start()
    }

    private fun post(
        address: String,
        values: Map<String, String>
    ): String {
        val connection =
            URL(address).openConnection() as HttpURLConnection

        connection.requestMethod = "POST"
        connection.doOutput = true
        connection.connectTimeout = 15000
        connection.readTimeout = 15000
        connection.setRequestProperty(
            "Content-Type",
            "application/x-www-form-urlencoded"
        )

        val body = values.entries.joinToString("&") {
            "${URLEncoder.encode(it.key, "UTF-8")}=" +
                URLEncoder.encode(it.value, "UTF-8")
        }

        connection.outputStream.use {
            it.write(body.toByteArray())
        }

        val stream =
            if (connection.responseCode in 200..299) {
                connection.inputStream
            } else {
                connection.errorStream
            }

        return stream.bufferedReader().use {
            it.readText()
        }
    }

    private fun main(action: () -> Unit) {
        mainHandler.post(action)
    }
}
