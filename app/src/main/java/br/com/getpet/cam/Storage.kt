package br.com.getpet.cam

import android.content.Context
import android.os.Environment
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Pasta local dos trechos de vídeo (privada do app, fora da galeria). */
object Storage {
    /** Arquivo que está sendo gravado agora (não pode ser enviado ainda). */
    @Volatile var currentFile: String? = null

    /** Apaga do celular o que, por algum motivo, nunca subiu em 90 dias. */
    private const val LIMITE_LOCAL_DIAS = 90L

    fun dir(ctx: Context): File =
        File(ctx.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: ctx.filesDir, "getpet").apply { mkdirs() }

    fun newFile(ctx: Context): File {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        return File(dir(ctx), "GetPet_$stamp.mp4")
    }

    fun isRecording(f: File) = currentFile == f.absolutePath

    /** GetPet_20261210_132405.mp4 -> 2026-12-10 */
    fun dayFromName(name: String): String {
        val d = name.removePrefix("GetPet_").take(8)
        return if (d.length == 8 && d.all { it.isDigit() }) "${d.take(4)}-${d.substring(4, 6)}-${d.substring(6, 8)}"
        else SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
    }

    fun pendingCount(ctx: Context): Int =
        dir(ctx).listFiles { f -> f.name.endsWith(".mp4") && f.absolutePath != currentFile }?.size ?: 0

    fun cleanOld(ctx: Context) {
        val cutoff = System.currentTimeMillis() - LIMITE_LOCAL_DIAS * 24 * 3600 * 1000
        dir(ctx).listFiles()?.forEach { if (it.lastModified() < cutoff && it.absolutePath != currentFile) it.delete() }
    }
}
