package com.fotoframe.engine

import com.fotoframe.data.prefs.sleepingAt
import com.fotoframe.data.prefs.enabledMuseums
import com.fotoframe.data.prefs.ncConfigured

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.fotoframe.App
import com.fotoframe.data.db.Photo
import com.fotoframe.data.db.PhotoDao
import com.fotoframe.data.prefs.SettingsStore
import com.fotoframe.source.MediaSource
import com.fotoframe.source.RemoteItem
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.TimeUnit

/**
 * Наполнение индекса.
 *
 * Обход источника и показ слайдшоу разведены намеренно: рамка крутит кадры
 * по локальной базе и не ждёт сеть, а обновление списка идёт в фоне.
 * Отсюда же берётся firstSeenAt — момент, когда снимок появился в индексе.
 * Именно он делает возможным пул новинок в [PhotoPicker].
 *
 * Про удаление. Файлы, исчезнувшие из источника, убираются из индекса,
 * иначе рамка спотыкается на битых ссылках. Но удаление уносит историю
 * показов, лица и города, а воскресший файл возвращается «новинкой».
 * Поэтому удаляем только по полному обходу и только если исчезло не
 * слишком много: отвалившаяся на минуту папка или NAS, ответивший пустым
 * списком, на удаление не тянут.
 *
 * У защиты два исключения. Первое — смена папки: пользователь выбрал на
 * Диске другой каталог, и записи прежнего исчезают тысячами вполне законно.
 * Корень последнего полного обхода хранится в настройках, и если он
 * отличается от текущего, удаление идёт без оглядки на долю. Второе —
 * ручной запуск с флагом [force]: кнопка «удалить пропавшие» в настройках.
 */
class Indexer(
    private val dao: PhotoDao,
    private val settings: SettingsStore
) {

    suspend fun index(source: MediaSource, root: String, force: Boolean = false): Result =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { scanSource(source, root, force) }

    private suspend fun scanSource(source: MediaSource, root: String, force: Boolean): Result {
        if (!source.isReady()) {
            return Result(added = 0, skipped = 0, error = "Источник не готов: ${source.title}")
        }

        val now = System.currentTimeMillis()
        val rootChanged = settings.indexedRoot(source.id).let { it != null && it != root }
        // Ссылки на превью: если источник стал отдавать другой размер,
        // старые записи получают новую ссылку без переиндексации.
        val thumbs = HashMap<String, String?>()
        dao.knownThumbnails(source.id).forEach { thumbs[it.remoteId] = it.thumbnailUrl }
        // Записи, у которых ещё нет настоящей даты съёмки: если источник
        // теперь её знает — дописываем, не переиндексируя.
        val needDate = dao.remoteIdsWithoutExactDate(source.id).toHashSet()
        val known = thumbs.keys
        val seen = HashSet<String>(known.size)
        var added = 0
        var skipped = 0

        return try {
            val complete = source.scan(root) { batch ->
                val fresh = batch.filterNot { known.contains(it.remoteId) }
                batch.forEach { seen += it.remoteId }
                skipped += batch.size - fresh.size

                if (fresh.isNotEmpty()) {
                    // Новые записи сразу получают допуск по текущему режиму:
                    // иначе ролики, найденные обычным обходом, до конца
                    // обхода попадали бы в показ фотографий, а в режиме
                    // «Видео» не появлялись бы, пока обход не закончится.
                    val mode = settings.settings.first().showMode
                    dao.insertAll(fresh.map { item ->
                        val row = item.toPhoto(source.id, now)
                        val museum = source.id in com.fotoframe.source.MUSEUM_SOURCES
                        row.copy(
                            enabled = when {
                                museum -> mode == "art"
                                row.isVideo -> mode == "video"
                                else -> mode == "photos" || (mode == "local" && source.id == "local")
                            }
                        )
                    })
                    added += fresh.size
                }

                if (needDate.isNotEmpty()) {
                    batch.asSequence()
                        .filter { it.takenAtExact && needDate.contains(it.remoteId) }
                        .forEach {
                            dao.setTakenAtIfNotExact(source.id, it.remoteId, it.takenAt)
                            needDate -= it.remoteId
                        }
                }

                for (item in batch) {
                    if (item.remoteId in known &&
                        thumbs[item.remoteId] != item.thumbnailUrl
                    ) {
                        dao.setThumbnail(source.id, item.remoteId, item.thumbnailUrl)
                        thumbs[item.remoteId] = item.thumbnailUrl
                    }
                }
            }

            val gone = known - seen
            var removed = 0
            var note: String? = null

            if (gone.isNotEmpty()) {
                val suspicious = gone.size > REMOVE_GUARD_MIN &&
                    gone.size > known.size * REMOVE_GUARD_SHARE
                note = when {
                    !complete ->
                        "обход неполный, удаление ${gone.size} записей отложено"
                    suspicious && !force && !rootChanged ->
                        "исчезло ${gone.size} из ${known.size} — похоже на сбой, удаление отложено"
                    else -> {
                        gone.chunked(400).forEach { dao.deleteByRemoteIds(source.id, it) }
                        removed = gone.size
                        null
                    }
                }
                if (note != null) Log.w(TAG, "${source.id}: $note")
            }

            if (complete) settings.setIndexedRoot(source.id, root)

            Result(added = added, skipped = skipped, removed = removed, note = note)
        } catch (e: Exception) {
            e.rethrowIfCancelled()
            Log.e(TAG, "Ошибка обхода ${source.id}", e)
            Result(added = added, skipped = skipped, error = e.message ?: "неизвестная ошибка")
        }
    }

    private fun RemoteItem.toPhoto(sourceId: String, now: Long): Photo {
        // Источник даты съёмки не знает (так у сетевой папки — там время
        // записи файла), но имя почти всегда её содержит. Это бесплатно и
        // избавляет от ожидания сплошного прохода по EXIF.
        val fromName = if (takenAtExact) null else FileNameDate.parse(displayName)

        return Photo(
        sourceId = sourceId,
        remoteId = remoteId,
        uri = uri,
        displayName = displayName,
        albumName = albumName,
        takenAt = fromName ?: takenAt,
        takenAtExact = takenAtExact || fromName != null,
        firstSeenAt = now,
        width = width,
        height = height,
        sizeBytes = sizeBytes,
        thumbnailUrl = thumbnailUrl,
        latitude = latitude,
        longitude = longitude,
        isVideo = isVideo,
        durationMs = durationMs
        )
    }

    data class Result(
        val added: Int,
        val skipped: Int,
        val removed: Int = 0,
        /** Обход прошёл, но с оговоркой — например, удаление отложено. */
        val note: String? = null,
        val error: String? = null
    ) {
        val ok: Boolean get() = error == null

        /** Строка для отчёта в настройках. */
        fun describe(): String =
            if (!ok) error!!
            else buildString {
                append("добавлено $added")
                if (removed > 0) append(", удалено $removed")
                if (note != null) append(" ($note)")
            }
    }

    companion object {
        /** 1.4: итог обхода всех источников одной строкой: «добавлено 3, удалено 1». */
        fun summary(all: List<Pair<String, Result>>): String {
            val ok = all.filter { it.second.ok }
            val added = ok.sumOf { it.second.added }
            val removed = ok.sumOf { it.second.removed }
            val names = mapOf("local" to "устройство", "yandex" to "Яндекс.Диск", "smb" to "сетевая папка", "nc" to "Диск")
            val failed = all.filterNot { it.second.ok }.map { names[it.first] ?: it.first }
            return buildString {
                append("добавлено $added")
                if (removed > 0) append(", удалено $removed")
                if (failed.isNotEmpty()) append("; не ответили: " + failed.joinToString())
            }
        }

        private const val TAG = "Indexer"

        /** Меньше этого удаляем без вопросов — обычная уборка. */
        private const val REMOVE_GUARD_MIN = 50

        /** Больше этой доли коллекции за один обход — подозрительно. */
        private const val REMOVE_GUARD_SHARE = 0.2
    }
}

/**
 * Периодическое обновление индекса в фоне.
 *
 * Про время. У воркера есть десять минут, потом система его останавливает,
 * а WorkManager считает работу прерванной и запускает заново — сразу же.
 * Дообработка на большой коллекции идёт часами, и без ограничения это
 * превращалось в бесконечный цикл: полный обход NAS каждые десять минут,
 * перезапуски процесса, гонка с показом за соединение. Поэтому воркер
 * укладывается в [BUDGET_MS] сам: дообработке достаётся остаток, а обход
 * источников не повторяется, если прошёл меньше часа назад.
 */
class IndexWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): androidx.work.ListenableWorker.Result {
        val startedAt = System.currentTimeMillis()
        val app = applicationContext as App
        val dao = app.database.photoDao()
        val settings = app.settingsStore
        val indexer = Indexer(dao, settings)
        val current = settings.settings.first()

        // 1.3: ночью по расписанию экрана рамка спит — NAS и Диск не трогаем, обход будет утром
        val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        if (current.sleepingAt(hour)) return androidx.work.ListenableWorker.Result.success()

        // 1.4: период — из настроек («каждый час / 6 часов / раз в сутки / вручную»); задача сама
        // просыпается раз в час и решает, пора ли. Чуть раньше срока — не беда: часовой запуск
        // не должен из-за пары минут переехать на следующий час.
        val every = current.indexEveryHours
        val due = every > 0 && startedAt - settings.lastIndexAt() >= every * 60L * 60 * 1000 - SLACK_MS
        if (due) {
            val results = ArrayList<String>()
            val all = ArrayList<Pair<String, Indexer.Result>>()
            fun run(label: String, r: Indexer.Result) { results += "$label: " + r.describe(); all += label to r }

            run("local", indexer.index(app.sources.local, current.localFolder.ifBlank { "*" }))

            if (current.showMode != "local" && current.yandexToken != null) {
                run("yandex", indexer.index(app.sources.yandex, current.yandexFolder))
            }

            if (current.showMode != "local" && current.smbHost.isNotBlank() && current.smbShare.isNotBlank()) {
                run("smb", indexer.index(app.sources.smb, current.smbFolder))
            }

            if (current.showMode != "local" && current.ncConfigured()) {
                run("nc", indexer.index(app.sources.nextcloud, current.ncFolder))
            }

            // Музеи обходятся только в режиме картин: вне его их списки не нужны.
            if (current.showMode == "art") {
                val wanted = current.enabledMuseums()
                for (m in app.sources.museums) {
                    if (m.id in wanted) results += "${m.id}: " + indexer.index(m, "*").describe()
                }
            }
            Log.i(TAG, "Фоновое обновление: " + results.joinToString("; "))

            // Новые записи входят в индекс допущенными; фильтр надо применить,
            // иначе до ручного обновления на экран попадали бы и скриншоты.
            tryOrNull { ContentFilter(dao).apply(settings.settings.first()) }
            settings.setLastIndex(System.currentTimeMillis(), "сам, " + Indexer.summary(all))
        } else {
            Log.i(TAG, if (every == 0) "Обход пропущен: автообновление выключено" else "Обход пропущен: ещё не время")
        }

        // Досчитываем даты, координаты, города и лица — сколько успеем
        // в оставшееся время. Проходы инкрементальные, продолжатся в
        // следующий раз.
        val left = BUDGET_MS - (System.currentTimeMillis() - startedAt)
        if (left > 30_000L) {
            val enricher = PhotoEnricher(app, dao, app.sources)
            withTimeoutOrNull(left) { tryOrNull { enricher.enrichAll() } }
            Log.i(TAG, "Дообработка: время вышло или очередь пуста")
        }

        // Всегда success: недоступный источник — обычное дело для рамки
        // (NAS выключили на ночь), и retry с растущей паузой только
        // сдвигал бы следующий плановый обход.
        return androidx.work.ListenableWorker.Result.success()
    }

    companion object {
        private const val NAME = "index_photos"
        private const val TAG = "IndexWorker"

        /** Во столько укладывается один запуск — с запасом до системного лимита в 10 минут. */
        private const val BUDGET_MS = 8L * 60 * 1000

        /** Запас к сроку обхода: запуски WorkManager гуляют на несколько минут. */
        private const val SLACK_MS = 10L * 60 * 1000

        fun schedule(context: Context) {
            // Без требования сети: рамка с одной USB-флешкой иначе никогда
            // не обновляла бы индекс в фоне. Сетевые источники сами
            // сообщат об ошибке, если сети нет.
            // 1.4: раз в час — пора ли обходить, задача решает сама по настройке
            val request = PeriodicWorkRequestBuilder<IndexWorker>(1, TimeUnit.HOURS)
                .build()

            // UPDATE, а не KEEP: изменённые здесь интервал или ограничения
            // применяются без переустановки приложения.
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                request
            )
        }
    }
}
