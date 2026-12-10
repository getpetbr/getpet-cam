package br.com.getpet.cam

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import androidx.camera.core.CameraEffect
import androidx.camera.effects.Frame
import androidx.camera.effects.OverlayEffect
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/**
 * Marca d'água GRAVADA nos pixels do vídeo, no canto inferior esquerdo:
 *
 *   [logo GetPet]  10/12/2026  13:35:22
 *                  Motorista: Carlos Silva
 *                  Veículo: Fiat Mobi branco · ABC1D23
 *
 * A hora usa o relógio corrigido pela internet (ClockFix).
 */
class Watermark(context: Context, motorista: String, veiculo: String) {

    private val thread = HandlerThread("getpet-watermark").apply { start() }
    private val handler = Handler(thread.looper)

    private val logo: Bitmap = BitmapFactory.decodeResource(context.resources, R.drawable.getpet_logo)
    private val logoSrc = Rect(0, 0, logo.width, logo.height)
    private val dateFmt = SimpleDateFormat("dd/MM/yyyy  HH:mm:ss", Locale("pt", "BR"))
    private val nameLine = "Motorista: ${motorista.ifBlank { "—" }}"
    private val carLine = "Veículo: ${veiculo.ifBlank { "—" }}"

    private val pBox = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#00234B"); alpha = 160 }
    private val pLogo = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val pTime = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FCF8ED")
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    }
    private val pName = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FCF8ED")
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
    }

    val effect: OverlayEffect = OverlayEffect(
        CameraEffect.VIDEO_CAPTURE,
        0,
        handler,
    ) { t -> Log.e("GetPetCam", "Erro na marca d'água", t) }

    init {
        effect.setOnDrawListener { frame ->
            draw(frame)
            true
        }
    }

    private fun draw(frame: Frame) {
        val c = frame.overlayCanvas
        c.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)

        val crop = frame.cropRect
        val w = crop.width().toFloat()
        val h = crop.height().toFloat()

        c.save()
        c.translate(crop.left.toFloat(), crop.top.toFloat())
        // Desenha "em pé" (como a pessoa assiste) e converte para o buffer da câmera.
        // Vale para câmera frontal e traseira, inclusive quando o Driver inverte no meio.
        val (uw, uh) = when (frame.rotationDegrees) {
            90 -> { c.translate(0f, h); c.rotate(-90f); h to w }
            180 -> { c.translate(w, h); c.rotate(180f); w to h }
            270 -> { c.translate(w, 0f); c.rotate(90f); h to w }
            else -> w to h
        }
        if (frame.isMirroring) { c.translate(uw, 0f); c.scale(-1f, 1f) }

        drawUpright(c, uw, uh)
        c.restore()
    }

    private fun drawUpright(c: Canvas, w: Float, h: Float) {
        val base = min(w, h)
        val pad = base * 0.035f
        val inner = base * 0.022f

        pTime.textSize = base * 0.046f
        pName.textSize = base * 0.036f

        val logoH = pTime.textSize * 1.25f + pName.textSize * 2.6f
        val logoW = logoH * logo.width / logo.height
        val gap = base * 0.03f

        val time = dateFmt.format(Date(ClockFix.now()))
        val maxText = w - pad * 2 - inner * 2 - logoW - gap
        val name = ellipsize(nameLine, pName, maxText)
        val car = ellipsize(carLine, pName, maxText)
        val textW = max(pTime.measureText(time), max(pName.measureText(name), pName.measureText(car)))

        val boxH = logoH + inner * 2
        val boxW = inner + logoW + gap + textW + inner
        val top = h - pad - boxH
        c.drawRoundRect(RectF(pad, top, pad + boxW, h - pad), inner * 1.4f, inner * 1.4f, pBox)

        val lx = pad + inner
        val ly = top + inner
        c.drawBitmap(logo, logoSrc, RectF(lx, ly, lx + logoW, ly + logoH), pLogo)

        val tx = lx + logoW + gap
        c.drawText(time, tx, ly + pTime.textSize * 1.0f, pTime)
        c.drawText(name, tx, ly + pTime.textSize * 1.25f + pName.textSize * 1.1f, pName)
        c.drawText(car, tx, ly + pTime.textSize * 1.25f + pName.textSize * 2.3f, pName)
    }

    private fun ellipsize(s: String, p: Paint, maxW: Float): String {
        if (p.measureText(s) <= maxW) return s
        var end = s.length
        while (end > 0 && p.measureText(s, 0, end) + p.measureText("…") > maxW) end--
        return s.substring(0, end) + "…"
    }

    fun release() {
        try { effect.close() } catch (_: Throwable) {}
        thread.quitSafely()
    }
}
