package com.fotoframe.source

import android.content.Context
import com.fotoframe.data.prefs.SettingsStore
import com.fotoframe.source.yandex.YandexApi
import com.fotoframe.source.yandex.YandexDiskSource
import com.jakewharton.retrofit2.converter.kotlinx.serialization.asConverterFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import java.util.concurrent.TimeUnit

/**
 * Единая точка, где собраны все источники.
 * Добавление нового облака сводится к одной строке в [all].
 */
class SourceRegistry(
    context: Context,
    settings: SettingsStore,
    /** Индекс — музейным источникам, чтобы дописывать подписи картин. */
    dao: () -> com.fotoframe.data.db.PhotoDao
) {

    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

    /**
     * Токен для интерцептора. Раньше он читался из DataStore блокирующим
     * вызовом в потоке OkHttp на каждый запрос; теперь поле обновляется
     * из потока настроек, а запрос берёт готовое значение.
     */
    @Volatile
    private var yandexToken: String? = null

    /** 1.5: адрес, имя и пароль Диска (Nextcloud) — для заголовка входа в запросах к нему. */
    @Volatile
    private var nc: Triple<String, String, String> = Triple("", "", "")

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    init {
        scope.launch {
            settings.settings
                .map { it.yandexToken }
                .distinctUntilChanged()
                .collect { yandexToken = it }
        }
        scope.launch {
            settings.settings
                .map { Triple(it.ncUrl, it.ncUser, it.ncPassword) }
                .distinctUntilChanged()
                .collect { nc = it }
        }
    }

    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        // Пул держится открытым: на слайдшоу запросы идут постоянно,
        // и переустановка TLS-сессии на каждый кадр заметно тормозит показ.
        .connectionPool(okhttp3.ConnectionPool(8, 5, TimeUnit.MINUTES))
        // Превью и прямые ссылки Яндекс.Диска отдаются только с тем же
        // OAuth-заголовком, что и API. Coil про это не знает, поэтому токен
        // подставляется здесь для любых яндексовых хостов, где его ещё нет.
        .addInterceptor { chain ->
            val request = chain.request()
            val host = request.url.host
            val yandexHost = host == "yandex.ru" ||
                host.endsWith(".yandex.ru") ||
                host.endsWith(".yandex.net")

            // 1.5: картинки, превью и EXIF с Диска (Nextcloud) — с его логином и паролем приложения.
            if (request.header("Authorization") == null) {
                val (u, l, pw) = nc
                NextcloudSource.authFor(request.url, u, l, pw)?.let { auth ->
                    return@addInterceptor chain.proceed(request.newBuilder().header("Authorization", auth).build())
                }
            }

            val token = yandexToken
            if (request.url.isHttps && yandexHost && request.header("Authorization") == null && !token.isNullOrBlank()) {
                chain.proceed(
                    request.newBuilder()
                        .header("Authorization", YandexApi.auth(token))
                        .build()
                )
            } else {
                chain.proceed(request)
            }
        }
        // 1.6: Android 6–7.0 — с добавленными корневыми сертификатами (см. OldAndroidTls).
        .apply { com.fotoframe.engine.OldAndroidTls.trust?.let { (f, t) -> sslSocketFactory(f, t) } }
        .build()

    private val yandexApi: YandexApi = Retrofit.Builder()
        .baseUrl(YandexApi.BASE_URL)
        .client(http)
        .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
        .build()
        .create(YandexApi::class.java)

    val local = LocalGallerySource(context)
    val yandex = YandexDiskSource(yandexApi, settings)
    val smb = SmbSource(context, settings)
    val nextcloud = NextcloudSource(settings) { http }
    val met = MetMuseumSource(context, http, dao)
    val cleveland = ClevelandMuseumSource(context, http, dao)
    val hermitage = WikidataMuseumSource(context, http, dao, "hermitage", "Эрмитаж", "Государственный Эрмитаж", "Q132783")
    val tretyakov = WikidataMuseumSource(context, http, dao, "tretyakov", "Третьяковская галерея", "Государственная Третьяковская галерея", "Q183334")
    val rusmuseum = WikidataMuseumSource(context, http, dao, "rusmuseum", "Русский музей", "Государственный Русский музей", "Q211043")

    /** Российские музеи — первыми: их просили в первую очередь. */
    val museums: List<MuseumSource> = listOf(rusmuseum, tretyakov, hermitage, met, cleveland)

    val all: List<MediaSource> = listOf(local, yandex, smb, nextcloud) + museums

    fun byId(id: String): MediaSource? = all.firstOrNull { it.id == id }

    /** Клиент отдаётся наружу, чтобы Coil грузил картинки через тот же пул. */
    fun httpClient(): OkHttpClient = http

    /** 1.5: заголовок входа на Диск для видеоплеера (он ходит в сеть мимо общего клиента). */
    fun ncAuthFor(url: String): String? {
        val target = url.toHttpUrlOrNull() ?: return null
        val (u, l, pw) = nc
        return NextcloudSource.authFor(target, u, l, pw)
    }
}
