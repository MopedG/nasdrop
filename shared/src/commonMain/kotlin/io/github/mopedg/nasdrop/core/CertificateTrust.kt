package io.github.mopedg.nasdrop.core

import java.io.IOException
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

data class CertificateInfo(
    val sha256: String,
    val subject: String,
    val issuer: String,
    val validUntilMillis: Long,
) {
    /** "AB:CD:EF..." in groups, easier to compare by eye. */
    val prettyFingerprint: String get() = sha256.chunked(2).joinToString(":")

    companion object {
        fun of(cert: X509Certificate) = CertificateInfo(
            sha256 = cert.sha256(),
            subject = cert.subjectX500Principal.name,
            issuer = cert.issuerX500Principal.name,
            validUntilMillis = cert.notAfter.time,
        )
    }
}

class UntrustedCertificateException(val info: CertificateInfo, cause: Throwable?) :
    IOException("Untrusted certificate ${info.sha256}", cause)

internal fun X509Certificate.sha256(): String =
    MessageDigest.getInstance("SHA-256").digest(encoded).joinToString("") { "%02X".format(it) }

/**
 * Accepts the server if
 *  1. its certificate is the one the user pinned before, or
 *  2. it is valid according to the system's CA list (e.g. Let's Encrypt) AND matches the host name.
 * Otherwise the certificate is remembered in [rejected] so the UI can ask the user.
 */
internal class PinningTrustManager(
    private val host: String,
    private val pinnedSha256: String?,
) : X509TrustManager {

    private val system: X509TrustManager = TrustManagerFactory
        .getInstance(TrustManagerFactory.getDefaultAlgorithm())
        .apply { init(null as KeyStore?) }
        .trustManagers
        .filterIsInstance<X509TrustManager>()
        .first()

    @Volatile
    var rejected: X509Certificate? = null
        private set

    override fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String) {
        val leaf = chain.firstOrNull() ?: throw CertificateException("Empty certificate chain")
        if (pinnedSha256 != null && leaf.sha256().equals(pinnedSha256, ignoreCase = true)) return
        val systemOk = try {
            system.checkServerTrusted(chain, authType)
            true
        } catch (_: CertificateException) {
            false
        }
        if (systemOk && hostMatches(leaf, host)) return
        rejected = leaf
        throw CertificateException("Certificate not trusted for $host")
    }

    override fun checkClientTrusted(chain: Array<out X509Certificate>, authType: String) =
        throw CertificateException("Client certificates are not supported")

    override fun getAcceptedIssuers(): Array<X509Certificate> = system.acceptedIssuers
}

internal fun hostMatches(cert: X509Certificate, host: String): Boolean {
    val h = host.lowercase().trimEnd('.')
    val dnsNames = runCatching {
        cert.subjectAlternativeNames
            ?.filter { it.size >= 2 && it[0] == 2 }
            ?.mapNotNull { (it[1] as? String)?.lowercase()?.trimEnd('.') }
    }.getOrNull().orEmpty()
    return dnsNames.any { pattern ->
        if (pattern.startsWith("*.")) {
            val suffix = pattern.substring(1) // ".example.net"
            h.endsWith(suffix) && h.count { it == '.' } == pattern.count { it == '.' }
        } else {
            pattern == h
        }
    }
}
