package com.fotoframe.engine

import android.content.Context
import android.os.Build
import android.util.Log
import com.fotoframe.R
import java.security.KeyStore
import java.security.cert.CertificateFactory
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/**
 * 1.6: Android 6 и 7.0 не знают корневых сертификатов, которыми сегодня
 * подписана заметная часть сайтов (Let's Encrypt — ISRG, новые корни
 * Google, Sectigo/USERTrust). Без них домашний Диск, погода или GitHub
 * отвечают «сертификат не доверен». На таких системах к сертификатам
 * телефона добавляются корни из res/raw/extra_roots.pem — для общего
 * клиента OkHttp и для HttpURLConnection (обновления, видеоплеер).
 * На Android 7.1 и новее ничего не делается.
 */
object OldAndroidTls {
    @Volatile
    var trust: Pair<SSLSocketFactory, X509TrustManager>? = null
        private set

    fun install(c: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N_MR1) return
        try {
            val ks = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null, null) }
            val system = KeyStore.getInstance("AndroidCAStore").apply { load(null, null) }
            for (alias in system.aliases()) {
                system.getCertificate(alias)?.let { ks.setCertificateEntry("sys:$alias", it) }
            }
            c.resources.openRawResource(R.raw.extra_roots).use { input ->
                CertificateFactory.getInstance("X.509").generateCertificates(input)
                    .forEachIndexed { i, cert -> ks.setCertificateEntry("extra:$i", cert) }
            }
            val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(ks) }
            val tm = tmf.trustManagers.filterIsInstance<X509TrustManager>().first()
            val ctx = SSLContext.getInstance("TLS").apply { init(null, arrayOf(tm), null) }
            HttpsURLConnection.setDefaultSSLSocketFactory(ctx.socketFactory)
            trust = ctx.socketFactory to tm
        } catch (e: Exception) {
            Log.w("OldAndroidTls", "не удалось добавить корневые сертификаты", e)
        }
    }
}
