package br.com.streamhub

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Auto-atualização: lê o version.json do GitHub, compara com o versionCode instalado,
 * avisa o usuário, baixa o APK da Release e abre o instalador.
 */
object AutoUpdater {
    private const val UA = "DnetTV-Updater"
    private const val APK_MIME = "application/vnd.android.package-archive"

    private class Info(val code: Int, val name: String, val apkUrl: String, val notes: String)

    private var showing = false
    private var downloading = false
    private var pendingInfo: Info? = null

    // ---------- verificação (silenciosa em caso de erro) ----------

    private var lastCheck = 0L

    /** Chame no onResume: confere de novo se já passaram 10 minutos desde a última checagem. */
    fun reverificar(activity: Activity, versionJsonUrl: String) {
        if (android.os.SystemClock.elapsedRealtime() - lastCheck < 10 * 60 * 1000L) return
        verificar(activity, versionJsonUrl)
    }

    fun verificar(activity: Activity, versionJsonUrl: String) {
        if (versionJsonUrl.isBlank() || versionJsonUrl.contains("SEU_USUARIO") || versionJsonUrl.contains("SEU_REPO")) return
        lastCheck = android.os.SystemClock.elapsedRealtime()
        Thread {
            try {
                val info = fetch(versionJsonUrl) ?: return@Thread
                if (info.code.toLong() > localCode(activity)) {
                    activity.runOnUiThread { if (!gone(activity)) mostrarAviso(activity, info) }
                }
            } catch (e: Exception) {
                // sem rede / JSON inválido: ignora, o app abre normalmente
            }
        }.start()
    }

    /** Botão "Verificar atualizações" (Editar perfil): sempre responde, mesmo quando não há nada novo. */
    fun verificarManual(activity: Activity, versionJsonUrl: String) {
        if (versionJsonUrl.isBlank() || versionJsonUrl.contains("SEU_USUARIO") || versionJsonUrl.contains("SEU_REPO")) {
            aviso(activity, "Atualização automática", "O endereço do GitHub ainda não foi configurado no app.")
            return
        }
        Toast.makeText(activity, "Verificando atualizações…", Toast.LENGTH_SHORT).show()
        Thread {
            var info: Info? = null
            var fail = false
            try { info = fetch(versionJsonUrl) } catch (e: Exception) { fail = true }
            val local = try { localCode(activity) } catch (e: Exception) { 0L }
            @Suppress("DEPRECATION")
            val vname = try { activity.packageManager.getPackageInfo(activity.packageName, 0).versionName ?: "" } catch (e: Exception) { "" }
            activity.runOnUiThread {
                if (gone(activity)) return@runOnUiThread
                val i = info
                if (i == null) aviso(activity, "Verificar atualizações", if (fail) "Sem conexão com o servidor de atualizações. Confira a internet e tente de novo." else "Não foi possível ler as informações da atualização.")
                else if (i.code.toLong() > local) mostrarAviso(activity, i)
                else aviso(activity, "Tudo em dia", "Você já está com a versão mais recente do Dnet TV ($vname).")
            }
        }.start()
    }

    private fun aviso(a: Activity, titulo: String, texto: String) {
        if (gone(a)) return
        builder(a).setTitle(titulo).setMessage(texto).setPositiveButton("OK", null).show()
    }

    /** Chame no onResume: se o usuário acabou de liberar "instalar apps desconhecidos", continua a atualização. */
    fun retomar(activity: Activity) {
        val info = pendingInfo ?: return
        if (Build.VERSION.SDK_INT < 26 || activity.packageManager.canRequestPackageInstalls()) {
            pendingInfo = null
            baixar(activity, info)
        }
    }

    private fun fetch(url: String): Info? {
        val sep = if (url.contains("?")) "&" else "?"
        val con = URL(url + sep + "t=" + System.currentTimeMillis()).openConnection() as HttpURLConnection
        try {
            con.connectTimeout = 8000
            con.readTimeout = 8000
            con.useCaches = false
            con.setRequestProperty("Cache-Control", "no-cache")
            con.setRequestProperty("Pragma", "no-cache")
            con.setRequestProperty("User-Agent", UA)
            if (con.responseCode != 200) return null
            val txt = con.inputStream.bufferedReader().use { it.readText() }
            val o = JSONObject(txt)
            val apk = o.optString("apk_url").trim()
            if (!apk.startsWith("http")) return null
            return Info(o.optInt("versionCode", 0), o.optString("versionName").trim(), apk, o.optString("notes").trim())
        } finally {
            con.disconnect()
        }
    }

    @Suppress("DEPRECATION")
    private fun localCode(a: Activity): Long {
        val pi = a.packageManager.getPackageInfo(a.packageName, 0)
        return if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else pi.versionCode.toLong()
    }

    private fun gone(a: Activity) = a.isFinishing || a.isDestroyed

    private fun builder(a: Activity) = AlertDialog.Builder(a, android.R.style.Theme_Material_Dialog_Alert)

    // ---------- aviso ----------

    private fun mostrarAviso(a: Activity, info: Info) {
        if (showing || downloading) return
        showing = true
        val notes = if (info.notes.isEmpty()) "Melhorias e correções." else info.notes
        val ver = if (info.name.isEmpty()) "(código ${info.code})" else "${info.name} (código ${info.code})"
        builder(a)
            .setTitle("Nova versão disponível")
            .setMessage("Versão $ver já pode ser instalada.\n\nNovidades:\n$notes")
            .setCancelable(true)
            .setPositiveButton("Atualizar") { _, _ -> iniciar(a, info) }
            .setNegativeButton("Depois", null)
            .setOnDismissListener { showing = false }
            .show()
    }

    // ---------- permissão + download ----------

    private fun iniciar(a: Activity, info: Info) {
        if (Build.VERSION.SDK_INT >= 26 && !a.packageManager.canRequestPackageInstalls()) {
            pendingInfo = info
            try {
                a.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + a.packageName)))
                Toast.makeText(a, "Permita instalar apps do Dnet TV e volte: a atualização continua sozinha.", Toast.LENGTH_LONG).show()
            } catch (e: Exception) {
                pendingInfo = null
                erro(a, info, "Libere \"Instalar apps desconhecidos\" para o Dnet TV nas configurações do aparelho e tente de novo.")
            }
            return
        }
        baixar(a, info)
    }

    private fun baixar(a: Activity, info: Info) {
        if (downloading) return
        downloading = true
        val dp = a.resources.displayMetrics.density
        val box = LinearLayout(a)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding((24 * dp).toInt(), (16 * dp).toInt(), (24 * dp).toInt(), (8 * dp).toInt())
        val txt = TextView(a)
        txt.text = "Baixando a atualização…"
        txt.textSize = 15f
        txt.gravity = Gravity.START
        box.addView(txt)
        val bar = ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal)
        bar.max = 100
        bar.isIndeterminate = true
        box.addView(bar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = (12 * dp).toInt()
        })
        val cancelled = AtomicBoolean(false)
        val d = builder(a)
            .setTitle("Atualizando o Dnet TV" + (if (info.name.isEmpty()) "" else " para " + info.name))
            .setView(box)
            .setCancelable(false)
            .setNegativeButton("Cancelar") { _, _ -> cancelled.set(true) }
            .create()
        d.show()

        Thread {
            var failure: String? = null
            var apk: File? = null
            try {
                apk = download(a, info.apkUrl, cancelled) { done, total ->
                    a.runOnUiThread {
                        if (total > 0) {
                            val p = (done * 100 / total).toInt().coerceIn(0, 100)
                            bar.isIndeterminate = false
                            bar.progress = p
                            txt.text = "Baixando… $p%  (" + mb(done) + " de " + mb(total) + ")"
                        } else {
                            txt.text = "Baixando… " + mb(done)
                        }
                    }
                }
            } catch (e: Exception) {
                failure = e.message ?: "falha de conexão"
            }
            downloading = false
            a.runOnUiThread {
                try { d.dismiss() } catch (e: Exception) { }
                if (gone(a) || cancelled.get()) return@runOnUiThread
                if (failure != null || apk == null) erro(a, info, "Não foi possível baixar a atualização ($failure). Confira a internet e tente de novo.")
                else instalar(a, info, apk)
            }
        }.start()
    }

    private fun mb(b: Long): String = String.format(java.util.Locale.US, "%.1f MB", b / 1048576.0)

    private fun download(a: Activity, url: String, cancelled: AtomicBoolean, progress: (Long, Long) -> Unit): File? {
        val dir = File(a.cacheDir, "updates")
        dir.mkdirs()
        val out = File(dir, "update.apk")
        val part = File(dir, "update.apk.part")
        out.delete()
        part.delete()
        val con = URL(url).openConnection() as HttpURLConnection
        try {
            con.connectTimeout = 15000
            con.readTimeout = 30000
            con.instanceFollowRedirects = true
            con.useCaches = false
            con.setRequestProperty("User-Agent", UA)
            con.setRequestProperty("Cache-Control", "no-cache")
            if (con.responseCode !in 200..299) throw Exception("servidor respondeu " + con.responseCode)
            val total = con.contentLengthLong
            var done = 0L
            var last = 0L
            con.inputStream.use { inp ->
                FileOutputStream(part).use { fo ->
                    val buf = ByteArray(32 * 1024)
                    while (true) {
                        if (cancelled.get()) { part.delete(); return null }
                        val n = inp.read(buf)
                        if (n < 0) break
                        fo.write(buf, 0, n)
                        done += n
                        val now = System.currentTimeMillis()
                        if (now - last > 250) { last = now; progress(done, total) }
                    }
                }
            }
            progress(done, total)
            if (total > 0 && done != total) { part.delete(); throw Exception("download incompleto") }
            // um APK é um zip: começa com "PK" (evita instalar uma página de erro)
            val head = ByteArray(2)
            val ok = part.inputStream().use { it.read(head) == 2 } && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte()
            if (!ok || part.length() < 100_000) { part.delete(); throw Exception("arquivo inválido") }
            if (!part.renameTo(out)) { part.delete(); throw Exception("não foi possível salvar o arquivo") }
            return out
        } finally {
            con.disconnect()
        }
    }

    // ---------- instalação ----------

    private fun instalar(a: Activity, info: Info, f: File) {
        try {
            val uri = FileProvider.getUriForFile(a, a.packageName + ".fileprovider", f)
            val i = Intent(Intent.ACTION_VIEW)
            i.setDataAndType(uri, APK_MIME)
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            a.startActivity(i)
        } catch (e: Exception) {
            erro(a, info, "O download terminou, mas não foi possível abrir o instalador (" + (e.message ?: "erro") + ").")
        }
    }

    private fun erro(a: Activity, info: Info, msg: String) {
        if (gone(a)) return
        builder(a)
            .setTitle("Atualização não concluída")
            .setMessage(msg)
            .setPositiveButton("Tentar de novo") { _, _ -> iniciar(a, info) }
            .setNegativeButton("Fechar", null)
            .show()
    }
}
