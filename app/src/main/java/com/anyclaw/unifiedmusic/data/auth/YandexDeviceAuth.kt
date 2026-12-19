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

                val codeResponse = post(
                    "https://oauth.yandex.com/device/code",
                    form(
                        "client_id" to clientId,
                        "device_id" to deviceId,
                        "device_name" to "Unified Music Android"
                    )
                )

                val deviceCode = jsonValue(codeResponse, "device_code")
                    ?: throw IllegalStateException(
                        "Яндекс не выдал код: $codeResponse"
                    )

                val userCode = jsonValue(codeResponse, "user_code")
                    ?: throw IllegalStateException(
                        "Яндекс не выдал пользовательский код: $codeResponse"
                    )

                val verificationUrl = jsonValue(
                    codeResponse,
                    "verification_url"
                ) ?: "https://oauth.yandex.com/device"

                val interval = jsonValue(
                    codeResponse,
                    "interval"
                )?.toLongOrNull() ?: 5L

                val expiresIn = jsonValue(
                    codeResponse,
                    "expires_in"
                )?.toLongOrNull() ?: 600L

                onMain {
                    onCode(userCode, verificationUrl)
                    onStatus("Ожидаем подтверждения в Яндексе…")
                }

                val attempts = (expiresIn / interval)
                    .toInt()
                    .coerceAtMost(120)

                repeat(attempts) {
                    Thread.sleep(interval * 1000L)

                    val tokenResponse = post(
                        "https://build-unified-music.onrender.com/token",
                        form(
                            "device_code" to deviceCode
                        )
                    )

                    val token = jsonValue(
                        tokenResponse,
                        "access_token"
                    )

                    if (!token.isNullOrBlank()) {
                        onMain {
                            onSuccess(token)
                        }
                        return@Thread
                    }

                    val error = jsonValue(
                        tokenResponse,
                        "error"
                    )

                    if (
                        error != "authorization_pending" &&
                        error != "slow_down"
                    ) {
                        throw IllegalStateException(
                            jsonValue(
                                tokenResponse,
                                "error_description"
                            ) ?: tokenResponse
                        )
                    }
                }

                throw IllegalStateException(
                    "Время ожидания входа истекло"
                )
            } catch (error: Exception) {
                onMain {
                    onError(
                        error.message ?: "Ошибка авторизации"
                    )
                }
            }
        }.start()
    }

    private fun post(
        address: String,
        body: String
    ): String {
        val connection = URL(address)
            .openConnection() as HttpURLConnection

        connection.requestMethod = "POST"
        connection.doOutput = true
        connection.connectTimeout = 20_000
        connection.readTimeout = 20_000

        connection.setRequestProperty(
            "Content-Type",
            "application/x-www-form-urlencoded"
        )

        connection.outputStream.use {
            it.write(body.toByteArray(Charsets.UTF_8))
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
            val key = URLEncoder.encode(
                it.first,
                "UTF-8"
            )

            val value = URLEncoder.encode(
                it.second,
                "UTF-8"
            )

            "$key=$value"
        }
    }

    private fun jsonValue(
        json: String,
        key: String
    ): String? {
        val pattern = (
            "\"${Regex.escape(key)}\"\\s*:\\s*\"([^\"]*)\""
        ).toRegex()

        return pattern
            .find(json)
            ?.groupValues
            ?.getOrNull(1)
    }

    private fun onMain(
        block: () -> Unit
    ) {
        mainHandler.post(block)
    }
}
