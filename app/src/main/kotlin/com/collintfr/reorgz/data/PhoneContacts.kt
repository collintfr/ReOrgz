package com.collintfr.reorgz.data

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.ContactsContract.CommonDataKinds.Email
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.Data
import com.collintfr.reorgz.core.PhoneContact

/** The people in the phone's own contacts who have an email address or a number. It is empty if the user doesn't allow it. */
fun phoneContacts(context: Context): List<PhoneContact> {
    if (context.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return emptyList()
    val found = linkedMapOf<Long, PhoneContact>()
    context.contentResolver.query(
        Data.CONTENT_URI, arrayOf(Data.CONTACT_ID, Data.DISPLAY_NAME_PRIMARY, Data.MIMETYPE, Data.DATA1),
        "${Data.MIMETYPE} IN (?, ?)", arrayOf(Email.CONTENT_ITEM_TYPE, Phone.CONTENT_ITEM_TYPE), Data.CONTACT_ID,
    )?.use { rows ->
        while (rows.moveToNext()) {
            val value = rows.getString(3)?.trim().orEmpty().ifEmpty { continue }
            val old = found[rows.getLong(0)] ?: PhoneContact(rows.getString(1).orEmpty(), emptyList(), emptyList())
            found[rows.getLong(0)] = if (rows.getString(2) == Email.CONTENT_ITEM_TYPE) old.copy(addresses = (old.addresses + value).distinct()) else old.copy(phones = (old.phones + value).distinct())
        }
    }
    return found.values.toList()
}
