package com.collintfr.reorgz

import com.collintfr.reorgz.alarm.AlarmData
import com.collintfr.reorgz.core.newAlarmState
import com.collintfr.reorgz.core.newChat
import com.collintfr.reorgz.data.AppSettings
import com.collintfr.reorgz.data.ChatJson
import com.collintfr.reorgz.data.Store
import com.collintfr.reorgz.sync.SyncData
import com.collintfr.reorgz.update.UpdateData
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import org.junit.Test
import java.time.LocalDateTime
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Version 1.5.0 wrote these files, before the app used Rust. An update must keep everything in them. */
class SavedDataTest {
    private fun saved(name: String) = javaClass.getResource("/saved/$name.json")!!.readText()

    /** Every value in the old file must still be in the new one. The new file may also name default values. */
    private fun missing(old: JsonElement, new: JsonElement?, at: String): List<String> = when {
        old is JsonObject && new is JsonObject -> old.flatMap { (name, value) -> missing(value, new[name], "$at.$name") }
        old is JsonArray && new is JsonArray && old.size == new.size -> old.indices.flatMap { missing(old[it], new[it], "$at[$it]") }
        else -> if (old == new) emptyList() else listOf("$at was $old, now $new")
    }

    private fun <T> check(name: String, serializer: KSerializer<T>, fresh: T) {
        val old = saved(name)
        val value = Store.json.decodeFromString(serializer, old)
        val again = Store.json.encodeToString(serializer, value)
        assertEquals(emptyList(), missing(Json.parseToJsonElement(old), Json.parseToJsonElement(again), name))
        assertEquals(value, Store.json.decodeFromString(serializer, again))
        assertTrue(value != fresh)
    }

    @Test
    fun `an update keeps your settings alarms chats and sync state`() {
        check("settings", AppSettings.serializer(), AppSettings())
        check("alarms", AlarmData.serializer(), AlarmData(newAlarmState(LocalDateTime.of(2000, 1, 1, 0, 0))))
        check("sync", SyncData.serializer(), SyncData())
        check("update", UpdateData.serializer(), UpdateData())
        check("chat", ChatJson, newChat())
        assertEquals(AppSettings(), Store.json.decodeFromString(AppSettings.serializer(), saved("settings-first")))
        assertEquals(newChat(), Store.json.decodeFromString(ChatJson, saved("chat-first")))
        val start = LocalDateTime.of(2026, 12, 24, 7, 30)
        assertEquals(AlarmData(newAlarmState(start)), Store.json.decodeFromString(AlarmData.serializer(), saved("alarms-first")))
    }
}
