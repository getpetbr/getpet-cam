package br.com.getpet.cam

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.storage.FirebaseStorage
import com.google.firebase.storage.StorageMetadata
import kotlinx.coroutines.tasks.await
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Envia um trecho de vídeo para a nuvem (Firebase Storage).
 * - Só roda com internet; se cair, tenta de novo sozinho (inclusive após reiniciar o celular).
 * - Retoma o envio de onde parou (não recomeça do zero).
 * - Apaga o arquivo do celular depois que a nuvem confirmou o recebimento.
 */
class UploadWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    companion object {
        private const val KEY_PATH = "path"
        private const val KEY_VEICULO = "veiculo"
        private const val KEY_MOTORISTA = "motorista"
        private const val CHANNEL = "getpet_upload"
        private const val NOTIF_ID = 4818

        /** true = envia só no Wi-Fi (economiza o plano do Driver, mas atrasa o envio). */
        const val SOMENTE_WIFI = false

        fun enqueue(ctx: Context, file: File, veiculo: String, motorista: String) {
            val req = OneTimeWorkRequestBuilder<UploadWorker>()
                .setInputData(workDataOf(KEY_PATH to file.absolutePath, KEY_VEICULO to veiculo, KEY_MOTORISTA to motorista))
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(if (SOMENTE_WIFI) NetworkType.UNMETERED else NetworkType.CONNECTED)
                        .build()
                )
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .addTag("upload")
                .build()
            WorkManager.getInstance(ctx).enqueueUniqueWork("up_${file.name}", ExistingWorkPolicy.KEEP, req)
        }

        /** Reenfileira arquivos que ficaram no celular sem envio (ex.: app reinstalado). */
        fun enqueueLeftovers(ctx: Context, veiculo: String, motorista: String) {
            Storage.dir(ctx).listFiles { f -> f.name.endsWith(".mp4") && f.length() > 0 && !Storage.isRecording(f) }
                ?.forEach { enqueue(ctx, it, veiculo, motorista) }
        }
    }

    private val prefs = ctx.getSharedPreferences("upload_sessions", Context.MODE_PRIVATE)

    override suspend fun doWork(): Result {
        val path = inputData.getString(KEY_PATH) ?: return Result.failure()
        val veiculo = inputData.getString(KEY_VEICULO).orEmpty().ifBlank { "sem-placa" }
        val motorista = inputData.getString(KEY_MOTORISTA).orEmpty()
        val file = File(path)
        if (!file.exists()) return Result.success()          // já enviado e apagado
        if (Storage.isRecording(file)) return Result.retry()  // trecho ainda sendo gravado

        try { setForeground(foregroundInfo(file.name)) } catch (_: Throwable) { /* segue sem notificação */ }

        return try {
            // Precisa de um motorista logado; se ninguém estiver logado, espera e tenta depois.
            val user = FirebaseAuth.getInstance().currentUser ?: return Result.retry()

            // videos/<placa>/<aaaa-mm-dd>/<arquivo>.mp4
            val dia = Storage.dayFromName(file.name)
            val ref = FirebaseStorage.getInstance().reference
                .child("videos/$veiculo/$dia/${file.name}")
            val meta = StorageMetadata.Builder()
                .setContentType("video/mp4")
                .setCustomMetadata("veiculo", veiculo)
                .setCustomMetadata("motorista", motorista)
                .setCustomMetadata("motorista_email", user.email.orEmpty())
                .setCustomMetadata("aparelho", "${Build.MANUFACTURER} ${Build.MODEL}")
                .build()

            val doneKey = "ok_${file.name}"
            if (!prefs.getBoolean(doneKey, false)) {
                val saved = prefs.getString(file.name, null)?.let(Uri::parse)
                val task = if (saved != null) ref.putFile(Uri.fromFile(file), meta, saved)
                else ref.putFile(Uri.fromFile(file), meta)
                task.addOnProgressListener { snap ->
                    snap.uploadSessionUri?.let { prefs.edit().putString(file.name, it.toString()).apply() }
                }
                task.await()
                prefs.edit().remove(file.name).putBoolean(doneKey, true).apply()
            }

            // Registra o vídeo na lista que o painel da Central consulta.
            val email = user.email.orEmpty().lowercase()
            val docId = "${email}_${file.nameWithoutExtension}"
            FirebaseFirestore.getInstance().collection("videos").document(docId).set(
                mapOf(
                    "email" to email,
                    "nome" to motorista,
                    "placa" to veiculo,
                    "path" to ref.path,
                    "arquivo" to file.name,
                    "inicio" to Timestamp(startFromName(file.name) ?: Date(file.lastModified())),
                    "tamanho" to file.length(),
                    "enviadoEm" to FieldValue.serverTimestamp(),
                )
            ).await()

            prefs.edit().remove(doneKey).apply()
            file.delete()
            LiveStatus.write(applicationContext, sinal = false)   // atualiza "pendentes" no painel
            Result.success()
        } catch (t: Throwable) {
            // Sessão antiga expirada: na próxima tentativa recomeça do zero.
            if (runAttemptCount >= 2) prefs.edit().remove(file.name).apply()
            Result.retry()
        }
    }

    /** GetPet_20261210_134410.mp4 -> data/hora de início do trecho */
    private fun startFromName(name: String): Date? = try {
        SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).parse(name.removePrefix("GetPet_").removeSuffix(".mp4"))
    } catch (_: Throwable) { null }

    private fun foregroundInfo(name: String): ForegroundInfo {
        val nm = applicationContext.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Envio de vídeos", NotificationManager.IMPORTANCE_MIN)
            )
        }
        val n = NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle("GetPet Cam · enviando vídeo para a nuvem")
            .setContentText(name)
            .setOngoing(true)
            .setSilent(true)
            .build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else ForegroundInfo(NOTIF_ID, n)
    }
}
