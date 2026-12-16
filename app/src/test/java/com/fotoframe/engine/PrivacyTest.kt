package com.fotoframe.engine

import com.fotoframe.data.prefs.PortableSettings
import com.fotoframe.source.NextcloudSource
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test

class PrivacyTest {
    @Test fun onlyKnownSettingsWithCorrectTypesTravel() {
        assertTrue(PortableSettings.accepts("interval_seconds", "int"))
        assertFalse(PortableSettings.accepts("interval_seconds", "string"))
        for (key in listOf("nc_url", "nc_password", "smb_host", "smb_password", "settings_pin",
            "yandex_weather_key", "yandex_token", "music_stream_url", "unknown")) {
            assertFalse(PortableSettings.accepts(key, "string"))
        }
    }

    @Test fun credentialsStayAtConfiguredOriginAndPath() {
        fun allowed(target: String) = NextcloudSource.authFor(
            target.toHttpUrl(), "example.org/cloud", "test", "test"
        ) != null
        assertTrue(allowed("https://example.org/cloud/remote.php/dav"))
        assertFalse(allowed("http://example.org/cloud/file"))
        assertFalse(allowed("https://example.org:8888/cloud/file"))
        assertFalse(allowed("https://another.example.org/cloud/file"))
        assertFalse(allowed("https://example.org/cloud2/file"))
    }
}
