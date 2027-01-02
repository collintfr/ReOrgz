package com.collintfr.reorgz.data

import com.google.crypto.tink.Aead
import com.google.crypto.tink.integration.android.AndroidKeystore

/** Uses a key that never leaves the phone's secure hardware. The library Tink does the work. */
class PhoneBox : Box {
    private fun key(): Aead {
        // A new key would make every saved password unreadable, so make one only if there is none.
        if (!AndroidKeystore.hasKey(ALIAS)) AndroidKeystore.generateNewAes256GcmKey(ALIAS)
        return AndroidKeystore.getAead(ALIAS)
    }

    @Synchronized
    override fun lock(data: ByteArray): ByteArray = key().encrypt(data, NOTHING)

    @Synchronized
    override fun unlock(data: ByteArray): ByteArray = key().decrypt(data, NOTHING)

    private companion object {
        const val ALIAS = "reorgz"
        val NOTHING = ByteArray(0)
    }
}
