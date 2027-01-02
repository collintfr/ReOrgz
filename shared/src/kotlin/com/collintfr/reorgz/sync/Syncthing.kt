package com.collintfr.reorgz.sync

import com.collintfr.orgzly.*
import com.collintfr.reorgz.client.SyncthingAccess
import com.collintfr.reorgz.client.syncthingState
import com.collintfr.reorgz.core.*
import com.collintfr.reorgz.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Works next to the Syncthing app, which moves the files. This class asks it to scan the folder,
 * shows its status, and merges the conflict files that it leaves.
 */
class Syncthing(
    private val settings: () -> SyncthingSettings, private val key: () -> String,
    private val folder: () -> File?, private val notes: Notes, private val data: Store<SyncData>, private val merging: Merging,
) : SyncService {
    override val service = Service.SYNCTHING
    override val isOn get() = settings().on
    override val needsNetwork = false

    override suspend fun sync() = withContext(Dispatchers.IO) {
        mergeConflictFiles()
        if (key().isNotEmpty()) data.update { it.copy(syncthing = status(rescan = true)) }
    }

    suspend fun mergeConflictFiles() {
        val names = notes.access { folder.list() }?.map { it.name }?.filter { n -> conflictOf(n)?.let(Notes::isOurs) == true }?.sorted()
            ?: throw noFolder()
        for (name in names) notes.access {
            val notebook = conflictOf(name)!!
            val theirs = Notes.decode(folder.read(name)).first
            val mine = text(notebook)
            // With no shared older version, a merge adds what is missing and asks about the rest.
            val merged = if (mine == null) theirs else merging.merge(service, name, notebook, null, mine, theirs)
            if (merged != null) {
                write(notebook, merged)
                folder.delete(name)
                data.update { it.copy(settled = it.settled - name) }
            }
        }
        // Forget conflicts whose file is gone, because another device dealt with them.
        data.update { d -> d.copy(conflicts = d.conflicts.filter { it.service != service || it.key in names }) }
    }

    fun status(rescan: Boolean): SyncthingStatus {
        val path = folder()?.path ?: throw SyncFailure(Failure.SETUP, "Syncthing can't use this notebooks folder. Choose one in your phone's storage.")
        val access = settings().let { SyncthingAccess(it.url, key(), it.certificate) }
        return guard { syncthingState(access, path, rescan, DeviceTrust()) }.let { SyncthingStatus(it.state, it.percent, it.devices, it.folderFound) }
    }
}
