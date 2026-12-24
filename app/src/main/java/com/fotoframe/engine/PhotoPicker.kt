package com.fotoframe.engine

import com.fotoframe.data.db.Photo
import com.fotoframe.data.db.PhotoDao
import com.fotoframe.data.prefs.PhotoOrder
import com.fotoframe.data.prefs.SlideshowSettings
import kotlin.math.pow
import kotlin.random.Random

/**
 * Выбор следующей фотографии.
 *
 * Про приоритет новых. Обычная реализация «случайно, но поновее» сортирует
 * коллекцию по дате и берёт случайный элемент из первых N процентов. На
 * коллекции в двадцать тысяч снимков это означает, что «свежие» — это первые
 * две тысячи, то есть съёмка за последние несколько лет. Приоритет
 * формально есть, а на глаз его нет: показывается что попало.
 *
 * Здесь работают два независимых механизма.
 *
 * 1. Смещение выборки. Позиция в отсортированном по дате списке берётся как
 *    floor(count * u^bias), где u равномерно на [0,1). При bias = 1 это
 *    честный равномерный выбор. При bias = 3 половина показов приходится на
 *    первые 12% коллекции, при bias = 5 — на первые 3%. Ползунок в
 *    настройках меняет ровно этот показатель, и разницу видно сразу.
 *
 * 2. Пул новинок. Снимки, попавшие в индекс за последние N дней и ещё ни разу
 *    не показанные, живут отдельно. С заданной вероятностью очередной кадр
 *    берётся оттуда. Это гарантирует, что вчерашние фотографии с телефона
 *    появятся на рамке сегодня, а не через две недели, — независимо от того,
 *    насколько велика коллекция.
 *
 * Оба механизма работают поверх круга показа: пока не показаны все снимки,
 * повторов нет. Когда круг закрывается, флаги сбрасываются.
 *
 * Выбор здесь только предлагается: пометку «показан» ставит вызывающая
 * сторона в момент фактического вывода на экран. Иначе кадры, подготовленные
 * заранее, но так и не показанные, выпадали бы из круга, а пауза повторов
 * отсчитывалась бы от подготовки, а не от показа.
 */
class PhotoPicker(private val dao: PhotoDao) {

    suspend fun next(settings: SlideshowSettings): Photo? {
        if (dao.countEnabled() == 0) return null

        if (dao.countRemainingInCycle() == 0) {
            dao.resetCycle()
        }

        // Пауза между повторами: снимок, который был на экране недавно,
        // пропускаем. Если под это правило не подходит вообще ничего —
        // показываем без него, иначе рамка встанет.
        val cooldown = if (settings.repeatCooldownDays > 0) {
            val cutoff = System.currentTimeMillis() - settings.repeatCooldownDays * DAY_MS
            if (dao.countAvailable(cutoff) > 0) cutoff else 0L
        } else 0L

        // 1.3: «В этот день» — доля кадров из снимков, сделанных в этот же день в прошлые годы
        // (кроме строгих порядков «от новых» и «от старых»: там случайность не к месту)
        if (settings.memoriesShare > 0 && (settings.order == PhotoOrder.RANDOM || settings.order == PhotoOrder.RANDOM_RECENT_FIRST) &&
            Random.nextInt(100) < settings.memoriesShare) {
            pickMemory(settings.memoriesWindowDays, cooldown)?.let { return it }
        }

        return when (settings.order) {
            PhotoOrder.NEWEST_FIRST -> pickStrictlyNewest(cooldown)
            PhotoOrder.OLDEST_FIRST -> dao.oldestUnshown(cooldown) ?: dao.oldestUnshown(0)
            PhotoOrder.RANDOM -> pickWeighted(bias = 1.0, cooldown = cooldown)
            PhotoOrder.RANDOM_RECENT_FIRST -> pickWithFreshBoost(settings, cooldown)
        }
    }

    /** 1.3: случайный снимок «в этот день» прошлых лет (±[window] дней); null — таких нет. */
    private suspend fun pickMemory(window: Int, cooldown: Long): Photo? {
        val (days, year) = memoryDays(window)
        val n = dao.countMemories(days, year, cooldown)
        if (n == 0) return null
        return dao.memoryAt(days, year, cooldown, Random.nextInt(n))
    }

    /** Строгая хронология: от самых новых к старым, без случайности. */
    private suspend fun pickStrictlyNewest(cooldown: Long): Photo? =
        dao.photoAtRecencyOffset(0, cooldown)

    private suspend fun pickWithFreshBoost(settings: SlideshowSettings, cooldown: Long): Photo? {
        val since = System.currentTimeMillis() - settings.freshWindowDays * DAY_MS
        val freshCount = dao.countFresh(since)

        if (freshCount > 0 && Random.nextFloat() < settings.freshBoost) {
            val offset = Random.nextInt(freshCount)
            dao.freshAt(since, offset)?.let { return it }
        }

        return pickWeighted(settings.recencyBias.toDouble(), cooldown)
    }

    /**
     * Взвешенный выбор по дате съёмки.
     *
     * @param bias 1.0 — равномерно, больше — сильнее перекос к новым.
     */
    private suspend fun pickWeighted(bias: Double, cooldown: Long): Photo? {
        val remaining = if (cooldown > 0) dao.countAvailable(cooldown)
                        else dao.countRemainingInCycle()
        if (remaining == 0) return null

        val u = Random.nextDouble()
        val offset = (remaining * u.pow(bias)).toInt().coerceIn(0, remaining - 1)

        // Запрос может вернуть null, если другой поток успел изменить набор.
        // Тогда откатываемся к первой доступной записи.
        return dao.photoAtRecencyOffset(offset, cooldown)
            ?: dao.photoAtRecencyOffset(0, cooldown)
            ?: dao.photoAtRecencyOffset(0, 0)
    }

    companion object {
        const val DAY_MS = 24L * 60 * 60 * 1000

        /**
         * Доля коллекции, на которую придётся половина показов
         * при заданном смещении. Настройки показывают это число словами,
         * чтобы ползунок был понятен без объяснений.
         *
         * Позиция берётся как u^bias, значит половина значений u (те, что
         * меньше 0,5) даёт позиции меньше 0,5^bias. Раньше здесь стояло
         * 0,5^(1/bias), и подпись обещала «свежие 79 %» вместо 12,5 %.
         */
        fun medianShare(bias: Float): Double = 0.5.pow(bias.toDouble())

        /** Дни «этого дня» ±[window] в виде «ММ-ДД» и текущий год. */
        fun memoryDays(window: Int, now: java.util.Calendar = java.util.Calendar.getInstance()): Pair<List<String>, Int> {
            val year = now.get(java.util.Calendar.YEAR)
            val days = (-window..window).map { d ->
                val c = now.clone() as java.util.Calendar
                c.add(java.util.Calendar.DAY_OF_YEAR, d)
                "%02d-%02d".format(c.get(java.util.Calendar.MONTH) + 1, c.get(java.util.Calendar.DAY_OF_MONTH))
            }
            return days to year
        }

        /**
         * Подпись «N лет назад», если снимок сделан в «этот день» (±[window]) прошлого года; иначе null.
         * Показывается рядом с датой снимка.
         */
        fun memoryLabel(takenAt: Long, exact: Boolean, window: Int, now: java.util.Calendar = java.util.Calendar.getInstance()): String? {
            if (!exact || takenAt <= 0) return null
            val t = java.util.Calendar.getInstance().apply { timeInMillis = takenAt }
            val years = now.get(java.util.Calendar.YEAR) - t.get(java.util.Calendar.YEAR)
            if (years < 1) return null
            val same = (now.clone() as java.util.Calendar).apply { set(java.util.Calendar.YEAR, t.get(java.util.Calendar.YEAR)) }
            val diffDays = kotlin.math.abs((same.timeInMillis - t.timeInMillis) / DAY_MS)
            if (diffDays > window) return null
            val word = when {
                years % 10 == 1 && years % 100 != 11 -> "год"
                years % 10 in 2..4 && years % 100 !in 12..14 -> "года"
                else -> "лет"
            }
            // неразрывные пробелы: не помещается — переносится целиком, а не «3» отдельно от «года назад»
            return "$years\u00A0$word\u00A0назад"
        }
    }
}
