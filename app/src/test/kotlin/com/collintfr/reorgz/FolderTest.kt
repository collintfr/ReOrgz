package com.collintfr.reorgz

import android.content.pm.ProviderInfo
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsProvider
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.collintfr.reorgz.data.Folder
import com.collintfr.reorgz.data.PickedFolder
import com.collintfr.reorgz.data.PlainFolder
import com.collintfr.reorgz.data.Unfinished
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import kotlin.random.Random
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/** Serves a folder the way Android's own file app does. It can also break like a full or missing memory card. */
class DiskProvider : DocumentsProvider() {
    override fun onCreate() = true
    override fun queryRoots(projection: Array<out String>?): Cursor = MatrixCursor(arrayOf())
    override fun isChildDocument(parentDocumentId: String, documentId: String) = documentId.startsWith(parentDocumentId)
    private fun file(id: String) = File(root, id.removePrefix("top").trimStart('/'))
    private fun MatrixCursor.add(id: String) = file(id).let { f ->
        if (!f.exists()) throw FileNotFoundException(id)
        addRow(arrayOf(id, f.name, if (f.isDirectory) Document.MIME_TYPE_DIR else "application/octet-stream", f.lastModified(), f.length()))
    }

    override fun queryDocument(documentId: String, projection: Array<out String>?) = MatrixCursor(projection).apply { add(documentId) }
    override fun queryChildDocuments(parentDocumentId: String, projection: Array<out String>?, sortOrder: String?): Cursor {
        if (isGone) throw FileNotFoundException(parentDocumentId)
        return MatrixCursor(projection).apply { file(parentDocumentId).list()!!.forEach { add("$parentDocumentId/$it") } }
    }

    override fun createDocument(parentDocumentId: String, mimeType: String, displayName: String): String {
        // Android picks another name if this one is taken.
        val id = "$parentDocumentId/$displayName".let { if (file(it).exists()) "$it (1)" else it }
        if (mimeType == Document.MIME_TYPE_DIR) file(id).mkdir() else file(id).createNewFile()
        return id
    }

    override fun deleteDocument(documentId: String) { if (!file(documentId).deleteRecursively()) throw FileNotFoundException(documentId) }

    override fun openDocument(documentId: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor {
        val f = file(documentId)
        if (mode != "r" && brokenWrites > 0) {
            brokenWrites--
            f.writeBytes(f.readBytes().take(2).toByteArray())
            throw FileNotFoundException("The disk is full")
        }
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.parseMode(mode))
    }

    companion object {
        lateinit var root: File
        var isGone = false
        var brokenWrites = 0
    }
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = android.app.Application::class)
class FolderTest {
    @get:Rule val temp = TemporaryFolder()
    private val saving by lazy { temp.newFolder("saving") }
    private val disk by lazy { temp.newFolder("disk") }
    private fun picked() = PickedFolder(ApplicationProvider.getApplicationContext<Context>(), DocumentsContract.buildTreeDocumentUri("test.files", "top"), saving)

    @Before
    fun connect() {
        org.robolectric.shadows.ShadowLog.stream = System.out
        DiskProvider.root = disk; DiskProvider.isGone = false; DiskProvider.brokenWrites = 0
        Robolectric.buildContentProvider(DiskProvider::class.java).create(ProviderInfo().apply {
            authority = "test.files"; exported = true; grantUriPermissions = true
            readPermission = android.Manifest.permission.MANAGE_DOCUMENTS; writePermission = readPermission
        })
    }

    private fun Folder.names() = list()!!.map { it.name }.sorted()

    @Test
    fun `a picked folder works like a plain one`() {
        for ((folder, root) in listOf(PlainFolder(temp.newFolder("plain")).let { it to it.path }, picked() to disk)) {
            assertEquals(emptyList(), folder.names())
            File(root, ".hidden").mkdir(); File(root, ".hidden/x.org").writeText("x"); File(root, ".stfolder").writeText("")
            val made = folder.write("sub/deep/a.org", "* Long first text\n".toByteArray())
            folder.write("b.org", "* B\n".toByteArray())
            assertEquals(18L, made.length)
            folder.write("sub/deep/a.org", "* A\n".toByteArray())
            assertEquals("* A\n", File(root, "sub/deep/a.org").readText())
            assertEquals(listOf("b.org", "sub/deep/a.org"), folder.names())
            File(root, "c.org").writeText("* C\n")
            assertEquals(listOf("b.org", "c.org", "sub/deep/a.org"), folder.names())
            assertEquals("* C\n", String(folder.read("c.org")))
            folder.delete("b.org"); folder.delete("gone.org")
            assertEquals(listOf("c.org", "sub/deep/a.org"), folder.names())
            assertFailsWith<IOException> { folder.read("b.org") }
        }
    }

    @Test
    fun `a failed save keeps the old text, now or at the next start`() {
        File(disk, "a.org").writeText("* Old text\n")
        val folder = picked()
        assertEquals(listOf("a.org"), folder.names())
        DiskProvider.brokenWrites = 1
        assertFailsWith<IOException> { folder.write("a.org", "* New\n".toByteArray()) }
        assertEquals("* Old text\n", File(disk, "a.org").readText())
        DiskProvider.brokenWrites = 2
        assertFailsWith<IOException> { folder.write("a.org", "* New\n".toByteArray()) }
        assertEquals("* ", File(disk, "a.org").readText())
        assertEquals(listOf("a.org"), picked().names())
        assertEquals("* Old text\n", File(disk, "a.org").readText())
        DiskProvider.brokenWrites = 1
        assertFailsWith<IOException> { folder.write("new.org", "* New\n".toByteArray()) }
        assertEquals(listOf("a.org"), picked().names())
    }

    @Test
    fun `a folder that can't open gives no list, not an empty one`() {
        File(disk, "a.org").writeText("* A\n")
        val folder = picked()
        assertEquals(listOf("a.org"), folder.names())
        DiskProvider.isGone = true
        assertNull(folder.list())
    }

    @Test
    fun `a repair never replaces another app's text`() {
        val random = Random(7)
        fun bytes(size: Int) = ByteArray(size) { random.nextInt(3).toByte() }
        repeat(500) {
            val wanted = if (random.nextInt(5) == 0) null else bytes(random.nextInt(8))
            val other = if (random.nextInt(5) == 0) null else bytes(random.nextInt(8))
            val now = if (random.nextBoolean()) bytes(random.nextInt(8)) else listOfNotNull(wanted, other).randomOrNull(random)?.let { it.copyOf(random.nextInt(it.size + 1)) }
            val f = File(temp.root, "u")
            Unfinished("ä/b.org", wanted, other).save(f)
            val u = Unfinished.load(f)!!
            assertEquals("ä/b.org", u.name)
            assertContentEquals(wanted, u.wanted); assertContentEquals(other, u.other)
            // A stopped save leaves the start of one of the two texts, and nothing else.
            val isPart = now != null && listOfNotNull(wanted, other).any { it.take(now.size) == now.toList() }
            if (u.applies(now)) assertEquals(true, isPart || now == null && other == null)
            else assertEquals(true, !isPart || now.contentEquals(wanted))
        }
    }
}
