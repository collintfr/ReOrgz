package com.collintfr.reorgz.sync

import com.collintfr.reorgz.core.*
import okhttp3.OkHttpClient
import okhttp3.tls.HandshakeCertificates
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate

/** Reads the certificates that the user pasted. */
fun certificates(pem: String): List<X509Certificate> =
    runCatching { CertificateFactory.getInstance("X.509").generateCertificates(pem.byteInputStream()).map { it as X509Certificate } }.getOrNull().orEmpty()
        .ifEmpty { throw SyncFailure(Failure.SETUP, "The certificate isn't valid. Paste the text that starts with BEGIN CERTIFICATE.") }

/** OkHttp checks every connection, and trusts only these certificates. */
fun OkHttpClient.Builder.trust(certificates: List<X509Certificate>) {
    val trusted = HandshakeCertificates.Builder().apply { certificates.forEach(::addTrustedCertificate) }.build()
    sslSocketFactory(trusted.sslSocketFactory(), trusted.trustManager)
}
