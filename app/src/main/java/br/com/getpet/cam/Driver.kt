package br.com.getpet.cam

import android.content.Context
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore

/**
 * Cadastro do motorista feito pela CENTRAL no Firebase (Firestore):
 *
 *   coleção  motoristas
 *   documento  <e-mail do login, em minúsculas>   ex.: carlos.silva@getpet.com.br
 *     nome:    "Carlos Silva"
 *     placa:   "ABC1D23"
 *     veiculo: "Fiat Mobi branco"
 *     ativo:   true
 *
 * O app só lê. O motorista não consegue mudar nada. Fica guardado no celular
 * para funcionar mesmo sem internet, e é atualizado sempre que o app abre.
 */
data class Perfil(val nome: String, val placa: String, val veiculo: String, val ativo: Boolean) {
    val linhaVeiculo: String
        get() = listOf(veiculo, placa).filter { it.isNotBlank() }.joinToString(" · ")
}

object Driver {
    private const val PREFS = "perfil"

    fun email(): String = FirebaseAuth.getInstance().currentUser?.email.orEmpty().lowercase()

    /** Perfil salvo no celular (última leitura do cadastro). */
    fun cached(ctx: Context): Perfil? {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (p.getString("email", null) != email() || email().isEmpty()) return null
        val nome = p.getString("nome", "").orEmpty()
        if (nome.isBlank()) return null
        return Perfil(nome, p.getString("placa", "").orEmpty(), p.getString("veiculo", "").orEmpty(), p.getBoolean("ativo", true))
    }

    /** Busca o cadastro na nuvem. onDone(perfil, erro) — perfil null = não cadastrado. */
    fun refresh(ctx: Context, onDone: (Perfil?, String?) -> Unit) {
        val mail = email()
        if (mail.isEmpty()) { onDone(null, "Sem login"); return }
        FirebaseFirestore.getInstance().collection("motoristas").document(mail).get()
            .addOnSuccessListener { doc ->
                if (!doc.exists()) {
                    clear(ctx)
                    onDone(null, "Cadastro não encontrado para $mail. Peça à Central para cadastrar.")
                    return@addOnSuccessListener
                }
                val perfil = Perfil(
                    nome = doc.getString("nome").orEmpty().trim(),
                    placa = doc.getString("placa").orEmpty().trim().uppercase(),
                    veiculo = doc.getString("veiculo").orEmpty().trim(),
                    ativo = doc.getBoolean("ativo") ?: true,
                )
                ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putString("email", mail)
                    .putString("nome", perfil.nome)
                    .putString("placa", perfil.placa)
                    .putString("veiculo", perfil.veiculo)
                    .putBoolean("ativo", perfil.ativo)
                    .apply()
                onDone(perfil, null)
            }
            .addOnFailureListener { onDone(cached(ctx), "Sem internet: usando o último cadastro salvo.") }
    }

    fun clear(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
}
