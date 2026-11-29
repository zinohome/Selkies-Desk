package io.github.zinohome.selkiesdesk

import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

internal data class PresentedCertificate(val fingerprint: String, val details: String)
internal data class CertificateProbe(val accepted: Boolean, val presented: PresentedCertificate?)

internal fun certificateFingerprint(encoded: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(encoded).joinToString("") { "%02x".format(it) }

internal fun probeServerCertificate(address: URI, expected: CertificateTrust?): CertificateProbe {
    val systemTrust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).run {
        init(null as KeyStore?)
        trustManagers.filterIsInstance<X509TrustManager>().first()
    }
    var presented: PresentedCertificate? = null
    val inspector = object : X509TrustManager {
        override fun getAcceptedIssuers(): Array<X509Certificate> = systemTrust.acceptedIssuers

        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) =
            systemTrust.checkClientTrusted(chain, authType)

        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
            val certificate = chain.firstOrNull() ?: throw CertificateException("Missing server certificate")
            val fingerprint = certificateFingerprint(certificate.encoded)
            presented = PresentedCertificate(
                fingerprint,
                listOf(certificate.subjectX500Principal.name, certificate.issuerX500Principal.name, certificate.notAfter.toString())
                    .joinToString("\n")
            )
            if (expected == null) systemTrust.checkServerTrusted(chain, authType)
            else if (expected.fingerprint != fingerprint) throw CertificateException("Server certificate changed")
        }
    }
    val accepted = runCatching {
        val context = SSLContext.getInstance("TLS").apply { init(null, arrayOf(inspector), null) }
        val host = address.host.removeSurrounding("[", "]")
        val port = address.port.takeIf { it > 0 } ?: 443
        Socket().use { connection ->
            connection.connect(InetSocketAddress(host, port), 7000)
            connection.soTimeout = 7000
            val socket = context.socketFactory.createSocket(connection, host, port, true) as SSLSocket
            socket.use {
                if (expected == null) {
                    socket.sslParameters = socket.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
                }
                socket.startHandshake()
            }
        }
    }.isSuccess
    return CertificateProbe(accepted, presented)
}
