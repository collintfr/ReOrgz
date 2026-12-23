package com.collintfr.reorgz

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.collintfr.reorgz.data.Store
import com.collintfr.reorgz.update.UpdateData
import com.collintfr.reorgz.update.UpdateStep
import com.collintfr.reorgz.update.Updater
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.security.MessageDigest
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = android.app.Application::class)
class UpdaterTest {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun `finds an update, tells you once, and refuses a damaged download`() = MockWebServer().use { server ->
        server.start()
        val app = ByteArray(300_000) { (it % 251).toByte() }
        val sha = MessageDigest.getInstance("SHA-256").digest(app).joinToString("") { "%02x".format(it) }
        val file = File(temp.root, "update.apk")
        fun updater(version: String) = Updater(OkHttpClient(), Store(File(temp.root, "u.json"), UpdateData.serializer(), UpdateData()), file, version, server.url("/latest").toString())
        val u = updater("1.0.0")
        fun answer(code: Int, body: String = "") = server.enqueue(MockResponse.Builder().code(code).body(body).build())

        answer(404); runBlocking { u.check() }
        assertEquals(UpdateStep.CURRENT, u.step.value)
        answer(200, """{"tag_name":"v1.1.0","body":"","assets":[{"name":"a.apk","browser_download_url":"https://github.com/a.apk","size":${app.size},"digest":"sha256:$sha"}]}""")
        runBlocking { u.check() }
        answer(500); runBlocking { u.check() }
        assertEquals(UpdateStep.NO_ANSWER, u.step.value)
        assertEquals("1.1.0", u.takeNews()?.version)
        assertNull(u.takeNews())
        assertNull(updater("1.1.0").newer())

        val update = assertNotNull(u.newer()).copy(url = server.url("/a.apk").toString())
        server.enqueue(MockResponse.Builder().body(Buffer().write(app)).build())
        assertContentEquals(app, assertNotNull(runBlocking { u.download(update) }).readBytes())
        server.enqueue(MockResponse.Builder().body(Buffer().write(app.copyOf().also { it[7] = 0 })).build())
        assertNull(runBlocking { u.download(update) })
        assertEquals(UpdateStep.BAD_FILE, u.step.value)
        assertFalse(file.exists())
    }
}
