package com.fotoframe.ui

import android.app.Activity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fotoframe.engine.Updater
import kotlinx.coroutines.launch

/** 1.3: «Вышла новая версия»: что нового, размер; «Обновить» — скачать и открыть установщик; «Позже»; «Пропустить». */
@Composable
fun UpdateDialogHost() {
    val r = Updater.found.value ?: return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var progress by remember(r) { mutableStateOf<Float?>(null) }
    var error by remember(r) { mutableStateOf<String?>(null) }
    var apk by remember(r) { mutableStateOf<java.io.File?>(null) }
    fun install() {
        val f = apk ?: return
        val a = context as? Activity ?: return
        if (!Updater.canInstall(a)) {
            error = "Разрешите ФотоФрейму устанавливать приложения (откроются настройки) и нажмите «Установить» ещё раз"
            Updater.askInstallPermission(a); return
        }
        try { Updater.install(a, f) } catch (e: Exception) { error = e.message }
    }
    AlertDialog(
        onDismissRequest = { if (progress == null) Updater.later(context) },
        title = { Text("Вышел ФотоФрейм ${r.version}") },
        text = {
            Column {
                if (r.notes.isNotEmpty()) Text(r.notes, fontSize = 16.sp,
                    modifier = Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState()))
                if (r.size > 0) Text("Размер: %.0f МБ".format(r.size / 1_048_576.0), fontSize = 14.sp,
                    color = Color.Gray, modifier = Modifier.padding(top = 8.dp))
                progress?.let { p -> LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) }
                error?.let { Text(it, color = Color(0xFFE57373), fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp)) }
            }
        },
        confirmButton = {
            Column(horizontalAlignment = Alignment.End) {
                if (apk != null) TextButton(onClick = { install() }) { Text("Установить") }
                else TextButton(enabled = progress == null, onClick = {
                    error = null; progress = 0f
                    scope.launch {
                        try {
                            apk = Updater.download(context, r) { p -> progress = p }
                            progress = null
                            install()
                        } catch (e: Exception) {
                            progress = null
                            error = "Не скачалось: ${e.message ?: "?"}"
                        }
                    }
                }) { Text("Обновить") }
                if (progress == null) {
                    TextButton(onClick = { Updater.later(context) }) { Text("Позже") }
                    TextButton(onClick = { Updater.skip(context, r.version) }) { Text("Пропустить эту версию") }
                }
            }
        }
    )
}
