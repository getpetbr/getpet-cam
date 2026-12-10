package br.com.getpet.cam

import android.content.Intent
import android.os.Bundle
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthInvalidUserException

/**
 * Login do motorista (e-mail e senha criados pela Central no Firebase).
 * O nome que aparece no vídeo sai do próprio login (ver Driver.kt).
 */
class LoginActivity : AppCompatActivity() {

    private val auth by lazy { FirebaseAuth.getInstance() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_login)

        val inEmail = findViewById<EditText>(R.id.inEmail)
        val inSenha = findViewById<EditText>(R.id.inSenha)
        val msg = findViewById<TextView>(R.id.loginMsg)
        val btn = findViewById<MaterialButton>(R.id.btnEntrar)

        btn.setOnClickListener {
            val email = inEmail.text.toString().trim()
            val senha = inSenha.text.toString()
            if (email.isEmpty() || senha.isEmpty()) { msg.text = "Preencha e-mail e senha."; return@setOnClickListener }
            btn.isEnabled = false
            msg.text = "Entrando…"
            auth.signInWithEmailAndPassword(email, senha)
                .addOnSuccessListener { afterLogin() }
                .addOnFailureListener { e ->
                    btn.isEnabled = true
                    msg.text = when (e) {
                        is FirebaseAuthInvalidUserException,
                        is FirebaseAuthInvalidCredentialsException -> "E-mail ou senha incorretos."
                        else -> "Sem conexão. Verifique a internet e tente de novo."
                    }
                }
        }
    }

    private fun afterLogin() = goMain()

    private fun goMain() {
        startActivity(Intent(this, MainActivity::class.java))
        finish()
    }
}
