package br.com.getpet.cam

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions

/**
 * Situação do celular para o painel da Central (coleção "status", um documento por motorista):
 * gravando ou não, câmera em uso, desde quando, último sinal, bateria e vídeos pendentes de envio.
 */
object LiveStatus {
    const val APP_VERSAO = "3.0"

    fun write(ctx: Context, extra: Map<String, Any?> = emptyMap(), sinal: Boolean = true) {
        val email = Driver.email()
        if (email.isEmpty()) return
        val p = Driver.cached(ctx)
        val data = HashMap<String, Any?>()
        data["email"] = email
        data["nome"] = p?.nome.orEmpty()
        data["placa"] = p?.placa.orEmpty()
        data["veiculo"] = p?.veiculo.orEmpty()
        data["pendentes"] = Storage.pendingCount(ctx)
        data["bateria"] = battery(ctx)
        data["app"] = APP_VERSAO
        if (sinal) data["ultimoSinal"] = FieldValue.serverTimestamp()
        data.putAll(extra)
        try {
            FirebaseFirestore.getInstance().collection("status").document(email)
                .set(data, SetOptions.merge())
        } catch (_: Throwable) { }
    }

    private fun battery(ctx: Context): Int {
        val i: Intent? = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = i?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        return if (level >= 0 && scale > 0) level * 100 / scale else -1
    }
}
