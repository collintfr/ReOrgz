package com.collintfr.reorgz.data

import com.collintfr.orgzly.*
import com.collintfr.reorgz.core.*
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonEncoder
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.logging.Logger

/** The tags and settings in org files that mean something to the app. */
val ORG: OrgNames = orgNames()

/** Notes for whoever looks into a problem. Android and Linux both show them with the other messages of the system. */
val LOG: Logger = Logger.getLogger("ReOrgz")

/** The name of a thing that the camera knows. */
fun thingName(id: String): String = id.replaceFirstChar(Char::uppercaseChar)

val EntryRef.title: String get() = path.last()
val EntryRef.isArchived: Boolean get() = notebook.endsWith(ORG.archiveEnding)
val Chat.openCards: List<Card> get() = cards.filter { it.status == CardStatus.OPEN }
val Card.change: Change? get() = (asks as? Asks.Edit)?.v1
val Card.task: TaskChange? get() = (asks as? Asks.Task)?.v1
val Card.draft: Draft? get() = (asks as? Asks.Draft)?.v1
val Card.mail: MailChange? get() = (asks as? Asks.Mail)?.v1
val Card.email: EmailPlan? get() = (asks as? Asks.Email)?.v1
val Card.question: String? get() = (asks as? Asks.Question)?.text

val Keywords.all: List<String> get() = todo + done
fun List<Notebook>.named(name: String?): Notebook? = firstOrNull { it.name == name }

/** The moment for the phone's local time, in milliseconds. */
fun LocalDateTime.millis(): Long = atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

fun clock(at: LocalDateTime): String = at.format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))

/** When it starts. A date without a time starts at midnight. */
val Timestamp.start: LocalDateTime get() = date.atTime(time ?: LocalTime.MIDNIGHT)

/** Rust knows how to save its own types. The app keeps them inside its own files. */
open class RustJson<T>(name: String, private val write: (T) -> String, private val read: (String) -> T) : KSerializer<T> {
    override val descriptor = SerialDescriptor("rust.$name", JsonElement.serializer().descriptor)
    override fun serialize(encoder: Encoder, value: T) = (encoder as JsonEncoder).encodeJsonElement(Json.parseToJsonElement(write(value)))
    override fun deserialize(decoder: Decoder): T = read((decoder as JsonDecoder).decodeJsonElement().toString())
}

object AlarmStateJson : RustJson<AlarmState>("AlarmState", ::writeAlarmState, ::readAlarmState)
object EntryRefJson : RustJson<EntryRef>("EntryRef", ::writeEntryRef, ::readEntryRef)
object HealthJson : RustJson<Health>("Health", ::writeHealth, ::readHealth)
object RemindersJson : RustJson<ReminderSettings>("Reminders", ::writeReminders, ::readReminders)
object SentReminderJson : RustJson<SentReminder>("SentReminder", ::writeSentReminder, ::readSentReminder)
object ServerStateJson : RustJson<ServerState>("ServerState", ::writeServerState, ::readServerState)
object SharedJson : RustJson<Shared>("Shared", ::writeShared, ::readShared)
object TaskJson : RustJson<ScheduledTask>("Task", ::writeTask, ::readTask)
object ThoughtyJson : RustJson<ThoughtySettings>("Thoughty", ::writeThoughty, ::readThoughty)
object UpdateJson : RustJson<Update>("Update", ::writeUpdate, ::readUpdate)
object WaysOutJson : RustJson<WaysOut>("WaysOut", ::writeWaysOut, ::readWaysOut)

object AgendaViewJson : KSerializer<AgendaView> {
    override val descriptor = PrimitiveSerialDescriptor("AgendaView", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: AgendaView) = encoder.encodeString(value.name)
    override fun deserialize(decoder: Decoder): AgendaView = AgendaView.valueOf(decoder.decodeString())
}

typealias SavedAgendaView = @Serializable(AgendaViewJson::class) AgendaView
typealias SavedAlarmState = @Serializable(AlarmStateJson::class) AlarmState
typealias SavedEntryRef = @Serializable(EntryRefJson::class) EntryRef
typealias SavedHealth = @Serializable(HealthJson::class) Health
typealias SavedReminders = @Serializable(RemindersJson::class) ReminderSettings
typealias SavedSentReminder = @Serializable(SentReminderJson::class) SentReminder
typealias SavedServerState = @Serializable(ServerStateJson::class) ServerState
typealias SavedShared = @Serializable(SharedJson::class) Shared
typealias SavedTask = @Serializable(TaskJson::class) ScheduledTask
typealias SavedThoughty = @Serializable(ThoughtyJson::class) ThoughtySettings
typealias SavedUpdate = @Serializable(UpdateJson::class) Update
typealias SavedWaysOut = @Serializable(WaysOutJson::class) WaysOut
typealias Moment = @Serializable(MomentJson::class) LocalDateTime

object MomentJson : KSerializer<LocalDateTime> {
    override val descriptor = PrimitiveSerialDescriptor("Moment", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: LocalDateTime) = encoder.encodeString(value.toString())
    override fun deserialize(decoder: Decoder): LocalDateTime = LocalDateTime.parse(decoder.decodeString())
}
