package com.collintfr.reorgz.alarm

import com.collintfr.reorgz.core.*
import com.collintfr.reorgz.data.*
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import java.time.LocalDateTime

/** A QR code or barcode that can stop an alarm. */
@Serializable
data class SavedCode(val name: String, val value: String)

/** An item that the camera knows by the words on its label. */
@Serializable
data class SavedItem(val name: String, val words: List<String>)

/** A task to mark done, or a ring to skip if [skip] gives its time. */
@Serializable
data class Finish(val ref: SavedEntryRef, val at: Moment, val skip: Moment? = null)

/** Everything an alarm needs. On a phone, it lives in storage that opens before you unlock it. */
@Serializable
data class AlarmData(
    val state: SavedAlarmState, val codes: List<SavedCode> = emptyList(), val items: List<SavedItem> = emptyList(),
    val nagMinutes: Int = 10, val waysOut: SavedWaysOut = defaultWaysOut(), val finish: List<Finish> = emptyList(),
)

/** The alarms, as the screens see them. Only the phone rings. */
interface Alarms {
    val flow: StateFlow<AlarmData>

    fun isLocked(ring: Ring): Boolean = lockedRings(flow.value.state, LocalDateTime.now()).any { it.at == ring.at && it.key() == ring.key() }
    /** Skips one ring now, before its note says so. Returns false if the ring is locked. */
    fun skip(ring: Ring): Boolean
}
