package com.collintfr.reorgz

import com.collintfr.reorgz.core.Pairing
import com.collintfr.reorgz.data.GitSettings
import com.collintfr.reorgz.sync.Service
import com.collintfr.reorgz.core.Trigger
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import java.io.File
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.concurrent.thread

/** The real server on this computer, with a real Git repository. Only its model is a stand-in. */
class HomeServer(private val folder: File) : AutoCloseable {
    val model = MockWebServer().apply { start() }
    val repo = File(folder, "notes.git")
    val token = "a-long-token-for-this-test-only"
    private val port = ServerSocket(0).use { it.localPort }
    val pairing = Pairing("http://127.0.0.1:$port", token)
    /** Set this before the start to give the server an email account. */
    var hasMail = false
    @Volatile var savesDrafts = true
    val drafts = java.util.concurrent.LinkedBlockingQueue<String>()
    private var thunderbird: Process? = null

    /** Starts the server's program as Thunderbird does, and answers like its add-on, with one email in the inbox. */
    private fun openThunderbird(): Process {
        val bridge = ProcessBuilder(System.getProperty("server"), "reorgz.json", "thoughty@reorgz").redirectError(File(folder, "bridge-log"))
            .apply { environment()["REORGZ_THUNDERBIRD"] = "$folder/thunderbird" }.start()
        thread(isDaemon = true) {
            // Each message starts with its length, in the order of this computer.
            fun size(bytes: ByteArray) = ByteBuffer.wrap(bytes).order(ByteOrder.nativeOrder())
            while (true) {
                val head = bridge.inputStream.readNBytes(4)
                if (head.size < 4) break
                val question = Json.parseToJsonElement(bridge.inputStream.readNBytes(size(head).int).decodeToString()).jsonObject
                val answer = when (question.getValue("ask").jsonPrimitive.content) {
                    "accounts" -> """"answer":["me@school.example"]"""
                    "find" -> """"answer":[{"id":"essay@school.example","date":"${java.time.Instant.now()}","from":"Prof. Kim <kim@school.example>","subject":"Essay","to":"me@school.example","isRead":false}]"""
                    "read" -> """"answer":{"isRead":false,"parts":[{"kind":"text/plain","text":"Can you hand in the essay on Friday?"}]}"""
                    "reply" -> if (!savesDrafts) """"problem":"The mailbox is full"""" else { drafts += question.toString(); """"answer":true""" }
                    "sent" -> """"answer":[{"id":"s1","date":"${java.time.Instant.now()}","to":["Prof. Kim <kim@school.example>","Ben <ben@school.example>"]}]"""
                    "folders" -> """"answer":["Inbox","Classes/History"]"""
                    "wait" -> continue
                    "change" -> { drafts += question.toString(); """"answer":true""" }
                    else -> """"problem":"Not found""""
                }
                val text = """{"id":${question["id"]},$answer}""".toByteArray()
                bridge.outputStream.run { write(size(ByteArray(4)).putInt(text.size).array()); write(text); flush() }
            }
        }
        return bridge
    }
    private var program: Process? = null

    fun git(vararg command: String): String {
        val run = ProcessBuilder("git", *command).directory(repo).redirectErrorStream(true).start()
        return run.inputStream.bufferedReader().readText().also { check(run.waitFor() == 0) { it } }
    }

    private val other = File(folder, "other")

    /** Changes a notebook from another device, which syncs with the same repository. Returns the new text. */
    fun elsewhere(name: String, change: (String) -> String): String {
        fun git(vararg command: String) {
            val run = ProcessBuilder("git", "-c", "user.name=Other", "-c", "user.email=other@device.example", *command).directory(other).redirectErrorStream(true).start()
            val said = run.inputStream.bufferedReader().readText()
            check(run.waitFor() == 0) { said }
        }
        if (!other.exists()) { other.mkdirs(); git("clone", "-q", repo.path, ".") } else git("pull", "-q", "--rebase")
        val file = File(other, name).apply { parentFile.mkdirs() }
        val text = change(if (file.exists()) file.readText() else "")
        file.writeText(text)
        git("add", "-A")
        git("commit", "-qm", "Change $name")
        // The server can push at the same moment.
        for (i in 1..5) if (runCatching { git("push", "-q", "origin", "HEAD:main") }.isSuccess) break else git("pull", "-q", "--rebase", "origin", "main")
        return text
    }

    /** A notebook as the repository has it now. */
    fun shared(name: String): String = runCatching { git("show", "main:$name") }.getOrDefault("")

    /** Makes an empty repository for the notes. */
    fun makeRepo() { repo.mkdirs(); git("init", "-q", "--bare", "-b", "main") }

    /** Shares the notes on the phone through a new repository, and starts the server with it. */
    fun start(graph: Graph, address: String = model.url("/v1").toString(), name: String = "test") {
        makeRepo()
        graph.settings.update { it.copy(git = GitSettings(on = true, url = repo.path)) }
        runBlocking { graph.notes.reload(); graph.syncer.run(Trigger.YOU, Service.GIT) }
        start(address, name)
    }

    /** Starts the server with the repository as it is. */
    fun start(address: String = model.url("/v1").toString(), name: String = "test") {
        File(folder, "token").writeText(token)
        File(folder, "settings.toml").writeText("""
            listen = "127.0.0.1:$port"
            data = "$folder/data"
            nameChats = false
            tokenFile = "$folder/token"
            [git]
            url = "$repo"
            [phoneGit]
            address = "$repo"
            keys = "$folder/keys"
            accepted = "$folder/keys"
            [thoughty]
            url = "$address"
            model = "$name"
        """.trimIndent() + if (hasMail) "\n[mail.School]\nkind = \"thunderbird\"\naddress = \"me@school.example\"\n[programs.thunderbird]\nscreen = \"$folder/screen\"\nsocket = \"$folder/thunderbird\"\n[programs.proton]\nquestions = \"$folder/questions\"\naccounts = \"$folder/accounts\"\nprogress = \"$folder/progress\"\ncertificate = \"$folder/certificate\"\n" else "")
        if (hasMail) thunderbird = openThunderbird()
        run()
    }

    fun run() {
        val log = File(folder, "log")
        val server = ProcessBuilder(System.getProperty("server"), "run", "$folder/settings.toml").redirectErrorStream(true).redirectOutput(log).start()
        program = server
        repeat(200) {
            if (runCatching { Socket("127.0.0.1", port).close() }.isSuccess) return
            check(server.isAlive) { log.readText() }
            Thread.sleep(50)
        }
        error("The server didn't start. ${log.readText()}")
    }

    /** What Proton Mail Bridge says when it has this much of the email. */
    fun proton(share: Double) {
        val event = if (share < 1) "Progress: UserID: a, Progress: $share, Elapsed: 60.0s, Remaining: 150.0s" else "Finished: UserID: a"
        File(folder, "progress").writeText("event=\"Sync$event\"\n")
        File(folder, "accounts").writeText("# : account (status)\n0 : me (connected)\n\nConfiguration for me@proton.example\nPassword: word\n")
    }

    fun stop() { program?.destroy(); program?.waitFor() }

    /** Sets the model's next answer. */
    fun says(text: String = "", vararg calls: String) {
        val delta = listOfNotNull(""""content":${kotlinx.serialization.json.JsonPrimitive(text)}""", """"tool_calls":[${calls.joinToString(",")}]""".takeIf { calls.isNotEmpty() })
        model.enqueue(MockResponse.Builder().addHeader("Content-Type", "text/event-stream").body("data: {\"choices\":[{\"delta\":{${delta.joinToString(",")}}}]}\n\ndata: [DONE]\n\n").build())
    }

    /** Thinks for a second, and then writes a word at a time. */
    fun saysSlowly(text: String) {
        val parts = text.split(" ").joinToString("") { """data: {"choices":[{"delta":{"content":${kotlinx.serialization.json.JsonPrimitive("$it ")}}}]}""" + "\n\n" }
        model.enqueue(MockResponse.Builder().addHeader("Content-Type", "text/event-stream").body(parts + "data: [DONE]\n\n").headersDelay(1, java.util.concurrent.TimeUnit.SECONDS).throttleBody(300, 60, java.util.concurrent.TimeUnit.MILLISECONDS).build())
    }

    fun heard(): String = checkNotNull(model.takeRequest(10, java.util.concurrent.TimeUnit.SECONDS)) { "The model got no message" }.body!!.utf8()

    override fun close() { stop(); model.close(); thunderbird?.destroy() }
}
