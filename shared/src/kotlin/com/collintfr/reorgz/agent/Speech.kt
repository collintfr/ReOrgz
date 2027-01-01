package com.collintfr.reorgz.agent

import com.collintfr.reorgz.data.Store
import com.collintfr.reorgz.data.ask
import com.collintfr.reorgz.data.at
import com.collintfr.reorgz.data.webAddress
import com.collintfr.reorgz.data.words
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
        val url = webAddress(base, "/audio/transcriptions") ?: throw IOException(base)
        val form = MultipartBody.Builder().setType(MultipartBody.FORM).addFormDataPart("model", model)
            .addFormDataPart("file", recording.name, recording.asRequestBody("audio/mp4".toMediaType())).build()
        val request = Request.Builder().url(url).post(form).apply { if (key.isNotBlank()) header("Authorization", "Bearer $key") }.build()
        http.ask(request) { r ->
            val text = r.body.string()
            if (!r.isSuccessful) throw IOException("${r.code}")
            Store.json.parseToJsonElement(text).at("text").words?.trim().orEmpty()
        }
    }
}
