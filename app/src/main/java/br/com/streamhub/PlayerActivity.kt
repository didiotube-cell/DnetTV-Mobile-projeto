package br.com.streamhub

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Bundle
import android.os.SystemClock
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.load
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Lista simples de textos focáveis (categorias e canais dentro do player). */
class TextRowAdapter(
    private var n: Int,
    private var textOf: (Int) -> String,
    private val onClick: (Int) -> Unit,
    private val onFocus: ((Int) -> Unit)?
) : RecyclerView.Adapter<TextRowAdapter.VH>() {

    class VH(val tv: TextView) : RecyclerView.ViewHolder(tv)

    var sel = -1

    fun setItems(count: Int, text: (Int) -> String, s: Int) {
        n = count
        textOf = text
        sel = s
        notifyDataSetChanged()
    }

    override fun getItemCount() = n

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val c = parent.context
        val tv = TextView(c)
        tv.textSize = 17f
        tv.maxLines = 1
        tv.ellipsize = android.text.TextUtils.TruncateAt.END
        tv.gravity = Gravity.CENTER_VERTICAL
        tv.setPadding(Ui.dp(c, 16f), Ui.dp(c, 11f), Ui.dp(c, 14f), Ui.dp(c, 11f))
        tv.layoutParams = RecyclerView.LayoutParams(Ui.MATCH, Ui.WRAP).apply { setMargins(0, Ui.dp(c, 3f), 0, Ui.dp(c, 3f)) }
        tv.isFocusable = true
        tv.isClickable = true
        val vh = VH(tv)
        tv.setOnFocusChangeListener { _, f ->
            if (f) {
                val p = vh.adapterPosition
                if (p != RecyclerView.NO_POSITION) onFocus?.invoke(p)
            }
        }
        return vh
    }

    override fun onBindViewHolder(h: VH, i: Int) {
        val c = h.tv.context
        val playing = i == sel
        h.tv.text = (if (playing) "▶  " else "") + textOf(i)
        h.tv.setTextColor(ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf()),
            intArrayOf(0xFF111111.toInt(), if (playing) 0xFFFFD54F.toInt() else Color.WHITE)))
        h.tv.background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), ProfileUi.shape(c, 0xFFFFFFFF.toInt(), 14f, Color.WHITE, 2f))
            addState(intArrayOf(), ProfileUi.shape(c, if (playing) 0x26FFD54F else 0x12FFFFFF, 14f))
        }
        h.tv.setOnClickListener { onClick(i) }
    }
}

/** Lista de canais do menu do player: número, ícone do canal, nome e "NO AR" no canal que está tocando. */
class ChannelPanelAdapter(private val onClick: (Int) -> Unit) : RecyclerView.Adapter<ChannelPanelAdapter.VH>() {

    class VH(
        val root: LinearLayout, val num: TextView, val logo: ImageView,
        val initial: TextView, val name: TextView, val sub: TextView
    ) : RecyclerView.ViewHolder(root)

    private var items: List<Item> = emptyList()
    private var playingKey = ""

    fun setItems(list: List<Item>, playing: String) {
        items = list
        playingKey = playing
        notifyDataSetChanged()
    }

    override fun getItemCount() = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val c = parent.context
        val root = LinearLayout(c)
        root.orientation = LinearLayout.HORIZONTAL
        root.gravity = Gravity.CENTER_VERTICAL
        root.setPadding(Ui.dp(c, 10f), Ui.dp(c, 7f), Ui.dp(c, 12f), Ui.dp(c, 7f))
        root.layoutParams = RecyclerView.LayoutParams(Ui.MATCH, Ui.WRAP).apply { setMargins(0, Ui.dp(c, 3f), 0, Ui.dp(c, 3f)) }
        root.isFocusable = true
        root.isClickable = true
        val num = Ui.text(c, "", 13f, true, 0xFF8E93A0.toInt())
        num.gravity = Gravity.CENTER
        root.addView(num, LinearLayout.LayoutParams(Ui.dp(c, 38f), Ui.WRAP))
        // ícone do canal numa plaquinha clara (as logos são feitas para fundo claro/escuro variados)
        val box = FrameLayout(c)
        box.background = ProfileUi.shape(c, 0xFF262A33.toInt(), 10f)
        val logo = ImageView(c)
        logo.scaleType = ImageView.ScaleType.FIT_CENTER
        logo.setPadding(Ui.dp(c, 5f), Ui.dp(c, 4f), Ui.dp(c, 5f), Ui.dp(c, 4f))
        box.addView(logo, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        val initial = Ui.text(c, "", 18f, true, 0xFF9AA0AE.toInt())
        initial.gravity = Gravity.CENTER
        box.addView(initial, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        root.addView(box, LinearLayout.LayoutParams(Ui.dp(c, 64f), Ui.dp(c, 44f)))
        val col = LinearLayout(c)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(Ui.dp(c, 12f), 0, 0, 0)
        val name = Ui.text(c, "", 16f, true, Color.WHITE)
        name.maxLines = 1
        name.ellipsize = android.text.TextUtils.TruncateAt.END
        val sub = Ui.text(c, "", 11f, true, 0xFFFF5A5F.toInt())
        sub.visibility = View.GONE
        col.addView(name)
        col.addView(sub)
        root.addView(col, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        val vh = VH(root, num, logo, initial, name, sub)
        root.setOnFocusChangeListener { _, f ->
            val playing = items.getOrNull(vh.adapterPosition)?.key == playingKey
            paint(vh, f, playing)
        }
        return vh
    }

    private fun paint(h: VH, focused: Boolean, playing: Boolean) {
        val c = h.root.context
        h.root.background = if (focused) ProfileUi.shape(c, 0xFFFFFFFF.toInt(), 14f)
            else ProfileUi.shape(c, if (playing) 0x30FFD54F else 0x14FFFFFF, 14f)
        h.name.setTextColor(if (focused) 0xFF111111.toInt() else if (playing) 0xFFFFE08A.toInt() else Color.WHITE)
        h.num.setTextColor(if (focused) 0xFF55596A.toInt() else 0xFF8E93A0.toInt())
        h.sub.setTextColor(if (focused) 0xFFD32F2F.toInt() else 0xFFFF5A5F.toInt())
    }

    override fun onBindViewHolder(h: VH, i: Int) {
        val c = h.root.context
        val x = items[i]
        val n = Session.liveNumber(x.key)
        h.num.text = if (n > 0) n.toString() else ""
        h.name.text = x.title
        val playing = x.key == playingKey
        h.sub.visibility = if (playing) View.VISIBLE else View.GONE
        h.sub.text = "●  NO AR AGORA"
        paint(h, h.root.isFocused, playing)
        h.initial.text = x.title.trim().take(1).uppercase()
        if (x.poster.isNotEmpty()) {
            h.logo.visibility = View.VISIBLE
            h.logo.load(x.poster) {
                size(Ui.dp(c, 64f), Ui.dp(c, 44f))
                crossfade(false)
                listener(onSuccess = { _, _ -> if (h.adapterPosition == i) h.initial.visibility = View.GONE },
                    onError = { _, _ -> if (h.adapterPosition == i) h.initial.visibility = View.VISIBLE })
            }
            h.initial.visibility = View.VISIBLE
        } else {
            h.logo.setImageDrawable(null)
            h.initial.visibility = View.VISIBLE
        }
        h.root.setOnClickListener { onClick(i) }
    }

    override fun onViewRecycled(h: VH) {
        h.logo.setImageDrawable(null)
        super.onViewRecycled(h)
    }
}

class PlayerActivity : Activity() {

    companion object {
        private const val SMART_MAX = 3                 // trocas automáticas por episódio
        private const val SMART_COOLDOWN_MS = 18_000L   // tempo mínimo entre duas trocas
        private const val LIVE_STALL_MS = 7_000L        // canal ao vivo preso carregando por mais que isso = reconecta
        private const val LIVE_RETRIES = 3              // reconexões por link antes de ir para o link reserva

        fun start(c: Context, key: String, title: String, poster: String, url: String, kind: Int, grp: String = "", fromCh: Boolean = false) {
            c.startActivity(Intent(c, PlayerActivity::class.java)
                .putExtra("key", key).putExtra("title", title).putExtra("poster", poster)
                .putExtra("url", url).putExtra("kind", kind).putExtra("grp", grp).putExtra("fromCh", fromCh))
        }
    }

    private var player: ExoPlayer? = null
    private lateinit var view: PlayerView
    private lateinit var err: TextView
    private lateinit var controls: FrameLayout
    private lateinit var infoLabel: TextView
    private lateinit var epTv: TextView
    private lateinit var plotTv: TextView
    private lateinit var pausedTv: TextView
    private lateinit var btnRow: LinearLayout
    private lateinit var btnWrap: FrameLayout
    private lateinit var topInfo: LinearLayout
    private lateinit var epPanel: FrameLayout
    private lateinit var epSub: TextView
    private lateinit var epList: RecyclerView
    private lateinit var pauseTag: LinearLayout
    private lateinit var tagTitle: TextView
    private lateinit var tagEp: TextView
    private val pauseInfoRun = Runnable { if (player?.playWhenReady == false) showPauseInfo() }
    private lateinit var epBtn: View
    private var btnMode = false
    private lateinit var titleTv: TextView
    private lateinit var titleLogo: ImageView
    private var logoName = ""
    private lateinit var curTv: TextView
    private lateinit var durTv: TextView
    private lateinit var seekBar: ProgressBar
    private lateinit var seekHint: TextView
    private lateinit var chanBanner: TextView
    private lateinit var liveBar: LinearLayout
    private lateinit var liveLogo: ImageView
    private lateinit var liveName: TextView
    private lateinit var liveNum: TextView
    private lateinit var liveTech: TextView
    private lateinit var liveNow: TextView
    private lateinit var liveNext: TextView
    private lateinit var liveClock: TextView
    private lateinit var liveProgRow: LinearLayout
    private lateinit var liveProg: ProgressBar
    private lateinit var liveStart: TextView
    private lateinit var liveEnd: TextView
    private val hm = SimpleDateFormat("HH:mm", Locale.getDefault())
    private lateinit var optionsPanel: ScrollView
    private lateinit var optionsBox: LinearLayout
    private lateinit var chanPanel: LinearLayout
    private lateinit var catList: RecyclerView
    private lateinit var chList: RecyclerView
    private lateinit var nextBtn: View            // cartão "Próximo episódio"
    private lateinit var nextThumb: ImageView
    private lateinit var nextTag: TextView
    private lateinit var nextName: TextView
    private lateinit var nextSub: TextView
    private lateinit var nextFill: View
    private var nextSaved = 0L                    // onde o usuário parou no próximo episódio (0 = nunca começou)
    private var autoChain = 0                     // episódios seguidos que passaram sozinhos, sem o usuário apertar nada
    private lateinit var catAd: TextRowAdapter
    private lateinit var chAd: ChannelPanelAdapter

    private var key = ""
    private var title = ""
    private var poster = ""
    private var url = ""
    private var grp = ""
    private var kind = K_MOVIE
    private val cands = ArrayList<MediaItem>()
    private var idx = 0
    private var aspect = 0
    private var panelGroup = 0
    private var tick = 0
    private var nextDismissed = false

    // "Você ainda está assistindo?": modo 1 (fim de episódio) e modo 2 (Modo Sono por minutos)
    private var sleepOn = false
    private var sleepLimitMs = 0L
    private var sleepElapsedMs = 0L
    private var stillDialog: android.app.Dialog? = null
    private var stillCount: TextView? = null
    private var stillRemain = 0
    private val ui = Net.ui
    private var switching = false
    private var retries = 0

    // ---------- anti-travas ----------
    private var level = 0                       // 0 padrão, 1 reforçado, 2 máximo
    private var lastEsc = 0L
    private var resumeAt = C.TIME_UNSET         // posição para voltar ao recriar o player
    private var resumeIdx = -1
    private var prevState = Player.STATE_IDLE
    private var lastSeekAt = 0L
    private val troubles = ArrayList<Long>()    // travadas/quadros perdidos recentes
    private var bufSince = 0L
    private var fillRun: Runnable = Runnable { }

    // ---------- canal ao vivo: reconexão silenciosa e link reserva ----------
    private var liveTries = 0                   // reconexões já feitas no link atual
    private var readySince = 0L                 // desde quando o canal está tocando sem parar
    private val triedKeys = HashSet<String>()   // fontes do mesmo canal já usadas
    private var sigBackup = false               // o aviso na tela é o de "sinal reserva"
    private var lastPos = -1L                   // última posição vista (detecta imagem congelada com o player "pronto")
    private var posSince = 0L
    private var idleSince = 0L
    private var endedSince = 0L
    private var slowRun: Runnable? = null       // nova rodada de tentativas depois que tudo falhou
    private lateinit var sigTv: TextView        // aviso discreto no canto (não é pop-up de erro)
    private val hideSig = Runnable { if (this::sigTv.isInitialized) sigTv.visibility = View.GONE }

    // ---------- troca inteligente quando o 1080p trava repetidamente ----------
    private var smartCount = 0                  // trocas automáticas já feitas neste episódio
    private var smartStage = 0                  // 0 normal · 1 buffer equilibrado + outro decodificador · 2 + limite de 720p
    private var lastSmartAt = 0L
    private val triedIdx = HashSet<Int>()       // servidores (cands) já usados neste episódio
    private var vidW = 0                        // tamanho do vídeo que está tocando
    private var vidH = 0
    private var smartNotice = false             // aviso de troca na tela (usa o mesmo componente do erro)
    private var smartRun: Runnable? = null
    private var retryRun: Runnable? = null
    private val hideNotice = Runnable { if (smartNotice) { smartNotice = false; err.visibility = View.GONE } }

    private val ticker = object : Runnable {
        override fun run() {
            val p = player
            if (p != null) {
                if (controls.visibility == View.VISIBLE) updateControls(p)
                tick++
                if (tick % 10 == 0) save()
                checkNext(p)
                // canal ao vivo parado carregando por muito tempo: reconecta sozinho
                if (kind == K_LIVE && p.playbackState == Player.STATE_BUFFERING) {
                    val now = SystemClock.uptimeMillis()
                    if (bufSince == 0L) bufSince = now
                    else if (now - bufSince > LIVE_STALL_MS && p.playWhenReady) { bufSince = 0L; liveRecover(p) }
                } else bufSince = 0L
                // tocando sem parar há 10 s: o canal está estável, zera a contagem de reconexões
                if (kind == K_LIVE && p.playbackState == Player.STATE_READY && p.playWhenReady) {
                    val now = SystemClock.uptimeMillis()
                    if (readySince == 0L) readySince = now else if (now - readySince > 10_000L) liveTries = 0
                } else readySince = 0L
                if (kind == K_LIVE) liveStallCheck(p)
            }
            ui.postDelayed(this, 500)
        }
    }
    private val hideControls = Runnable { if (!btnMode && player?.playWhenReady != false) controls.visibility = View.GONE }
    private val hideHint = Runnable { seekHint.visibility = View.GONE }
    private val hideBanner = Runnable { chanBanner.visibility = View.GONE; liveBar.visibility = View.GONE }
    /** Modo Sono: conta só enquanto o vídeo está tocando e sem nenhum aviso aberto. */
    private val sleepRun = object : Runnable {
        override fun run() {
            val p = player
            if (sleepOn && p != null && stillDialog == null && p.isPlaying) {
                sleepElapsedMs += 1000
                if (sleepElapsedMs >= sleepLimitMs) {
                    sleepElapsedMs = 0
                    p.pause()
                    askStillWatching(2)
                }
            }
            ui.postDelayed(this, 1000)
        }
    }

    /** Contagem regressiva de 2 minutos do aviso. Sem resposta, encerra tudo. */
    private val stillRun = object : Runnable {
        override fun run() {
            if (stillDialog == null) return
            if (stillRemain <= 0) {
                closeStill()
                encerrarEDesligarTV()
                return
            }
            stillCount?.text = String.format(Locale.getDefault(), "%d:%02d", stillRemain / 60, stillRemain % 60)
            stillRemain--
            ui.postDelayed(this, 1000)
        }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        key = intent.getStringExtra("key") ?: ""
        title = intent.getStringExtra("title") ?: ""
        poster = intent.getStringExtra("poster") ?: ""
        url = intent.getStringExtra("url") ?: ""
        grp = intent.getStringExtra("grp") ?: ""
        val pid = Session.info?.id ?: ""
        sleepOn = pid.isNotEmpty() && Store.sleepOn(this, pid)
        sleepLimitMs = Store.sleepMin(this, pid) * 60_000L
        kind = intent.getIntExtra("kind", K_MOVIE)
        level = Store.antiLevel(this)
        buildCands()

        val root = FrameLayout(this)
        root.setBackgroundColor(Color.BLACK)
        view = PlayerView(this)
        view.useController = false
        view.setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
        root.addView(view, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))

        // tela de controle no estilo "Você está assistindo": título, sinopse, barra vermelha e botões
        controls = FrameLayout(this)
        topInfo = LinearLayout(this)
        topInfo.background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xE0000000.toInt(), 0x00000000))
        topInfo.visibility = View.GONE
        topInfo.orientation = LinearLayout.VERTICAL
        topInfo.setPadding(Ui.dp(this, 48f), Ui.dp(this, 36f), Ui.dp(this, 48f), 0)
        infoLabel = Ui.text(this, "VOCÊ ESTÁ ASSISTINDO", 15f, true, 0xFFA3A3AB.toInt())
        infoLabel.letterSpacing = 0.04f
        topInfo.addView(infoLabel)
        titleTv = Ui.text(this, title, 40f, true, Color.WHITE)
        titleTv.maxLines = 2
        titleTv.setShadowLayer(8f, 0f, 3f, 0x99000000.toInt())
        topInfo.addView(titleTv, LinearLayout.LayoutParams(Ui.dp(this, 760f), Ui.WRAP))
        titleLogo = ImageView(this)
        titleLogo.adjustViewBounds = true
        titleLogo.scaleType = ImageView.ScaleType.FIT_START
        titleLogo.maxWidth = Ui.dp(this, 420f)
        titleLogo.maxHeight = Ui.dp(this, 110f)
        titleLogo.visibility = View.GONE
        topInfo.addView(titleLogo, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP))
        epTv = Ui.text(this, "", 22f, true, Color.WHITE)
        epTv.setPadding(0, Ui.dp(this, 10f), 0, 0)
        topInfo.addView(epTv, LinearLayout.LayoutParams(Ui.dp(this, 760f), Ui.WRAP))
        plotTv = Ui.text(this, "", 17f, false, 0xFFBDBDC5.toInt())
        plotTv.maxLines = 3
        plotTv.setPadding(0, Ui.dp(this, 12f), 0, 0)
        topInfo.addView(plotTv, LinearLayout.LayoutParams(Ui.dp(this, 640f), Ui.WRAP))
        controls.addView(topInfo, FrameLayout.LayoutParams(Ui.MATCH, Ui.dp(this, 340f), Gravity.TOP))

        val bottom = LinearLayout(this)
        bottom.orientation = LinearLayout.VERTICAL
        bottom.setPadding(Ui.dp(this, 48f), Ui.dp(this, 46f), Ui.dp(this, 48f), Ui.dp(this, 22f))
        bottom.background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0x00000000, 0xF0000000.toInt()))
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        curTv = Ui.text(this, "0:00", 16f, false, 0xFFC9C9D0.toInt())
        row.addView(curTv)
        val red = 0xFFE50914.toInt()
        val sb = SeekBar(this)
        sb.max = 1000
        sb.isFocusable = false
        sb.isClickable = false
        sb.splitTrack = false
        sb.progressTintList = ColorStateList.valueOf(red)
        sb.progressBackgroundTintList = ColorStateList.valueOf(0x55FFFFFF)
        sb.thumb = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(red)
            setSize(Ui.dp(this@PlayerActivity, 15f), Ui.dp(this@PlayerActivity, 15f))
        }
        sb.setPadding(Ui.dp(this, 8f), 0, Ui.dp(this, 8f), 0)
        seekBar = sb
        row.addView(sb, LinearLayout.LayoutParams(0, Ui.dp(this, 26f), 1f).apply {
            setMargins(Ui.dp(this@PlayerActivity, 10f), 0, Ui.dp(this@PlayerActivity, 10f), 0)
        })
        durTv = Ui.text(this, "--", 16f, false, 0xFFC9C9D0.toInt())
        row.addView(durTv)
        bottom.addView(row)

        // botões: proporção da tela, áudio e legendas, qualidade, episódios  (▼ entra nos botões)
        btnWrap = FrameLayout(this)
        btnWrap.visibility = View.GONE
        btnRow = LinearLayout(this)
        btnRow.orientation = LinearLayout.HORIZONTAL
        btnRow.gravity = Gravity.CENTER
        btnRow.addView(playerBtn(R.drawable.si_grid, "Proporção da tela") { showMenu("Proporção da tela", aspectMenu()) })
        btnRow.addView(playerBtn(R.drawable.si_cc, "Áudio e legendas") {
            showMenu("Áudio e legendas", listOf(
                Pair("Áudio", { showMenu("Áudio", audioMenu()) }),
                Pair("Legendas", { showMenu("Legendas", subtitleMenu()) })
            ))
        })
        btnRow.addView(playerBtn(R.drawable.si_settings, "Qualidade") { showMenu("Qualidade", videoMenu()) })
        epBtn = playerBtn(R.drawable.si_list, "Episódios") { showEpisodePanel() }
        epBtn.visibility = if (kind == K_SERIES && Session.queue.isNotEmpty()) View.VISIBLE else View.GONE
        btnRow.addView(epBtn)
        btnWrap.addView(btnRow, FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.CENTER))
        bottom.addView(btnWrap, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = Ui.dp(this@PlayerActivity, 6f) })
        val hint = Ui.text(this, "◀ ▶ voltam/avançam 10s     OK pausa     ▼ ▼ opções da tela, áudio e qualidade", 12f, false, 0xFF8E8E96.toInt())
        pausedTv = Ui.text(this, "Pausado", 15f, false, 0xFFA3A3AB.toInt())
        val infoRow = FrameLayout(this)
        infoRow.setPadding(0, Ui.dp(this, 8f), 0, 0)
        infoRow.addView(hint, FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.CENTER))
        infoRow.addView(pausedTv, FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.END or Gravity.CENTER_VERTICAL))
        bottom.addView(infoRow, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        controls.addView(bottom, FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP, Gravity.BOTTOM))
        // etiqueta embaixo à esquerda: assim que pausa, mostra a série e o episódio (some depois de 10 s)
        pauseTag = LinearLayout(this)
        pauseTag.orientation = LinearLayout.VERTICAL
        pauseTag.setPadding(Ui.dp(this, 16f), Ui.dp(this, 10f), Ui.dp(this, 18f), Ui.dp(this, 10f))
        pauseTag.background = Ui.rect(this, 0xAA000000.toInt(), 10f)
        tagTitle = Ui.text(this, "", 20f, true, Color.WHITE)
        tagTitle.maxLines = 1
        tagTitle.maxWidth = Ui.dp(this, 520f)
        tagTitle.ellipsize = android.text.TextUtils.TruncateAt.END
        tagEp = Ui.text(this, "", 15f, false, 0xFFD0D0D8.toInt())
        tagEp.maxLines = 1
        tagEp.maxWidth = Ui.dp(this, 520f)
        tagEp.ellipsize = android.text.TextUtils.TruncateAt.END
        pauseTag.addView(tagTitle)
        pauseTag.addView(tagEp)
        pauseTag.visibility = View.GONE
        controls.addView(pauseTag, FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.BOTTOM or Gravity.START).apply {
            setMargins(Ui.dp(this@PlayerActivity, 48f), 0, 0, Ui.dp(this@PlayerActivity, 118f))
        })
        controls.visibility = View.GONE
        root.addView(controls, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        fillInfo()

        seekHint = Ui.text(this, "", 26f, true, Color.WHITE)
        seekHint.background = Ui.rect(this, 0xAA000000.toInt(), 12f)
        seekHint.setPadding(Ui.dp(this, 22f), Ui.dp(this, 10f), Ui.dp(this, 22f), Ui.dp(this, 10f))
        seekHint.visibility = View.GONE
        root.addView(seekHint, FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.CENTER))

        chanBanner = Ui.text(this, "", 22f, true, Color.WHITE)
        chanBanner.background = Ui.rect(this, 0xAA000000.toInt(), 10f)
        chanBanner.setPadding(Ui.dp(this, 18f), Ui.dp(this, 8f), Ui.dp(this, 18f), Ui.dp(this, 8f))
        chanBanner.visibility = View.GONE
        root.addView(chanBanner, FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.TOP or Gravity.START).apply {
            setMargins(Ui.dp(this@PlayerActivity, 36f), Ui.dp(this@PlayerActivity, 28f), 0, 0)
        })

        // painel de INFORMAÇÕES do canal ao vivo (1x OK): cartão de vidro escuro com logo, número, programa, horário e qualidade/áudio
        liveBar = LinearLayout(this)
        liveBar.orientation = LinearLayout.VERTICAL
        liveBar.setPadding(Ui.dp(this, 26f), Ui.dp(this, 22f), Ui.dp(this, 26f), Ui.dp(this, 16f))
        liveBar.background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(0xF2171B24.toInt(), 0xEA0B0D12.toInt())).apply {
            cornerRadius = Ui.dp(this@PlayerActivity, 26f).toFloat()
            setStroke(Ui.dp(this@PlayerActivity, 1f).coerceAtLeast(1), 0x33FFFFFF)
        }
        val liveTop = LinearLayout(this)
        liveTop.orientation = LinearLayout.HORIZONTAL
        liveTop.gravity = Gravity.CENTER_VERTICAL
        liveLogo = ImageView(this)
        liveLogo.scaleType = ImageView.ScaleType.FIT_CENTER
        liveLogo.setPadding(Ui.dp(this, 10f), Ui.dp(this, 10f), Ui.dp(this, 10f), Ui.dp(this, 10f))
        liveLogo.background = ProfileUi.shape(this, 0x22FFFFFF, 18f)
        liveTop.addView(liveLogo, LinearLayout.LayoutParams(Ui.dp(this, 92f), Ui.dp(this, 92f)))
        val liveMid = LinearLayout(this)
        liveMid.orientation = LinearLayout.VERTICAL
        liveMid.setPadding(Ui.dp(this, 22f), 0, Ui.dp(this, 22f), 0)
        val nameRow = LinearLayout(this)
        nameRow.orientation = LinearLayout.HORIZONTAL
        nameRow.gravity = Gravity.CENTER_VERTICAL
        liveNum = Ui.text(this, "", 16f, true, 0xFF111111.toInt())
        liveNum.setPadding(Ui.dp(this, 12f), Ui.dp(this, 3f), Ui.dp(this, 12f), Ui.dp(this, 3f))
        liveNum.background = ProfileUi.shape(this, 0xFFFFD60A.toInt(), 12f)
        nameRow.addView(liveNum)
        liveName = Ui.text(this, "", 24f, true, Color.WHITE)
        liveName.maxLines = 1
        liveName.ellipsize = android.text.TextUtils.TruncateAt.END
        liveName.setPadding(Ui.dp(this, 12f), 0, 0, 0)
        nameRow.addView(liveName, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        liveNow = Ui.text(this, "", 18f, true, 0xFFE6E6E6.toInt())
        liveNow.maxLines = 1
        liveNow.ellipsize = android.text.TextUtils.TruncateAt.END
        liveProgRow = LinearLayout(this)
        liveProgRow.orientation = LinearLayout.HORIZONTAL
        liveProgRow.gravity = Gravity.CENTER_VERTICAL
        liveStart = Ui.text(this, "", 13f, true, 0xFFC9C9D0.toInt())
        liveProg = Ui.progressBar(this)
        liveEnd = Ui.text(this, "", 13f, true, 0xFFC9C9D0.toInt())
        liveProgRow.addView(liveStart)
        liveProgRow.addView(liveProg, LinearLayout.LayoutParams(0, Ui.dp(this, 5f), 1f).apply {
            setMargins(Ui.dp(this@PlayerActivity, 10f), 0, Ui.dp(this@PlayerActivity, 10f), 0)
        })
        liveProgRow.addView(liveEnd)
        liveProgRow.visibility = View.GONE
        liveMid.addView(nameRow)
        liveMid.addView(liveNow, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = Ui.dp(this@PlayerActivity, 6f) })
        liveMid.addView(liveProgRow, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = Ui.dp(this@PlayerActivity, 8f) })
        liveTop.addView(liveMid, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        val liveRight = LinearLayout(this)
        liveRight.orientation = LinearLayout.VERTICAL
        liveClock = Ui.text(this, "", 14f, true, 0xFFC9C9D0.toInt())
        liveClock.gravity = Gravity.END
        val nextLbl = Ui.text(this, "A SEGUIR", 11f, true, 0xFFFFD60A.toInt())
        nextLbl.setPadding(0, Ui.dp(this, 8f), 0, 0)
        liveNext = Ui.text(this, "", 16f, false, Color.WHITE)
        liveNext.maxLines = 2
        liveNext.ellipsize = android.text.TextUtils.TruncateAt.END
        liveRight.addView(liveClock)
        liveRight.addView(nextLbl)
        liveRight.addView(liveNext)
        liveTop.addView(liveRight, LinearLayout.LayoutParams(Ui.dp(this, 280f), Ui.WRAP))
        liveBar.addView(liveTop)
        val liveFoot = LinearLayout(this)
        liveFoot.orientation = LinearLayout.HORIZONTAL
        liveFoot.gravity = Gravity.CENTER_VERTICAL
        liveTech = Ui.text(this, "", 13f, true, Color.WHITE)
        liveTech.setPadding(Ui.dp(this, 14f), Ui.dp(this, 5f), Ui.dp(this, 14f), Ui.dp(this, 5f))
        liveTech.background = ProfileUi.shape(this, 0x2AFFFFFF, 14f)
        liveFoot.addView(liveTech)
        val liveHint = Ui.text(this, "▲ ▼ trocar canal      OK lista de canais      VOLTAR fecha", 12f, false, 0xFFA9ADB8.toInt())
        liveHint.gravity = Gravity.END
        liveFoot.addView(liveHint, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        liveBar.addView(liveFoot, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = Ui.dp(this@PlayerActivity, 14f) })
        liveBar.visibility = View.GONE
        root.addView(liveBar, FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP, Gravity.BOTTOM).apply {
            setMargins(Ui.dp(this@PlayerActivity, 36f), 0, Ui.dp(this@PlayerActivity, 36f), Ui.dp(this@PlayerActivity, 28f))
        })

        // painel de opções
        optionsPanel = ScrollView(this)
        optionsPanel.setBackgroundColor(0xEE101014.toInt())
        optionsBox = LinearLayout(this)
        optionsBox.orientation = LinearLayout.VERTICAL
        optionsBox.setPadding(Ui.dp(this, 20f), Ui.dp(this, 24f), Ui.dp(this, 20f), Ui.dp(this, 24f))
        optionsPanel.addView(optionsBox)
        optionsPanel.visibility = View.GONE
        root.addView(optionsPanel, FrameLayout.LayoutParams(Ui.dp(this, 360f), Ui.MATCH, Gravity.END))

        // painel lateral de episódios (miniatura, nome, assistido / reproduzindo)
        epPanel = FrameLayout(this)
        epPanel.background = Ui.rect(this, 0xF21C1D22.toInt(), 22f)
        val epCol = LinearLayout(this)
        epCol.orientation = LinearLayout.VERTICAL
        epCol.setPadding(Ui.dp(this, 18f), Ui.dp(this, 18f), Ui.dp(this, 18f), Ui.dp(this, 10f))
        epCol.addView(Ui.text(this, "Episódios", 22f, true, Color.WHITE))
        epSub = Ui.text(this, "", 13f, false, 0xFFA3A3AB.toInt())
        epSub.setPadding(0, Ui.dp(this, 2f), 0, Ui.dp(this, 10f))
        epCol.addView(epSub)
        epList = RecyclerView(this)
        epList.layoutManager = LinearLayoutManager(this)
        epList.itemAnimator = null
        epList.clipToPadding = false
        epCol.addView(epList, LinearLayout.LayoutParams(Ui.MATCH, 0, 1f))
        epPanel.addView(epCol, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        epPanel.visibility = View.GONE
        root.addView(epPanel, FrameLayout.LayoutParams(Ui.dp(this, 390f), Ui.MATCH, Gravity.END).apply {
            setMargins(0, Ui.dp(this@PlayerActivity, 14f), Ui.dp(this@PlayerActivity, 14f), Ui.dp(this@PlayerActivity, 14f))
        })

        // MENU DE CANAIS dentro do player (2x OK): vidro escuro, categorias | canais, tudo navegável pelo D-pad
        chanPanel = LinearLayout(this)
        chanPanel.orientation = LinearLayout.HORIZONTAL
        chanPanel.background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(0xF8141821.toInt(), 0xF00A0C11.toInt())).apply {
            cornerRadius = Ui.dp(this@PlayerActivity, 26f).toFloat()
            setStroke(Ui.dp(this@PlayerActivity, 1f).coerceAtLeast(1), 0x40FFFFFF)
        }
        chanPanel.elevation = Ui.dp(this, 12f).toFloat()
        chanPanel.setPadding(Ui.dp(this, 16f), Ui.dp(this, 18f), Ui.dp(this, 16f), Ui.dp(this, 14f))
        catAd = TextRowAdapter(0, { "" }, { chList.getChildAt(0)?.requestFocus() }, { p ->
            if (p != panelGroup) {
                panelGroup = p
                ui.removeCallbacks(fillRun)
                fillRun = Runnable { fillChannels(p) }
                ui.postDelayed(fillRun, 250)
            }
        })
        chAd = ChannelPanelAdapter { i -> chooseChannel(i) }
        catList = RecyclerView(this)
        catList.layoutManager = LinearLayoutManager(this)
        catList.adapter = catAd
        catList.itemAnimator = null
        catList.clipToPadding = false
        chList = RecyclerView(this)
        chList.layoutManager = LinearLayoutManager(this)
        chList.adapter = chAd
        chList.setHasFixedSize(true)
        chList.setItemViewCacheSize(10)
        chList.itemAnimator = null
        chList.clipToPadding = false
        val catCol = LinearLayout(this)
        catCol.orientation = LinearLayout.VERTICAL
        catCol.addView(Ui.text(this, "CATEGORIAS", 12f, true, 0xFF9AA0AE.toInt()).apply { letterSpacing = 0.12f; setPadding(Ui.dp(this@PlayerActivity, 8f), 0, 0, Ui.dp(this@PlayerActivity, 10f)) })
        catCol.addView(catList, LinearLayout.LayoutParams(Ui.MATCH, 0, 1f))
        val chCol = LinearLayout(this)
        chCol.orientation = LinearLayout.VERTICAL
        chCol.addView(Ui.text(this, "CANAIS", 12f, true, 0xFF9AA0AE.toInt()).apply { letterSpacing = 0.12f; setPadding(Ui.dp(this@PlayerActivity, 8f), 0, 0, Ui.dp(this@PlayerActivity, 10f)) })
        chCol.addView(chList, LinearLayout.LayoutParams(Ui.MATCH, 0, 1f))
        chCol.addView(Ui.text(this, "OK troca de canal      VOLTAR fecha", 12f, false, 0xFFA9ADB8.toInt()).apply { setPadding(Ui.dp(this@PlayerActivity, 8f), Ui.dp(this@PlayerActivity, 8f), 0, 0) })
        chanPanel.addView(catCol, LinearLayout.LayoutParams(Ui.dp(this, 190f), Ui.MATCH))
        chanPanel.addView(chCol, LinearLayout.LayoutParams(Ui.dp(this, 390f), Ui.MATCH).apply { leftMargin = Ui.dp(this@PlayerActivity, 12f) })
        chanPanel.visibility = View.GONE
        root.addView(chanPanel, FrameLayout.LayoutParams(Ui.dp(this, 650f), Ui.MATCH, Gravity.START).apply {
            setMargins(Ui.dp(this@PlayerActivity, 16f), Ui.dp(this@PlayerActivity, 16f), 0, Ui.dp(this@PlayerActivity, 16f))
        })

        nextBtn = buildNextCard()
        nextBtn.visibility = View.GONE
        root.addView(nextBtn, FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.BOTTOM or Gravity.END).apply {
            setMargins(0, 0, Ui.dp(this@PlayerActivity, 40f), Ui.dp(this@PlayerActivity, 96f))
        })

        err = Ui.text(this, "", 16f, false, Color.WHITE)
        err.gravity = Gravity.CENTER
        err.setBackgroundColor(0xAA000000.toInt())
        err.setPadding(Ui.dp(this, 20f), Ui.dp(this, 14f), Ui.dp(this, 20f), Ui.dp(this, 14f))
        err.visibility = View.GONE
        root.addView(err, FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.CENTER))
        sigTv = Ui.text(this, "", 14f, true, Color.WHITE)
        sigTv.background = Ui.rect(this, 0xB3000000.toInt(), 18f)
        sigTv.setPadding(Ui.dp(this, 16f), Ui.dp(this, 8f), Ui.dp(this, 16f), Ui.dp(this, 8f))
        sigTv.visibility = View.GONE
        root.addView(sigTv, FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.TOP or Gravity.END).apply {
            setMargins(0, Ui.dp(this@PlayerActivity, 28f), Ui.dp(this@PlayerActivity, 36f), 0)
        })
        setContentView(root)
    }

    private fun buildCands() {
        cands.clear()
        idx = 0
        // episódio/filme novo: recomeça a contagem de trocas automáticas (o estágio do player continua o mesmo)
        smartCount = 0
        lastSmartAt = 0L
        triedIdx.clear()
        vidW = 0
        vidH = 0
        if (url.contains("/live/") && url.endsWith(".m3u8")) {
            // .ts começa a tocar bem mais rápido que .m3u8
            cands.add(MediaItem.fromUri(url.removeSuffix(".m3u8") + ".ts"))
            cands.add(MediaItem.fromUri(url))
        } else cands.add(MediaItem.fromUri(url))
        if (kind == K_LIVE) cands.add(MediaItem.Builder().setUri(url).setMimeType(MimeTypes.APPLICATION_M3U8).build())
    }

    override fun onStart() {
        super.onStart()
        initPlayer()
    }

    override fun onResume() {
        super.onResume()
        // licença vencida/bloqueada com o vídeo rodando: para o vídeo na hora e volta para a tela de bloqueio
        LicenseGuard.start(this) { release(); LicenseGuard.kick(this) }
    }

    override fun onPause() {
        super.onPause()
        LicenseGuard.stop(this)
        // VOLTAR de um canal que veio da aba Canais: devolve o MESMO player para a prévia (continua tocando, sem recarregar)
        val p = player
        if (isFinishing && kind == K_LIVE && intent.getBooleanExtra("fromCh", false) && p != null &&
            p.playerError == null && p.playbackState != Player.STATE_IDLE && LicenseGuard.blocked == null) {
            ui.removeCallbacks(ticker)
            ui.removeCallbacks(pauseInfoRun)
            ui.removeCallbacks(sleepRun)
            ui.removeCallbacks(fillRun)
            ui.removeCallbacks(hideNotice)
            smartRun?.let { ui.removeCallbacks(it) }
            smartRun = null
            retryRun?.let { ui.removeCallbacks(it) }
            retryRun = null
            view.player = null
            player = null
            PlayerHandoff.giveBack(p, key, url)
        }
    }

    override fun onStop() {
        super.onStop()
        save()
        Cloud.flush(this)   // manda o progresso para a nuvem antes de sair
        release()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION)
        }
    }

    // ---------- player ----------
    private fun initPlayer() {
        if (player != null) return
        val af = Store.antiFreeze(this)
        val http = DefaultHttpDataSource.Factory()
            .setUserAgent(UA)
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15000)
            .setReadTimeoutMs(25000)
        // seletor de faixas: com o anti-travas, limita a resolução (só age em vídeos que têm várias qualidades)
        val ts = DefaultTrackSelector(this)
        val tsb = ts.buildUponParameters().setViewportSizeToPhysicalDisplaySize(this, true)
        if (af) {
            when (level) {
                1 -> tsb.setMaxVideoSize(1280, 720)
                2 -> tsb.setMaxVideoSize(854, 480)
            }
            // troca inteligente, estágio 2: limite gradual de resolução (só age em vídeos com várias qualidades)
            if (smartStage >= 2 && level == 0) tsb.setMaxVideoSize(1280, 720)
        }
        ts.setParameters(tsb)
        val rf = DefaultRenderersFactory(this)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF)
            .setEnableDecoderFallback(true)       // se o decodificador falhar, tenta outro em vez de parar
            .setAllowedVideoJoiningTimeMs(2000)
        if (af) rf.forceEnableMediaCodecAsynchronousQueueing()   // menos quadros perdidos em TV box fraca
        if (smartStage == 1) rf.setMediaCodecSelector { mime, secure, tunneling ->
            // troca inteligente, estágio 1: se o aparelho tem 2 ou mais decodificadores de hardware, usa o próximo primeiro
            // (o anterior fica de reserva e o fallback continua ligado)
            val all = MediaCodecSelector.DEFAULT.getDecoderInfos(mime, secure, tunneling)
            val hw = all.filter { it.hardwareAccelerated }
            if (mime.startsWith("video/") && hw.size > 1) hw.drop(1) + hw.first() + all.filter { !it.hardwareAccelerated } else all
        }
        // vindo da prévia da aba Canais: adota o player que já está tocando (sem recarregar o canal)
        val adopted: ExoPlayer? = if (kind == K_LIVE && (!af || (level == 0 && smartStage == 0))) PlayerHandoff.take(url) else null
        val p = adopted ?: ExoPlayer.Builder(this)
            .setRenderersFactory(rf)
            .setTrackSelector(ts)
            .setLoadControl(loadControl(af))
            .setMediaSourceFactory(DefaultMediaSourceFactory(http))
            .setHandleAudioBecomingNoisy(true)
            .build()
        p.addAnalyticsListener(object : AnalyticsListener {
            override fun onDroppedVideoFrames(eventTime: AnalyticsListener.EventTime, droppedFrames: Int, elapsedMs: Long) {
                // muitos quadros perdidos em pouco tempo = o aparelho não está dando conta da imagem
                if (droppedFrames >= 40 && elapsedMs in 1..10000 && SystemClock.uptimeMillis() - lastSeekAt > 3000) noteTrouble()
            }
        })
        p.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                val net = error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
                    error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ||
                    error.errorCode == PlaybackException.ERROR_CODE_IO_UNSPECIFIED ||
                    error.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS
                if (kind != K_LIVE && Store.antiFreeze(this@PlayerActivity) && net && retries < 3) {
                    // queda de conexão no filme/série: volta sozinho do ponto onde parou
                    retries++
                    val at = p.currentPosition
                    err.text = "Reconectando…"
                    err.visibility = View.VISIBLE
                    retryRun?.let { ui.removeCallbacks(it) }
                    val r = Runnable {
                        if (player === p) {
                            p.setMediaItem(cands[idx], if (at > 0) at else C.TIME_UNSET)
                            p.prepare()
                            p.playWhenReady = true
                        }
                    }
                    retryRun = r
                    ui.postDelayed(r, 1500)
                } else if (idx + 1 < cands.size) {
                    // próximo servidor: continua do ponto onde estava (filme/série)
                    val at = if (kind != K_LIVE && p.currentPosition > 0) p.currentPosition else C.TIME_UNSET
                    if (is1080()) showSmartNotice("1080p instável — a mudar de servidor...")
                    idx++
                    prevState = Player.STATE_IDLE
                    startCand(p, at)
                } else if (kind == K_LIVE && liveTries < LIVE_RETRIES) {
                    // todos os formatos do link falharam: reconecta o MESMO canal, só com um aviso discreto no canto
                    liveTries++
                    idx = 0
                    showSignal("Reconectando sinal… $liveTries/$LIVE_RETRIES")
                    retryRun?.let { ui.removeCallbacks(it) }
                    val r = Runnable { retryRun = null; if (player === p) startCand(p, C.TIME_UNSET) }
                    retryRun = r
                    ui.postDelayed(r, 1200)
                } else if (kind == K_LIVE && switchToBackup(p)) {
                    // esgotou as 3 reconexões: já está no link reserva do mesmo canal
                } else if (smartSwitch(true)) {
                    // 1080p com erro de mídia/decodificador: já está trocando o modo de reprodução (aviso na tela)
                } else {
                    if (kind == K_LIVE) liveGiveUp(p)
                    else {
                        err.text = "Não foi possível reproduzir.\n" + (error.message ?: "")
                        err.visibility = View.VISIBLE
                    }
                }
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) { vidW = videoSize.width; vidH = videoSize.height }
            }

            override fun onTracksChanged(tracks: Tracks) {
                if (kind == K_LIVE && liveBar.visibility == View.VISIBLE) liveTech.text = techText()
            }

            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                if (reason == Player.DISCONTINUITY_REASON_SEEK || reason == Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT) lastSeekAt = SystemClock.uptimeMillis()
            }

            override fun onPlaybackStateChanged(state: Int) {
                // parou para carregar no meio da reprodução (não foi seek): conta como travada
                if (state == Player.STATE_BUFFERING && prevState == Player.STATE_READY && p.playWhenReady &&
                    SystemClock.uptimeMillis() - lastSeekAt > 3000) noteTrouble()
                prevState = state
                if (state == Player.STATE_READY) {
                    // o novo servidor/player ficou pronto: o aviso de troca some e a reprodução segue do mesmo ponto
                    err.visibility = View.GONE
                    smartNotice = false
                    ui.removeCallbacks(hideNotice)
                    retries = 0
                    slowRun?.let { ui.removeCallbacks(it) }
                    slowRun = null
                    if (this@PlayerActivity::sigTv.isInitialized && sigTv.visibility == View.VISIBLE) hideSignal(if (sigBackup) 4000 else 1200)
                }
                if (state == Player.STATE_ENDED && kind != K_LIVE) {
                    save()
                    val nx = nextEpisode()
                    // último episódio da última temporada: a série fica "Concluída" neste perfil
                    if (kind == K_SERIES && nx == null && Session.queueKey.isNotEmpty()) {
                        Store.setSeriesDone(this@PlayerActivity, Session.info?.id ?: "", Session.queueKey, true)
                        Session.dirty = true
                    }
                    if (nx != null && !nextDismissed) {
                        // acabou o episódio: NÃO passa sozinho; o cartão fica na tela esperando o usuário apertar OK
                        if (nextBtn.visibility != View.VISIBLE) showNext(nx, 0L, 20_000L)
                        else updateNextProgress(0L, 20_000L, false)
                        nextBtn.requestFocus()
                    } else finish()
                }
            }
        })
        view.player = p
        view.resizeMode = modes[aspect]
        player = p
        idx = if (resumeIdx in cands.indices) resumeIdx else 0
        resumeIdx = -1
        prevState = Player.STATE_IDLE
        val saved = if (kind != K_LIVE) Store.getPos(this, key) else 0L
        val startPos = when {
            resumeAt != C.TIME_UNSET -> resumeAt
            saved > 10_000 -> saved
            else -> C.TIME_UNSET
        }
        resumeAt = C.TIME_UNSET
        if (adopted != null) {
            adopted.volume = 1f
            adopted.playWhenReady = true
            idx = cands.indexOfFirst { it.localConfiguration?.uri?.toString() == url }.let { if (it < 0) 0 else it }
            triedIdx.add(idx)
            prevState = adopted.playbackState
        } else startCand(p, startPos)
        ui.postDelayed(ticker, 500)
        ui.removeCallbacks(sleepRun)
        ui.postDelayed(sleepRun, 1000)
        if (kind == K_LIVE) showBanner()
    }

    /** Buffer do anti-travas: quanto maior o nível, mais vídeo guarda antes de tocar e depois de uma travada. */
    private fun loadControl(af: Boolean): DefaultLoadControl {
        val b = DefaultLoadControl.Builder()
        if (!af) {
            // anti-travas desligado: abre o mais rápido possível
            if (kind == K_LIVE) b.setBufferDurationsMs(6000, 30000, 700, 2500) else b.setBufferDurationsMs(15000, 60000, 1000, 3000)
            return b.build()
        }
        // troca inteligente, estágio 1 em diante: no mínimo o buffer equilibrado (nível 2 de 3), sem estourar a memória
        val lv = maxOf(level, if (smartStage >= 1) 1 else 0).coerceIn(0, 2)
        if (kind == K_LIVE) {
            val min = intArrayOf(25000, 30000, 40000)[lv]
            val max = intArrayOf(50000, 60000, 70000)[lv]
            b.setBufferDurationsMs(min, max, intArrayOf(2500, 3500, 5000)[lv], intArrayOf(5000, 7000, 10000)[lv])
        } else {
            val min = intArrayOf(25000, 40000, 60000)[lv]
            val max = intArrayOf(60000, 90000, 120000)[lv]
            b.setBufferDurationsMs(min, max, intArrayOf(2500, 4000, 6000)[lv], intArrayOf(5000, 8000, 12000)[lv])
        }
        // limite de memória: nunca passa de ~35% da memória do app (evita fechar o app em TV box fraca)
        val heap = Runtime.getRuntime().maxMemory()
        val mb = intArrayOf(48, 64, 80)[lv].toLong() * 1024 * 1024
        b.setTargetBufferBytes(minOf(mb, heap * 35 / 100).toInt())
        // ao vivo: prioriza o tempo de buffer (25–50 s) em vez do tamanho; em aparelho com pouca memória volta a respeitar o limite em bytes
        b.setPrioritizeTimeOverSizeThresholds(kind == K_LIVE && heap >= 192L * 1024 * 1024)
        b.setBackBuffer(if (kind == K_LIVE) 0 else 10000, false)
        return b.build()
    }

    /** Anota uma travada ou uma rajada de quadros perdidos; 3 em 1 minuto reforçam o anti-travas sozinho. */
    private fun noteTrouble() {
        if (!Store.antiFreeze(this)) return
        val now = SystemClock.uptimeMillis()
        troubles.add(now)
        troubles.removeAll { now - it > 60000 }
        if (troubles.size >= 3) {
            if (is1080()) {
                when {
                    // acabaram as trocas automáticas deste episódio: cai no anti-travas por nível (como antes)
                    smartCount >= SMART_MAX -> { troubles.clear(); escalate(false) }
                    // trocou há pouco: espera o cooldown antes de trocar de novo (evita ficar trocando sem parar)
                    now - lastSmartAt < SMART_COOLDOWN_MS -> { }
                    else -> smartSwitch(false)
                }
            } else {
                troubles.clear()
                escalate(false)
            }
        }
    }

    /** Aviso discreto no canto da tela (sem pop-up de erro). Some sozinho quando o canal volta a tocar. */
    private fun showSignal(msg: String, backup: Boolean = false) {
        sigBackup = backup
        sigTv.text = msg
        sigTv.visibility = View.VISIBLE
        sigTv.bringToFront()
        ui.removeCallbacks(hideSig)
        ui.postDelayed(hideSig, 30_000)   // segurança: some mesmo se o canal nunca voltar
    }

    private fun hideSignal(delayMs: Long) {
        ui.removeCallbacks(hideSig)
        if (delayMs <= 0) hideSig.run() else ui.postDelayed(hideSig, delayMs)
    }

    /**
     * Outras formas de o canal "parar" sem dar erro: imagem congelada com o player pronto (posição não anda),
     * transmissão que terminou (STATE_ENDED) e player parado em IDLE sem nenhuma tentativa em andamento.
     */
    private fun liveStallCheck(p: ExoPlayer) {
        val now = SystemClock.uptimeMillis()
        val st = p.playbackState
        // 1) pronto e "tocando", mas a posição não anda
        if (st == Player.STATE_READY && p.playWhenReady) {
            val pos = p.currentPosition
            if (pos != lastPos) { lastPos = pos; posSince = now }
            else if (now - posSince > 8000L) { posSince = now; liveRecover(p) }
        } else { lastPos = -1L; posSince = now }
        // 2) a transmissão acabou (lista/servidor encerrou o fluxo)
        if (st == Player.STATE_ENDED) {
            if (endedSince == 0L) endedSince = now
            else if (now - endedSince > 1500L) { endedSince = 0L; liveRecover(p) }
        } else endedSince = 0L
        // 3) parado em IDLE, querendo tocar, e ninguém tentando de novo
        if (st == Player.STATE_IDLE && p.playWhenReady && retryRun == null && slowRun == null && smartRun == null) {
            if (idleSince == 0L) idleSince = now
            else if (now - idleSince > 5000L) { idleSince = 0L; liveRecover(p) }
        } else idleSince = 0L
    }

    /** Tudo falhou: em vez de deixar o canal parado, avisa no canto e começa uma nova rodada (link principal e reservas) em 15 s, sem parar. */
    private fun liveGiveUp(p: ExoPlayer) {
        showSignal("Sem sinal — tentando de novo em 15 s…")
        slowRun?.let { ui.removeCallbacks(it) }
        val r = Runnable {
            slowRun = null
            if (player === p && kind == K_LIVE) {
                liveTries = 0
                triedKeys.clear()
                Session.catalog?.byKey?.get(key)?.let { url = it.url }   // volta ao link principal
                buildCands()
                prevState = Player.STATE_IDLE
                lastSeekAt = SystemClock.uptimeMillis()
                showSignal("Reconectando sinal…")
                startCand(p, C.TIME_UNSET)
            }
        }
        slowRun = r
        ui.postDelayed(r, 15_000L)
    }

    /** Canal preso carregando: reconecta o mesmo link até [LIVE_RETRIES] vezes; esgotado, vai para o link reserva. */
    private fun liveRecover(p: ExoPlayer) {
        if (liveTries < LIVE_RETRIES) {
            liveTries++
            showSignal("Reconectando sinal… $liveTries/$LIVE_RETRIES")
            lastSeekAt = SystemClock.uptimeMillis()   // a reconexão em si não conta como travada
            prevState = Player.STATE_IDLE
            startCand(p, C.TIME_UNSET)   // mesmo stream; prepare() + play() sem fechar a tela
        } else if (!switchToBackup(p)) {
            liveGiveUp(p)
        }
    }

    /**
     * Troca para outra fonte do MESMO canal (nome-base igual na lista, ignorando FHD/HD/SD/4K/H265/[ALT]/[RESERVA]/servidor).
     * Mantém o canal na tela (número, nome, favoritos); só o link de reprodução muda. false = não há mais link reserva.
     */
    private fun switchToBackup(p: ExoPlayer): Boolean {
        if (kind != K_LIVE) return false
        val cat = Session.catalog
        val cur = cat?.byKey?.get(key)
        triedKeys.add(key)
        val alt = ChannelBackup.next(cat, cur, triedKeys) ?: return false
        triedKeys.add(alt.key)
        url = alt.url
        buildCands()
        liveTries = 0
        bufSince = 0L
        readySince = 0L
        prevState = Player.STATE_IDLE
        lastSeekAt = SystemClock.uptimeMillis()
        showSignal("Alternado para sinal reserva", true)
        err.visibility = View.GONE
        startCand(p, C.TIME_UNSET)
        liveTech.text = techText()
        return true
    }

    /** Vídeo em 1080p (ou maior) tocando agora. */
    private fun is1080(): Boolean = vidH >= 1000 || vidW >= 1800

    /** Aviso de troca no centro da tela (o mesmo componente do erro); some sozinho quando o player volta ao STATE_READY. */
    private fun showSmartNotice(msg: String) {
        smartNotice = true
        err.text = msg
        err.visibility = View.VISIBLE
        err.bringToFront()
        ui.removeCallbacks(hideNotice)
        ui.postDelayed(hideNotice, 25_000)   // segurança: some mesmo se nunca chegar a STATE_READY
    }

    /**
     * Troca inteligente em 1080p. Ordem: 1) próximo servidor de [cands] (mesma posição, mesmo player);
     * 2) sem outro servidor: recria o ExoPlayer na mesma PlayerView, no mesmo ponto, com ajustes progressivos
     * (estágio 1: buffer equilibrado + decodificador alternativo; estágio 2: limite de 720p). [force] ignora o cooldown (erro).
     * Devolve true se trocou.
     */
    private fun smartSwitch(force: Boolean): Boolean {
        val p = player ?: return false
        if (!Store.antiFreeze(this) || !is1080()) return false
        val now = SystemClock.uptimeMillis()
        if (smartCount >= SMART_MAX) return false
        if (!force && now - lastSmartAt < SMART_COOLDOWN_MS) return false
        val nextIdx = (idx + 1 until cands.size).firstOrNull { it !in triedIdx }
        if (nextIdx == null && smartStage >= 2) return false   // já tentou tudo
        smartCount++
        lastSmartAt = now
        troubles.clear()
        lastSeekAt = now        // a própria troca (carregando de novo) não conta como travada
        if (nextIdx != null) {
            val at = if (kind == K_LIVE) C.TIME_UNSET else p.currentPosition
            showSmartNotice("1080p instável — a mudar de servidor...")
            idx = nextIdx
            prevState = Player.STATE_IDLE
            startCand(p, at)
            return true
        }
        smartStage++
        showSmartNotice("1080p pesado — a mudar modo de reprodução/decodificador...")
        smartRun?.let { ui.removeCallbacks(it) }
        val r = Runnable {
            smartRun = null
            if (player === p) {
                restartPlayer()   // mesma tela e mesma PlayerView, volta do ponto exato (currentPosition)
                showSmartNotice("1080p pesado — a mudar modo de reprodução/decodificador...")
                if (smartStage >= 2) Toast.makeText(this, "Qualidade limitada a 720p. Em Opções › Anti-travas você volta ao 1080p ou escolhe outra qualidade.", Toast.LENGTH_LONG).show()
            }
        }
        smartRun = r
        ui.postDelayed(r, 150)    // dá tempo de o aviso aparecer antes de recriar o player
        return true
    }

    /** Sobe um nível do anti-travas (mais buffer e, em vídeos com várias qualidades, resolução menor) e recria o player no mesmo ponto. */
    private fun escalate(manual: Boolean) {
        val now = SystemClock.uptimeMillis()
        if (level >= 2) {
            if (manual) Toast.makeText(this, "O anti-travas já está no máximo.", Toast.LENGTH_LONG).show()
            return
        }
        if (!manual && now - lastEsc < 40000) return
        lastEsc = now
        level++
        Store.setAntiLevel(this, level)
        Toast.makeText(this, "Anti-travas reforçado (nível " + (level + 1) + " de 3): mais buffer" +
            (if (level == 1) " e até 720p." else " e até 480p."), Toast.LENGTH_LONG).show()
        restartPlayer()
    }

    private fun restartPlayer() {
        val p = player ?: return
        resumeAt = if (kind == K_LIVE) C.TIME_UNSET else p.currentPosition
        resumeIdx = idx
        release()
        initPlayer()
    }

    private fun antiMenu(): List<Pair<String, () -> Unit>> {
        val af = Store.antiFreeze(this)
        val items = ArrayList<Pair<String, () -> Unit>>()
        items.add(Pair(if (af) "Reforçar (mais buffer e qualidade menor)" else "Ligar o anti-travas", {
            closePanels()
            if (!af) { Store.setAntiFreeze(this, true); restartPlayer() } else escalate(true)
        }))
        if (af && level > 0) items.add(Pair("Voltar ao padrão (nível 1)", {
            closePanels()
            level = 0
            Store.setAntiLevel(this, 0)
            restartPlayer()
        }))
        if (smartStage > 0) items.add(Pair("Voltar para 1080p (sem limite da troca inteligente)", {
            closePanels()
            smartStage = 0
            smartCount = 0
            lastSmartAt = 0L
            restartPlayer()
        }))
        if (af) items.add(Pair("Escolher outra qualidade…", { showMenu("Qualidade", videoMenu()) }))
        if (af) items.add(Pair("Desligar o anti-travas", {
            closePanels()
            Store.setAntiFreeze(this, false)
            restartPlayer()
        }))
        items.add(Pair("Voltar", { openOptions() }))
        return items
    }

    private fun startCand(p: ExoPlayer, pos: Long) {
        triedIdx.add(idx)
        var mi = cands[idx]
        if (kind == K_LIVE && Store.antiFreeze(this)) {
            // ao vivo (HLS): fica um pouco mais atrás do ao vivo e não acelera para alcançar (menos engasgo)
            mi = mi.buildUpon().setLiveConfiguration(
                MediaItem.LiveConfiguration.Builder()
                    .setTargetOffsetMs(10000L + 5000L * level)
                    .setMinPlaybackSpeed(1f)
                    .setMaxPlaybackSpeed(1f)
                    .build()
            ).build()
        }
        p.setMediaItem(mi, pos)
        p.prepare()
        p.playWhenReady = true
    }

    private fun release() {
        ui.removeCallbacks(ticker)
        ui.removeCallbacks(pauseInfoRun)
        ui.removeCallbacks(sleepRun)
        // nada pendente do player antigo pode disparar no novo (evita temporizadores duplicados e vazamento)
        ui.removeCallbacks(fillRun)
        ui.removeCallbacks(hideNotice)
        ui.removeCallbacks(hideSig)
        slowRun?.let { ui.removeCallbacks(it) }
        slowRun = null
        smartRun?.let { ui.removeCallbacks(it) }
        smartRun = null
        retryRun?.let { ui.removeCallbacks(it) }
        retryRun = null
        bufSince = 0L
        closeStill()
        view.player = null
        player?.release()
        player = null
    }

    private fun save() {
        val p = player ?: return
        if (kind == K_LIVE) return
        val pos = p.currentPosition
        val dur = p.duration
        if (dur > 0 && pos > dur * 0.95) {
            Store.removeHist(this, key)
            Store.setWatched(this, key, true)
            // série: o "Continuar assistindo" passa a mostrar o próximo episódio
            val nx = nextEpisode()
            if (nx != null) {
                Store.putHist(this, Hist(nx.key, Session.queueTitle + " – T" + nx.season + " E" + nx.num, Session.queuePoster,
                    nx.url, K_SERIES, 1000L, 0L, System.currentTimeMillis(), Session.queueKey))
            }
            Session.dirty = true
            return
        }
        if (pos < 10_000) return
        val sk = if (kind == K_SERIES) Session.queueKey else ""
        Store.putHist(this, Hist(key, title, poster, url, kind, pos, if (dur > 0) dur else 0L, System.currentTimeMillis(), sk))
        Store.setWatched(this, key, false)
        Session.dirty = true
    }

    // ---------- barra de controle ----------
    private fun updateControls(p: ExoPlayer) {
        pausedTv.visibility = if (!p.playWhenReady) View.VISIBLE else View.INVISIBLE
        val pos = p.currentPosition
        val dur = p.duration
        curTv.text = Ui.fmtTime(pos)
        if (dur > 0) {
            durTv.text = Ui.fmtTime(dur)
            seekBar.progress = (pos * 1000 / dur).toInt()
        } else {
            durTv.text = "ao vivo"
            seekBar.progress = 0
        }
    }

    private fun showControls() {
        val p = player ?: return
        updateControls(p)
        controls.visibility = View.VISIBLE
        ui.removeCallbacks(hideControls)
        ui.postDelayed(hideControls, 4000)
    }

    private fun flashHint(t: String) {
        seekHint.text = t
        seekHint.visibility = View.VISIBLE
        ui.removeCallbacks(hideHint)
        ui.postDelayed(hideHint, 900)
    }

    private fun seek(d: Long) {
        val p = player ?: return
        val dur = p.duration
        var t = p.currentPosition + d
        if (t < 0) t = 0
        if (dur > 0 && t > dur - 500) t = dur - 500
        p.seekTo(t)
        flashHint(if (d > 0) "▶▶  +10s" else "◀◀  −10s")
        showControls()
    }

    private fun togglePlay() {
        val p = player ?: return
        if (p.isPlaying) {
            p.pause()
            flashHint("❚❚  Pausado")
            showPauseTag()
            ui.removeCallbacks(pauseInfoRun)
            ui.postDelayed(pauseInfoRun, 10_000)
        } else {
            p.play()
            flashHint("▶  Reproduzindo")
            hidePauseInfo()
        }
        showControls()
    }

    /** Ao pausar: mostra embaixo à esquerda qual série (ou filme) e episódio está passando. */
    private fun showPauseTag() {
        fillInfo()
        tagTitle.text = titleTv.text
        tagEp.text = epTv.text
        tagEp.visibility = if (epTv.text.isEmpty()) View.GONE else View.VISIBLE
        controls.visibility = View.VISIBLE
        pauseTag.visibility = View.VISIBLE
    }

    /** Depois de uns 10 s pausado, a etiqueta some e aparece o bloco grande (título, episódio e sinopse). */
    private fun showPauseInfo() {
        val p = player ?: return
        pauseTag.visibility = View.GONE
        fillInfo()
        updateControls(p)
        controls.visibility = View.VISIBLE
        topInfo.alpha = 0f
        topInfo.visibility = View.VISIBLE
        topInfo.animate().alpha(1f).setDuration(350).start()
    }

    private fun hidePauseInfo() {
        ui.removeCallbacks(pauseInfoRun)
        topInfo.animate().cancel()
        topInfo.visibility = View.GONE
        pauseTag.visibility = View.GONE
    }

    // ---------- próximo episódio ----------
    private fun nextEpisode(): Episode? {
        if (kind != K_SERIES) return null
        val q = Session.queue
        val i = q.indexOfFirst { it.key == key }
        return if (i >= 0 && i + 1 < q.size) q[i + 1] else null
    }

    /** O cartão aparece um pouco antes do fim (proporcional à duração: 20 a 45 s) e acompanha o tempo que falta. */
    private fun checkNext(p: ExoPlayer) {
        if (kind != K_SERIES || nextDismissed) return
        val dur = p.duration
        if (dur <= 0) return
        val left = dur - p.currentPosition
        val lead = (dur / 40).coerceIn(20_000L, 45_000L)
        if (nextBtn.visibility == View.VISIBLE) {
            // voltou no vídeo: o cartão some sozinho e reaparece quando chegar perto do fim de novo
            if (left > lead + 3_000) { hideNext(); return }
            updateNextProgress(left, lead, true)
            return
        }
        val nx = nextEpisode()
        if (nx != null && left < lead && p.currentPosition > 10_000) showNext(nx, left, lead)
    }

    private fun buildNextCard(): View {
        val c = this
        val card = LinearLayout(c)
        card.orientation = LinearLayout.HORIZONTAL
        card.gravity = Gravity.CENTER_VERTICAL
        card.setPadding(Ui.dp(c, 10f), Ui.dp(c, 10f), Ui.dp(c, 16f), Ui.dp(c, 10f))
        val bgd = GradientDrawable().apply {
            cornerRadius = Ui.dp(c, 16f).toFloat()
            setColor(0xEB12151C.toInt())
            setStroke(Ui.dp(c, 2f), 0x33FFFFFF)
        }
        card.background = bgd
        card.isFocusable = true
        card.isClickable = true
        card.elevation = Ui.dp(c, 12f).toFloat()

        // miniatura do próximo episódio com o ▶ no centro
        val thumbBox = FrameLayout(c)
        thumbBox.clipToOutline = true
        val rr = Ui.dp(c, 10f).toFloat()
        thumbBox.outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, rr) }
        }
        nextThumb = ImageView(c)
        nextThumb.scaleType = ImageView.ScaleType.CENTER_CROP
        nextThumb.setBackgroundColor(0xFF1B1F2A.toInt())
        thumbBox.addView(nextThumb, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        val play = TextView(c)
        play.text = "▶"
        play.textSize = 17f
        play.setTextColor(Color.WHITE)
        play.gravity = Gravity.CENTER
        play.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0x99000000.toInt()) }
        thumbBox.addView(play, FrameLayout.LayoutParams(Ui.dp(c, 40f), Ui.dp(c, 40f), Gravity.CENTER))
        card.addView(thumbBox, LinearLayout.LayoutParams(Ui.dp(c, 150f), Ui.dp(c, 84f)))

        val col = LinearLayout(c)
        col.orientation = LinearLayout.VERTICAL
        nextTag = Ui.text(c, "Próximo episódio", 12f, true, 0xFFB7BCCB.toInt())
        nextName = Ui.text(c, "", 16f, true, Color.WHITE)
        nextName.maxLines = 2
        nextName.ellipsize = android.text.TextUtils.TruncateAt.END
        nextSub = Ui.text(c, "", 13f, false, 0xFFD7DAE4.toInt())
        val track = FrameLayout(c)
        track.background = Ui.rect(c, 0x33FFFFFF, 3f)
        nextFill = View(c)
        nextFill.background = Ui.rect(c, Ui.ACC, 3f)
        nextFill.pivotX = 0f
        nextFill.scaleX = 0f
        track.addView(nextFill, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        val hint = Ui.text(c, "OK assistir agora   ·   Voltar cancelar", 11f, false, 0xFF8D93A3.toInt())
        col.addView(nextTag)
        col.addView(nextName, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { topMargin = Ui.dp(c, 2f) })
        col.addView(nextSub, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { topMargin = Ui.dp(c, 2f) })
        col.addView(track, LinearLayout.LayoutParams(Ui.MATCH, Ui.dp(c, 4f)).apply { topMargin = Ui.dp(c, 8f) })
        col.addView(hint, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { topMargin = Ui.dp(c, 6f) })
        card.addView(col, LinearLayout.LayoutParams(Ui.dp(c, 250f), Ui.WRAP).apply { leftMargin = Ui.dp(c, 14f) })

        card.setOnFocusChangeListener { v, f ->
            bgd.setStroke(Ui.dp(c, 2f), if (f) Color.WHITE else 0x33FFFFFF)
            v.animate().scaleX(if (f) 1.04f else 1f).scaleY(if (f) 1.04f else 1f).setDuration(160).start()
        }
        card.setOnClickListener { playNext() }
        return card
    }

    private fun fillNext(nx: Episode) {
        val cur = Session.queue.firstOrNull { it.key == key }
        nextTag.text = if (cur != null && cur.season != nx.season) "Próxima temporada" else "Próximo episódio"
        nextName.text = "T" + nx.season + " E" + nx.num + (if (nx.title.isNotBlank()) "  ·  " + nx.title else "")
        val img = nx.poster.ifEmpty { Session.queuePoster }
        if (img.isNotEmpty()) nextThumb.load(Img.thumb(img)) { crossfade(200) } else nextThumb.setImageDrawable(null)
        nextSaved = Store.getPos(this, nx.key)   // já começou a ver? o cartão avisa e o episódio continua de onde parou
    }

    private fun updateNextProgress(left: Long, lead: Long, animate: Boolean) {
        val sec = ((left + 999) / 1000).coerceAtLeast(0)
        val resume = if (nextSaved > 10_000) "Continua de " + Ui.fmtTime(nextSaved) + "  ·  " else ""
        nextSub.text = resume + "Aperte OK para assistir"
        val f = (1f - left.toFloat() / lead).coerceIn(0f, 1f)
        nextFill.animate().cancel()
        if (animate) nextFill.animate().scaleX(f).setDuration(500).setInterpolator(android.view.animation.LinearInterpolator()).start()
        else nextFill.scaleX = f
    }

    private fun showNext(nx: Episode, left: Long, lead: Long) {
        fillNext(nx)
        updateNextProgress(left, lead, false)
        nextBtn.animate().cancel()
        nextBtn.alpha = 0f
        nextBtn.translationY = Ui.dp(this, 24f).toFloat()
        nextBtn.visibility = View.VISIBLE
        nextBtn.animate().alpha(1f).translationY(0f).setDuration(320)
            .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
        nextBtn.requestFocus()
    }

    private fun hideNext() {
        nextBtn.animate().cancel()
        nextFill.animate().cancel()
        nextBtn.alpha = 1f
        nextBtn.translationY = 0f
        nextBtn.visibility = View.GONE
    }

    private fun playNext() {
        val e = nextEpisode() ?: return
        playEpisode(e)
    }

    private fun playEpisode(e: Episode) {
        if (switching) return
        switching = true
        ui.postDelayed({ switching = false }, 2000)
        hidePauseInfo()
        save()
        hideNext()
        key = e.key
        title = Session.queueTitle + " – T" + e.season + " E" + e.num
        poster = e.poster.ifEmpty { Session.queuePoster }
        url = e.url
        fillInfo()
        buildCands()
        nextDismissed = false
        val pos = Store.getPos(this, key)
        player?.let { startCand(it, if (pos > 10_000) pos else C.TIME_UNSET) }
        flashHint("▶  " + title)
    }

    // ---------- "Você ainda está assistindo?" (modo 1 e modo 2) ----------
    private fun closeStill() {
        ui.removeCallbacks(stillRun)
        try { stillDialog?.dismiss() } catch (e: Exception) { }
        stillDialog = null
        stillCount = null
    }

    /** mode 1 = terminou o episódio · mode 2 = Modo Sono. Um aviso por vez, os dois temporizadores não se misturam. */
    private fun askStillWatching(mode: Int) {
        if (stillDialog != null || isFinishing) return
        val nx = if (mode == 1) nextEpisode() else null
        val d = android.app.Dialog(this)
        d.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        d.setCancelable(false)
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.gravity = Gravity.CENTER_HORIZONTAL
        box.setPadding(Ui.dp(this, 36f), Ui.dp(this, 28f), Ui.dp(this, 36f), Ui.dp(this, 28f))
        box.background = Ui.rect(this, 0xF2181A1F.toInt(), 20f)
        val t = Ui.text(this, if (mode == 1) "Você ainda está assistindo?" else "Modo Sono: Você ainda está assistindo?", 24f, true, Color.WHITE)
        t.gravity = Gravity.CENTER
        box.addView(t)
        val sub = Ui.text(this,
            if (nx != null) "Próximo: T" + nx.season + " E" + nx.num + (if (nx.title.isNotBlank()) " – " + nx.title else "")
            else "O vídeo foi pausado.", 16f, false, 0xFFC9C9D0.toInt())
        sub.gravity = Gravity.CENTER
        sub.setPadding(0, Ui.dp(this, 8f), 0, Ui.dp(this, 10f))
        box.addView(sub)
        val cnt = Ui.text(this, "2:00", 44f, true, Color.WHITE)
        cnt.gravity = Gravity.CENTER
        box.addView(cnt)
        val hint = Ui.text(this, "Sem resposta, o app será encerrado para a TV poder desligar.", 13f, false, 0xFF9A9AA2.toInt())
        hint.gravity = Gravity.CENTER
        hint.setPadding(0, Ui.dp(this, 4f), 0, Ui.dp(this, 16f))
        box.addView(hint)
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER
        val primary = Ui.heroBtn(this, if (mode == 1) "Próximo Episódio" else "Continuar Assistindo", true) {
            closeStill()
            if (mode == 1) playNext() else {
                sleepElapsedMs = 0
                player?.play()
            }
        }
        val secondary = Ui.heroBtn(this, if (mode == 1) "Sair" else "Desligar Agora", false) {
            closeStill()
            if (mode == 1) finish() else encerrarEDesligarTV()
        }
        row.addView(primary)
        row.addView(secondary, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { leftMargin = Ui.dp(this@PlayerActivity, 16f) })
        box.addView(row)
        d.setContentView(box)
        d.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        d.window?.setDimAmount(0.75f)
        d.window?.setLayout(Ui.dp(this, 640f), ViewGroup.LayoutParams.WRAP_CONTENT)
        // apertar qualquer tecla do controle mostra que você está acordado: a contagem recomeça
        d.setOnKeyListener { _, _, ev ->
            if (ev.action == KeyEvent.ACTION_DOWN) stillRemain = 120
            false
        }
        stillDialog = d
        stillCount = cnt
        stillRemain = 120
        d.show()
        primary.requestFocus()
        ui.post(stillRun)
    }

    /** Para tudo, solta a tela e devolve o controle ao Android (a TV/aparelho suspende sozinho e desliga a TV via HDMI-CEC). */
    private fun encerrarEDesligarTV() {
        ui.removeCallbacks(sleepRun)
        ui.removeCallbacks(stillRun)
        try { save() } catch (e: Exception) { }
        try {
            player?.pause()
            player?.clearMediaItems()
        } catch (e: Exception) { }
        release()
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // serviço de acessibilidade ligado: apaga a tela na hora; senão vai para a tela inicial
        DeviceBridge(this).dormirDispositivo()
        finishAffinity()
    }

    // ---------- canais ao vivo ----------
    private fun liveList(): List<Item> =
        Session.liveGroups().firstOrNull { it.first == grp }?.second ?: Session.catalog?.live ?: emptyList()

    private fun zap(d: Int) {
        val list = liveList()
        if (list.isEmpty()) return
        var i = list.indexOfFirst { it.key == key }
        i = if (i < 0) 0 else (i + d + list.size) % list.size
        playItem(list[i])
    }

    private fun playItem(x: Item) {
        key = x.key
        title = x.title
        poster = x.poster
        url = x.url
        kind = x.kind
        buildCands()
        err.visibility = View.GONE
        // canal novo (zapping): zera reconexões e a lista de links reserva já usados
        liveTries = 0
        triedKeys.clear()
        sigBackup = false
        slowRun?.let { ui.removeCallbacks(it) }
        slowRun = null
        hideSignal(0)
        player?.let { startCand(it, C.TIME_UNSET) }
        Session.info?.id?.let { Store.setLastLive(this, it, key, grp) }
        showBanner()
    }

    private fun showBanner() {
        val n = Session.liveNumber(key)
        liveNum.text = if (n > 0) n.toString() else "TV"
        liveName.text = title
        liveTech.text = techText()
        liveNow.text = ""
        liveNext.text = ""
        liveProgRow.visibility = View.GONE
        if (poster.isNotEmpty()) liveLogo.load(poster) { size(180, 180); crossfade(false) } else liveLogo.setImageDrawable(null)
        liveClock.text = SimpleDateFormat("EEE dd   HH:mm", Locale.getDefault()).format(Date()).uppercase()
        liveBar.visibility = View.VISIBLE
        ui.removeCallbacks(hideBanner)
        ui.postDelayed(hideBanner, 8000)
        val inf = Session.info
        val x = Session.catalog?.byKey?.get(key)
        if (inf != null && inf.type == "xtream" && x != null) {
            val k = key
            Net.extra.execute {
                try {
                    val e = Loader.epgList(inf, x, 3)
                    ui.post { if (k == key) showLiveEpg(e) }
                } catch (ex: Exception) {
                }
            }
        }
    }

    private fun showLiveEpg(e: List<EpgNow>) {
        val nowSec = System.currentTimeMillis() / 1000
        val cur = e.firstOrNull { it.isNow(nowSec) } ?: e.firstOrNull()
        if (cur != null) {
            liveNow.text = cur.title
            if (cur.start > 0 && cur.end > cur.start) {
                liveProg.progress = cur.progress(nowSec)
                liveStart.text = hm.format(Date(cur.start * 1000))
                liveEnd.text = hm.format(Date(cur.end * 1000))
                liveProgRow.visibility = View.VISIBLE
            }
        }
        val i = if (cur != null) e.indexOf(cur) else -1
        liveNext.text = e.getOrNull(i + 1)?.title ?: ""
    }

    /** Qualidade e áudio atuais do canal (ex.: 1080p • AAC • Estéreo • Português). */
    private fun techText(): String {
        val p = player ?: return "Carregando…"
        val parts = ArrayList<String>()
        var vh = 0
        var af: Format? = null
        for (g in p.currentTracks.groups) {
            for (i in 0 until g.length) {
                if (!g.isTrackSelected(i)) continue
                val f = g.getTrackFormat(i)
                if (g.type == C.TRACK_TYPE_VIDEO && vh == 0) vh = f.height
                if (g.type == C.TRACK_TYPE_AUDIO && af == null) af = f
            }
        }
        if (vh > 0) parts.add(if (vh >= 2160) "4K" else vh.toString() + "p")
        val a = af
        if (a != null) {
            when (a.sampleMimeType) {
                MimeTypes.AUDIO_AAC -> parts.add("AAC")
                MimeTypes.AUDIO_AC3 -> parts.add("Dolby Digital")
                MimeTypes.AUDIO_E_AC3 -> parts.add("Dolby Digital+")
                MimeTypes.AUDIO_MPEG -> parts.add("MP3")
            }
            when (a.channelCount) {
                1 -> parts.add("Mono")
                2 -> parts.add("Estéreo")
                6 -> parts.add("5.1")
                8 -> parts.add("7.1")
            }
            val l = a.language
            if (l != null && l != "und") parts.add(Locale(l).displayLanguage.replaceFirstChar { it.uppercase() })
        }
        return if (parts.isEmpty()) "Carregando…" else parts.joinToString("  •  ")
    }

    private fun hideLiveInfo() {
        ui.removeCallbacks(hideBanner)
        liveBar.visibility = View.GONE
        chanBanner.visibility = View.GONE
    }

    private fun openChannelPanel() {
        val groups = Session.liveGroups()
        if (groups.isEmpty()) return
        hideLiveInfo()
        var gi = groups.indexOfFirst { it.first == grp }
        if (gi < 0) gi = 0
        panelGroup = gi
        catAd.setItems(groups.size, { groups[it].first }, gi)
        fillChannels(gi)
        chanPanel.visibility = View.VISIBLE
        catList.scrollToPosition(gi)
        val ci = groups[gi].second.indexOfFirst { it.key == key }.coerceAtLeast(0)
        chList.scrollToPosition(ci)
        chList.postDelayed({
            val v = chList.findViewHolderForAdapterPosition(ci)?.itemView ?: chList.getChildAt(0)
            v?.requestFocus()
        }, 200)
    }

    private fun fillChannels(gi: Int) {
        val groups = Session.liveGroups()
        if (gi !in groups.indices) return
        val list = groups[gi].second
        chAd.setItems(list, key)
    }

    private fun chooseChannel(i: Int) {
        val groups = Session.liveGroups()
        if (panelGroup !in groups.indices) return
        val list = groups[panelGroup].second
        if (i !in list.indices) return
        grp = groups[panelGroup].first
        playItem(list[i])
        closePanels()
    }

    // ---------- opções: qualidade, legendas, áudio, velocidade, tela ----------
    private val modes = intArrayOf(AspectRatioFrameLayout.RESIZE_MODE_FIT, AspectRatioFrameLayout.RESIZE_MODE_ZOOM, AspectRatioFrameLayout.RESIZE_MODE_FILL)
    private val modeNames = listOf("Ajustar (barras pretas)", "Preencher (corta as bordas)", "Esticar (ocupa a tela toda)")

    private fun closePanels() {
        optionsPanel.visibility = View.GONE
        chanPanel.visibility = View.GONE
        epPanel.visibility = View.GONE
        if (btnMode) exitButtons() else view.requestFocus()
    }

    // ---------- painel de episódios (lado direito) ----------
    private fun fmtDur(d: String): String {
        if (d.isBlank() || d == "null") return ""
        val p = d.split(":").mapNotNull { it.trim().toIntOrNull() }
        val min = when (p.size) {
            3 -> p[0] * 60 + p[1]
            2 -> p[0]
            else -> return ""
        }
        return "$min min"
    }

    private fun showEpisodePanel() {
        val cur = Session.queue.firstOrNull { it.key == key }
        val season = cur?.season ?: Session.queue.firstOrNull()?.season ?: 1
        val eps = Session.queue.filter { it.season == season }
        if (eps.isEmpty()) return
        epSub.text = "Temporada " + season + " • " + eps.size + " Episódios"
        val hist = Store.history(this).associateBy { it.key }
        epList.adapter = EpPanelAdapter(eps, hist)
        optionsPanel.visibility = View.GONE
        chanPanel.visibility = View.GONE
        epPanel.visibility = View.VISIBLE
        val idx = eps.indexOfFirst { it.key == key }.coerceAtLeast(0)
        epList.scrollToPosition(idx)
        epList.postDelayed({ epList.findViewHolderForAdapterPosition(idx)?.itemView?.requestFocus() }, 150)
    }

    private class EpPVH(
        val root: LinearLayout, val img: ImageView, val bar: ProgressBar,
        val badge: TextView, val title: TextView, val sub: TextView
    ) : RecyclerView.ViewHolder(root)

    private inner class EpPanelAdapter(
        private val eps: List<Episode>,
        private val hist: Map<String, Hist>
    ) : RecyclerView.Adapter<EpPVH>() {
        override fun getItemCount() = eps.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): EpPVH {
            val c = parent.context
            val root = LinearLayout(c)
            root.orientation = LinearLayout.HORIZONTAL
            root.gravity = Gravity.CENTER_VERTICAL
            root.layoutParams = RecyclerView.LayoutParams(Ui.MATCH, Ui.WRAP).apply { setMargins(0, Ui.dp(c, 3f), 0, Ui.dp(c, 3f)) }
            root.setPadding(Ui.dp(c, 8f), Ui.dp(c, 7f), Ui.dp(c, 10f), Ui.dp(c, 7f))
            root.isFocusable = true
            root.isClickable = true
            root.background = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_focused), Ui.rect(c, 0x33FFFFFF, 12f, 0xFFE50914.toInt()))
                addState(intArrayOf(), Ui.rect(c, 0x22FFFFFF, 12f))
            }
            val thumb = FrameLayout(c)
            thumb.background = Ui.rect(c, Ui.CARD, 6f)
            val img = ImageView(c)
            img.scaleType = ImageView.ScaleType.CENTER_CROP
            thumb.addView(img, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
            val bar = Ui.progressBar(c)
            bar.visibility = View.GONE
            thumb.addView(bar, FrameLayout.LayoutParams(Ui.MATCH, Ui.dp(c, 3f), Gravity.BOTTOM))
            val badge = Ui.text(c, "✓ ASSISTIDO", 7f, true, Color.WHITE)
            badge.setPadding(Ui.dp(c, 3f), Ui.dp(c, 1f), Ui.dp(c, 3f), Ui.dp(c, 1f))
            badge.setBackgroundColor(0xAA000000.toInt())
            badge.visibility = View.GONE
            thumb.addView(badge, FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.BOTTOM or Gravity.START).apply {
                setMargins(Ui.dp(c, 3f), 0, 0, Ui.dp(c, 5f))
            })
            root.addView(thumb, LinearLayout.LayoutParams(Ui.dp(c, 96f), Ui.dp(c, 54f)))
            val tcol = LinearLayout(c)
            tcol.orientation = LinearLayout.VERTICAL
            tcol.setPadding(Ui.dp(c, 12f), 0, 0, 0)
            val title = Ui.text(c, "", 15f, true, Color.WHITE)
            title.maxLines = 1
            title.ellipsize = android.text.TextUtils.TruncateAt.END
            val sub = Ui.text(c, "", 12f, false, 0xFFA3A3AB.toInt())
            sub.setPadding(0, Ui.dp(c, 2f), 0, 0)
            tcol.addView(title)
            tcol.addView(sub)
            root.addView(tcol, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
            return EpPVH(root, img, bar, badge, title, sub)
        }

        override fun onBindViewHolder(h: EpPVH, i: Int) {
            val e = eps[i]
            val c = h.root.context
            val cur = e.key == key
            val watched = Store.isWatched(c, e.key)
            h.title.text = "E" + e.num + " • " + e.title
            h.sub.text = if (cur) "Reproduzindo" else if (watched) "Assistido" else fmtDur(e.duration)
            h.sub.setTextColor(if (cur) Color.WHITE else 0xFFA3A3AB.toInt())
            val u = e.poster.ifEmpty { poster }
            if (u.isNotEmpty()) h.img.load(Img.thumb(u)) { size(Ui.dp(c, 96f), Ui.dp(c, 54f)); crossfade(false) }
            else h.img.setImageDrawable(null)
            val ph = hist[e.key]
            if (watched) {
                h.bar.visibility = View.VISIBLE
                h.bar.progress = 1000
            } else if (ph != null && ph.dur > 0 && ph.pos >= 10_000) {
                h.bar.visibility = View.VISIBLE
                h.bar.progress = (ph.pos.toFloat() / ph.dur.toFloat() * 1000f).toInt().coerceIn(0, 1000)
            } else h.bar.visibility = View.GONE
            h.badge.visibility = if (watched) View.VISIBLE else View.GONE
            h.root.setOnClickListener {
                closePanels()
                if (!cur) playEpisode(e)
            }
        }
    }

    // ---------- botões da tela de controle ----------
    private fun playerBtn(icon: Int, label: String, act: () -> Unit): LinearLayout {
        val b = LinearLayout(this)
        b.orientation = LinearLayout.HORIZONTAL
        b.gravity = Gravity.CENTER_VERTICAL
        b.setPadding(Ui.dp(this, 16f), Ui.dp(this, 9f), Ui.dp(this, 18f), Ui.dp(this, 9f))
        b.isFocusable = true
        b.isClickable = true
        b.background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), Ui.rect(this@PlayerActivity, 0x44FFFFFF, 10f, Color.WHITE))
            addState(intArrayOf(), Ui.rect(this@PlayerActivity, Color.TRANSPARENT, 10f))
        }
        val ic = ImageView(this)
        ic.setImageResource(icon)
        ic.setColorFilter(Color.WHITE)
        b.addView(ic, LinearLayout.LayoutParams(Ui.dp(this, 22f), Ui.dp(this, 22f)))
        val t = Ui.text(this, label, 16f, true, Color.WHITE)
        t.setPadding(Ui.dp(this, 10f), 0, 0, 0)
        b.addView(t)
        b.setOnClickListener { act() }
        b.layoutParams = LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply {
            setMargins(Ui.dp(this@PlayerActivity, 6f), 0, Ui.dp(this@PlayerActivity, 6f), 0)
        }
        return b
    }

    private fun enterButtons() {
        if (kind == K_LIVE) return
        showControls()
        btnWrap.visibility = View.VISIBLE
        btnMode = true
        ui.removeCallbacks(hideControls)
        for (i in 0 until btnRow.childCount) {
            val v = btnRow.getChildAt(i)
            if (v.visibility == View.VISIBLE) { v.requestFocus(); break }
        }
    }

    private fun exitButtons() {
        btnMode = false
        btnWrap.visibility = View.GONE
        controls.clearFocus()
        view.requestFocus()
        showControls()
    }

    /** Troca o nome em texto pela arte do nome (TMDB) quando existir; a série usa o nome da série, não o do episódio. */
    private fun updateTitleLogo() {
        if (kind == K_LIVE) { titleLogo.visibility = View.GONE; titleTv.visibility = View.VISIBLE; return }
        val name = if (kind == K_SERIES) Session.queueTitle.ifEmpty { title } else title
        if (name == logoName) return   // já é o logo (ou o texto) deste título
        logoName = name
        titleLogo.visibility = View.GONE
        titleTv.visibility = View.VISIBLE
        val k = if (kind == K_SERIES) K_SERIES else K_MOVIE
        Img.titleLogo(this, name, k) { u ->
            if (!isFinishing && !isDestroyed && logoName == name) {
                titleLogo.load(u) {
                    crossfade(true)
                    listener(onSuccess = { _, _ ->
                        if (!isFinishing && !isDestroyed && logoName == name) { titleTv.visibility = View.GONE; titleLogo.visibility = View.VISIBLE }
                    })
                }
            }
        }
    }

    /** Título grande, episódio e sinopse da tela de controle. */
    private fun fillInfo() {
        var plot = ""
        var ep = ""
        if (kind == K_SERIES) {
            titleTv.text = Session.queueTitle.ifEmpty { title }
            val e = Session.queue.firstOrNull { it.key == key }
            if (e != null) {
                ep = "T" + e.season + ":E" + e.num + (if (e.title.isNotBlank()) "  \"" + e.title + "\"" else "")
                plot = e.plot
            }
        } else {
            titleTv.text = title
            plot = Session.catalog?.byKey?.get(key)?.plot ?: ""
        }
        updateTitleLogo()
        epTv.text = ep
        epTv.visibility = if (ep.isEmpty()) View.GONE else View.VISIBLE
        plotTv.text = plot
        plotTv.visibility = if (plot.isEmpty()) View.GONE else View.VISIBLE
        infoLabel.visibility = if (kind == K_LIVE) View.GONE else View.VISIBLE
    }

    /** Lista de episódios da temporada que está tocando (OK troca de episódio). */
    private fun episodesMenu(): List<Pair<String, () -> Unit>> {
        val cur = Session.queue.firstOrNull { it.key == key }
        val items = ArrayList<Pair<String, () -> Unit>>()
        for (e in Session.queue) {
            if (cur != null && e.season != cur.season) continue
            val label = mark(e.key == key) + "E" + e.num + (if (e.title.isNotBlank()) "   " + e.title else "")
            items.add(Pair(label, { closePanels(); if (e.key != key) playEpisode(e) }))
        }
        return items
    }

    private fun showMenu(head: String, items: List<Pair<String, () -> Unit>>) {
        optionsPanel.visibility = View.VISIBLE
        optionsBox.removeAllViews()
        optionsBox.addView(Ui.text(this, head, 20f, true, Color.WHITE))
        var first: View? = null
        for ((label, act) in items) {
            val b = Ui.btn(this, label) { act() }
            b.gravity = Gravity.START or Gravity.CENTER_VERTICAL
            optionsBox.addView(b, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = Ui.dp(this@PlayerActivity, 6f) })
            if (first == null) first = b
        }
        val f0 = first
        f0?.post { f0.requestFocus() }
    }

    private class Trk(val g: Tracks.Group, val i: Int, val f: Format)

    private fun tracksOf(type: Int): List<Trk> {
        val out = ArrayList<Trk>()
        val t = player?.currentTracks ?: return out
        for (g in t.groups) {
            if (g.type != type) continue
            for (i in 0 until g.length) if (g.isTrackSupported(i)) out.add(Trk(g, i, g.getTrackFormat(i)))
        }
        return out
    }

    private fun hasOverride(type: Int): Boolean {
        val p = player ?: return false
        return p.trackSelectionParameters.overrides.values.any { it.type == type }
    }

    private fun mark(on: Boolean) = if (on) "✓  " else "     "

    private fun langName(f: Format, n: Int): String {
        val l = f.language
        val base = if (l != null && l != "und") Locale(l).displayLanguage.replaceFirstChar { it.uppercase() } else ""
        val lab = f.label ?: ""
        return when {
            lab.isNotEmpty() && base.isNotEmpty() && !lab.contains(base, true) -> "$base ($lab)"
            lab.isNotEmpty() -> lab
            base.isNotEmpty() -> base
            else -> "Faixa $n"
        }
    }

    private fun setTrack(t: Trk) {
        val p = player ?: return
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(t.g.type, false)
            .setOverrideForType(TrackSelectionOverride(t.g.mediaTrackGroup, t.i))
            .build()
        closePanels()
    }

    private fun autoTrack(type: Int) {
        val p = player ?: return
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(type)
            .setTrackTypeDisabled(type, false)
            .build()
        closePanels()
    }

    private fun disableTrack(type: Int) {
        val p = player ?: return
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(type)
            .setTrackTypeDisabled(type, true)
            .build()
        closePanels()
    }

    private fun videoMenu(): List<Pair<String, () -> Unit>> {
        val items = ArrayList<Pair<String, () -> Unit>>()
        items.add(Pair(mark(!hasOverride(C.TRACK_TYPE_VIDEO)) + "Automática", { autoTrack(C.TRACK_TYPE_VIDEO) }))
        val seen = HashSet<Int>()
        for (t in tracksOf(C.TRACK_TYPE_VIDEO).sortedByDescending { it.f.height }) {
            if (t.f.height <= 0 || !seen.add(t.f.height)) continue
            val on = hasOverride(C.TRACK_TYPE_VIDEO) && t.g.isTrackSelected(t.i)
            items.add(Pair(mark(on) + t.f.height + "p", { setTrack(t) }))
        }
        if (items.size == 1) items.add(Pair("     Este vídeo só tem uma qualidade", { closePanels() }))
        return items
    }

    private fun subtitleMenu(): List<Pair<String, () -> Unit>> {
        val p = player
        val items = ArrayList<Pair<String, () -> Unit>>()
        val off = p != null && p.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)
        val list = tracksOf(C.TRACK_TYPE_TEXT)
        val anyOn = list.any { it.g.isTrackSelected(it.i) }
        items.add(Pair(mark(off || !anyOn) + "Desligadas", { disableTrack(C.TRACK_TYPE_TEXT) }))
        for ((n, t) in list.withIndex()) {
            items.add(Pair(mark(!off && t.g.isTrackSelected(t.i)) + langName(t.f, n + 1), { setTrack(t) }))
        }
        if (list.isEmpty()) items.add(Pair("     Este vídeo não tem legendas", { closePanels() }))
        return items
    }

    private fun audioMenu(): List<Pair<String, () -> Unit>> {
        val items = ArrayList<Pair<String, () -> Unit>>()
        val list = tracksOf(C.TRACK_TYPE_AUDIO)
        for ((n, t) in list.withIndex()) {
            items.add(Pair(mark(t.g.isTrackSelected(t.i)) + langName(t.f, n + 1), { setTrack(t) }))
        }
        if (list.isEmpty()) items.add(Pair("     Só uma faixa de áudio", { closePanels() }))
        return items
    }

    private fun speedMenu(): List<Pair<String, () -> Unit>> {
        val cur = player?.playbackParameters?.speed ?: 1f
        val items = ArrayList<Pair<String, () -> Unit>>()
        for (v in listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)) {
            items.add(Pair(mark(Math.abs(cur - v) < 0.01f) + v + "x", { player?.setPlaybackSpeed(v); closePanels() }))
        }
        return items
    }

    private fun aspectMenu(): List<Pair<String, () -> Unit>> {
        val items = ArrayList<Pair<String, () -> Unit>>()
        for ((i, n) in modeNames.withIndex()) {
            items.add(Pair(mark(i == aspect) + n, { aspect = i; view.resizeMode = modes[i]; closePanels() }))
        }
        return items
    }

    private fun openOptions() {
        val items = ArrayList<Pair<String, () -> Unit>>()
        val vt = tracksOf(C.TRACK_TYPE_VIDEO)
        val sel = vt.firstOrNull { it.g.isTrackSelected(it.i) }
        val q = if (!hasOverride(C.TRACK_TYPE_VIDEO)) "Automática" else (if (sel != null) sel.f.height.toString() + "p" else "—")
        items.add(Pair("Qualidade: $q", { showMenu("Qualidade", videoMenu()) }))
        val af = Store.antiFreeze(this)
        items.add(Pair("Anti-travas: " + (if (af) "LIGADO (nível " + (level + 1) + " de 3)" else "DESLIGADO"), { showMenu("Anti-travas", antiMenu()) }))
        items.add(Pair("Legendas", { showMenu("Legendas", subtitleMenu()) }))
        items.add(Pair("Áudio", { showMenu("Áudio", audioMenu()) }))
        if (kind != K_LIVE) {
            val sp = player?.playbackParameters?.speed ?: 1f
            items.add(Pair("Velocidade: " + sp + "x", { showMenu("Velocidade", speedMenu()) }))
        }
        items.add(Pair("Proporção da tela: " + modeNames[aspect].substringBefore(" ("), { showMenu("Proporção da tela", aspectMenu()) }))
        items.add(Pair("Fechar", { closePanels() }))
        showMenu("Opções", items)
    }

    // ---------- teclas do controle remoto ----------
    override fun dispatchKeyEvent(ev: KeyEvent): Boolean {
        val code = ev.keyCode
        val down = ev.action == KeyEvent.ACTION_DOWN
        if (down) autoChain = 0   // qualquer tecla do controle = tem gente assistindo

        if (optionsPanel.visibility == View.VISIBLE || chanPanel.visibility == View.VISIBLE || epPanel.visibility == View.VISIBLE) {
            if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_MENU) {
                if (down) closePanels()
                return true
            }
            // menu de canais: ▲ ▼ andam de um em um dentro da lista e PARAM no primeiro/último (nunca pulam para outra coluna)
            if (chanPanel.visibility == View.VISIBLE && (code == KeyEvent.KEYCODE_DPAD_DOWN || code == KeyEvent.KEYCODE_DPAD_UP)) {
                val f = currentFocus
                val rv = when {
                    f == null -> null
                    chList.findContainingViewHolder(f) != null -> chList
                    catList.findContainingViewHolder(f) != null -> catList
                    else -> null
                }
                if (rv != null) {
                    if (down) {
                        val pos = rv.findContainingViewHolder(f!!)?.adapterPosition ?: RecyclerView.NO_POSITION
                        val n = rv.adapter?.itemCount ?: 0
                        val target = if (code == KeyEvent.KEYCODE_DPAD_DOWN) pos + 1 else pos - 1
                        if (pos != RecyclerView.NO_POSITION && target in 0 until n) {
                            val tv = rv.findViewHolderForAdapterPosition(target)?.itemView
                            if (tv != null) {
                                tv.requestFocus()
                                rv.smoothScrollToPosition(target)   // só rola o necessário para o item aparecer inteiro
                            } else {
                                rv.scrollToPosition(target)
                                rv.post { rv.findViewHolderForAdapterPosition(target)?.itemView?.requestFocus() }
                            }
                        }
                    }
                    return true
                }
            }
            // no painel de episódios ◀ ▶ não saem da lista
            if (epPanel.visibility == View.VISIBLE && (code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT)) return true
            return super.dispatchKeyEvent(ev)
        }

        if (nextBtn.visibility == View.VISIBLE) {
            if (code == KeyEvent.KEYCODE_BACK) {
                if (down) { nextDismissed = true; hideNext() }
                return true
            }
            if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER) {
                if (down && ev.repeatCount == 0) playNext()
                return true
            }
        }

        if (btnMode && kind != K_LIVE) {
            when (code) {
                KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_DPAD_UP -> {
                    if (down) exitButtons()
                    return true
                }
                KeyEvent.KEYCODE_DPAD_DOWN -> return true
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                    ui.removeCallbacks(hideControls)
                    return super.dispatchKeyEvent(ev)
                }
            }
        }

        // VOLTAR: depois do menu de canais, fecha o painel de informações do canal; sem overlay aberto, sai do player
        if (kind == K_LIVE && code == KeyEvent.KEYCODE_BACK && liveBar.visibility == View.VISIBLE) {
            if (down) hideLiveInfo()
            return true
        }

        val handled = when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_MENU,
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> true
            else -> false
        }
        if (!handled) return super.dispatchKeyEvent(ev)
        if (!down) return true

        val live = kind == K_LIVE
        val isArrowLR = code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT
        // segurar o botão só repete as setas ◀ ▶ (voltar/avançar); o resto vale uma vez só
        if (ev.repeatCount > 0 && !isArrowLR) return true
        when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND -> if (!live) seek(-10_000)
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> if (!live) seek(10_000)
            KeyEvent.KEYCODE_DPAD_UP -> if (live) zap(-1) else showControls()
            KeyEvent.KEYCODE_DPAD_DOWN -> if (live) zap(1) else if (controls.visibility == View.VISIBLE) enterButtons() else showControls()
            KeyEvent.KEYCODE_MENU -> openOptions()
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> togglePlay()
            else -> if (live) { if (liveBar.visibility == View.VISIBLE) openChannelPanel() else showBanner() } else togglePlay()
        }
        return true
    }
}
