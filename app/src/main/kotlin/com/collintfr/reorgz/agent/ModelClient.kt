package com.collintfr.reorgz.agent

import com.collintfr.reorgz.core.thoughty.ChatEffect
import com.collintfr.reorgz.core.thoughty.Reply
import com.collintfr.reorgz.core.thoughty.Wire
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

enum class ModelProblem { ADDRESS, KEY, MODEL, BUSY, OFFLINE, NO_LIST, OTHER }

sealed interface Answer {
    data class Good(val reply: Reply) : Answer
    data object NoTools : Answer
    data class Bad(val problem: ModelProblem, val detail: String) : Answer
}

/** The names of the models that a service offers, or [bad] if it gave no list. */
data class ModelList(val names: List<String>, val bad: Answer.Bad? = null)

/** Talks to any service or local server that accepts the OpenAI chat format. */
class ModelClient(http: OkHttpClient) {
    // A local model can take minutes before its first word.
    private val http = http.newBuilder().readTimeout(5, TimeUnit.MINUTES).build()
    private val quick = http.newBuilder().callTimeout(30, TimeUnit.SECONDS).build()

    /** Services that refuse to count tokens. */
    private val uncounted: MutableSet<String> = ConcurrentHashMap.newKeySet()

    private fun url(base: String, path: String): HttpUrl? = (base.trim().trimEnd('/') + "/" + path).toHttpUrlOrNull()
    private fun Request.Builder.sign(key: String) = apply { if (key.isNotBlank()) header("Authorization", "Bearer $key") }

    private suspend fun Call.await(): Response = suspendCancellableCoroutine { c ->
        c.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { if (!c.isCancelled) c.resumeWithException(e) }
            override fun onResponse(call: Call, response: Response) = c.resume(response) { _, r, _ -> r.close() }
        })
    }

    suspend fun ask(base: String, key: String, model: String, call: ChatEffect.CallModel, firstId: Int, onText: (String) -> Unit): Answer = withContext(Dispatchers.IO) {
        val url = url(base, "chat/completions") ?: return@withContext Answer.Bad(ModelProblem.ADDRESS, base)
        var last: Answer.Bad? = null
        repeat(TRIES) { attempt ->
            if (last != null) delay((last?.detail?.toLongOrNull() ?: (2L shl attempt)).coerceIn(1, 30) * 1000)
            val body = Wire.request(model, call.system, call.messages, call.nativeTools, stream = true, count = base !in uncounted)
            try {
                http.newCall(Request.Builder().url(url).sign(key).post(body.toRequestBody(JSON)).build()).await().use { r ->
                    if (r.isSuccessful) {
                        val collector = Wire.Collector()
                        val source = r.body.source()
                        val whole = StringBuilder()
                        while (true) {
                            ensureActive()
                            val line = source.readUtf8Line() ?: break
                            if (line.startsWith("data:")) onText(collector.line(line)) else whole.appendLine(line)
                        }
                        // Some servers ignore the request to stream and answer in one piece.
                        if (whole.trimStart().startsWith("{")) onText(collector.line(whole.toString().replace("\n", " ")))
                        val problem = collector.error ?: return@withContext Answer.Good(collector.reply(firstId))
                        last = Answer.Bad(ModelProblem.BUSY, problem)
                        return@repeat
                    }
                    val text = r.body.string()
                    val detail = runCatching { Wire.errorIn(Wire.json.parseToJsonElement(text) as JsonObject) }.getOrNull() ?: text.take(200)
                    val noTools = (r.code == 400 || r.code == 404 || r.code == 422 || r.code == 501) && "tool" in detail.lowercase()
                    when {
                        (r.code == 400 || r.code == 422) && "stream_options" in text && uncounted.add(base) -> return@repeat
                        noTools && call.nativeTools -> return@withContext Answer.NoTools
                        r.code == 401 || r.code == 403 -> return@withContext Answer.Bad(ModelProblem.KEY, detail)
                        r.code == 404 -> return@withContext Answer.Bad(ModelProblem.MODEL, detail)
                        r.code == 429 || r.code >= 500 -> last = Answer.Bad(ModelProblem.BUSY, r.header("Retry-After") ?: detail)
                        else -> return@withContext Answer.Bad(ModelProblem.OTHER, detail)
                    }
                }
            } catch (e: IOException) {
                ensureActive()
                last = Answer.Bad(ModelProblem.OFFLINE, e.message.orEmpty())
            }
        }
        last ?: Answer.Bad(ModelProblem.OTHER, "")
    }

    /** Asks for the models that the service offers. A problem comes with the address and the exact reason. */
    suspend fun models(base: String, key: String): ModelList = withContext(Dispatchers.IO) {
        val url = url(base, "models") ?: return@withContext ModelList(emptyList(), Answer.Bad(ModelProblem.ADDRESS, base))
        fun bad(problem: ModelProblem, detail: String) = ModelList(emptyList(), Answer.Bad(problem, "$url: $detail"))
        try {
            quick.newCall(Request.Builder().url(url).sign(key).build()).await().use { r ->
                val text = r.body.string()
                val detail = "HTTP ${r.code} ${text.trim().take(200)}"
                when {
                    r.code == 401 || r.code == 403 -> return@use bad(ModelProblem.KEY, detail)
                    r.code == 429 || r.code >= 500 -> return@use bad(ModelProblem.BUSY, detail)
                    !r.isSuccessful -> return@use bad(ModelProblem.NO_LIST, detail)
                }
                val answer = try { Wire.json.parseToJsonElement(text) } catch (_: SerializationException) { null }
                val data = (answer as? JsonObject)?.get("data") as? JsonArray ?: return@use bad(ModelProblem.NO_LIST, detail)
                val names = data.mapNotNull { ((it as? JsonObject)?.get("id") as? JsonPrimitive)?.contentOrNull }.sorted()
                if (names.isEmpty()) bad(ModelProblem.NO_LIST, detail) else ModelList(names)
            }
        } catch (e: IOException) {
            ensureActive()
            bad(ModelProblem.OFFLINE, "${e.javaClass.simpleName} ${e.message.orEmpty()}")
        }
    }

    /** Turns a recording into text with a Whisper-compatible service. */
    suspend fun transcribe(base: String, key: String, model: String, recording: File): String = withContext(Dispatchers.IO) {
        val url = url(base, "audio/transcriptions") ?: throw IOException(base)
        val form = MultipartBody.Builder().setType(MultipartBody.FORM).addFormDataPart("model", model)
            .addFormDataPart("file", recording.name, recording.asRequestBody("audio/mp4".toMediaType())).build()
        http.newCall(Request.Builder().url(url).sign(key).post(form).build()).await().use { r ->
            val text = r.body.string()
            if (!r.isSuccessful) throw IOException("${r.code}")
            ((Wire.json.parseToJsonElement(text) as? JsonObject)?.get("text") as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        }
    }

    private companion object {
        const val TRIES = 3
        val JSON = "application/json".toMediaType()
    }
}
