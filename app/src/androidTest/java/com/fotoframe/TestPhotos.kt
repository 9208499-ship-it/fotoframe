package com.fotoframe

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import com.fotoframe.data.db.Photo
import java.io.File

/** Нарисованные снимки для проверок: видно, где верх, и какие у кадра края. */
object TestPhotos {
    fun make(ctx: Context, name: String, w: Int, h: Int, color: Int): Photo {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(color)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = Color.WHITE; p.style = Paint.Style.STROKE; p.strokeWidth = 12f
        c.drawRect(6f, 6f, w - 6f, h - 6f, p)
        p.style = Paint.Style.FILL; p.textSize = minOf(w, h) / 6f; p.textAlign = Paint.Align.CENTER
        c.drawText("ВЕРХ", w / 2f, p.textSize * 1.4f, p)
        c.drawText(name, w / 2f, h / 2f, p)
        val f = File(ctx.filesDir, "test_$name.png")
        f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val now = System.currentTimeMillis()
        return Photo(sourceId = "local", remoteId = "test_$name", uri = "file://${f.absolutePath}",
            displayName = "$name.png", takenAt = now - 86_400_000L * 400, takenAtExact = true, firstSeenAt = now,
            width = w, height = h, sizeBytes = f.length(), placeName = "Город $name", metaDone = true, faceCount = 0)
    }
}
