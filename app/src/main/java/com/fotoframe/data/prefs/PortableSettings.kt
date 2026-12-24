package com.fotoframe.data.prefs

/** Явный список для обоих направлений. Новые поля остаются на устройстве по умолчанию. */
internal object PortableSettings {
    private val types = buildMap {
        listOf(
            "interval_seconds", "transition_millis", "min_video_seconds", "music_volume",
            "fresh_window_days", "repeat_cooldown_days", "min_file_size_kb", "caption_delay_seconds",
            "music_night_from", "music_night_to", "music_night_volume", "memories_share",
            "memories_window_days", "sleep_from", "sleep_to", "weather_show_sec",
            "weather_every_min", "forecast_days", "index_every_hours",
        ).forEach { put(it, "int") }
        listOf(
            "photo_order", "transition", "fit_mode", "show_mode",
            "music_mode", "frame_photos", "frame_art", "weather_corner",
            "text_tint", "clock_corner", "caption_corner", "frame_width", "mat_width",
            "wall_margin", "wall_color", "pair_frame", "show_weekday", "show_weekend",
        ).forEach { put(it, "string") }
        listOf(
            "face_focus", "fit_face_zoom", "zoom_without_face", "skip_similar",
            "pair_by_content", "show_weather", "show_weather_city", "show_wind",
            "art_met", "art_rusmuseum", "art_tretyakov", "art_hermitage",
            "art_cleveland", "show_art_caption", "art_russian", "show_precip_hint",
            "show_clock", "show_date", "show_photo_date", "show_location",
            "show_file_name", "pair_portraits", "portrait_fit_whole", "keep_screen_on",
            "skip_junk_folders", "skip_png", "music_in_screensaver", "music_night",
            "burn_in_shift", "screen_sleep", "weekend_apart", "sleep_clock", "mat_photos",
            "mat_art", "skip_poor", "weather_condition", "weather_one_line",
            "show_forecast",
        ).forEach { put(it, "bool") }
        listOf(
            "zoom_strength", "zoom_pace", "backdrop_saturation", "recency_bias",
            "fresh_boost", "min_megapixels", "max_aspect_ratio", "text_scale",
            "weather_scale", "clock_scale", "date_scale", "caption_scale", "weather_size",
        ).forEach { put(it, "float") }
    }

    fun accepts(name: String, type: String?): Boolean = type != null && types[name] == type
}
