package com.anyclaw.unifiedmusic.data.auth

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import org.json.JSONObject
import org.json.JSONException
import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLEncoder
import java.net.UnknownHostException
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLException

class YandexDeviceAuth(
    private val clientId: String
) {

    private val mainHandler = Handler(Looper.getMainLooper())

    private val generation = AtomicInteger(0)

    @Volatile
    private var worker: Thread? = null

    companion object {

        private const val DEVICE_CODE_URL =
            "https://oauth.yandex.com/device/code"

        private const val TOKEN_URL =
            "https://oauth.yandex.com/token"

        private const val VERIFICATION_URL =
            "https://oauth.yandex.com/device"

        private const val CONNECT_TIMEOUT = 20_000

        private const val READ_TIMEOUT = 20_000
    }

    private class AuthException(
        message: String
    ) : Exception(message)

    @Synchronized
    fun start(
        onCode: (String, String) -> Unit,
        onStatus: (String) -> Unit,
        onSuccess: (String) -> Unit,
        onError: (String) -> Unit
    ) {

        cancel()

        val requestId = generation.get()

        worker = Thread({

            try {

                if (clientId.isBlank()) {
                    throw AuthException(
                        "Не настроен идентификатор приложения"
                    )
                }

                onMain(requestId) {
                    onStatus("Подключаемся к Яндексу…")
                }

                val deviceId = UUID.randomUUID().toString()

                val codeResponse = post(
                    DEVICE_CODE_URL,
                    form(
                        "client_id" to clientId,
                        "device_id" to deviceId,
                        "device_name" to "Unified Music Android"
                    )
                )

                val initialError = codeResponse.optString(
                    "error",
                    ""
                )

                if (initialError.isNotBlank()) {
                    throw AuthException(
                        translateError(initialError)
                    )
                }

                val deviceCode = codeResponse.optString(
                    "device_code",
                    ""
                )

                val userCode = codeResponse.optString(
                    "user_code",
                    ""
                )

                if (deviceCode.isBlank() || userCode.isBlank()) {
                    throw AuthException(
                        "Яндекс не предоставил код авторизации"
                    )
                }

                val verificationUrl = codeResponse.optString(
                    "verification_url",
                    VERIFICATION_URL
                )

                val safeVerificationUrl =
                    validateVerificationUrl(verificationUrl)

                var interval = codeResponse.optLong(
                    "interval",
                    5L
                ).coerceIn(1L, 300L)

                val expiresIn = codeResponse.optLong(
                    "expires_in",
                    600L
                ).coerceIn(1L, 3600L)

                val deadline = SystemClock.elapsedRealtime() +
                        expiresIn * 1000L

                onMain(requestId) {
                    onCode(userCode, safeVerificationUrl)
                    onStatus(
                        "Подтвердите вход на странице Яндекса"
                    )
                }

                while (
                    SystemClock.elapsedRealtime() < deadline &&
                    generation.get() == requestId &&
                    !Thread.currentThread().isInterrupted
                ) {

                    val remaining = deadline -
                            SystemClock.elapsedRealtime()

                    if (remaining <= 0L) {
                        break
                    }

                    Thread.sleep(
                        minOf(interval * 1000L, remaining)
                    )

                    if (
                        generation.get() != requestId ||
                        SystemClock.elapsedRealtime() >= deadline
                    ) {
                        break
                    }

                    val tokenResponse = post(
                        TOKEN_URL,
                        form(
                            "grant_type" to "device_code",
                            "device_code" to deviceCode,
                            "client_id" to clientId
                        )
                    )

                    val token = tokenResponse.optString(
                        "access_token",
                        ""
                    )

                    if (token.isNotBlank() && token != "null") {

                        onMain(requestId) {
                            onSuccess(token)
                        }

                        return@Thread
                    }

                    when (
                        val error = tokenResponse.optString(
                            "error",
                            ""
                        )
                    ) {

                        "authorization_pending" -> {
                            onMain(requestId) {
                                onStatus(
                                    "Ожидаем подтверждения входа…"
                                )
                            }
                        }

                        "slow_down" -> {

                            interval = (interval + 5L)
                                .coerceAtMost(300L)

                            onMain(requestId) {
                                onStatus(
                                    "Яндекс просит немного подождать…"
                                )
                            }
                        }

                        "expired_token" -> {
                            throw AuthException(
                                "Код истёк. Попробуйте войти заново"
                            )
                        }

                        "access_denied" -> {
                            throw AuthException(
                                "Вход был отклонён"
                            )
                        }

                        else -> {
                            throw AuthException(
                                translateError(error)
                            )
                        }
                    }
                }

                if (generation.get() == requestId) {
                    throw AuthException(
                        "Время ожидания истекло. Повторите вход"
                    )
                }

            } catch (_: InterruptedException) {

                Thread.currentThread().interrupt()

            } catch (error: Exception) {

                val message = when (error) {

                    is AuthException ->
                        error.message ?: "Ошибка авторизации"

                    is UnknownHostException ->
                        "Нет интернета или сервер недоступен"

                    is SocketTimeoutException ->
                        "Сервер не отвечает. Попробуйте ещё раз"

                    is ConnectException ->
                        "Не удалось подключиться к Яндексу"

                    is SSLException ->
                        "Ошибка защищённого соединения"

                    is SecurityException ->
                        "Нет разрешения на подключение к интернету"

                    is JSONException ->
                        "Получен некорректный ответ сервера"

                    is IOException ->
                        "Ошибка сети. Проверьте подключение"

                    else ->
                        "Не удалось выполнить вход. Попробуйте снова"
                }

                onMain(requestId) {
                    onError(message)
                }
            }

        }, "YandexDeviceAuth").apply {
            start()
        }
    }

    @Synchronized
    fun cancel() {
        generation.incrementAndGet()
        worker?.interrupt()
        worker = null
    }

    private fun post(
        address: String,
        body: String
    ): JSONObject {

        val connection = URL(address)
            .openConnection() as HttpURLConnection

        try {

            connection.requestMethod = "POST"
            connection.doOutput = true

            connection.connectTimeout = CONNECT_TIMEOUT
            connection.readTimeout = READ_TIMEOUT

            connection.useCaches = false
            connection.instanceFollowRedirects = false

            connection.setRequestProperty(
                "Content-Type",
                "application/x-www-form-urlencoded; charset=UTF-8"
            )

            connection.setRequestProperty(
                "Accept",
                "application/json"
            )

            val requestBytes = body.toByteArray(
                Charsets.UTF_8
            )

            connection.setFixedLengthStreamingMode(
                requestBytes.size
            )

            connection.outputStream.use { output ->
                output.write(requestBytes)
                output.flush()
            }

            val responseCode = connection.responseCode

            if (responseCode in 500..599) {
                throw AuthException(
                    "Сервер Яндекса временно недоступен"
                )
            }

            if (responseCode == 429) {
                throw AuthException(
                    "Слишком много запросов. Повторите позже"
                )
            }

            if (responseCode in 300..399) {
                throw AuthException(
                    "Получено неожиданное перенаправление"
                )
            }

            val stream = if (responseCode in 200..299) {
                connection.inputStream
            } else {
                connection.errorStream
            }

            if (stream == null) {
                throw AuthException(
                    "Сервер не вернул данные"
                )
            }

            val response = stream
                .bufferedReader(Charsets.UTF_8)
                .use { reader ->
                    reader.readText()
                }

            if (response.isBlank()) {
                throw AuthException(
                    "Получен пустой ответ сервера"
                )
            }

            val json = JSONObject(response)

            if (
                responseCode !in 200..299 &&
                !json.has("error")
            ) {
                throw AuthException(
                    "Ошибка сервера: HTTP $responseCode"
                )
            }

            return json

        } finally {

            connection.disconnect()
        }
    }

    private fun form(
        vararg values: Pair<String, String>
    ): String {

        return values.joinToString("&") { pair ->

            val key = URLEncoder.encode(
                pair.first,
                "UTF-8"
            )

            val value = URLEncoder.encode(
                pair.second,
                "UTF-8"
            )

            "$key=$value"
        }
    }

    private fun validateVerificationUrl(
        address: String
    ): String {

        return try {

            val url = URL(address)

            val allowedHosts = setOf(
                "oauth.yandex.com",
                "oauth.yandex.ru",
                "oauth.yandex.kz"
            )

            if (
                url.protocol.equals("https", true) &&
                url.host.lowercase() in allowedHosts &&
                url.userInfo == null &&
                (url.port == -1 || url.port == 443)
            ) {
                address
