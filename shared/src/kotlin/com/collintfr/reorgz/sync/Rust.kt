package com.collintfr.reorgz.sync

import com.collintfr.reorgz.client.SyncException
import com.collintfr.reorgz.client.Trust
import java.security.KeyStore
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/** Turns an error from `rust/client` into ours. */
inline fun <T> guard(block: () -> T): T = try { block() } catch (e: SyncException.Failed) { throw SyncFailure(e.kind, e.detail, e.wait) }

/** What this device trusts. So a certificate that the user added to Android or to Java counts too. */
class DeviceTrust(private val trustHost: (String, String) -> Unit = { _, _ -> }) : Trust {
    override fun host(address: String, key: String) = trustHost(address, key)

    override fun certificates(): List<ByteArray> = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(null as KeyStore?) }
        .trustManagers.filterIsInstance<X509TrustManager>().flatMap { it.acceptedIssuers.toList() }.map { it.encoded }
}
