package dev.yoloade.mobile

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.net.Socket
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.Principal
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.util.Calendar
import javax.net.ssl.SSLEngine
import javax.net.ssl.X509ExtendedKeyManager
import javax.security.auth.x500.X500Principal

/**
 * 这部手机的身份：密钥在手机的安全硬件里生成、取不出来。连电脑时用它证明「真是这部手机」，
 * 电脑只认允许过的，中转服务器被攻破、账号被人拿到都冒充不了。
 */
internal object PhoneKey {
    private const val ALIAS = "ade.phone.id"
    val name: String = listOf(Build.MANUFACTURER, Build.MODEL).joinToString(" ").filter { it in ' '..'~' }.take(40)

    private var cached: Pair<PrivateKey, X509Certificate>? = null

    /** 密钥和证书；这部手机的安全硬件出问题时是 null（照旧连，电脑那边会说清楚） */
    @Synchronized
    fun get(): Pair<PrivateKey, X509Certificate>? {
        cached?.let { return it }
        return runCatching { (load() ?: run { create(); load() })?.takeIf { works(it.first) } }.getOrNull()?.also { cached = it }
    }

    /** 先自己签一次试试：有的手机硬件签不了，带上反而连不上 */
    private fun works(key: PrivateKey): Boolean = runCatching {
        for (alg in listOf("NONEwithECDSA", "SHA256withECDSA"))
            java.security.Signature.getInstance(alg).run { initSign(key); update(ByteArray(32)); sign() }
        true
    }.getOrDefault(false)

    private fun load(): Pair<PrivateKey, X509Certificate>? {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val key = store.getKey(ALIAS, null) as? PrivateKey ?: return null
        return key to (store.getCertificate(ALIAS) as? X509Certificate ?: return null)
    }

    private fun create() {
        val to = Calendar.getInstance().apply { add(Calendar.YEAR, 30) }.time
        KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore").apply {
            initialize(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
                    .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                    // TLS 自己先算好摘要再来签，所以 NONE 也要
                    .setDigests(KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA256)
                    .setCertificateSubject(X500Principal("CN=yolo-ade-phone"))
                    .setCertificateNotAfter(to)
                    .build()
            )
        }.generateKeyPair()
    }

    /** 证书指纹 */
    fun fingerprint(): String = get()?.let { sha256Hex(it.second.encoded) }.orEmpty()

    /** 电脑要证书就给（不看它列的颁发者：是自签的） */
    val manager = object : X509ExtendedKeyManager() {
        override fun chooseClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?) = if (get() == null) null else ALIAS
        override fun chooseEngineClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, engine: SSLEngine?) = if (get() == null) null else ALIAS
        override fun getClientAliases(keyType: String?, issuers: Array<out Principal>?) = if (get() == null) null else arrayOf(ALIAS)
        override fun getCertificateChain(alias: String?) = get()?.let { arrayOf(it.second) }
        override fun getPrivateKey(alias: String?) = get()?.first
        override fun getServerAliases(keyType: String?, issuers: Array<out Principal>?): Array<String>? = null
        override fun chooseServerAlias(keyType: String?, issuers: Array<out Principal>?, socket: Socket?): String? = null
    }
}

/** 两边都显示的安全码：电脑和手机两张证书一起算，中间有人冒充就对不上（跟电脑上 phones.rs 的算法一样） */
fun pairCode(macFp: String, phoneFp: String): String =
    sha256Hex("yade-pair:$macFp:$phoneFp".toByteArray()).take(24).uppercase().chunked(4).joinToString(" ")
