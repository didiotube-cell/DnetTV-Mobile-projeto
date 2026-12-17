package br.com.streamhub

import android.app.Activity
import android.graphics.Color
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.widget.FrameLayout

/**
 * ====================  ESCURECIMENTO (OVERLAY) DO TRAILER  ====================
 *  Camada escura em degradê por cima do vídeo (desenhada dentro da própria página do trailer, embaixo dos textos e botões), para o nome e os botões
 *  ficarem sempre legíveis. Valores de 0.0 (transparente) a 1.0 (preto total). AJUSTE AQUI:
 */
object TrailerFx {
    /** Escuridão no TOPO do vídeo. */
    const val TOP = 0.30f
    /** Escuridão no MEIO do vídeo (a "película" geral). Suba para 0.4–0.5 se o vídeo estiver muito claro. */
    const val DIM = 0.22f
    /** Escuridão na PARTE DE BAIXO (onde ficam nome e botões). */
    const val BOTTOM = 0.85f
    /** Tempo (ms) do fade do vídeo e do overlay ao aparecer. */
    const val FADE_MS = 400L
    /** Transparência do WebView enquanto o vídeo ainda está escondido (quase invisível, mas ainda desenhado). */
    const val HIDDEN_ALPHA = 0.01f

    fun shade(a: Float): Int = (a.coerceIn(0f, 1f) * 255f).toInt() shl 24
}

/** Prévia em vídeo (trailer) dentro de um cartão, do destaque ou do fundo da tela do título (respeita cantos arredondados do contêiner). */
class PreviewHost(private val act: Activity) {
    private var web: WebView? = null
    private var holder: FrameLayout? = null
    private var token = 0
    private var onVisible: ((Boolean) -> Unit)? = null
    private var cover: View? = null
    private var paused = false
    private var soundOn = false

    inner class Bridge(private val t: Int) {
        @JavascriptInterface
        fun ok() {
            Net.ui.post {
                if (t == token) {
                    web?.animate()?.alpha(1f)?.setDuration(TrailerFx.FADE_MS)?.withEndAction { try { web?.invalidate() } catch (e: Exception) { } }?.start()
                    onVisible?.invoke(true)
                    // depois do fade, esconde a capa para ela nunca ficar por cima do vídeo
                    Net.ui.postDelayed({ if (t == token) cover?.visibility = View.INVISIBLE }, 450)
                }
            }
        }

        @JavascriptInterface
        fun fail() {
            Net.ui.post { if (t == token) stop() }
        }
    }

    val active: Boolean get() = web != null

    /** WebView reaproveitado: criar e destruir um a cada trailer era o que mais travava a interface. */
    private var spare: WebView? = null

    private fun makeWeb(): WebView {
        val w = WebView(act)
        w.setBackgroundColor(Color.BLACK)
        w.isFocusable = false
        w.isClickable = false
        w.isLongClickable = false
        w.isVerticalScrollBarEnabled = false
        w.isHorizontalScrollBarEnabled = false
        w.isFocusableInTouchMode = false
        val st = w.settings
        st.javaScriptEnabled = true
        st.domStorageEnabled = true
        st.mediaPlaybackRequiresUserGesture = false
        return w
    }

    /** Deixa um WebView pronto em segundo plano (chamado com a tela parada), para o primeiro trailer abrir sem engasgo. */
    fun warm() {
        if (spare != null || web != null || act.isFinishing) return
        try {
            val w = makeWeb()
            w.loadUrl("about:blank")
            w.onPause()
            spare = w
        } catch (e: Exception) { spare = null }
    }

    /** Libera tudo (ao fechar a tela). */
    fun release() {
        stop()
        val w = spare ?: return
        spare = null
        try {
            w.stopLoading()
            w.clearCache(true)
            w.destroy()
        } catch (e: Exception) { }
    }

    /** Se o stream demorar demais para começar, cancela a prévia sem travar a interface. */
    private val LOAD_TIMEOUT_MS = 12000L

    /** [visible] avisa quando o vídeo aparece (true) e quando some (false), para esconder/mostrar o nome do cartão. */
    fun play(parent: FrameLayout, id: String, sound: Boolean, index: Int, visible: ((Boolean) -> Unit)? = null, coverView: View? = null) {
        stop()
        cover = coverView
        if (id.isEmpty() || act.isFinishing) return
        onVisible = visible
        val t = ++token
        try {
            val w = spare ?: makeWeb()
            spare = null
            (w.parent as? android.view.ViewGroup)?.removeView(w)
            w.animate().cancel()
            w.alpha = TrailerFx.HIDDEN_ALPHA   // nunca 0: com alpha 0 o WebView não é desenhado e o vídeo fica preto (só o som toca)
            w.onResume()
            w.removeJavascriptInterface("Android")
            w.addJavascriptInterface(Bridge(t), "Android")
            parent.addView(w, index.coerceIn(0, parent.childCount), FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
            paused = false
            soundOn = sound
            w.loadDataWithBaseURL(TrailerHtml.BASE, TrailerHtml.build(id, sound, false, true), "text/html", "utf-8", null)
            web = w
            holder = parent
            Net.ui.postDelayed({ if (t == token && w.alpha < 1f) stop() }, LOAD_TIMEOUT_MS)
        } catch (e: Exception) {
            web = null
            holder = null
        }
    }

    fun stop() {
        token++
        cover?.visibility = View.VISIBLE
        cover = null
        val cb = onVisible
        onVisible = null
        val w = web
        if (w == null) return
        cb?.invoke(false)
        try {
            w.animate().cancel()
            holder?.removeView(w)
            w.stopLoading()
            w.evaluateJavascript("try{pl.pauseVideo();pl.stopVideo();}catch(e){}", null)
            w.loadUrl("about:blank")
            w.onPause()
            // guarda o WebView limpo para o próximo trailer (se já houver um guardado, este é descartado)
            if (spare == null) spare = w else { w.clearCache(true); w.destroy() }
        } catch (e: Exception) { }
        web = null
        holder = null
    }

    /** Liga/desliga o som do trailer que está tocando (sem recarregar). Devolve o novo estado. */
    fun toggleSound(): Boolean {
        val w = web ?: return soundOn
        soundOn = !soundOn
        try { w.evaluateJavascript(if (soundOn) "try{snd=true;loud();}catch(e){}" else "try{snd=false;pl.mute();}catch(e){}", null) } catch (e: Exception) { }
        return soundOn
    }

    /** Pausa/continua o trailer que está tocando. Devolve true se ficou pausado. */
    fun togglePause(): Boolean {
        val w = web ?: return paused
        paused = !paused
        try { w.evaluateJavascript(if (paused) "try{allowPause=true;pl.pauseVideo();}catch(e){}" else "try{allowPause=false;pl.playVideo();}catch(e){}", null) } catch (e: Exception) { }
        return paused
    }

    fun pause() { try { web?.onPause() } catch (e: Exception) { } }

    fun resume() { try { web?.onResume() } catch (e: Exception) { } }
}
