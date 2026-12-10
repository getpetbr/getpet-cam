package br.com.getpet.cam

import androidx.lifecycle.MutableLiveData

/** Estado compartilhado entre o serviço de gravação e a tela. */
data class RecState(
    val recording: Boolean = false,
    val startedAtMs: Long = 0L,
    val message: String = "Pronto para gravar",
    val usingBack: Boolean = true,
)

object RecorderState {
    val live = MutableLiveData(RecState())

    fun post(state: RecState) = live.postValue(state)
    val current: RecState get() = live.value ?: RecState()
}
