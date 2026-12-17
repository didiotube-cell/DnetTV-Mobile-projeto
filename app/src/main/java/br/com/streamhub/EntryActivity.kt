package br.com.streamhub

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/**
 * Porta de entrada única do app (sem tela). Na TV abre a MainActivity de sempre (D-pad);
 * no celular abre a MobileActivity (interface por toque). Nenhum código da TV foi alterado.
 */
class EntryActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dest = if (Device.isTv(this)) MainActivity::class.java else MobileActivity::class.java
        startActivity(Intent(this, dest))
        finish()
    }
}
