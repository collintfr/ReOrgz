package com.collintfr.reorgz

import com.collintfr.reorgz.core.Pairing
import com.collintfr.reorgz.data.GitSettings
import com.collintfr.reorgz.sync.Service
import com.collintfr.reorgz.core.Trigger
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import java.io.File
import java.net.ServerSocket
import java.net.Socket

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
    /** Stands in for Thunderbird with one email in its inbox. */
    private val thunderbird by lazy {
        MockWebServer().apply {
            dispatcher = object : mockwebserver3.Dispatcher() {
                override fun dispatch(request: mockwebserver3.RecordedRequest): MockResponse = MockResponse.Builder().body(when (request.url.encodedPath.removePrefix("/")) {
                    "accounts" -> """[{"id":"a1","identities":[{"email":"me@school.example"}]}]"""
                    "accounts/a1/folders" -> """[{"id":"a1://INBOX","path":"/INBOX","type":"inbox"}]"""
                    "messages/search" -> """{"messages":[{"id":7,"date":"${java.time.Instant.now()}","author":"Prof. Kim <kim@school.example>","subject":"Essay","recipients":["me@school.example"],"headerMessageId":"essay@school.example"}]}"""
                    "messages/7" -> """{"id":7,"parts":{"text":"Can you hand in the essay on Friday?"}}"""
                    "reply" -> if (!savesDrafts) """{"error":"The mailbox is full"}""" else { drafts += request.body!!.utf8(); """{"success":true,"action":"draft_saved"}""" }
                    else -> """{"error":"Not found"}"""
                }).build()
            }
            start()
        }
    }
    private var program: Process? = null

    fun git(vararg command: String): String {
        val run = ProcessBuilder("git", *command).directory(repo).redirectErrorStream(true).start()
        return run.inputStream.bufferedReader().readText().also { check(run.waitFor() == 0) { it } }
    }

    /** Shares the notes on the phone through a new repository, and starts the server with it. */
    fun start(graph: Graph, address: String = model.url("/v1").toString(), name: String = "test") {
        repo.mkdirs()
        git("init", "-q", "--bare", "-b", "main")
        graph.settings.update { it.copy(git = GitSettings(on = true, url = repo.path)) }
        runBlocking { graph.notes.reload(); graph.syncer.run(Trigger.YOU, Service.GIT) }
        File(folder, "token").writeText(token)
        File(folder, "settings.toml").writeText("""
            listen = "127.0.0.1:$port"
            data = "$folder/data"
            tokenFile = "$folder/token"
            [git]
            url = "$repo"
            [thoughty]
            url = "$address"
            model = "$name"
        """.trimIndent() + if (hasMail) "\n[mail.School]\nkind = \"thunderbird\"\naddress = \"me@school.example\"\nurl = \"${thunderbird.url("/")}\"\n" else "")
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

    fun stop() { program?.destroy(); program?.waitFor() }

    /** Sets the model's next answer. */
    fun says(text: String = "", vararg calls: String) {
        val delta = listOfNotNull(""""content":${kotlinx.serialization.json.JsonPrimitive(text)}""", """"tool_calls":[${calls.joinToString(",")}]""".takeIf { calls.isNotEmpty() })
        model.enqueue(MockResponse.Builder().addHeader("Content-Type", "text/event-stream").body("data: {\"choices\":[{\"delta\":{${delta.joinToString(",")}}}]}\n\ndata: [DONE]\n\n").build())
    }

    fun heard(): String = checkNotNull(model.takeRequest(10, java.util.concurrent.TimeUnit.SECONDS)) { "The model got no message" }.body!!.utf8()

    override fun close() { stop(); model.close(); if (hasMail) thunderbird.close() }
}
