package com.collintfr.reorgz.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/**
 * Writes a file in one step, so a crash never leaves half a file. Syncthing ignores names that
 * start with ".syncthing.".
 */
fun File.writeSafely(bytes: ByteArray) {
    parentFile?.mkdirs()
    val temp = File(parentFile, ".syncthing.$name.tmp")
    try {
        temp.outputStream().use { it.write(bytes); it.fd.sync() }
        Files.move(temp.toPath(), toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    } finally {
        temp.delete()
    }
}

fun hash(text: String): String = MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

/** One value that the app keeps in a JSON file. */
class Store<T>(private val file: File, private val serializer: KSerializer<T>, default: T) {
    private val state = MutableStateFlow(load() ?: default)
    val flow: StateFlow<T> get() = state
    val value: T get() = state.value

    private fun load(): T? = if (!file.exists()) null else runCatching { json.decodeFromString(serializer, file.readText()) }
        .onFailure { file.copyTo(File(file.path + ".bad"), overwrite = true) }.getOrNull()

    @Synchronized
    fun update(change: (T) -> T): T {
        val next = change(state.value)
        if (next != state.value) {
            file.writeSafely(json.encodeToString(serializer, next).toByteArray())
            state.value = next
        }
        return next
    }

    companion object {
        val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
    }
}
