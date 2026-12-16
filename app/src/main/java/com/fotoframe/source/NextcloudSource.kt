package com.fotoframe.source

import android.util.Log
import android.util.Xml
import com.fotoframe.data.db.Photo
import com.fotoframe.data.prefs.SettingsStore
import com.fotoframe.engine.rethrowIfCancelled
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.xmlpull.v1.XmlPullParser
import java.io.InputStream
import java.net.URLDecoder
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * 1.5: фотографии с Nextcloud («Диск», например disk.stmsz.ru) — откуда угодно, не только из домашней сети.
 *
 * Работает по WebDAV — так же, как клиенты Nextcloud. Вход — по имени и паролю приложения
 * (Настройки Диска → Безопасность → «Создать пароль приложения»): его можно отозвать, не меняя основной.
 * Обход идёт по выбранной папке и всем папкам внутри неё. Показ — через превью Диска (до 2560 точек,
 * лёгкое для сети); если Диск превью не отдаёт или включены «исходные файлы» — сам файл.
 *
 * В индексе uri и remoteId — путь от корня Диска пользователя: «/Фото/2024/IMG_1.jpg».
 */
class NextcloudSource(
    private val settings: SettingsStore,
    private val httpProvider: () -> OkHttpClient
) : MediaSource {

    override val id = ID
    override val title = "Диск (Nextcloud)"

    /** Причина последней неудачи — для сообщения в обзоре папок и в отчёте обновления. */
    @Volatile
    var lastError: String? = null
        private set

    /** Превью Диска не открылось ни разу за запуск — показываем исходники. */
    @Volatile
    private var previewBroken: Boolean? = null

    private class Conn(val base: HttpUrl, val user: String, val password: String) {
        /** Корень файлов пользователя в WebDAV: https://host/remote.php/dav/files/имя */
        val davRoot: HttpUrl = base.newBuilder().addPathSegments("remote.php/dav/files").addPathSegment(user).build()

        fun fileUrl(path: String): HttpUrl {
            val b = davRoot.newBuilder()
            path.split('/').filter { it.isNotEmpty() }.forEach { b.addPathSegment(it) }
            return b.build()
        }
    }

    /**
     * Вход на Диск бывает по почте или другому логину, а папки в WebDAV лежат под внутренним
     * именем пользователя. Его спрашиваем у Диска при проверке подключения и запоминаем.
     */
    @Volatile
    private var userIds: Map<String, String> = emptyMap()

    private suspend fun conn(): Conn? {
        val s = settings.settings.first()
        val login = s.ncUser.trim()
        val id = userIds[s.ncUrl.trim() + "|" + login] ?: login
        return connOf(s.ncUrl, id, s.ncPassword)
    }

    /** Внутреннее имя пользователя по логину (OCS API); null — Диск не ответил как надо. */
    private fun resolveUserId(url: String, login: String, password: String): String? {
        val base = normalizeUrl(url) ?: return null
        val req = Request.Builder()
            .url(base.newBuilder().addPathSegments("ocs/v1.php/cloud/user").addQueryParameter("format", "json").build())
            .header("OCS-APIRequest", "true")
            .header("Authorization", Credentials.basic(login, password, Charsets.UTF_8))
            .build()
        httpProvider().newCall(req).execute().use { r ->
            if (r.code == 401) throw IllegalStateException("Диск не принял имя или пароль приложения (401)")
            if (!r.isSuccessful) return null
            val body = r.body?.string() ?: return null
            return runCatching {
                org.json.JSONObject(body).getJSONObject("ocs").getJSONObject("data").getString("id")
            }.getOrNull()?.takeIf { it.isNotBlank() }
        }
    }

    override suspend fun isReady(): Boolean = withContext(Dispatchers.IO) {
        val s = settings.settings.first()
        if (conn() == null) {
            lastError = "Не заданы адрес Диска, имя или пароль приложения"
            return@withContext false
        }
        try {
            val login = s.ncUser.trim()
            resolveUserId(s.ncUrl, login, s.ncPassword)?.let { id ->
                userIds = userIds + ((s.ncUrl.trim() + "|" + login) to id)
            }
            val c = conn() ?: return@withContext false
            propfind(c, "", depth = 0)
            lastError = null
            true
        } catch (e: Exception) {
            e.rethrowIfCancelled()
            lastError = e.message ?: "Диск недоступен"
            false
        }
    }

    override suspend fun listFolders(parent: String?): List<Folder> = withContext(Dispatchers.IO) {
        val c = conn() ?: return@withContext emptyList()
        val path = parent.orEmpty()
        try {
            propfind(c, path, depth = 1)
                .filter { it.isDir && it.path.trimEnd('/') != path.trimEnd('/') }
                .filterNot { it.name.startsWith(".") }
                .sortedBy { it.name.lowercase() }
                .map { Folder(path = it.path.trimEnd('/'), name = it.name) }
        } catch (e: Exception) {
            e.rethrowIfCancelled()
            lastError = e.message
            emptyList()
        }
    }

    /** Выбранная папка и все папки внутри неё. Папка, которую не прочитали, делает обход неполным. */
    override suspend fun scan(root: String, onBatch: suspend (List<RemoteItem>) -> Unit): Boolean =
        withContext(Dispatchers.IO) {
            val c = conn() ?: return@withContext false
            val queue = ArrayDeque<String>()
            queue += root.trimEnd('/')
            val batch = ArrayList<RemoteItem>(BATCH)
            var failedDirs = 0

            while (queue.isNotEmpty()) {
                val dir = queue.removeFirst()
                val entries = try {
                    propfind(c, dir, depth = 1)
                } catch (e: Exception) {
                    e.rethrowIfCancelled()
                    lastError = e.message
                    failedDirs++
                    Log.w(TAG, "Не удалось прочитать папку '$dir': ${e.message}")
                    continue
                }
                for (e in entries) {
                    if (e.path.trimEnd('/') == dir) continue          // сама папка
                    if (e.name.startsWith(".")) continue               // служебные
                    if (e.isDir) {
                        queue += e.path.trimEnd('/')
                        continue
                    }
                    val video = isPlayableVideoName(e.name)
                    if (!isImageName(e.name) && !video) continue
                    batch += RemoteItem(
                        remoteId = e.path,
                        uri = e.path,
                        displayName = e.name,
                        albumName = dir.substringAfterLast('/').ifBlank { null },
                        // Дата файла на Диске; настоящую дату съёмки допишет разбор EXIF.
                        takenAt = e.modified,
                        takenAtExact = false,
                        sizeBytes = e.size,
                        thumbnailUrl = if (!video && e.hasPreview && e.fileId != null) previewUrl(c, e.fileId) else null,
                        isVideo = video
                    )
                    if (batch.size >= BATCH) {
                        onBatch(batch.toList())
                        batch.clear()
                    }
                }
            }
            if (batch.isNotEmpty()) onBatch(batch.toList())
            if (failedDirs == 0) lastError = null
            failedDirs == 0
        }

    override suspend fun resolveDisplayUrl(photo: Photo): String = withContext(Dispatchers.IO) {
        val c = conn() ?: return@withContext photo.uri
        val original = c.fileUrl(photo.uri).toString()
        val preview = photo.thumbnailUrl
        if (preview.isNullOrBlank() || settings.settings.first().ncOriginals) return@withContext original
        if (previewBroken == null) previewBroken = !previewWorks(preview)
        if (previewBroken == true) original else preview
    }

    /** Ролик — прямой ссылкой; пароль плеер подставит сам (см. [authFor]). */
    override suspend fun resolveVideoUri(photo: Photo): String {
        val c = conn() ?: throw IllegalStateException("Диск не настроен")
        return c.fileUrl(photo.uri).toString()
    }

    /** Ссылка на сам файл — для чтения EXIF из начала файла. */
    suspend fun fileUrl(photo: Photo): String? = conn()?.fileUrl(photo.uri)?.toString()

    /** Удаление на Диске переносит файл в его Корзину: оттуда его можно вернуть. */
    override suspend fun delete(photo: Photo): DeleteResult = withContext(Dispatchers.IO) {
        val c = conn() ?: return@withContext DeleteResult.Failed("Диск не настроен")
        val req = Request.Builder().url(c.fileUrl(photo.uri)).delete().build()
        try {
            httpProvider().newCall(req).execute().use { r ->
                when {
                    r.isSuccessful -> DeleteResult.Done("перемещён в Корзину Диска")
                    r.code == 404 -> DeleteResult.Done("файла уже нет на Диске")
                    r.code == 403 -> DeleteResult.Unsupported("Нет права на удаление в этой папке Диска")
                    else -> DeleteResult.Failed("Диск ответил ${r.code}")
                }
            }
        } catch (e: Exception) {
            e.rethrowIfCancelled()
            DeleteResult.Failed(e.message ?: "Диск недоступен")
        }
    }

    private fun previewUrl(c: Conn, fileId: String): String =
        c.base.newBuilder().addPathSegments("index.php/core/preview")
            .addQueryParameter("fileId", fileId)
            .addQueryParameter("x", PREVIEW_W.toString())
            .addQueryParameter("y", PREVIEW_H.toString())
            .addQueryParameter("a", "1")
            .addQueryParameter("forceIcon", "0")
            .build().toString()

    private fun previewWorks(url: String): Boolean = try {
        httpProvider().newCall(Request.Builder().url(url).build()).execute().use { r ->
            r.isSuccessful && (r.header("Content-Type") ?: "").startsWith("image/")
        }
    } catch (e: Exception) {
        Log.w(TAG, "Превью Диска не открылось: ${e.message}")
        false
    }

    // ---------- WebDAV ----------

    private class Entry(
        val path: String,
        val name: String,
        val isDir: Boolean,
        val size: Long,
        val modified: Long,
        val fileId: String?,
        val hasPreview: Boolean
    )

    private fun propfind(c: Conn, path: String, depth: Int): List<Entry> {
        val url = c.fileUrl(path)
        val req = Request.Builder()
            .url(url)
            .header("Depth", depth.toString())
            .method("PROPFIND", PROPFIND_BODY.toRequestBody("application/xml; charset=utf-8".toMediaType()))
            .build()
        httpProvider().newCall(req).execute().use { r ->
            when (r.code) {
                207 -> {}
                401 -> throw IllegalStateException("Диск не принял имя или пароль приложения (401)")
                404 -> throw IllegalStateException("На Диске нет папки «${path.ifBlank { "/" }}» (404)")
                else -> throw IllegalStateException("Диск ответил ${r.code}")
            }
            val body = r.body ?: throw IllegalStateException("Пустой ответ Диска")
            return body.byteStream().use { parse(it, c) }
        }
    }

    private fun parse(input: InputStream, c: Conn): List<Entry> {
        val rootPath = URLDecoder.decode(c.davRoot.encodedPath, "UTF-8").trimEnd('/')
        val out = ArrayList<Entry>()
        val p = Xml.newPullParser()
        p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
        p.setInput(input, "UTF-8")

        var href: String? = null
        var isDir = false
        var size = 0L
        var modified = 0L
        var fileId: String? = null
        var hasPreview = false
        var text = StringBuilder()

        var ev = p.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            when (ev) {
                XmlPullParser.START_TAG -> {
                    text = StringBuilder()
                    when (p.name) {
                        "response" -> { href = null; isDir = false; size = 0; modified = 0; fileId = null; hasPreview = false }
                        "collection" -> isDir = true
                    }
                }
                XmlPullParser.TEXT -> text.append(p.text)
                XmlPullParser.END_TAG -> {
                    val t = text.toString().trim()
                    when (p.name) {
                        "href" -> href = t
                        // Пустые значения приходят в блоке «нет такого свойства» (404) — их пропускаем.
                        "getcontentlength" -> t.toLongOrNull()?.let { size = it }
                        "getlastmodified" -> parseHttpDate(t).takeIf { it > 0 }?.let { modified = it }
                        "fileid" -> if (t.isNotEmpty()) fileId = t
                        "has-preview" -> if (t.isNotEmpty()) hasPreview = t == "true"
                        "response" -> {
                            val h = href
                            if (h != null) {
                                val decoded = URLDecoder.decode(h.replace("+", "%2B"), "UTF-8").trimEnd('/')
                                val rel = if (decoded.startsWith(rootPath)) decoded.removePrefix(rootPath) else decoded
                                val path = if (rel.isEmpty()) "" else rel
                                out += Entry(
                                    path = path,
                                    name = path.substringAfterLast('/'),
                                    isDir = isDir,
                                    size = size,
                                    modified = modified,
                                    fileId = fileId,
                                    hasPreview = hasPreview
                                )
                            }
                        }
                    }
                    text = StringBuilder()
                }
            }
            ev = p.next()
        }
        return out
    }

    private fun parseHttpDate(s: String): Long =
        runCatching { SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US).parse(s)?.time }.getOrNull() ?: 0L

    companion object {
        const val ID = "nc"
        private const val TAG = "Nextcloud"
        private const val BATCH = 200
        private const val PREVIEW_W = 2560
        private const val PREVIEW_H = 1440

        private const val PROPFIND_BODY = """<?xml version="1.0" encoding="UTF-8"?>
<d:propfind xmlns:d="DAV:" xmlns:oc="http://owncloud.org/ns" xmlns:nc="http://nextcloud.org/ns">
  <d:prop>
    <d:resourcetype/>
    <d:getcontentlength/>
    <d:getlastmodified/>
    <oc:fileid/>
    <nc:has-preview/>
  </d:prop>
</d:propfind>"""

        fun isImageName(name: String): Boolean {
            val lower = name.lowercase()
            return lower.endsWith(".jpg") || lower.endsWith(".jpeg") ||
                lower.endsWith(".png") || lower.endsWith(".webp") ||
                lower.endsWith(".heic") || lower.endsWith(".heif")
        }

        /** Адрес Диска приводится к виду https://host[/путь]: «disk.stmsz.ru» тоже годится. */
        fun normalizeUrl(raw: String): HttpUrl? {
            var s = raw.trim().trimEnd('/')
            if (s.isEmpty()) return null
            if (!s.startsWith("http://") && !s.startsWith("https://")) s = "https://$s"
            // Ссылку, скопированную из браузера, обрезаем до адреса самого Диска.
            listOf("/index.php", "/remote.php", "/apps/").forEach { m ->
                val i = s.indexOf(m)
                if (i > 8) s = s.substring(0, i)
            }
            return s.toHttpUrlOrNull()
        }

        private fun connOf(url: String, user: String, password: String): Conn? {
            if (user.isBlank() || password.isBlank()) return null
            val base = normalizeUrl(url) ?: return null
            return Conn(base, user.trim(), password)
        }

        /**
         * Заголовок входа для запроса к Диску — его подставляют общий HTTP-клиент (картинки, EXIF)
         * и видеоплеер. Чужим адресам ничего не добавляется.
         */
        fun authFor(target: HttpUrl, url: String, user: String, password: String): String? {
            if (user.isBlank() || password.isBlank()) return null
            val base = normalizeUrl(url) ?: return null
            if (base.scheme != target.scheme || base.host != target.host || base.port != target.port) return null
            val root = base.encodedPath.trimEnd('/') + "/"
            if (!target.encodedPath.startsWith(root)) return null
            return Credentials.basic(user.trim(), password, Charsets.UTF_8)
        }
    }
}
