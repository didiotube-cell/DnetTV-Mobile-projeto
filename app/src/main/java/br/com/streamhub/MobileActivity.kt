package br.com.streamhub

import android.app.Activity
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.view.View
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.mediarouter.app.MediaRouteChooserDialog
import androidx.mediarouter.app.MediaRouteControllerDialog
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaLoadRequestData
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.SessionManagerListener
import com.google.android.gms.common.images.WebImage
import org.json.JSONObject

/**
 * Interface de celular (estilo Netflix). A tela roda em assets/mobile/index.html dentro de um WebView
 * que fala direto com o servidor IPTV a partir do aparelho (sem CORS e sem bloqueio de http).
 * O Kotlin cuida do que o HTML não alcança: orientação/tela cheia, brilho, downloads, compartilhar e botão Voltar.
 */
private const val DL_UA = "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36 VLC/3.0.20"

class MobileActivity : Activity() {
    private lateinit var web: WebView

    // ---------- Google Cast ----------
    private var castCtx: CastContext? = null
    private var pendingCast: JSONObject? = null

    @Suppress("DEPRECATION")
    private fun cc(): CastContext? {
        if (castCtx == null) castCtx = try { CastContext.getSharedInstance(this) } catch (_: Throwable) { null }
        return castCtx
    }

    private fun js(code: String) { web.post { web.evaluateJavascript(code, null) } }

    private fun castName(s: CastSession?): String = s?.castDevice?.friendlyName ?: ""

    private val castListener = object : SessionManagerListener<CastSession> {
        override fun onSessionStarting(s: CastSession) {}
        override fun onSessionStarted(s: CastSession, id: String) { castReady(s) }
        override fun onSessionStartFailed(s: CastSession, e: Int) { pendingCast = null; js("window.dnCast&&dnCast(-1,'')") }
        override fun onSessionEnding(s: CastSession) {}
        override fun onSessionEnded(s: CastSession, e: Int) { pendingCast = null; js("window.dnCast&&dnCast(0,'')") }
        override fun onSessionResuming(s: CastSession, id: String) {}
        override fun onSessionResumed(s: CastSession, wasSuspended: Boolean) { castReady(s) }
        override fun onSessionResumeFailed(s: CastSession, e: Int) {}
        override fun onSessionSuspended(s: CastSession, reason: Int) {}
    }

    /** Conectou: se havia um vídeo esperando, manda para a TV; senão só avisa que conectou. */
    private fun castReady(s: CastSession) {
        if (pendingCast != null) castLoad(s)
        else js("window.dnCast&&dnCast(1," + JSONObject.quote(castName(s)) + ")")
    }

    private fun castMime(url: String, live: Boolean): String {
        val u = url.substringBefore('?').lowercase()
        return when {
            u.endsWith(".m3u8") -> "application/x-mpegURL"
            u.endsWith(".mpd") -> "application/dash+xml"
            u.endsWith(".mkv") -> "video/x-matroska"
            u.endsWith(".webm") -> "video/webm"
            u.endsWith(".ts") -> "video/mp2t"
            live -> "application/x-mpegURL"
            else -> "video/mp4"
        }
    }

    private fun castLoad(s: CastSession) {
        val p = pendingCast ?: return
        pendingCast = null
        val rmc = s.remoteMediaClient
        if (rmc == null) { js("window.dnCast&&dnCast(3,'')"); return }
        val url = p.optString("url")
        val live = p.optBoolean("live")
        val md = MediaMetadata(if (live) MediaMetadata.MEDIA_TYPE_GENERIC else MediaMetadata.MEDIA_TYPE_MOVIE)
        md.putString(MediaMetadata.KEY_TITLE, p.optString("title"))
        val img = p.optString("img")
        if (img.startsWith("http")) md.addImage(WebImage(Uri.parse(img)))
        val info = MediaInfo.Builder(url)
            .setStreamType(if (live) MediaInfo.STREAM_TYPE_LIVE else MediaInfo.STREAM_TYPE_BUFFERED)
            .setContentType(castMime(url, live))
            .setMetadata(md)
            .build()
        val req = MediaLoadRequestData.Builder()
            .setMediaInfo(info)
            .setAutoplay(true)
            .setCurrentTime((p.optDouble("pos", 0.0) * 1000).toLong())
            .build()
        rmc.load(req).setResultCallback { r ->
            if (r.status.isSuccess) js("window.dnCast&&dnCast(2," + JSONObject.quote(castName(s)) + ")")
            else js("window.dnCast&&dnCast(3,'')")
        }
    }

    private fun showCastChooser(ctx: CastContext) {
        val sel = ctx.mergedSelector ?: return
        val d = MediaRouteChooserDialog(this)
        d.routeSelector = sel
        d.show()
    }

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

        /** Transmitir: manda o vídeo para a TV/Chromecast. Se ainda não há aparelho conectado, abre a lista para escolher. */
        @JavascriptInterface
        fun cast(url: String, title: String, img: String, posSec: Double, live: Boolean) {
            runOnUiThread {
                val ctx = cc()
                if (ctx == null) { js("window.dnCast&&dnCast(-2,'')"); return@runOnUiThread }
                pendingCast = JSONObject().put("url", url).put("title", title).put("img", img).put("pos", posSec).put("live", live)
                val s = ctx.sessionManager.currentCastSession
                if (s != null && s.isConnected) castLoad(s) else showCastChooser(ctx)
            }
        }

        /** Botão de transmitir da barra: conectado -> controles/desconectar; senão -> escolher aparelho. */
        @JavascriptInterface
        fun castPick() {
            runOnUiThread {
                val ctx = cc()
                if (ctx == null) { js("window.dnCast&&dnCast(-2,'')"); return@runOnUiThread }
                pendingCast = null
                val s = ctx.sessionManager.currentCastSession
                if (s != null && s.isConnected) MediaRouteControllerDialog(this@MobileActivity).show()
                else showCastChooser(ctx)
            }
        }

        /** Controle remoto durante a transmissão: "toggle" (play/pause) ou "stop" (encerra). */
        @JavascriptInterface
        fun castCtl(cmd: String) {
            runOnUiThread {
                val sm = cc()?.sessionManager ?: return@runOnUiThread
                if (cmd == "stop") { sm.endCurrentSession(true); return@runOnUiThread }
                val rmc = sm.currentCastSession?.remoteMediaClient ?: return@runOnUiThread
                if (cmd == "toggle") rmc.togglePlayback()
            }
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

        /** Baixa um arquivo (filme/episódio) para a pasta do app. Devolve o id do download ("" se falhar). */
        @JavascriptInterface
        fun download(url: String, name: String): String = try {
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

        /** {"status":2|8|16,"done":bytes,"total":bytes,"path":"file://..."} (8 = concluído, 16 = falhou). */
        @JavascriptInterface
        fun dlInfo(id: String): String {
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

    override fun onPause() {
        js("window.dnFlush&&dnFlush()")   // manda o que está pendente para a conta antes de pausar
        super.onPause(); web.onPause()
        try { castCtx?.sessionManager?.removeSessionManagerListener(castListener, CastSession::class.java) } catch (_: Throwable) {}
    }
    override fun onResume() {
        super.onResume(); web.onResume()
        js("window.dnResume&&dnResume()")
        try { cc()?.sessionManager?.addSessionManagerListener(castListener, CastSession::class.java) } catch (_: Throwable) {}
    }
    override fun onDestroy() { web.destroy(); super.onDestroy() }
}
