package com.anyclaw.unifiedmusic.data.auth

import android.os.Handler
import android.os.Looper
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.UUID

class YandexDeviceAuth(
    private val clientId: String
) {
    private val handler = Handler(Looper.getMainLooper())

    fun start(
        onCode: (String, String) -> Unit,
        onStatus: (String) -> Unit,
        onSuccess: (String) -> Unit,
        onError: (String) -> Unit
    ) {
        Thread {
            try {
                val deviceId = UUID.randomUUID().toString()

                val response = post(
                    "https://oauth.yandex.ru/device/code",
                    form(
                        "client_id" to clientId,
                        "device_id" to deviceId,
                        "device_name" to "Unified Music Android"
                    )
                )

                val deviceCode = value(response, "device_code")
                    ?: throw Exception("Код устройства не получен")

                val userCode = value(response, "user_code")
                    ?: throw Exception("Код пользователя не получен")

                val verificationUrl =
                    value(response, "verification_url")
                        ?: "https://oauth.yandex.ru/device"

                val interval =
                    value(response, "interval")?.toLongOrNull() ?: 5L

                val expiresIn =
                    value(response, "expires_in")?.toLongOrNull() ?: 300L

                main { onCode(userCode, verificationUrl) }
                main { onStatus("Ожидаем подтверждения в Яндексе…") }

                repeat((expiresIn / interval).toInt()) {
                    Thread.sleep(interval * 1000)

                    val tokenResponse = post(
                        "https://oauth.yandex.ru/token",
                        form(
                            "grant_type" to "device_code",
                            "code" to deviceCode,
                            "client_id" to clientId
                        )
                    )

                    val token = value(tokenResponse, "access_token")

                    if (!token.isNullOrBlank()) {
                        main { onSuccess(token) }
                        return@Thread
                    }

                    val error = value(tokenResponse, "error")

                    if (error != "authorization_pending" &&
                        error != "slow_down"
                    ) {
                        throw Exception(
                            value(tokenResponse, "error_description")
                                ?: "Ошибка авторизации"
                        )
                    }
                }

                throw Exception("Время входа истекло")
            } catch (e: Exception) {
                main {
                    onError(e.message ?: "Ошибка авторизации")
                }
            }
        }.start()
    }

    private fun post(url: String, body: String): String {
        val connection =
            URL(url).openConnection() as HttpURLConnection

        connection.requestMethod = "POST"
        connection.doOutput = true
        connection.connectTimeout = 15000
        connection.readTimeout = 15000
        connection.setRequestProperty(
            "Content-Type",
            "application/x-www-form-urlencoded"
        )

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

    private fun form(
        vararg values: Pair<String, String>
    ): String {
        return values.joinToString("&") {
            "${URLEncoder.encode(it.first, "UTF-8")}=" +
                URLEncoder.encode(it.second, "UTF-8")
        }
    }

    private fun value(
        json: String,
        key: String
    ): String? {
        val regex =
            "\"$key\"\\s*:\\s*\"([^\"]*)\"".toRegex()

        return regex.find(json)
            ?.groupValues
            ?.getOrNull(1)
    }

    private fun main(block: () -> Unit) {
        handler.post(block)
    }
}
