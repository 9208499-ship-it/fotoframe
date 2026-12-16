package com.fotoframe

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Вход для adb. Android проверяет право DUMP до запуска этой Activity. */
class SetupActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val x = intent.extras ?: return finish()
        val keys = listOf("smb_host", "smb_share", "smb_user", "smb_password", "smb_folder")
        val store = (application as App).settingsStore
        lifecycleScope.launch {
            val cur = store.settings.first()
            if (keys.any { x.containsKey(it) }) {
                store.setSmb(
                    x.getString("smb_host") ?: cur.smbHost,
                    x.getString("smb_share") ?: cur.smbShare,
                    x.getString("smb_user") ?: cur.smbUser,
                    x.getString("smb_password") ?: cur.smbPassword,
                    x.getString("smb_folder") ?: cur.smbFolder
                )
            }
            x.getString("yandex_token")?.let { store.setYandexToken(it.ifBlank { null }) }
            if (listOf("nc_url", "nc_user", "nc_password").any { x.containsKey(it) }) {
                store.setNc(
                    x.getString("nc_url") ?: cur.ncUrl,
                    x.getString("nc_user") ?: cur.ncUser,
                    x.getString("nc_password") ?: cur.ncPassword
                )
            }
            x.getString("nc_folder")?.let { store.setNcFolder(it) }
            refresh = true
            startActivity(Intent(this@SetupActivity, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            finish()
        }
    }

    companion object {
        private var refresh = false
        fun consumeRefresh(): Boolean = refresh.also { refresh = false }
    }
}
