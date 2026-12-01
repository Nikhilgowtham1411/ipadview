package com.nikhil.ipadview

import android.content.Context
import android.os.Build
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.ByteArrayInputStream
import java.io.File
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.Security
import java.security.cert.Certificate
import java.security.cert.CertificateFactory
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Date

/** ADB client living inside the app. Keys are kept in app-private storage. */
class AdbManager private constructor(ctx: Context) : AbsAdbConnectionManager() {

    private val keyFile = File(ctx.filesDir, "adb_key.pk8")
    private val certFile = File(ctx.filesDir, "adb_cert.der")
    private lateinit var privKey: PrivateKey
    private lateinit var cert: Certificate

    init {
        try {
            Security.insertProviderAt(org.conscrypt.Conscrypt.newProvider(), 1)
        } catch (_: Throwable) {
        }
        setApi(Build.VERSION.SDK_INT)
        if (!load()) generate()
    }

    private fun load(): Boolean {
        return try {
            if (!keyFile.exists() || !certFile.exists()) return false
            privKey = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(keyFile.readBytes()))
            cert = CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(certFile.readBytes()))
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun generate() {
        val kpg = KeyPairGenerator.getInstance("RSA")
        kpg.initialize(2048)
        val kp = kpg.generateKeyPair()
        val now = System.currentTimeMillis()
        val name = X500Name("CN=iPadView")
        val builder = JcaX509v3CertificateBuilder(
            name,
            BigInteger.valueOf(now),
            Date(now - 24L * 3600 * 1000),
            Date(now + 3650L * 24 * 3600 * 1000),
            name,
            kp.public,
        )
        val signer = JcaContentSignerBuilder("SHA512withRSA").build(kp.private)
        val c = JcaX509CertificateConverter().getCertificate(builder.build(signer))
        privKey = kp.private
        cert = c
        keyFile.writeBytes(kp.private.encoded)
        certFile.writeBytes(c.encoded)
    }

    override fun getPrivateKey(): PrivateKey = privKey

    override fun getCertificate(): Certificate = cert

    override fun getDeviceName(): String = "iPadView"

    companion object {
        @Volatile
        private var instance: AdbManager? = null

        @Synchronized
        fun get(ctx: Context): AdbManager {
            return instance ?: AdbManager(ctx.applicationContext).also { instance = it }
        }
    }
}
