package br.com.getpet.cam

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.firebase.auth.FirebaseAuth
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var preview: PreviewView
    private lateinit var topLogo: ImageView
    private lateinit var recBadge: View
    private lateinit var greenDot: View
    private lateinit var timer: TextView
    private lateinit var btnFlip: MaterialButton
    private lateinit var btnRec: MaterialButton
    private lateinit var btnStop: MaterialButton
    private lateinit var footer: TextView

    private val ui = Handler(Looper.getMainLooper())
    private val dateFmt = java.text.SimpleDateFormat("dd/MM/yyyy  HH:mm:ss", Locale("pt", "BR"))
    private val prefs by lazy { getSharedPreferences("getpetcam", MODE_PRIVATE) }
    private var perfil: Perfil? = null

    private var pendingStart = false
    private val askPerms = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        if (result[Manifest.permission.CAMERA] == true) {
            if (pendingStart) startRecording() else bindIdlePreview()
        } else {
            Toast.makeText(this, "Sem permissão de câmera não há como gravar.", Toast.LENGTH_LONG).show()
        }
        pendingStart = false
    }

    /** Cronômetro, bolinha verde piscando e envios pendentes. */
    private val ticker = object : Runnable {
        override fun run() {
            val s = RecorderState.current
            if (s.recording) {
                val sec = (System.currentTimeMillis() - s.startedAtMs) / 1000
                val agora = dateFmt.format(java.util.Date(ClockFix.now()))
                val dur = String.format(Locale.US, "%02d:%02d:%02d", sec / 3600, (sec % 3600) / 60, sec % 60)
                timer.text = "$agora\nGravando há $dur"
                greenDot.alpha = if (sec % 2 == 0L) 1f else 0.35f
            }
            updateFooter()
            ui.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (FirebaseAuth.getInstance().currentUser == null) {
            startActivity(Intent(this, LoginActivity::class.java))
            finish()
            return
        }
        setContentView(R.layout.activity_main)

        preview = findViewById(R.id.preview)
        topLogo = findViewById(R.id.topLogo)
        recBadge = findViewById(R.id.recBadge)
        greenDot = findViewById(R.id.greenDot)
        timer = findViewById(R.id.timer)
        btnFlip = findViewById(R.id.btnFlip)
        btnRec = findViewById(R.id.btnRec)
        btnStop = findViewById(R.id.btnStop)
        footer = findViewById(R.id.footer)

        btnRec.setOnClickListener { startRecording() }
        btnStop.setOnClickListener { confirmStop() }
        btnFlip.setOnClickListener {
            // Inverte sem parar a gravação.
            btnFlip.isEnabled = false
            startService(Intent(this, RecordingService::class.java).setAction(RecordingService.ACTION_FLIP))
            ui.postDelayed({ btnFlip.isEnabled = true }, 1500)
        }
        footer.setOnLongClickListener {
            if (!RecorderState.current.recording) showMenu()
            true
        }

        RecorderState.live.observe(this) { render(it) }

        ClockFix.syncAsync()
        Storage.cleanOld(this)

        perfil = Driver.cached(this)
        loadProfile(firstRun = true)
    }

    /** Lê o cadastro feito pela Central (nome, placa, veículo). */
    private fun loadProfile(firstRun: Boolean) {
        Driver.refresh(this) { p, erro ->
            perfil = p
            updateFooter()
            when {
                p == null -> blocked(erro ?: "Cadastro não encontrado. Peça à Central para cadastrar.")
                !p.ativo -> blocked("Cadastro desativado pela Central.")
                else -> {
                    if (erro != null) Toast.makeText(this, erro, Toast.LENGTH_SHORT).show()
                    UploadWorker.enqueueLeftovers(this, p.placa, p.nome)
                    if (!RecorderState.current.recording) LiveStatus.write(this, mapOf("gravando" to false))
                    if (firstRun) {
                        if (prefs.getBoolean("bateria_ok", false)) ensurePermissions(false) else askBattery()
                    }
                }
            }
        }
    }

    private fun blocked(msg: String) {
        if (RecorderState.current.recording) return
        AlertDialog.Builder(this)
            .setTitle("Não é possível gravar")
            .setMessage("$msg\n\nLogin: ${Driver.email()}")
            .setCancelable(false)
            .setPositiveButton("Tentar de novo") { _, _ -> loadProfile(firstRun = true) }
            .setNegativeButton("Sair") { _, _ -> logout() }
            .show()
    }

    override fun onResume() {
        super.onResume()
        ui.removeCallbacks(ticker); ui.post(ticker)
        attachPreview()
    }

    override fun onPause() {
        ui.removeCallbacks(ticker)
        RecordingService.previewSurface = null
        super.onPause()
    }

    // ---------------- Gravar / parar ----------------

    private fun startRecording() {
        val p = perfil
        if (p == null || !p.ativo) { loadProfile(firstRun = false); return }
        val missing = requiredPermissions().filterNot { has(it) }
        if (missing.isNotEmpty()) { ensurePermissions(startAfter = true); return }

        // passa a câmera da tela para o serviço de gravação (que continua mostrando ao vivo)
        try { ProcessCameraProvider.getInstance(this).get().unbindAll() } catch (_: Exception) {}
        RecordingService.previewSurface = preview.surfaceProvider
        RecorderState.live.value = RecState(true, System.currentTimeMillis(), "Iniciando…")

        val i = Intent(this, RecordingService::class.java)
            .putExtra(RecordingService.EXTRA_MOTORISTA, p.nome)
            .putExtra(RecordingService.EXTRA_VEICULO, p.linhaVeiculo)
            .putExtra(RecordingService.EXTRA_PLACA, p.placa)
        ContextCompat.startForegroundService(this, i)
    }

    private fun confirmStop() {
        AlertDialog.Builder(this)
            .setMessage("Tem certeza que deseja parar de gravar?")
            .setPositiveButton("SIM") { _, _ ->
                startService(Intent(this, RecordingService::class.java).setAction(RecordingService.ACTION_STOP))
                btnStop.isEnabled = false
            }
            .setNegativeButton("NÃO", null)
            .show()
    }

    private fun render(s: RecState) {
        val rec = s.recording
        recBadge.visibility = if (rec) View.VISIBLE else View.GONE
        btnFlip.visibility = if (rec) View.VISIBLE else View.GONE
        btnStop.visibility = if (rec) View.VISIBLE else View.GONE
        btnStop.isEnabled = true
        btnRec.visibility = if (rec) View.GONE else View.VISIBLE
        topLogo.visibility = if (rec) View.GONE else View.VISIBLE

        if (!rec && s.message.isNotBlank() && s.message != "Pronto para gravar") {
            Toast.makeText(this, s.message, Toast.LENGTH_LONG).show()
        }
        attachPreview()
        updateFooter()
    }

    private fun updateFooter() {
        val n = Storage.pendingCount(this)
        val envio = if (n == 0) "tudo enviado ✓" else "$n vídeo(s) aguardando envio"
        val p = perfil
        footer.text = if (p == null) "Carregando cadastro…" else "${p.nome}  ·  ${p.placa}  ·  $envio"
    }

    // ---------------- Câmera na tela ----------------

    /** Gravando: mostra a imagem da gravação. Parado: pré-visualização da câmera traseira. */
    private fun attachPreview() {
        if (RecorderState.current.recording) {
            RecordingService.previewSurface = preview.surfaceProvider
        } else if (has(Manifest.permission.CAMERA)) {
            bindIdlePreview()
        }
    }

    private fun bindIdlePreview() {
        if (RecorderState.current.recording) return
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            try {
                if (RecorderState.current.recording) return@addListener
                val provider = future.get()
                val p = Preview.Builder().build().also { it.setSurfaceProvider(preview.surfaceProvider) }
                provider.unbindAll()
                provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, p)
            } catch (_: Exception) { }
        }, ContextCompat.getMainExecutor(this))
    }

    // ---------------- Configuração ----------------

    private fun showMenu() {
        AlertDialog.Builder(this)
            .setItems(arrayOf("Atualizar cadastro", "Sair (trocar motorista)")) { _, which ->
                when (which) {
                    0 -> loadProfile(firstRun = false)
                    1 -> logout()
                }
            }
            .show()
    }

    private fun logout() {
        Driver.clear(this)
        FirebaseAuth.getInstance().signOut()
        startActivity(Intent(this, LoginActivity::class.java))
        finish()
    }

    private fun askBattery() {
        AlertDialog.Builder(this)
            .setTitle("Importante")
            .setMessage("Para não parar de gravar com a tela apagada, libere o GetPet Cam da economia de bateria: marque \"Não otimizar\" / \"Sem restrições\".")
            .setPositiveButton("Abrir ajuste") { _, _ ->
                prefs.edit().putBoolean("bateria_ok", true).apply()
                try { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
                catch (_: Exception) { startActivity(Intent(Settings.ACTION_SETTINGS)) }
            }
            .setNegativeButton("Depois") { _, _ -> ensurePermissions(false) }
            .show()
    }

    private fun requiredPermissions(): List<String> = buildList {
        add(Manifest.permission.CAMERA)
        add(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun ensurePermissions(startAfter: Boolean) {
        val missing = requiredPermissions().filterNot { has(it) }
        if (missing.isEmpty()) { if (startAfter) startRecording() else bindIdlePreview(); return }
        pendingStart = startAfter
        askPerms.launch(missing.toTypedArray())
    }

    private fun has(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED
}
