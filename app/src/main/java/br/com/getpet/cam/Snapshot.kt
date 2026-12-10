package br.com.getpet.cam

import android.graphics.Bitmap
import android.graphics.Matrix
import android.util.Log
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import com.google.firebase.storage.FirebaseStorage
import com.google.firebase.storage.StorageMetadata
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executor
import kotlin.math.max

/**
 * Foto leve da câmera (≈ 30–50 KB) enviada a cada 30 s durante a gravação
 * para live/<email>.jpg. É o que o painel mostra no mosaico "ao vivo".
 * Não interfere no vídeo; se o celular não aguentar a foto, o vídeo continua normal.
 */
object Snapshot {
    private const val MAX_LADO = 640

    fun take(capture: ImageCapture, executor: Executor, email: String) {
        if (email.isEmpty()) return
        capture.takePicture(executor, object : ImageCapture.OnImageCapturedCallback() {
            override fun onCaptureSuccess(image: ImageProxy) {
                val bytes = try { toJpeg(image) } catch (t: Throwable) { null } finally { image.close() }
                if (bytes != null) upload(bytes, email)
            }
            override fun onError(e: ImageCaptureException) {
                Log.w("GetPetCam", "Foto ao vivo falhou: ${e.message}")
            }
        })
    }

    private fun toJpeg(image: ImageProxy): ByteArray {
        var bmp = image.toBitmap()
        val rot = image.imageInfo.rotationDegrees
        val scale = MAX_LADO.toFloat() / max(bmp.width, bmp.height)
        val m = Matrix()
        if (scale < 1f) m.postScale(scale, scale)
        if (rot != 0) m.postRotate(rot.toFloat())
        if (!m.isIdentity) bmp = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 60, out)
        return out.toByteArray()
    }

    private fun upload(bytes: ByteArray, email: String) {
        val meta = StorageMetadata.Builder()
            .setContentType("image/jpeg")
            .setCacheControl("no-cache, max-age=0")
            .build()
        FirebaseStorage.getInstance().reference.child("live/$email.jpg").putBytes(bytes, meta)
    }
}
