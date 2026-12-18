package br.com.streamhub

import android.app.Activity
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.net.Uri
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.speech.RecognizerIntent
import android.view.View
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONObject

/**
 * Interface de celular (estilo Netflix). A tela roda em assets/mobile/index.html dentro de um WebView
 * que fala direto com o servidor IPTV a partir do aparelho (sem CORS e sem bloqueio de http).
 * O Kotlin cuida do que o HTML não alcança: orientação/tela cheia, brilho, downloads, compartilhar e botão Voltar.
 */
private const val DL_UA = "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36 VLC/3.0.20"

class MobileActivity : Activity() {
    private val REQ_VOICE = 4711
    private lateinit var web: WebView

    private fun js(code: String) { web.post { web.evaluateJavascript(code, null) } }

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK
        web = WebView(this)
        web.setBackgroundColor(Color.BLACK)
        setContentView(web)
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = true
            allowFileAccessFromFileURLs = true
            allowUniversalAccessFromFileURLs = true
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            mediaPlaybackRequiresUserGesture = false
            setSupportZoom(false)
        }
        web.addJavascriptInterface(Bridge(), "Android")
        web.webChromeClient = WebChromeClient()
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (request.url.scheme == "file") return false
                try { startActivity(Intent(Intent.ACTION_VIEW, request.url)) } catch (_: Exception) {}
                return true
            }
        }
        web.loadUrl("file:///android_asset/mobile/index.html")
        // Android 13+: pede permissão para mostrar o progresso dos downloads na barra de notificações
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
            try { requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 4712) } catch (_: Exception) {}
        }
    }

    private inner class Bridge {
        /** Endereço do clientes.json e contato: uma única fonte (Net.kt / License.kt). */
        @JavascriptInterface
        fun cfg(): String = JSONObject().put("gist", GIST_CLIENTES_URL).put("contato", LIC_CONTATO)
            .put("fbKey", if (Cloud.configured) Cloud.FIREBASE_API_KEY else "")
            .put("fbProj", if (Cloud.configured) Cloud.FIREBASE_PROJECT_ID else "").toString()

        /** Player: liga/desliga paisagem + tela cheia imersiva + tela sempre ligada. */
        @Suppress("DEPRECATION")
        @JavascriptInterface
        fun fs(on: Boolean) {
            runOnUiThread {
                requestedOrientation = if (on) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                val d = window.decorView
                if (on) {
                    d.systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                        View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                        View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                        View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else {
                    d.systemUiVisibility = View.SYSTEM_UI_FLAG_VISIBLE
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }
        }

        /** Controle de brilho do player (0..1). Valor negativo devolve o brilho do sistema. */
        @JavascriptInterface
        fun brightness(f: Float) {
            runOnUiThread {
                val lp = window.attributes
                lp.screenBrightness = if (f < 0f) WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE else f.coerceIn(0.02f, 1f)
                window.attributes = lp
            }
        }

        @JavascriptInterface
        fun getBrightness(): Float {
            val b = window.attributes.screenBrightness
            if (b >= 0f) return b
            return try {
                Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS) / 255f
            } catch (_: Exception) { 0.5f }
        }

        /** Microfone da Busca: abre o reconhecimento de voz do Android e devolve o texto para o HTML. */
        @JavascriptInterface
        fun voice() {
            runOnUiThread {
                try {
                    val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "pt-BR")
                        .putExtra(RecognizerIntent.EXTRA_PROMPT, "Diga o que você quer assistir")
                    startActivityForResult(i, REQ_VOICE)
                } catch (_: Exception) {
                    js("window.dnVoiceErr&&dnVoiceErr()")
                }
            }
        }

        /** "Fechar o app" da tela de bloqueio. */
        @JavascriptInterface
        fun exit() { runOnUiThread { finish() } }

        @JavascriptInterface
        fun open(url: String) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: Exception) {}
        }

        @JavascriptInterface
        fun share(text: String) {
            try {
                val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
                startActivity(Intent.createChooser(i, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: Exception) {}
        }

        /** Abre um vídeo baixado em outro player (útil para .mkv/.avi que o WebView não toca). */
        @JavascriptInterface
        fun openVideo(path: String) {
            try {
                val f = java.io.File(Uri.parse(path).path ?: return)
                val u = androidx.core.content.FileProvider.getUriForFile(this@MobileActivity, "$packageName.fileprovider", f)
                startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(u, "video/*")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: Exception) {}
        }

        /**
         * Baixa um arquivo (filme/episódio) para a pasta do app. Devolve o id do download ("" se falhar).
         * Usa o downloader rápido (várias conexões em paralelo, ver FastDl); se ele já falhou para este link,
         * cai no DownloadManager do Android como antes.
         */
        @JavascriptInterface
        fun download(url: String, name: String): String {
            if (!FastDl.hasFailed(url)) {
                try {
                    val id = FastDl.start(this@MobileActivity, url, name)
                    try {
                        androidx.core.content.ContextCompat.startForegroundService(
                            this@MobileActivity, Intent(this@MobileActivity, DlService::class.java))
                    } catch (_: Exception) {}
                    return id
                } catch (_: Exception) {}
            }
            return try {
                val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
                val req = DownloadManager.Request(Uri.parse(url))
                    .setTitle(name)
                    // muitos servidores IPTV recusam o "Android DownloadManager": apresenta-se como player comum
                    .addRequestHeader("User-Agent", DL_UA)
                    .setAllowedOverMetered(true)
                    .setAllowedOverRoaming(true)
                    .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    .setDestinationInExternalFilesDir(this@MobileActivity, Environment.DIRECTORY_MOVIES, name)
                dm.enqueue(req).toString()
            } catch (_: Exception) { "" }
        }

        /** {"status":1|2|8|16,"done":bytes,"total":bytes,"path":"file://..."} (8 = concluído, 16 = falhou). */
        @JavascriptInterface
        fun dlInfo(id: String): String {
            if (id.startsWith("f")) return FastDl.info(this@MobileActivity, id)
            val o = JSONObject()
            try {
                val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
                dm.query(DownloadManager.Query().setFilterById(id.toLong())).use { c ->
                    if (c.moveToFirst()) {
                        o.put("status", c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)))
                        o.put("done", c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)))
                        o.put("total", c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)))
                        o.put("path", c.getString(c.getColumnIndexOrThrow(DownloadManager.COLUMN_LOCAL_URI)) ?: "")
                        o.put("reason", c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON)))
                    }
                }
            } catch (_: Exception) {}
            return o.toString()
        }

        @JavascriptInterface
        fun dlRemove(id: String) {
            if (id.startsWith("f")) { FastDl.remove(this@MobileActivity, id); return }
            try {
                (getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).remove(id.toLong())
            } catch (_: Exception) {}
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // O HTML decide (fecha player/folha/detalhe...). Se não tinha o que fechar, sai do app.
        web.evaluateJavascript("window.dnBack?window.dnBack():false") { if (it != "true") finish() }
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_VOICE && resultCode == RESULT_OK) {
            val t = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull() ?: return
            js("window.dnVoice&&dnVoice(" + JSONObject.quote(t) + ")")
        }
    }

    override fun onPause() {
        js("window.dnFlush&&dnFlush()")   // manda o que está pendente para a conta antes de pausar
        super.onPause(); web.onPause()
    }
    override fun onResume() {
        super.onResume(); web.onResume()
        js("window.dnResume&&dnResume()")
    }
    override fun onDestroy() { web.destroy(); super.onDestroy() }
}
