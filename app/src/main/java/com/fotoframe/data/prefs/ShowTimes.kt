package com.fotoframe.data.prefs

import java.util.Calendar

/**
 * 2.2: промежуток показа, минуты от полуночи. [to] раньше [from] — показ идёт за полночь и относится к дню,
 * когда начался. Одинаковые [from] и [to] — весь день.
 */
data class ShowSpan(val from: Int, val to: Int) {
    val allDay: Boolean get() = from == to
    val label: String get() = if (allDay) "весь день" else "${clock(from)}–${clock(to)}"

    companion object {
        const val DAY = 24 * 60
        fun clock(minutes: Int): String = "%02d:%02d".format(minutes / 60, minutes % 60)
    }
}

/** Запись в настройках: «480-540;1140-1425». */
internal fun List<ShowSpan>.encodeSpans(): String = joinToString(";") { "${it.from}-${it.to}" }

/** Один или два промежутка; null — записи нет или она испорчена. */
internal fun parseSpans(text: String?): List<ShowSpan>? {
    val spans = (text ?: return null).split(";").map { part ->
        val ends = part.split("-").map { it.toIntOrNull() }
        if (ends.size != 2) return null
        val from = ends[0] ?: return null; val to = ends[1] ?: return null
        if (from !in 0 until ShowSpan.DAY || to !in 0 until ShowSpan.DAY) return null
        ShowSpan(from, to)
    }
    return spans.takeIf { it.size in 1..2 }
}

fun List<ShowSpan>.label(): String = joinToString(" и ") { it.label }

/** 1.3: спит ли сейчас экран по расписанию. 2.2: будни и выходные, до двух промежутков показа в день. */
fun SlideshowSettings.sleepingAt(now: Calendar = Calendar.getInstance()): Boolean {
    if (!screenSleep) return false
    val minute = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
    val yesterday = (now.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -1) }
    val shown = spansOf(now).any { it.allDay || if (it.from < it.to) minute in it.from until it.to else minute >= it.from } ||
        spansOf(yesterday).any { it.from > it.to && minute < it.to }
    return !shown
}

private fun SlideshowSettings.spansOf(day: Calendar): List<ShowSpan> {
    val d = day.get(Calendar.DAY_OF_WEEK)
    return if (weekendApart && (d == Calendar.SATURDAY || d == Calendar.SUNDAY)) showWeekend else showWeekday
}
