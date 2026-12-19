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

                val codeResponse = post(
                    "https://oauth.yandex.ru/device/code",
                    form(
                        "client_id" to clientId,
                        "device_id" to deviceId,
                        "device_name" to "Unified Music Android"
                    )
                )

                val deviceCode = jsonValue(codeResponse, "device_code")
                    ?: throw Exception("Код устройства не получен")

                val userCode = jsonValue(codeResponse, "user_code")
                    ?: throw Exception("Код пользователя не получен")

                val verificationUrl =
                    jsonValue(codeResponse, "verification_url")
                        ?: "https://oauth.yandex.ru/device"

                val interval =
                    jsonValue(codeResponse, "interval")?.toLongOrNull() ?: 5L

                val expiresIn =
                    jsonValue(codeResponse, "expires_in")?.toLongOrNull() ?: 300L

                main {
                    onCode(userCode, verificationUrl)
                    onStatus("Ожидаем подтверждения в Яндексе…")
                }

                var tokenFound = false
                val attempts = (expiresIn / interval).toInt()

                for (i in 0 until attempts) {
                    Thread.sleep(interval * 1000L)

                    val tokenResponse = post(
                        "https://oauth.yandex.ru/token",
                        form(
                            "grant_type" to "device_code",
                            "code" to deviceCode,
                            "client_id" to clientId
                        )
                    )

                    val token = jsonValue(
                        tokenResponse,
                        "access_token"
                    )

                    if (!token.isNullOrBlank()) {
                        tokenFound = true
                        main {
                            onSuccess(token)
                        }
                        break
                    }

                    val error = jsonValue(
                        tokenResponse,
                        "error"
                    )

                    if (
                        error != "authorization_pending" &&
                        error != "slow_down"
                    ) {
                        throw Exception(
                            jsonValue(
                                tokenResponse,
                                "error_description"
                            ) ?: "Ошибка авторизации"
                        )
                    }
                }

                if (!tokenFound) {
                    throw Exception("Время входа истекло")
                }
            } catch (e: Exception) {
                main {
                    onError(e.message ?: "Ошибка авторизации")
                }
            }
        }.start()
    }

    private fun post(
        url: String,
        body: String
    ): String {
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

    private fun jsonValue(
        json: String,
        key: String
    ): String? {
        val regex =
            "\"$key\"\\s*:\\s*\"([^\"]*)\"".toRegex()

        return regex.find(json)
            ?.groupValues
            ?.getOrNull(1)
    }

    private fun main(
        block: () -> Unit
    ) {
        handler.post(block)
    }
}