package com.hereliesaz.geministrator.remotejoin

import java.io.File
import java.net.InetAddress
import java.net.NetworkInterface
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext

/** The certificate the listener presents and the fingerprint the other computer pins. */
class JoinCertificate(val sslContext: SSLContext, val fingerprint: String, val selfSigned: Boolean)

/**
 * TLS for the remote join listener. There is no plaintext non-loopback mode. Either the app makes a self-signed certificate (kept in a
 * private folder, reused so the fingerprint a remote host pinned stays good, and shown on the Host desk to pin) or the person supplies
 * their own PKCS #12 file. A remote host pins the SHA-256 fingerprint rather than trusting an authority, so no name has to resolve.
 */
object JoinCertificates {
    fun fingerprint(cert: X509Certificate): String =
        MessageDigest.getInstance("SHA-256").digest(cert.encoded).joinToString(":") { "%02X".format(it) }

    fun fromKeystore(file: File, password: CharArray, selfSigned: Boolean): JoinCertificate {
        val store = KeyStore.getInstance("PKCS12")
        file.inputStream().use { store.load(it, password) }
        val alias = store.aliases().toList().firstOrNull { store.isKeyEntry(it) } ?: throw IllegalStateException("The certificate file holds no private key")
        val cert = store.getCertificate(alias) as? X509Certificate ?: throw IllegalStateException("The certificate file holds no certificate")
        runCatching { cert.checkValidity() }.getOrElse { throw IllegalStateException("That certificate has expired or is not valid yet") }
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(store, password) }
        val context = SSLContext.getInstance("TLS").apply { init(kmf.keyManagers, null, SecureRandom()) }
        return JoinCertificate(context, fingerprint(cert), selfSigned)
    }

    /**
     * The person's own certificate: a PKCS #12 file and the file that holds its password. The password is read from that file each time,
     * never typed into the app and never kept by it.
     */
    fun supplied(keystore: String, passwordFile: String): JoinCertificate {
        if (passwordFile.isBlank()) throw IllegalStateException("Name the file that holds the certificate's password too")
        val store = File(keystore.trim())
        if (!store.isFile) throw IllegalStateException("There is no certificate file at ${keystore.trim().take(120)}")
        val pass = File(passwordFile.trim())
        if (!pass.isFile) throw IllegalStateException("There is no password file at ${passwordFile.trim().take(120)}")
        return fromKeystore(store, pass.readText().trim().toCharArray(), selfSigned = false)
    }

    /** Reuses the app's own certificate in [dir] while it has more than a month left, otherwise makes a new one with `keytool`. */
    fun selfSigned(dir: File, names: List<String> = localNames()): JoinCertificate {
        dir.mkdirs()
        runCatching { Files.setPosixFilePermissions(dir.toPath(), PosixFilePermissions.fromString("rwx------")) }
        val store = File(dir, "join.p12")
        val passFile = File(dir, "join.pass")
        if (store.isFile && passFile.isFile) {
            val reused = runCatching {
                val password = passFile.readText().trim().toCharArray()
                val loaded = fromKeystore(store, password, true)
                val ks = KeyStore.getInstance("PKCS12").also { k -> store.inputStream().use { k.load(it, password) } }
                val cert = ks.getCertificate(ks.aliases().toList().first()) as X509Certificate
                if (cert.notAfter.time - System.currentTimeMillis() > 30L * 24 * 3600 * 1000) loaded else null
            }.getOrNull()
            if (reused != null) return reused
        }
        return regenerate(dir, names)
    }

    /** Makes a new certificate (and so a new fingerprint). The old one stops being served. */
    fun regenerate(dir: File, names: List<String> = localNames()): JoinCertificate {
        dir.mkdirs()
        val store = File(dir, "join.p12")
        val passFile = File(dir, "join.pass")
        val password = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(24).also { SecureRandom().nextBytes(it) })
        writePrivate(passFile, password)
        runCatching { Files.deleteIfExists(store.toPath()) }
        val san = names.joinToString(",") { n -> if (n.all { it.isDigit() || it == '.' } || ':' in n) "ip:$n" else "dns:$n" }
        val command = listOf(
            keytool(), "-genkeypair", "-alias", "aive-join", "-keyalg", "EC", "-groupname", "secp256r1", "-sigalg", "SHA256withECDSA",
            "-validity", "825", "-dname", "CN=The Aive host join", "-ext", "san=$san", "-keystore", store.absolutePath, "-storetype", "PKCS12",
            "-storepass:file", passFile.absolutePath, "-keypass:file", passFile.absolutePath,
        )
        // Never drain a child-process pipe before waiting: readText() can wait forever when keytool
        // prompts or stalls, making the timeout below unreachable on affected platforms.
        val outputFile = Files.createTempFile(dir.toPath(), "join-keytool-", ".log").toFile()
        try {
            val process = ProcessBuilder(command).redirectErrorStream(true).redirectOutput(outputFile).start()
            process.outputStream.close()
            if (!process.waitFor(60, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                process.waitFor()
                throw IllegalStateException("Making the certificate took too long")
            }
            val output = outputFile.readText()
            if (process.exitValue() != 0 || !store.isFile) {
                throw IllegalStateException("Could not make a certificate (the JDK's keytool said: ${output.trim().take(200)}). You can supply your own certificate file instead.")
            }
        } finally {
            outputFile.delete()
        }
        runCatching { Files.setPosixFilePermissions(store.toPath(), PosixFilePermissions.fromString("rw-------")) }
        return fromKeystore(store, password.toCharArray(), true)
    }

    /** Names the certificate lists: this computer's name and addresses. A remote host pins the fingerprint, so these are for clients that also check a name. */
    fun localNames(): List<String> {
        val out = linkedSetOf("localhost", "127.0.0.1")
        runCatching { InetAddress.getLocalHost().hostName }.getOrNull()?.takeIf { it.isNotBlank() && it.all { c -> c.isLetterOrDigit() || c == '-' || c == '.' } }?.let(out::add)
        runCatching {
            NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }.forEach { nic ->
                nic.inetAddresses.toList().filter { it.address.size == 4 }.forEach { out += it.hostAddress }
            }
        }
        return out.take(12)
    }

    private fun keytool(): String {
        val name = if (System.getProperty("os.name").orEmpty().lowercase().contains("win")) "keytool.exe" else "keytool"
        val own = File(System.getProperty("java.home").orEmpty(), "bin/$name")
        return if (own.isFile) own.absolutePath else name
    }

    private fun writePrivate(file: File, text: String) {
        val tmp = File(file.parentFile, file.name + ".tmp")
        runCatching { Files.deleteIfExists(tmp.toPath()) }
        val posix = runCatching { Files.createFile(tmp.toPath(), java.nio.file.attribute.PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"))) }.isSuccess
        if (!posix) tmp.createNewFile()
        tmp.writeText(text)
        Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }
}
