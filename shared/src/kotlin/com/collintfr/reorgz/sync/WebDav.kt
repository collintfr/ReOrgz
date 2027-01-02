package com.collintfr.reorgz.sync

import com.collintfr.orgzly.*
import com.collintfr.reorgz.client.DavFolder
import com.collintfr.reorgz.client.DavSettings
import com.collintfr.reorgz.core.*
import com.collintfr.reorgz.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Syncs each notebook with a WebDAV folder, and never writes over a version it hasn't seen. */
class WebDav(
    private val settings: () -> WebDavSettings, private val password: () -> String,
    private val notes: Notes, private val data: Store<SyncData>, private val merging: Merging,
) : SyncService {
    override val service = Service.WEBDAV
    override val isOn get() = settings().on
    override val needsNetwork = true

    override suspend fun sync() = withContext(Dispatchers.IO) {
        // A second pass picks up files that changed on the server during the first one.
        open(settings(), password()).use { if (pass(it)) pass(it) }
    }

    /** Returns true if something changed during the pass, so it needs another one. */
    private suspend fun pass(server: DavFolder): Boolean {
        val there = guard { server.list() }.associateBy { it.name }
        val here = notes.access { notebooks.associate { it.name to it.doc.text() } }
            ?: throw noFolder()
        val plan = (here.keys + there.keys + data.value.shared.keys).sorted().associateWith { name ->
            fileAction(data.value.shared[name], here[name]?.let(::hash), there[name]?.revision)
        }
        val deletes = plan.values.count { it == FileAction.DELETE_HERE || it == FileAction.DELETE_THERE }
        data.checkDeletes(service, deletes, "notebooks", isOdd = looksLikeMistake(plan.values.toList()))
        var again = false
        for ((name, action) in plan) {
            val mine = here[name]
            val remote = there[name]
            fun share(text: String, revision: String) {
                merging.saveBase(name, text)
                data.update { it.copy(shared = it.shared + (name to Shared(hash(text), revision)), settled = it.settled - name) }
            }
            when (action) {
                FileAction.NOTHING -> Unit
                FileAction.FORGET -> forget(name)
                FileAction.CREATE, FileAction.UPLOAD ->
                    server.save(name, mine!!, remote?.etag)?.let { share(mine, it) } ?: run { again = true }
                FileAction.DOWNLOAD -> {
                    val (text, revision) = server.read(name) ?: run { again = true; continue }
                    // Skip the file if the user changed it during the download.
                    if (writeIfSame(name, mine, text)) share(text, revision) else again = true
                }
                FileAction.MERGE -> {
                    val (text, revision) = server.read(name) ?: run { again = true; continue }
                    val base = if (data.value.shared[name] == null) null else merging.base(name)
                    val merged = merging.merge(service, name, name, base, mine!!, text) ?: continue
                    if (!writeIfSame(name, mine, merged)) { again = true; continue }
                    if (merged == text) share(text, revision)
                    else server.save(name, merged, revision.takeIf { it.startsWith("\"") })?.let { share(merged, it) } ?: run { again = true }
                }
                FileAction.DELETE_THERE -> { guard { server.delete(name, remote?.etag) }; forget(name) }
                FileAction.DELETE_HERE -> {
                    val same = notes.access { (text(name) == mine).also { if (it) delete(name) } } == true
                    if (same) forget(name) else again = true
                }
            }
        }
        return again
    }

    private fun DavFolder.read(name: String): Pair<String, String>? = guard { get(name) }?.let { Notes.decode(it.bytes).first to it.revision }

    private fun DavFolder.save(name: String, text: String, expected: String?): String? = guard { put(name, text.toByteArray(), expected) }

    private suspend fun writeIfSame(name: String, expected: String?, text: String): Boolean =
        notes.access { (text(name) == expected).also { if (it) write(name, text) } } == true

    private fun forget(name: String) {
        merging.saveBase(name, null)
        data.update { it.copy(shared = it.shared - name) }
    }

    /** Checks the address and password without changing anything. */
    suspend fun test(candidate: WebDavSettings, secret: String) = withContext(Dispatchers.IO) { open(candidate, secret).use { guard { it.list() } }; Unit }

    private fun open(s: WebDavSettings, password: String) = guard { DavFolder.open(DavSettings(s.url, s.user, password, s.certificate), DeviceTrust()) }
}
