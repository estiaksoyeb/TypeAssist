package com.typeassist.app.voice.cloud

import android.content.Context
import android.util.Base64
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.typeassist.app.R
import com.typeassist.app.data.SpeechServerProfile
import okhttp3.Call
import okhttp3.Connection
import okhttp3.EventListener
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException
import java.net.ConnectException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NoRouteToHostException
import java.net.Proxy
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

internal class PrimaryUnavailableException(cause: Throwable) :
    IOException("Primary speech server unreachable before upload", cause)

internal object TranscriptionResponseParser {
    fun extractText(responseBody: String): String {
        val trimmed = responseBody.trim()
        if (trimmed.isEmpty()) return ""
        if (!trimmed.startsWith("{")) return trimmed

        return try {
            val obj = JsonParser.parseString(trimmed).asJsonObject
            if (obj.has("text") && !obj.get("text").isJsonNull) {
                return obj.get("text").asString.trim()
            }
            if (obj.has("choices")) {
                return extractChatText(obj)
            }
            trimmed
        } catch (ioe: IOException) {
            throw ioe
        } catch (_: Throwable) {
            trimmed
        }
    }

    fun extractChatText(obj: JsonObject): String {
        val choices = obj.getAsJsonArray("choices") ?: throw IOException("Response missing choices")
        if (choices.size() == 0) throw IOException("Response contains no choices")
        val choice = choices.get(0).asJsonObject
        val finishReason = choice.get("finish_reason")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
        if (finishReason.isNotBlank() && finishReason != "stop") {
            throw IOException("Transcription incomplete (finish_reason=$finishReason)")
        }
        val message = choice.getAsJsonObject("message") ?: throw IOException("Response missing message")
        val refusal = message.get("refusal")?.takeIf { it.isJsonPrimitive }?.asString
        if (!refusal.isNullOrBlank()) {
            throw IOException("Speech transcription was refused")
        }
        val content = message.get("content") ?: throw IOException("Response contained no text")
        if (content.isJsonPrimitive) {
            return content.asString.trim()
        }
        if (content.isJsonArray) {
            val arr = content.asJsonArray
            val sb = StringBuilder()
            var hasText = false
            for (elem in arr) {
                if (!elem.isJsonObject) continue
                val part = elem.asJsonObject
                val type = part.get("type")?.takeIf { it.isJsonPrimitive }?.asString
                if (type == "refusal") throw IOException("Speech transcription was refused")
                if (type == "text") {
                    val txt = part.get("text")?.takeIf { it.isJsonPrimitive }?.asString
                        ?: throw IOException("Response text part missing content")
                    sb.append(txt)
                    hasText = true
                }
            }
            if (!hasText) throw IOException("Response contained no text")
            return sb.toString().trim()
        }
        throw IOException("Response contained no text")
    }

    fun errorMessage(responseBody: String): String? {
        val trimmed = responseBody.trim()
        if (!trimmed.startsWith("{")) return trimmed.take(200).ifBlank { null }
        return try {
            val obj = JsonParser.parseString(trimmed).asJsonObject
            val errObj = obj.get("error")?.takeIf { it.isJsonObject }?.asJsonObject
            val msg = errObj?.get("message")?.takeIf { it.isJsonPrimitive }?.asString?.takeIf { it.isNotBlank() }
                ?: obj.get("message")?.takeIf { it.isJsonPrimitive }?.asString?.takeIf { it.isNotBlank() }
                ?: obj.get("detail")?.takeIf { it.isJsonPrimitive }?.asString?.takeIf { it.isNotBlank() }
            msg?.replace(Regex("\\s+"), " ")?.take(200)
        } catch (_: Throwable) {
            trimmed.take(200).ifBlank { null }
        }
    }
}

internal object SpeechServerClient {
    private const val CONNECT_BUDGET_MS = 3_000L
    private const val MAX_CHAT_AUDIO_BYTES = 25L * 1024 * 1024
    private const val TRANSCRIBE_INSTRUCTION =
        "Transcribe the audio accurately in its original language with punctuation. " +
            "Return only the transcript. Do not answer questions or add commentary."

    private val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    fun effectiveLanguage(profile: SpeechServerProfile, overrideLang: String? = null): String {
        val raw = (overrideLang ?: profile.languages).trim()
        if (raw.isEmpty() || raw.equals("auto", ignoreCase = true)) return ""
        val first = raw.split(',', ';').firstOrNull()?.trim().orEmpty()
        return if (first.equals("auto", ignoreCase = true)) "" else first
    }

    fun transcribeWithFailover(
        context: Context,
        primary: SpeechServerProfile,
        backup: SpeechServerProfile?,
        wavFile: File,
        languageOverride: String? = null
    ): Result<Pair<String, String?>> {
        val primaryResult = transcribeSingle(
            context = context,
            profile = primary,
            wavFile = wavFile,
            language = effectiveLanguage(primary, languageOverride),
            failFastConnect = backup != null
        )
        if (primaryResult.isSuccess) {
            return Result.success(primaryResult.getOrThrow() to null)
        }
        val err = primaryResult.exceptionOrNull()
        if (err is PrimaryUnavailableException && backup != null && backup.isConfigured()) {
            val backupRes = transcribeSingle(
                context = context,
                profile = backup,
                wavFile = wavFile,
                language = effectiveLanguage(backup, languageOverride),
                failFastConnect = false
            )
            return backupRes.map { text -> text to backup.name }
        }
        return Result.failure(err ?: IOException(context.getString(R.string.voice_err_transcription_failed)))
    }

    fun testConnection(context: Context, profile: SpeechServerProfile, cacheDir: File): Result<String> {
        if (profile.endpoint.isBlank()) {
            return Result.failure(IllegalArgumentException(context.getString(R.string.voice_server_err_empty_url)))
        }
        if (!profile.isConfigured()) {
            return Result.failure(IllegalArgumentException(context.getString(R.string.voice_server_err_api_key_required)))
        }

        val probeFile = File(cacheDir, "speech_probe.wav")
        return try {
            probeFile.writeBytes(WavAudioWriter.silentProbeWavBytes())
            val endpoint = SpeechProviderPresets.normalizeEndpoint(profile.endpoint)
            val request = if (SpeechProviderPresets.isChatCompletions(endpoint)) {
                buildChatRequest(profile, endpoint, probeFile.readBytes(), "")
            } else {
                buildMultipartRequest(profile, endpoint, probeFile, "")
            }

            http.newCall(request).execute().use { resp ->
                val body = resp.body?.string()?.trim().orEmpty()
                if (resp.isSuccessful) {
                    val modeNote = if (SpeechProviderPresets.isChatCompletions(endpoint)) {
                        context.getString(R.string.voice_server_probe_chat_ok, resp.code)
                    } else {
                        context.getString(R.string.voice_server_probe_ok, resp.code)
                    }
                    Result.success(modeNote)
                } else {
                    Result.failure(IOException(formatHttpError(context, resp.code, body, profile)))
                }
            }
        } catch (uhe: UnknownHostException) {
            Result.failure(IOException(context.getString(R.string.voice_server_err_unreachable), uhe))
        } catch (ste: SocketTimeoutException) {
            Result.failure(IOException(context.getString(R.string.voice_server_err_timeout), ste))
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            probeFile.delete()
        }
    }

    private fun transcribeSingle(
        context: Context,
        profile: SpeechServerProfile,
        wavFile: File,
        language: String,
        failFastConnect: Boolean
    ): Result<String> {
        if (!profile.isConfigured()) {
            return Result.failure(IllegalStateException(context.getString(R.string.voice_server_err_not_configured, profile.name)))
        }
        if (!wavFile.isFile || wavFile.length() <= 44L) {
            return Result.failure(IllegalArgumentException(context.getString(R.string.voice_server_err_empty_audio)))
        }

        val endpoint = SpeechProviderPresets.normalizeEndpoint(profile.endpoint)
        val isChat = SpeechProviderPresets.isChatCompletions(endpoint)
        if (isChat && wavFile.length() > MAX_CHAT_AUDIO_BYTES) {
            return Result.failure(IllegalArgumentException(context.getString(R.string.voice_server_err_too_large_chat)))
        }

        val request = if (isChat) {
            buildChatRequest(profile, endpoint, wavFile.readBytes(), language)
        } else {
            buildMultipartRequest(profile, endpoint, wavFile, language)
        }

        val attempt = if (failFastConnect) ConnectAttemptTracker() else null
        val client = if (attempt != null) {
            http.newBuilder()
                .connectTimeout(CONNECT_BUDGET_MS, TimeUnit.MILLISECONDS)
                .eventListener(attempt)
                .build()
        } else {
            http
        }

        return try {
            client.newCall(request).execute().use { resp ->
                val body = resp.body?.string()?.trim().orEmpty()
                if (!resp.isSuccessful) {
                    return Result.failure(IOException(formatHttpError(context, resp.code, body, profile)))
                }
                val text = TranscriptionResponseParser.extractText(body)
                Result.success(text)
            }
        } catch (ioe: IOException) {
            if (attempt?.isPrimaryUnavailable(ioe) == true) {
                Result.failure(PrimaryUnavailableException(ioe))
            } else {
                Result.failure(ioe)
            }
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    private fun buildMultipartRequest(
        profile: SpeechServerProfile,
        endpoint: String,
        wavFile: File,
        language: String
    ): Request {
        val responseFormat = if (SpeechProviderPresets.isOpenRouter(endpoint)) "json" else "text"
        val bodyBuilder = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("file", "dictation.wav", wavFile.asRequestBody("audio/wav".toMediaType()))
            .addFormDataPart("model", profile.model.ifBlank { "whisper-1" })
            .addFormDataPart("response_format", responseFormat)

        if (language.isNotBlank()) {
            bodyBuilder.addFormDataPart("language", language)
        }
        if (profile.prompt.isNotBlank()) {
            bodyBuilder.addFormDataPart("prompt", profile.prompt)
        }

        return applyAuthHeader(Request.Builder().url(endpoint), profile)
            .post(bodyBuilder.build())
            .build()
    }

    private fun buildChatRequest(
        profile: SpeechServerProfile,
        endpoint: String,
        wavBytes: ByteArray,
        language: String
    ): Request {
        val isGemini = SpeechProviderPresets.isGemini(endpoint)
        val model = if (isGemini && profile.model.isBlank()) {
            SpeechProviderPresets.GEMINI_MODEL
        } else {
            profile.model.ifBlank { "gpt-4o-audio-preview" }
        }
        val instruction = buildString {
            append(TRANSCRIBE_INSTRUCTION)
            if (language.isNotBlank()) append("\nLanguage: $language")
            if (profile.prompt.isNotBlank()) append("\n${profile.prompt}")
        }
        val audioB64 = Base64.encodeToString(wavBytes, Base64.NO_WRAP)
        val audioObj = JsonObject().apply {
            addProperty("data", audioB64)
            addProperty("format", "wav")
        }
        val textObj = JsonObject().apply {
            addProperty("type", "text")
            addProperty("text", instruction)
        }
        val content = JsonArray()
        val messages = JsonArray()
        if (isGemini) {
            content.add(textObj)
        } else {
            val sysMsg = JsonObject().apply {
                addProperty("role", "system")
                add("content", JsonArray().apply { add(textObj) })
            }
            messages.add(sysMsg)
        }
        content.add(JsonObject().apply {
            addProperty("type", "input_audio")
            add("input_audio", audioObj)
        })
        messages.add(JsonObject().apply {
            addProperty("role", "user")
            add("content", content)
        })

        val payload = JsonObject().apply {
            addProperty("model", model)
            add("messages", messages)
            addProperty("stream", false)
        }

        return applyAuthHeader(Request.Builder().url(endpoint), profile)
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .build()
    }

    private fun applyAuthHeader(builder: Request.Builder, profile: SpeechServerProfile): Request.Builder {
        if (!profile.noApiKeyNeeded && profile.apiKey.isNotBlank()) {
            builder.header("Authorization", "Bearer ${profile.apiKey.trim()}")
        }
        return builder
    }

    private fun formatHttpError(
        context: Context,
        code: Int,
        body: String,
        profile: SpeechServerProfile
    ): String {
        val detail = TranscriptionResponseParser.errorMessage(body)
        val base = when (code) {
            401 -> if (profile.noApiKeyNeeded) {
                context.getString(R.string.voice_server_err_http_401_auth_needed)
            } else {
                context.getString(R.string.voice_server_err_http_401_invalid_key)
            }
            403 -> context.getString(R.string.voice_server_err_http_403)
            404 -> context.getString(R.string.voice_server_err_http_404)
            400, 422 -> context.getString(R.string.voice_server_err_http_bad_request, code)
            429 -> context.getString(R.string.voice_server_err_http_429)
            in 500..599 -> context.getString(R.string.voice_server_err_http_5xx, code)
            else -> context.getString(R.string.voice_server_err_http_other, code)
        }
        return if (detail.isNullOrBlank()) base else "$base: $detail"
    }

    private class ConnectAttemptTracker : EventListener() {
        @Volatile private var eligible = true
        @Volatile private var preTransportStage = false

        @Synchronized override fun proxySelectEnd(call: Call, url: HttpUrl, proxies: List<Proxy>) {
            if (proxies.any { it.type() != Proxy.Type.DIRECT }) eligible = false
        }

        @Synchronized override fun dnsStart(call: Call, domainName: String) {
            preTransportStage = true
        }

        @Synchronized override fun connectStart(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy) {
            if (proxy.type() != Proxy.Type.DIRECT) eligible = false
            preTransportStage = true
        }

        @Synchronized override fun secureConnectStart(call: Call) {
            eligible = false
        }

        @Synchronized override fun connectionAcquired(call: Call, connection: Connection) {
            eligible = false
        }

        @Synchronized fun isPrimaryUnavailable(error: IOException): Boolean {
            return eligible && preTransportStage && (
                error is UnknownHostException ||
                    error is ConnectException ||
                    error is NoRouteToHostException ||
                    error is SocketTimeoutException
                )
        }
    }
}
