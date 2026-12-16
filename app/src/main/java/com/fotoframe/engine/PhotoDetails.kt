package com.fotoframe.engine

import com.fotoframe.data.db.Photo
import com.fotoframe.data.prefs.SlideshowSettings
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// Дополнительная проверка, пока фоновый обход ещё обновляет индекс.
internal fun SlideshowSettings.acceptsSelection(p: Photo) = when (showMode) {
    "local" -> !p.isVideo && p.sourceId == "local"
    "favorites" -> !p.isVideo && p.id in favorites
    "art" -> p.sourceId in com.fotoframe.source.MUSEUM_SOURCES
    "video" -> p.isVideo
    else -> !p.isVideo && p.sourceId !in com.fotoframe.source.MUSEUM_SOURCES
}

internal fun photoDetails(photo: Photo): String = buildList {
    add(photo.captionRu ?: photo.displayName)
    add(when (photo.sourceId) {
        "local" -> "Устройство или флешка"
        "smb" -> "Сетевая папка"
        "nc" -> "Nextcloud"
        "yandex" -> "Яндекс.Диск"
        else -> "Музей"
    } + (photo.albumName?.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""))
    if (photo.takenAtExact && photo.takenAt > 0) {
        add(SimpleDateFormat("d MMMM yyyy", Locale("ru")).format(Date(photo.takenAt)))
    }
    photo.placeName?.takeIf { it.isNotBlank() }?.let { add(it) }
    if (photo.width > 0 && photo.height > 0) add("${photo.width} × ${photo.height}")
}.joinToString("\n")
