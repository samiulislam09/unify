package com.unify.security

import android.security.keystore.*
import com.unify.protocol.*
import com.unify.storage.Peer
import java.net.*
import java.security.*
import java.security.cert.*
import java.security.spec.ECGenParameterSpec
import java.util.concurrent.TimeUnit
import javax.net.ssl.*
import okhttp3.*

class Identity {
    private val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    private val alias = "unify-v1"

    init {
        if (!store.containsAlias(alias)) {
            KeyPairGenerator.getInstance("EC", "AndroidKeyStore").apply {
                initialize(
                    KeyGenParameterSpec.Builder(
                            alias,
                            KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY,
                        )
                        .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                        .setDigests(KeyProperties.DIGEST_SHA256)
                        .build()
                )
                generateKeyPair()
            }
        }
    }

    private val point =
        store.getCertificate(alias).publicKey.encoded.takeLast(65).toByteArray().also {
            require(it[0].toInt() == 4)
        }
    val key = b64(point)
    val id = b64(MessageDigest.getInstance("SHA-256").digest(point))

    fun sign(nonce: String, server: String): String =
        Signature.getInstance("SHA256withECDSA").run {
            initSign(store.getKey(alias, null) as PrivateKey)
            update("unify/1|$nonce|$server|$id".toByteArray())
            b64(sign())
        }
}

fun localAddress(host: String): InetAddress {
    require(
        host.isNotBlank() && host.length <= 64 && android.net.InetAddresses.isNumericAddress(host)
    )
    return InetAddress.getByName(host).also { a ->
        require(
            a.isSiteLocalAddress ||
                (a is Inet4Address &&
                    a.address[0].toInt() == 100 &&
                    (a.address[1].toInt() and 255) in 64..127) ||
                a.isLinkLocalAddress ||
                (a is Inet6Address && (a.address[0].toInt() and 254) == 252)
        )
    }
}

fun client(p: Peer): OkHttpClient {
    val address = localAddress(p.host)
    val der = decode(p.cert)
    val leaf =
        CertificateFactory.getInstance("X.509").generateCertificate(der.inputStream())
            as X509Certificate
    leaf.checkValidity()
    val trust =
        object : X509TrustManager {
            override fun getAcceptedIssuers() = arrayOf(leaf)

            override fun checkClientTrusted(chain: Array<X509Certificate>, auth: String) {
                throw CertificateException()
            }

            override fun checkServerTrusted(chain: Array<X509Certificate>, auth: String) {
                if (chain.size != 1 || !MessageDigest.isEqual(chain[0].encoded, der))
                    throw CertificateException("Different device")
                chain[0].checkValidity()
            }
        }
    val ssl = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }
    return OkHttpClient.Builder()
        .dns(
            object : Dns {
                override fun lookup(hostname: String): List<InetAddress> {
                    require(hostname == "unify.local")
                    return listOf(address)
                }
            }
        )
        .proxy(Proxy.NO_PROXY)
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .sslSocketFactory(ssl.socketFactory, trust)
        .connectTimeout(7, TimeUnit.SECONDS)
        .readTimeout(40, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()
}
