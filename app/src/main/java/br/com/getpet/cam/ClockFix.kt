package br.com.getpet.cam

import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.abs

/**
 * Hora exata: compara o relógio do celular com a hora de um servidor do Google.
 * Se o celular estiver errado em mais de 5 segundos (ou alguém mexeu na hora),
 * a marca d'água usa a hora corrigida. Sem internet, usa a hora do celular.
 */
object ClockFix {
    @Volatile private var offsetMs = 0L
    @Volatile var synced = false
        private set

    fun now(): Long = System.currentTimeMillis() + offsetMs

    fun syncAsync() {
        Thread {
            try {
                val t0 = System.currentTimeMillis()
                val conn = URL("https://www.google.com/generate_204").openConnection() as HttpURLConnection
                conn.requestMethod = "HEAD"
                conn.connectTimeout = 5000
                conn.readTimeout = 5000
                conn.connect()
                val server = conn.date
                val t1 = System.currentTimeMillis()
                conn.disconnect()
                if (server > 0) {
                    val diff = server + 500 - (t0 + t1) / 2   // cabeçalho tem precisão de 1 s
                    offsetMs = if (abs(diff) > 5000) diff else 0L
                    synced = true
                }
            } catch (_: Throwable) { /* sem internet: fica com a hora do celular */ }
        }.start()
    }
}
