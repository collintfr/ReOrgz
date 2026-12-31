package com.collintfr.reorgz.data

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/** The address that the user typed, without spaces or slashes at the end. */
val String.address: String get() = trim().trimEnd('/')

/** The address that the user typed, with [path] after it, or null if it isn't valid. */
fun webAddress(typed: String, path: String): HttpUrl? = (typed.address + path).toHttpUrlOrNull()

/** Waits for the answer, and closes it after [use]. Call this away from the main thread. */
fun <T> OkHttpClient.ask(request: Request, use: (Response) -> T): T = newCall(request).execute().use(use)

/** One field, or null if this isn't an object or has no such field. */
fun JsonElement?.at(name: String): JsonElement? = (this as? JsonObject)?.get(name)
val JsonElement?.words: String? get() = (this as? JsonPrimitive)?.contentOrNull
