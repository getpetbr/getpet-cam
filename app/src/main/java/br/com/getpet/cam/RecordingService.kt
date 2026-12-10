package br.com.getpet.cam

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.PowerManager
import android.view.Surface
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import com.google.firebase.Timestamp
import com.google.firebase.firestore.FieldValue
import java.util.Date
import androidx.camera.core.Preview
import androidx.camera.core.UseCaseGroup
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.ExperimentalPersistentRecording
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Serviço em primeiro plano do tipo "camera":
 *  - continua filmando com o app minimizado (WhatsApp, GPS etc.);
 *  - inverte a câmera SEM parar o vídeo (gravação persistente do CameraX);
 *  - grava em trechos de 10 min; cada trecho fechado entra na fila de envio para a nuvem.
 */
class RecordingService : LifecycleService() {

    companion object {
        const val ACTION_STOP = "br.com.getpet.cam.STOP"
        const val ACTION_FLIP = "br.com.getpet.cam.FLIP"
        const val EXTRA_MOTORISTA = "motorista"
        const val EXTRA_VEICULO = "veiculo"
        const val EXTRA_PLACA = "placa"

        private const val CHANNEL = "getpet_rec"
        private const val NOTIF_ID = 4817

        /** Tamanho de cada trecho. Menor = menos vídeo perdido se o celular sumir. */
        private val TRECHO_MS = TimeUnit.MINUTES.toMillis(10)

        /** 720p a 1 Mbps ≈ 0,45 GB por hora (≈ 75 MB por trecho). Bom para ver o pet e a caixa. */
        private const val BITRATE = 1_000_000

        private var instance: RecordingService? = null

        /** A tela do app entrega aqui a área onde mostrar a câmera ao vivo (ou null ao sair). */
        var previewSurface: Preview.SurfaceProvider? = null
            set(value) {
                field = value
                value?.let { instance?.preview?.setSurfaceProvider(it) }
            }
    }

    private var recorder: Recorder? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var preview: Preview? = null
    private var imageCapture: ImageCapture? = null
    private var snapshotOk = true
    private val loop = Handler(android.os.Looper.getMainLooper())
    private var recording: Recording? = null
    private var watermark: Watermark? = null
    private var provider: ProcessCameraProvider? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var useBack = true          // começa pela traseira: filmar a chegada ao tutor
    private var stopRequested = false
    private var startedAt = 0L
    private var lastNotifMin = -1L
    private var falhasSeguidas = 0
    private var placa = ""
    private var veiculoTxt = ""
    private var motorista = ""

    override fun onCreate() {
        super.onCreate()
        instance = this
    }

    /** A cada 60 s: avisa o painel que continua gravando (último sinal). */
    private val heartbeat = object : Runnable {
        override fun run() {
            if (recorder == null) return
            LiveStatus.write(this@RecordingService, mapOf("gravando" to true, "camera" to camName()))
            loop.postDelayed(this, 60_000)
        }
    }

    /** A cada 30 s: foto leve para o mosaico "ao vivo" do painel. */
    private val snapshotLoop = object : Runnable {
        override fun run() {
            if (recorder == null) return
            imageCapture?.let { Snapshot.take(it, ContextCompat.getMainExecutor(this@RecordingService), Driver.email()) }
            loop.postDelayed(this, 30_000)
        }
    }

    private fun camName() = if (useBack) "traseira" else "frontal"

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)

        when (intent?.action) {
            ACTION_STOP -> {
                stopRequested = true
                recording?.stop() ?: shutdown()
                return START_NOT_STICKY
            }
            ACTION_FLIP -> {
                if (recorder != null) { useBack = !useBack; bindCamera() }
                return START_NOT_STICKY
            }
        }
        if (recorder != null) return START_NOT_STICKY

        motorista = intent?.getStringExtra(EXTRA_MOTORISTA).orEmpty()
        veiculoTxt = intent?.getStringExtra(EXTRA_VEICULO).orEmpty()
        placa = intent?.getStringExtra(EXTRA_PLACA).orEmpty()
        useBack = true
        val audio = granted(Manifest.permission.RECORD_AUDIO)

        createChannel()
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            var t = ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
            if (audio) t = t or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            t
        } else 0
        ServiceCompat.startForeground(this, NOTIF_ID, notification("Iniciando câmera…"), type)

        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "GetPetCam:rec").apply {
            setReferenceCounted(false)
            acquire(TimeUnit.HOURS.toMillis(12))
        }

        ClockFix.syncAsync()
        startCamera()
        return START_NOT_STICKY
    }

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            try {
                provider = future.get()

                val rec = Recorder.Builder()
                    .setQualitySelector(
                        QualitySelector.from(Quality.HD, FallbackStrategy.lowerQualityOrHigherThan(Quality.SD))
                    )
                    .setTargetVideoEncodingBitRate(BITRATE)
                    .build()
                recorder = rec
                videoCapture = VideoCapture.withOutput(rec).apply { targetRotation = Surface.ROTATION_0 }
                preview = Preview.Builder().build().apply { previewSurface?.let { setSurfaceProvider(it) } }
                watermark = Watermark(this, motorista, veiculoTxt)
                imageCapture = ImageCapture.Builder()
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                    .setJpegQuality(60)
                    .setTargetRotation(Surface.ROTATION_0)
                    .setResolutionSelector(
                        ResolutionSelector.Builder()
                            .setResolutionStrategy(
                                ResolutionStrategy(Size(640, 480), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER)
                            ).build()
                    )
                    .build()

                bindCamera()

                startedAt = System.currentTimeMillis()
                RecorderState.post(RecState(true, startedAt, "Gravando"))
                startSegment()
                LiveStatus.write(this, mapOf(
                    "gravando" to true, "camera" to camName(),
                    "inicio" to Timestamp(Date(startedAt)), "fim" to null,
                ))
                loop.postDelayed(heartbeat, 60_000)
                loop.postDelayed(snapshotLoop, 5_000)
            } catch (t: Throwable) {
                RecorderState.post(RecState(false, 0L, "Não foi possível abrir a câmera: ${t.message}"))
                shutdown()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    /** Liga (ou religa, ao inverter) a câmera. A gravação persistente continua no mesmo arquivo. */
    private fun bindCamera() {
        val p = provider ?: return
        fun group(withPhoto: Boolean): UseCaseGroup? {
            val vc = videoCapture ?: return null
            val wm = watermark ?: return null
            return UseCaseGroup.Builder()
                .addUseCase(vc)
                .apply { preview?.let { addUseCase(it) } }
                .apply { if (withPhoto) imageCapture?.let { addUseCase(it) } }
                .addEffect(wm.effect)
                .build()
        }
        fun tryBind(back: Boolean): Boolean {
            val sel = if (back) CameraSelector.DEFAULT_BACK_CAMERA else CameraSelector.DEFAULT_FRONT_CAMERA
            // 1ª tentativa: vídeo + tela + foto ao vivo. Se o celular não aguentar, só vídeo + tela.
            if (snapshotOk) {
                try { p.unbindAll(); p.bindToLifecycle(this, sel, group(true) ?: return false); return true }
                catch (_: Throwable) { snapshotOk = false; imageCapture = null }
            }
            return try { p.unbindAll(); p.bindToLifecycle(this, sel, group(false) ?: return false); true }
            catch (_: Throwable) { false }
        }
        if (tryBind(useBack)) {
            RecorderState.post(RecorderState.current.copy(usingBack = useBack))
            if (recording != null) LiveStatus.write(this, mapOf("gravando" to true, "camera" to camName()))
        } else {
            // Se a outra câmera falhar, volta para a anterior sem perder a gravação.
            useBack = !useBack
            tryBind(useBack)
        }
    }

    @SuppressLint("MissingPermission")
    @androidx.annotation.OptIn(markerClass = [ExperimentalPersistentRecording::class])
    private fun startSegment() {
        val rec = recorder ?: return
        val file = Storage.newFile(this)
        Storage.currentFile = file.absolutePath
        val output = FileOutputOptions.Builder(file).setDurationLimitMillis(TRECHO_MS).build()
        var pending = rec.prepareRecording(this, output)
            .asPersistentRecording()          // não para quando a câmera é invertida
        if (granted(Manifest.permission.RECORD_AUDIO)) pending = pending.withAudioEnabled()
        recording = pending.start(ContextCompat.getMainExecutor(this)) { e -> onEvent(e, file) }
    }

    private fun onEvent(e: VideoRecordEvent, file: File) {
        when (e) {
            is VideoRecordEvent.Start -> { falhasSeguidas = 0; updateNotification() }
            is VideoRecordEvent.Status -> {
                val min = (System.currentTimeMillis() - startedAt) / 60_000
                if (min != lastNotifMin) { lastNotifMin = min; updateNotification() }
            }
            is VideoRecordEvent.Finalize -> {
                recording = null
                Storage.currentFile = null
                if (file.exists() && file.length() > 0) UploadWorker.enqueue(this, file, placa, motorista)
                else file.delete()

                when {
                    stopRequested -> shutdown()
                    e.error == VideoRecordEvent.Finalize.ERROR_DURATION_LIMIT_REACHED -> startSegment()
                    e.error == VideoRecordEvent.Finalize.ERROR_INSUFFICIENT_STORAGE -> {
                        RecorderState.post(RecState(false, 0L, "Memória do celular cheia. Gravação parada."))
                        shutdown()
                    }
                    e.error == VideoRecordEvent.Finalize.ERROR_NONE -> shutdown()
                    else -> {
                        falhasSeguidas++
                        if (falhasSeguidas > 30) {
                            RecorderState.post(RecState(false, 0L, "A câmera ficou indisponível. Abra o app e grave de novo."))
                            shutdown()
                        } else {
                            Handler(mainLooper).postDelayed({ if (!stopRequested) { bindCamera(); startSegment() } }, 2000)
                        }
                    }
                }
            }
            else -> Unit
        }
    }

    private fun shutdown() {
        loop.removeCallbacksAndMessages(null)
        LiveStatus.write(this, mapOf("gravando" to false, "fim" to FieldValue.serverTimestamp()))
        try { provider?.unbindAll() } catch (_: Throwable) {}
        watermark?.release(); watermark = null
        recorder = null; videoCapture = null; preview = null; imageCapture = null
        wakeLock?.let { if (it.isHeld) it.release() }; wakeLock = null
        if (RecorderState.current.recording) {
            RecorderState.post(RecState(false, 0L, "Gravação encerrada. Enviando para a nuvem…"))
        }
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        stopRequested = true
        recording?.stop()
        instance = null
        super.onDestroy()
    }

    // ---------------- Notificação fixa ----------------

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(CHANNEL, "Gravação", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }
    }

    private fun notification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.presence_video_online)
            .setContentTitle("GetPet Cam · gravando")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)    // para parar ou inverter, o Driver abre o app
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    @SuppressLint("MissingPermission")
    private fun updateNotification() {
        if (Build.VERSION.SDK_INT >= 33 && !granted(Manifest.permission.POST_NOTIFICATIONS)) return
        val min = (System.currentTimeMillis() - startedAt) / 60_000
        getSystemService(NotificationManager::class.java)
            .notify(NOTIF_ID, notification("Gravando há $min min · toque para abrir"))
    }

    private fun granted(p: String) =
        ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED
}
