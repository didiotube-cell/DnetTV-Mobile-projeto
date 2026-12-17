package br.com.streamhub

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.Window
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Tela "Conta": Entrar, Criar conta, Esqueci minha senha e Sair da conta (Firebase, veja Cloud.kt).
 * [track] registra o diálogo para o app fechá-lo se a licença cair; [onChanged] é chamado quando entrar/sincronizar
 * trouxe dados novos (a tela de trás deve recarregar).
 */
object AccountUi {
    fun show(act: Activity, track: (Dialog) -> Unit, onChanged: () -> Unit) {
        val d = Dialog(act)
        track(d)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val panel = LinearLayout(act)
        panel.orientation = LinearLayout.VERTICAL
        panel.setPadding(Ui.dp(act, 26f), Ui.dp(act, 22f), Ui.dp(act, 26f), Ui.dp(act, 20f))
        panel.background = ProfileUi.shape(act, 0xF2121826.toInt(), 24f, 0x33FFFFFF, 1f)
        val sc = ScrollView(act)
        sc.isVerticalScrollBarEnabled = false
        sc.addView(panel)
        val wrap = FrameLayout(act)
        wrap.setPadding(Ui.dp(act, 16f), Ui.dp(act, 12f), Ui.dp(act, 16f), Ui.dp(act, 12f))
        wrap.addView(sc, FrameLayout.LayoutParams(Ui.dp(act, 520f), Ui.WRAP))
        d.setContentView(wrap)
        d.window?.apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            setDimAmount(0.78f)
            setGravity(Gravity.CENTER)
        }

        var busy = false
        var status = ""
        var statusOk = false
        var emailText = ""

        fun lp(top: Int = 12) = LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = Ui.dp(act, top.toFloat()) }

        lateinit var render: () -> Unit

        fun doWork(msg: String, work: (done: (String?, String?) -> Unit) -> Unit) {
            if (busy) return
            busy = true
            status = msg
            statusOk = true
            render()
            work { err, ok ->
                busy = false
                if (err != null) { status = err; statusOk = false } else { status = ok ?: ""; statusOk = true }
                render()
            }
        }

        render = {
            panel.removeAllViews()
            var first: View? = null
            val head = LinearLayout(act)
            head.orientation = LinearLayout.VERTICAL
            head.addView(Ui.text(act, "CONTA NA NUVEM", 21f, true, Color.WHITE).apply { letterSpacing = 0.03f })
            head.addView(Ui.text(act, "Perfis, lista, Minha lista e Continuar assistindo em qualquer aparelho", 13f, false, 0xFF98A0B3.toInt()))
            panel.addView(head)

            if (!Cloud.configured) {
                panel.addView(Ui.text(act, "A conta ainda não foi ativada neste app. Quem gerencia o app precisa colar a chave de API e o ID do projeto do Firebase no arquivo Cloud.kt.",
                    14f, false, 0xFFFFD54F.toInt()), lp(16))
                val b = ProfileUi.bigBtn(act, R.drawable.pf_cancel, "Fechar", false) { d.dismiss() }
                panel.addView(b, LinearLayout.LayoutParams(Ui.MATCH, Ui.dp(act, 50f)).apply { topMargin = Ui.dp(act, 18f) })
                first = b
            } else if (Cloud.loggedIn(act)) {
                panel.addView(Ui.text(act, "Conectado como", 12f, true, 0xFF8A93A8.toInt()), lp(18))
                panel.addView(Ui.text(act, Cloud.email(act), 18f, true, Color.WHITE))
                val ls = Cloud.lastSync(act)
                panel.addView(Ui.text(act, if (ls > 0) "Última sincronização: " + SimpleDateFormat("dd/MM HH:mm", Locale("pt", "BR")).format(Date(ls)) else "Ainda não sincronizado",
                    12f, false, 0xFF98A0B3.toInt()))
                if (status.isNotEmpty()) panel.addView(Ui.text(act, status, 14f, true, if (statusOk) 0xFF4ADE80.toInt() else 0xFFFF6B6B.toInt()), lp(12))
                val sync = ProfileUi.bigBtn(act, R.drawable.pf_shuffle, "Sincronizar agora", true) {
                    doWork("Sincronizando…") { fin ->
                        Cloud.syncAsyncResult(act) { r ->
                            if (r.changed) onChanged()
                            if (r.error != null) fin(r.error, null)
                            else fin(null, if (r.profiles > 0) "Tudo sincronizado (" + r.profiles + (if (r.profiles == 1) " perfil)." else " perfis).") else "Sincronizado, mas esta conta ainda não tem perfis salvos.")
                        }
                    }
                }
                panel.addView(sync, LinearLayout.LayoutParams(Ui.MATCH, Ui.dp(act, 50f)).apply { topMargin = Ui.dp(act, 18f) })
                first = sync
                panel.addView(ProfileUi.bigBtn(act, R.drawable.pf_cancel, "Sair da conta", false) {
                    Cloud.signOut(act)
                    status = "Você saiu da conta. Os dados continuam salvos neste aparelho."
                    statusOk = true
                    render()
                }, LinearLayout.LayoutParams(Ui.MATCH, Ui.dp(act, 50f)).apply { topMargin = Ui.dp(act, 10f) })
                panel.addView(ProfileUi.bigBtn(act, R.drawable.pf_link, "Fechar", false) { d.dismiss() },
                    LinearLayout.LayoutParams(Ui.MATCH, Ui.dp(act, 50f)).apply { topMargin = Ui.dp(act, 10f) })
            } else {
                val fe = ProfileUi.field(act, "E-mail", R.drawable.pf_person, "seuemail@exemplo.com")
                fe.edit.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                fe.edit.setText(emailText)
                val fp = ProfileUi.field(act, "Senha", R.drawable.pf_key, "Mínimo de 6 caracteres", true)
                fp.edit.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                panel.addView(fe.group, lp(18))
                panel.addView(fp.group, lp(12))
                first = fe.edit
                val st = Ui.text(act, status, 14f, true, if (statusOk) 0xFF4ADE80.toInt() else 0xFFFF6B6B.toInt())
                st.visibility = if (status.isEmpty()) View.GONE else View.VISIBLE
                panel.addView(st, lp(12))

                fun creds(needPass: Boolean): Pair<String, String>? {
                    val em = fe.edit.text.toString().trim()
                    val pw = fp.edit.text.toString()
                    emailText = em
                    if (!em.contains("@") || !em.contains(".")) { status = "Digite um e-mail válido."; statusOk = false; render(); return null }
                    if (needPass && pw.length < 6) { status = "A senha precisa ter pelo menos 6 caracteres."; statusOk = false; render(); return null }
                    return Pair(em, pw)
                }

                fun afterAuth(fin: (String?, String?) -> Unit, err: String?) {
                    if (err != null) { fin(err, null); return }
                    Cloud.syncAsyncResult(act) { r ->
                        if (r.changed) onChanged()
                        if (r.error != null) {
                            // entrou, mas a sincronização falhou: mostra o motivo (não finge que deu certo)
                            fin("Entrou na conta, mas não consegui sincronizar: " + r.error, null)
                        } else {
                            fin(null, "")
                            d.dismiss()
                            val n = r.profiles
                            val msg = if (n > 0) "Conta conectada: " + Cloud.email(act) + " — " + n + (if (n == 1) " perfil sincronizado" else " perfis sincronizados")
                                else "Conta conectada: " + Cloud.email(act) + ". Ainda não há dados salvos nesta conta."
                            android.widget.Toast.makeText(act, msg, android.widget.Toast.LENGTH_LONG).show()
                        }
                    }
                }

                panel.addView(ProfileUi.bigBtn(act, R.drawable.pf_link, "Entrar", true) {
                    val c = creds(true) ?: return@bigBtn
                    doWork("Entrando…") { fin -> Cloud.signIn(act, c.first, c.second) { err -> afterAuth(fin, err) } }
                }, LinearLayout.LayoutParams(Ui.MATCH, Ui.dp(act, 50f)).apply { topMargin = Ui.dp(act, 8f) })
                panel.addView(ProfileUi.bigBtn(act, R.drawable.pf_person_add, "Criar conta", false) {
                    val c = creds(true) ?: return@bigBtn
                    doWork("Criando conta…") { fin -> Cloud.signUp(act, c.first, c.second) { err -> afterAuth(fin, err) } }
                }, LinearLayout.LayoutParams(Ui.MATCH, Ui.dp(act, 50f)).apply { topMargin = Ui.dp(act, 10f) })
                val row = LinearLayout(act)
                row.orientation = LinearLayout.HORIZONTAL
                row.addView(ProfileUi.pill(act, R.drawable.pf_key, "Esqueci minha senha") {
                    val c = creds(false) ?: return@pill
                    doWork("Enviando e-mail…") { fin ->
                        Cloud.resetPassword(act, c.first) { err -> fin(err, "Enviamos um e-mail para você redefinir a senha. Confira também o spam.") }
                    }
                }, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { rightMargin = Ui.dp(act, 10f) })
                row.addView(ProfileUi.pill(act, R.drawable.pf_cancel, "Fechar") { d.dismiss() })
                panel.addView(row, lp(14))
            }
            val f = first
            f?.post { if (d.isShowing) f.requestFocus() }
        }
        render()
        d.show()
    }
}
