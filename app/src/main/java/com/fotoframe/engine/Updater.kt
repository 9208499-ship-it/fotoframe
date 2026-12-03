package com.fotoframe.engine

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * 1.3: обновления ФотоФрейма с GitHub (как в TeraTTS): раз в день при запуске ищется последний выпуск vX.Y с APK;
 * новее установленного — предлагается: «Обновить» скачивает его и открывает установщик Android. Каждый выпуск
 * подписан тем же ключом, поэтому встаёт поверх. В Google Play приложения нет — обновляется только так.
 */
object Updater {
    private const val REPO = "9208499-ship-it/fotoframe"
    private const val PREFS = "FrameUpdates"
    private const val TAG = "FrameUpdate"
    private const val DAY = 24 * 60 * 60 * 1000L

    class Release(val version: String, val notes: String, val apkUrl: String, val size: Long)

    /** Найденный новый выпуск — его показывает окно на любом экране. */
    val found = mutableStateOf<Release?>(null)

    private fun p(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    fun auto(c: Context) = p(c).getBoolean("auto", true)
    fun setAuto(c: Context, on: Boolean) = p(c).edit().putBoolean("auto", on).apply()
    fun skip(c: Context, version: String) { p(c).edit().putString("skipped", version).apply(); found.value = null }

    fun current(c: Context): String = try {
        (c.packageManager.getPackageInfo(c.packageName, 0).versionName ?: "0").substringBefore('-')
    } catch (_: Exception) { "0" }

    private fun parts(v: String) = v.trim().removePrefix("v").split('.').map { it.toIntOrNull() ?: 0 }

    fun newer(a: String, b: String): Boolean {
        val x = parts(a); val y = parts(b)
        for (i in 0 until maxOf(x.size, y.size)) {
            val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }
            if (d != 0) return d > 0
        }
        return false
    }

    /** Новейший выпуск vX.Y с APK на GitHub, или null (нет сети, нет выпусков). */
    suspend fun latest(): Release? = withContext(Dispatchers.IO) {
        try {
            val con = URL("https://api.github.com/repos/$REPO/releases?per_page=30").openConnection() as HttpURLConnection
            val a = try {
                con.setRequestProperty("Accept", "application/vnd.github+json")
                con.setRequestProperty("User-Agent", "FotoFrame")
                con.connectTimeout = 15000; con.readTimeout = 15000
                if (con.responseCode != 200) throw java.io.IOException("HTTP ${con.responseCode}")
                JSONArray(con.inputStream.bufferedReader().use { it.readText() })
            } finally { con.disconnect() }
            var best: Release? = null
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                if (o.optBoolean("draft") || o.optBoolean("prerelease")) continue
                val tag = o.optString("tag_name")
                if (!Regex("""v\d+(\.\d+)*""").matches(tag)) continue
                val assets = o.optJSONArray("assets") ?: continue
                var url: String? = null; var size = 0L
                for (k in 0 until assets.length()) {
                    val s = assets.getJSONObject(k)
                    if (s.optString("name").endsWith(".apk")) { url = s.optString("browser_download_url"); size = s.optLong("size") }
                }
                if (url.isNullOrEmpty()) continue
                val v = tag.removePrefix("v")
                if (best == null || newer(v, best.version)) best = Release(v, o.optString("body").trim(), url, size)
            }
            best
        } catch (e: Exception) { Log.w(TAG, "check: ${e.message}"); null }
    }

    /** При запуске: раз в сутки, если не выключено, — новее установленной и не пропущенная → [found]. */
    suspend fun checkAtStart(c: Context) {
        withContext(Dispatchers.IO) { File(c.cacheDir, "updates").listFiles()?.forEach { it.delete() } }
        if (!auto(c)) return
        val now = System.currentTimeMillis()
        if (now - p(c).getLong("checked", 0L) < DAY) return
        val r = latest() ?: return
        if (newer(r.version, current(c)) && r.version != p(c).getString("skipped", null)) found.value = r
        else p(c).edit().putLong("checked", now).apply()
    }

    /** «Позже»: до завтра не предлагать. */
    fun later(c: Context) { p(c).edit().putLong("checked", System.currentTimeMillis()).apply(); found.value = null }

    /** Вручную из настроек: true — есть новее (показан окном), false — последняя, null — нет связи. */
    suspend fun checkNow(c: Context): Boolean? {
        val r = latest() ?: return null
        p(c).edit().putLong("checked", System.currentTimeMillis()).apply()
        return if (newer(r.version, current(c))) { found.value = r; true } else false
    }

    /** Скачивает APK выпуска в кэш ([progress] 0..1). */
    suspend fun download(c: Context, r: Release, progress: (Float) -> Unit): File = withContext(Dispatchers.IO) {
        // Android 6: установщик не принимает файл от FileProvider, только
        // обычный путь — и читает его сам, поэтому файл кладётся во внешнюю
        // папку приложения, доступную ему.
        val base = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) c.externalCacheDir ?: c.cacheDir else c.cacheDir
        val dir = File(base, "updates").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val f = File(dir, "FotoFrame-${r.version}.apk")
        val part = File(dir, f.name + ".part")
        val con = URL(r.apkUrl).openConnection() as HttpURLConnection
        con.setRequestProperty("User-Agent", "FotoFrame")
        con.connectTimeout = 20000; con.readTimeout = 30000
        con.instanceFollowRedirects = true
        try {
            if (con.responseCode != 200) throw IllegalStateException("HTTP ${con.responseCode}")
            val total = con.getHeaderField("Content-Length")?.toLongOrNull()?.takeIf { it > 0 } ?: r.size
            con.inputStream.use { input ->
                part.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024); var done = 0L; var shown = -1
                    while (true) {
                        val n = input.read(buf); if (n < 0) break
                        out.write(buf, 0, n); done += n
                        val pc = if (total > 0) (done * 100 / total).toInt().coerceIn(0, 100) else 0
                        if (pc != shown) { shown = pc; withContext(Dispatchers.Main) { progress(pc / 100f) } }
                    }
                }
            }
        } finally { con.disconnect() }
        if (r.size > 0 && part.length() != r.size) throw IllegalStateException("файл скачался не целиком")
        if (!part.renameTo(f)) throw IllegalStateException("не удалось сохранить файл")
        f
    }

    fun canInstall(c: Context) = Build.VERSION.SDK_INT < Build.VERSION_CODES.O || c.packageManager.canRequestPackageInstalls()

    fun askInstallPermission(a: Activity) {
        try { a.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + a.packageName))) }
        catch (_: Exception) { }
    }

    fun install(a: Activity, apk: File) {
        val uri = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) Uri.fromFile(apk)
            else androidx.core.content.FileProvider.getUriForFile(a, a.packageName + ".fileprovider", apk)
        a.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
