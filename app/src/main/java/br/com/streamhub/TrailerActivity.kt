package br.com.streamhub

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.TextView

object TrailerHtml {
    /** Endereço que identifica o app para o YouTube (necessário para o trailer tocar embutido). */
    const val BASE = "https://br.com.streamhub"

    /** Tempo (ms) que o vídeo toca escondido até a faixa do YouTube (título, pausa, setas) sumir sozinha. */
    private const val REVEAL_MS = 3600

    /**
     * Trailer "limpo": sem playlist (some o ⏮ ⏭), uma camada transparente por cima (o YouTube não recebe
     * foco/toque, então não mostra título, pausa nem setas) e o vídeo só aparece depois que a faixa
     * inicial do YouTube desaparece. O loop é feito aqui mesmo.
     * [allowPause] = true só na tela cheia do trailer (OK pausa).
     */
    fun build(id: String, sound: Boolean, allowPause: Boolean = false, dim: Boolean = false): String =
        "<html><head><meta name='viewport' content='width=device-width,initial-scale=1'><style>#p,iframe{pointer-events:none;object-fit:cover}</style></head>" +
            "<body style='margin:0;background:#000;overflow:hidden'>" +
            "<div id='p' style='position:absolute;left:0;top:0;width:100%;height:100%'></div>" +
            "<div style='position:absolute;left:0;top:0;width:100%;height:100%;z-index:5;background:" + (if (dim) "linear-gradient(to bottom,rgba(0,0,0," + TrailerFx.TOP + "),rgba(0,0,0," + TrailerFx.DIM + "),rgba(0,0,0," + TrailerFx.BOTTOM + "))" else "transparent") + "'></div>" +
            "<script src='https://www.youtube.com/iframe_api'></script><script>" +
            "var pl,shown=false,tm=null,allowPause=" + allowPause + ",snd=" + sound + ";" +
            "function loud(){try{pl.unMute();pl.setVolume(100);}catch(x){}}" +
            "function loopCheck(){try{var d=pl.getDuration();var t=pl.getCurrentTime();" +
            "if(d>0&&d-t<0.7){pl.seekTo(0,true);pl.playVideo();}}catch(x){}}" +
            // com som: o vídeo já nasce sem mudo; se o WebView travar o autoplay com som, começa mudo e liga o som em seguida
            "function guard(){try{if(snd){if(pl.isMuted()||pl.getVolume()<50){loud();}}}catch(x){}}" +
            "function onYouTubeIframeAPIReady(){pl=new YT.Player('p',{width:'100%',height:'100%',videoId:'" + id + "'," +
            "playerVars:{autoplay:1,mute:" + (if (sound) 0 else 1) + ",controls:0,loop:0," +
            "modestbranding:1,rel:0,playsinline:1,iv_load_policy:3,disablekb:1,fs:0,cc_load_policy:0,origin:'" + BASE + "'}," +
            "events:{onReady:function(e){" + (if (sound) "loud();" else "e.target.mute();") +
            "e.target.playVideo();setInterval(loopCheck,400);setInterval(guard,700);" +
            "setTimeout(function(){try{if(snd&&pl.getPlayerState()!=1){pl.mute();pl.playVideo();}}catch(x){}},3500);}," +
            "onStateChange:function(e){" +
            "if(e.data==1){" + (if (sound) "loud();" else "") + "if(!shown&&tm==null){tm=setTimeout(function(){shown=true;Android.ok();}," + REVEAL_MS + ");}}" +
            "else if(e.data==0){pl.seekTo(0,true);pl.playVideo();}" +
            "else if(e.data==2&&!allowPause){pl.playVideo();}" +
            "}," +
            "onError:function(e){Android.fail();}}});}</script></body></html>"
}

/** Trailer em tela cheia dentro do próprio app (com som). */
class TrailerActivity : Activity() {

    companion object {
        fun start(c: Context, id: String, title: String) {
            c.startActivity(Intent(c, TrailerActivity::class.java).putExtra("id", id).putExtra("title", title))
        }
    }

    private var web: WebView? = null
    private lateinit var info: TextView
    private var playing = false

    inner class Bridge {
        @JavascriptInterface
        fun ok() {
            Net.ui.post {
                web?.animate()?.alpha(1f)?.setDuration(400)?.start()
                info.visibility = View.GONE
            }
        }

        @JavascriptInterface
        fun fail() {
            Net.ui.post { info.text = "Este trailer não pode ser exibido no app. Aperte Voltar." }
        }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val id = intent.getStringExtra("id") ?: ""
        val title = intent.getStringExtra("title") ?: ""
        if (id.isEmpty()) { finish(); return }
        val root = FrameLayout(this)
        root.setBackgroundColor(Color.BLACK)
        try {
            val w = WebView(this)
            w.setBackgroundColor(Color.BLACK)
            w.isFocusable = false
            w.alpha = TrailerFx.HIDDEN_ALPHA   // quase invisível (nunca 0: com alpha 0 o vídeo fica preto); aparece quando a faixa do YouTube some
            val st = w.settings
            st.javaScriptEnabled = true
            st.domStorageEnabled = true
            st.mediaPlaybackRequiresUserGesture = false
            w.addJavascriptInterface(Bridge(), "Android")
            root.addView(w, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
            w.loadDataWithBaseURL(TrailerHtml.BASE, TrailerHtml.build(id, true, true), "text/html", "utf-8", null)
            web = w
        } catch (e: Exception) { }
        info = Ui.text(this, if (web == null) "Esta TV não tem o componente de vídeo da web. Aperte Voltar." else "Carregando trailer…", 14f, true, Color.WHITE)
        info.setBackgroundColor(0x99000000.toInt())
        info.setPadding(Ui.dp(this, 14f), Ui.dp(this, 8f), Ui.dp(this, 14f), Ui.dp(this, 8f))
        root.addView(info, FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = Ui.dp(this@TrailerActivity, 24f)
        })
        setContentView(root)
    }

    private fun js(code: String) {
        try { web?.evaluateJavascript("try{" + code + "}catch(e){}", null) } catch (e: Exception) { }
    }

    override fun dispatchKeyEvent(ev: KeyEvent): Boolean {
        if (ev.action == KeyEvent.ACTION_DOWN) {
            when (ev.keyCode) {
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                    js("if(pl.getPlayerState()==1){pl.pauseVideo();}else{pl.playVideo();}")
                    return true
                }
                KeyEvent.KEYCODE_DPAD_LEFT -> { js("pl.seekTo(Math.max(0,pl.getCurrentTime()-10),true);"); return true }
                KeyEvent.KEYCODE_DPAD_RIGHT -> { js("pl.seekTo(pl.getCurrentTime()+10,true);"); return true }
            }
        }
        return super.dispatchKeyEvent(ev)
    }

    override fun onPause() {
        super.onPause()
        LicenseGuard.stop(this)
        try { web?.onPause() } catch (e: Exception) { }
    }

    override fun onResume() {
        super.onResume()
        LicenseGuard.start(this) {
            try { web?.loadUrl("about:blank") } catch (e: Exception) { }
            LicenseGuard.kick(this)
        }
        try { web?.onResume() } catch (e: Exception) { }
    }

    override fun onDestroy() {
        super.onDestroy()
        try { web?.destroy() } catch (e: Exception) { }
        web = null
    }
}
