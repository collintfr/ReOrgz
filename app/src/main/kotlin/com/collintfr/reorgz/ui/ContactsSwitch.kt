package com.collintfr.reorgz.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.collintfr.reorgz.R

/** Shares the phone's own contacts with the server, if the user wants that. */
@Composable
fun ContactsSwitch() {
    val ui = LocalUi.current
    val settings by ui.graph.settings.flow.collectAsState()
    fun share(on: Boolean) {
        ui.graph.settings.update { it.copy(sendsContacts = on) }
        ui.run { ui.ask { ui.graph.thoughty.refresh() } }
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) share(true) else ui.say(R.string.contacts_permission) }
    Toggle(R.string.phone_contacts, settings.sendsContacts, R.string.phone_contacts_hint) { on ->
        if (!on || ui.context.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED) share(on) else ask.launch(Manifest.permission.READ_CONTACTS)
    }
}
