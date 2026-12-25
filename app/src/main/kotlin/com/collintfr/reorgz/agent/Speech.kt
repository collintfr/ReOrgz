package com.collintfr.reorgz.agent

import com.collintfr.reorgz.data.Store
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Turns a recording into text with a Whisper-compatible service. */
class Speech(http: OkHttpClient) {
    private val http = http.newBuilder().readTimeout(5, TimeUnit.MINUTES).build()

    suspend fun transcribe(base: String, key: String, model: String, recording: File): String = withContext(Dispatchers.IO) {
        val url = (base.trim().trimEnd('/') + "/audio/transcriptions").toHttpUrlOrNull() ?: throw IOException(base)
        val form = MultipartBody.Builder().setType(MultipartBody.FORM).addFormDataPart("model", model)
            .addFormDataPart("file", recording.name, recording.asRequestBody("audio/mp4".toMediaType())).build()
        val request = Request.Builder().url(url).post(form).apply { if (key.isNotBlank()) header("Authorization", "Bearer $key") }.build()
        http.newCall(request).execute().use { r ->
            val text = r.body.string()
            if (!r.isSuccessful) throw IOException("${r.code}")
            ((Store.json.parseToJsonElement(text) as? JsonObject)?.get("text") as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        }
    }
}
