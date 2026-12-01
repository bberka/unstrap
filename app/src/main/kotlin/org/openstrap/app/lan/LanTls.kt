// ASN.1 DER tags and X.509 extension bit constants.
@file:Suppress("MagicNumber")

package org.openstrap.app.lan

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.math.BigInteger
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext

/**
 * Self-signed TLS identity for the LAN server: an ECDSA P-256 keypair and X.509v3 certificate persisted in a local
 * PKCS12 keystore, with its SHA-256 fingerprint exposed for QR pairing and client pinning.
 */
class LanTlsIdentity(
    val sslContext: SSLContext,
    val certificate: X509Certificate,
    /** Lowercase 64-character hex SHA-256 of the DER-encoded certificate. */
    val fingerprintSha256: String,
) {
    /** Colon-separated uppercase fingerprint for display in settings. */
    val formattedFingerprint: String
        get() = fingerprintSha256.uppercase(Locale.ROOT).chunked(2).joinToString(":")
}

object LanTls {
    private const val ALIAS = "unstrap-lan"
    private val STORE_PASSWORD = charArrayOf('u', 'n', 's', 't', 'r', 'a', 'p')
    private const val VALID_DAYS = 3650L

    private val OID_ECDSA_WITH_SHA256 = byteArrayOf(0x2A, 0x86.toByte(), 0x48, 0xCE.toByte(), 0x3D, 0x04, 0x03, 0x02)
    private val OID_COMMON_NAME = byteArrayOf(0x55, 0x04, 0x03)
    private val OID_BASIC_CONSTRAINTS = byteArrayOf(0x55, 0x1D, 0x13)
    private val OID_KEY_USAGE = byteArrayOf(0x55, 0x1D, 0x0F)
    private val OID_EXT_KEY_USAGE = byteArrayOf(0x55, 0x1D, 0x25)
    private val OID_SERVER_AUTH = byteArrayOf(0x2B, 0x06, 0x01, 0x05, 0x05, 0x07, 0x03, 0x01)

    /**
     * Loads the persisted TLS identity from [keystoreFile], generating and saving a fresh self-signed certificate if
     * the file is missing, unreadable, or expired.
     */
    fun loadOrCreate(keystoreFile: File, now: Instant = Instant.now()): LanTlsIdentity {
        if (keystoreFile.isFile) {
            runCatching { load(keystoreFile, now) }.getOrNull()?.let { return it }
        }
        val (keyPair, cert) = generateSelfSigned(now)
        val ks = KeyStore.getInstance("PKCS12").apply {
            load(null, STORE_PASSWORD)
            setKeyEntry(ALIAS, keyPair.private, STORE_PASSWORD, arrayOf(cert))
        }
        keystoreFile.parentFile?.mkdirs()
        keystoreFile.outputStream().use { ks.store(it, STORE_PASSWORD) }
        return buildIdentity(ks, cert)
    }

    /** Generates an ephemeral in-memory TLS identity (for unit tests). */
    fun createEphemeral(now: Instant = Instant.now()): LanTlsIdentity {
        val (keyPair, cert) = generateSelfSigned(now)
        val ks = KeyStore.getInstance("PKCS12").apply {
            load(null, STORE_PASSWORD)
            setKeyEntry(ALIAS, keyPair.private, STORE_PASSWORD, arrayOf(cert))
        }
        return buildIdentity(ks, cert)
    }

    fun sha256Hex(cert: X509Certificate): String =
        MessageDigest.getInstance("SHA-256").digest(cert.encoded)
            .joinToString("") { String.format(Locale.ROOT, "%02x", it) }

    private fun load(file: File, now: Instant): LanTlsIdentity? {
        val ks = KeyStore.getInstance("PKCS12").apply {
            file.inputStream().use { load(it, STORE_PASSWORD) }
        }
        val cert = (ks.getCertificate(ALIAS) as? X509Certificate)
            ?.takeUnless { now.isAfter(it.notAfter.toInstant().minus(30, ChronoUnit.DAYS)) }
        return cert?.let { buildIdentity(ks, it) }
    }

    private fun buildIdentity(ks: KeyStore, cert: X509Certificate): LanTlsIdentity {
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
            init(ks, STORE_PASSWORD)
        }
        val sslContext = SSLContext.getInstance("TLS").apply {
            init(kmf.keyManagers, null, SecureRandom())
        }
        return LanTlsIdentity(sslContext, cert, sha256Hex(cert))
    }

    private fun generateSelfSigned(now: Instant): Pair<KeyPair, X509Certificate> {
        val keyPair = KeyPairGenerator.getInstance("EC").apply {
            initialize(ECGenParameterSpec("secp256r1"), SecureRandom())
        }.generateKeyPair()

        val serialBytes = ByteArray(8).also { SecureRandom().nextBytes(it) }
        val serial = BigInteger(1, serialBytes).max(BigInteger.ONE)
        val notBefore = now.minus(1, ChronoUnit.DAYS)
        val notAfter = now.plus(VALID_DAYS, ChronoUnit.DAYS)

        val sigAlg = Der.sequence(Der.oid(OID_ECDSA_WITH_SHA256))
        val name = Der.sequence(
            Der.set(
                Der.sequence(
                    Der.oid(OID_COMMON_NAME),
                    Der.tag(0x0C, "unstrap-lan".toByteArray(Charsets.UTF_8)),
                ),
            ),
        )
        val validity = Der.sequence(Der.generalizedTime(notBefore), Der.generalizedTime(notAfter))
        val extensions = Der.tag(
            0xA3,
            Der.sequence(
                Der.sequence(Der.oid(OID_BASIC_CONSTRAINTS), Der.boolean(true), Der.octetString(Der.sequence())),
                Der.sequence(Der.oid(OID_KEY_USAGE), Der.boolean(true), Der.octetString(Der.bitString(byteArrayOf(0x80.toByte()), 7))),
                Der.sequence(Der.oid(OID_EXT_KEY_USAGE), Der.octetString(Der.sequence(Der.oid(OID_SERVER_AUTH)))),
            ),
        )
        val tbs = Der.sequence(
            Der.tag(0xA0, Der.integer(BigInteger.valueOf(2))),
            Der.integer(serial),
            sigAlg,
            name,
            validity,
            name,
            keyPair.public.encoded,
            extensions,
        )
        val signature = Signature.getInstance("SHA256withECDSA").run {
            initSign(keyPair.private)
            update(tbs)
            sign()
        }
        val certDer = Der.sequence(tbs, sigAlg, Der.bitString(signature, 0))
        val cert = CertificateFactory.getInstance("X.509")
            .generateCertificate(ByteArrayInputStream(certDer)) as X509Certificate
        cert.verify(keyPair.public)
        return keyPair to cert
    }
}

private object Der {
    private val GENERALIZED_TIME = DateTimeFormatter.ofPattern("yyyyMMddHHmmss'Z'").withZone(ZoneOffset.UTC)

    fun tag(tag: Int, content: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(content.size + 6)
        out.write(tag)
        writeLength(out, content.size)
        out.write(content)
        return out.toByteArray()
    }

    private fun writeLength(out: ByteArrayOutputStream, len: Int) {
        when {
            len < 0x80 -> out.write(len)
            len < 0x100 -> {
                out.write(0x81)
                out.write(len)
            }
            len < 0x10000 -> {
                out.write(0x82)
                out.write(len shr 8)
                out.write(len and 0xFF)
            }
            else -> {
                out.write(0x83)
                out.write(len shr 16)
                out.write((len shr 8) and 0xFF)
                out.write(len and 0xFF)
            }
        }
    }

    fun sequence(vararg items: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        for (item in items) out.write(item)
        return tag(0x30, out.toByteArray())
    }

    fun set(vararg items: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        for (item in items) out.write(item)
        return tag(0x31, out.toByteArray())
    }

    fun oid(oidBytes: ByteArray): ByteArray = tag(0x06, oidBytes)
    fun boolean(value: Boolean): ByteArray = tag(0x01, byteArrayOf(if (value) 0xFF.toByte() else 0x00))
    fun integer(value: BigInteger): ByteArray = tag(0x02, value.toByteArray())
    fun octetString(bytes: ByteArray): ByteArray = tag(0x04, bytes)
    fun bitString(bytes: ByteArray, unusedBits: Int): ByteArray {
        val payload = ByteArray(bytes.size + 1)
        payload[0] = unusedBits.toByte()
        System.arraycopy(bytes, 0, payload, 1, bytes.size)
        return tag(0x03, payload)
    }
    fun generalizedTime(instant: Instant): ByteArray =
        tag(0x18, GENERALIZED_TIME.format(instant).toByteArray(Charsets.US_ASCII))
}
