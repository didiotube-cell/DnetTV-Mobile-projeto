package br.com.streamhub

import android.app.Activity
import android.graphics.Color
import android.graphics.Outline
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Bundle
import android.text.Editable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.load
import java.text.SimpleDateFormat
import java.util.Collections
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

class CatVH(val root: LinearLayout, val icon: ImageView, val name: TextView) : RecyclerView.ViewHolder(root)

/** Cartão de canal: número, logo, nome, programa no ar, barra de progresso, % e horário. Um único foco por cartão. */
class ChVH(
    val root: LinearLayout,
    val num: TextView,
    val logo: ImageView,
    val logoTxt: TextView,
    val name: TextView,
    val bar: ProgressBar,
    val pct: TextView,
    val prog: TextView,
    val time: TextView
) : RecyclerView.ViewHolder(root) {
    @Volatile var key: String = ""
}

/**
 * TV Ao Vivo (nova interface): categorias num painel à esquerda, "Grade de canais" no centro e, à direita,
 * "Preview em tempo real" com o painel de detalhes (programa, selos, A Seguir e ações) logo abaixo.
 */
class ChannelsActivity : Activity() {

    private val BLUE = 0xFF4D8DFF.toInt()
    private val BLUE_L = 0xFF8FB4FF.toInt()
    private val PURPLE = 0xFF7B4DFF.toInt()
    private val CYAN = 0xFF35B8FF.toInt()
    private val DIM = 0xFF9AA3B8.toInt()
    private val SOFT = 0xFFC9D0DE.toInt()
    private val LIVE_RED = 0xFFFF5252.toInt()
    private val GOLD = 0xFFFFD60A.toInt()

    private var groups: List<Pair<String, List<Item>>> = emptyList()
    private var catIdx = 0
    private var channels: List<Item> = emptyList()
    @Volatile private var focusedIdx = 0
    private lateinit var catRv: RecyclerView
    private lateinit var chRv: RecyclerView
    private lateinit var emptyTxt: TextView
    private lateinit var gridLabel: TextView
    private lateinit var previewView: PlayerView
    private lateinit var playerFrame: FrameLayout
    private lateinit var muteBtn: ImageView
    private lateinit var previewTag: TextView
    private lateinit var playingTag: TextView
    private lateinit var hint: TextView
    private lateinit var searchBtn: View
    private lateinit var searchBox: EditText

    // detalhes
    private lateinit var detTitle: TextView
    private lateinit var detSub: TextView
    private lateinit var detDesc: TextView
    private lateinit var chipRow: LinearLayout
    private lateinit var nextCard: LinearLayout
    private lateinit var nextTitle: TextView
    private lateinit var nextTime: TextView
    private lateinit var watchBtn: Act
    private lateinit var favBtn: Act
    private lateinit var guideBtn: Act

    private var player: ExoPlayer? = null
    private var muted = false   // abre com som
    private var previewKey = ""
    private var previewItem: Item? = null
    private var previewListener: Player.Listener? = null
    private var resumeKey = ""   // canal que foi para a tela cheia: ao voltar, a prévia retoma nele
    private val nowMap = ConcurrentHashMap<String, List<EpgNow>>()
    private val pending: MutableSet<String> = Collections.synchronizedSet(HashSet<String>())
    private var query = ""
    private var searchRun: Runnable? = null
    private var chAdapter: ChAdapter? = null
    private var catAdapter: CatAdapter? = null
    private val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())

    private class Act(val root: LinearLayout, val icon: ImageView, val label: TextView)

    /** A cada 30 s atualiza a barra/% dos cartões visíveis e o painel de detalhes (sem rede: usa o guia já carregado). */
    private val tickRun = object : Runnable {
        override fun run() {
            refreshRows()
            updateDetails()
            Net.ui.postDelayed(this, 30000)
        }
    }

    // ---------- helpers visuais ----------
    private fun dp(v: Float): Int = Ui.dp(this, v)

    private fun sh(fill: Int, r: Float, stroke: Int = 0, sw: Float = 1f): GradientDrawable =
        ProfileUi.shape(this, fill, r, stroke, sw)

    /** Cartão em foco: borda azul com brilho. */
    private fun glow(fill: Int, r: Float): LayerDrawable {
        val outer = sh(Color.TRANSPARENT, r, 0x334D8DFF, 4f)
        val inner = sh(fill, r - 2f, BLUE, 2f)
        return LayerDrawable(arrayOf<Drawable>(outer, inner)).apply { setLayerInset(1, dp(2f), dp(2f), dp(2f), dp(2f)) }
    }

    private fun cardBg(): StateListDrawable = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_focused), glow(0x334D8DFF, 14f))
        addState(intArrayOf(android.R.attr.state_selected), sh(0x1F4D8DFF, 12f, 0x884D8DFF.toInt(), 1.5f))
        addState(intArrayOf(), sh(0x14FFFFFF, 12f, 0x14FFFFFF, 1f))
    }

    private fun gradBtn(focused: Boolean): GradientDrawable =
        GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(PURPLE, CYAN)).apply {
            cornerRadius = dp(10f).toFloat()
            if (focused) setStroke(dp(2.5f).coerceAtLeast(2), Color.WHITE)
        }

    private fun actionBtn(res: Int, label: String, primary: Boolean): Act {
        val l = LinearLayout(this)
        l.orientation = LinearLayout.HORIZONTAL
        l.gravity = Gravity.CENTER
        l.isFocusable = true
        l.isClickable = true
        l.setPadding(dp(16f), dp(10f), dp(18f), dp(10f))
        l.background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), if (primary) gradBtn(true) else sh(0x40FFFFFF, 10f, Color.WHITE, 2f))
            addState(intArrayOf(), if (primary) gradBtn(false) else sh(0x1FFFFFFF, 10f, 0x33FFFFFF, 1f))
        }
        val ic = ProfileUi.icon(this, res, 16f, Color.WHITE)
        val t = Ui.text(this, label, 12.5f, true, Color.WHITE)
        t.maxLines = 1
        t.setPadding(dp(8f), 0, 0, 0)
        l.addView(ic)
        l.addView(t)
        return Act(l, ic, t)
    }

    private fun progBar(): ProgressBar {
        val pb = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal)
        pb.max = 1000
        val bg = GradientDrawable().apply { setColor(0x33FFFFFF); cornerRadius = dp(2f).toFloat() }
        val fgShape = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(PURPLE, CYAN)).apply { cornerRadius = dp(2f).toFloat() }
        val fg = ClipDrawable(fgShape, Gravity.START, ClipDrawable.HORIZONTAL)
        val ld = LayerDrawable(arrayOf<Drawable>(bg, fg))
        ld.setId(0, android.R.id.background)
        ld.setId(1, android.R.id.progress)
        pb.progressDrawable = ld
        return pb
    }

    private fun label(s: String): TextView = Ui.text(this, s, 12f, true, DIM).apply {
        letterSpacing = 0.1f
        gravity = Gravity.CENTER_VERTICAL
    }

    private fun favList(): List<Item> {
        val f = Store.favs(this)
        return (Session.catalog?.live ?: emptyList()).filter { it.key in f }
    }

    private fun buildGroups(): List<Pair<String, List<Item>>> = Session.liveGroups() + Pair(FAV, favList())

    private fun catLabel(name: String): String = if (name == "Todos os canais") "Todos" else name

    private fun catIcon(name: String): Int {
        val s = normTitle(name)
        fun has(vararg k: String) = k.any { s.contains(it) }
        return when {
            s.startsWith("todos") -> R.drawable.si_grid
            has("favorit") -> R.drawable.si_heart
            has("premiere", "ppv", "payperview") -> R.drawable.cl_star
            has("esport", "sport", "futebol", "futbol", "ufc", "nba", "combate") -> R.drawable.cl_ball
            has("filme", "movie", "cine", "serie", "hbo") -> R.drawable.si_movie
            has("notic", "news", "jornal") -> R.drawable.cl_news
            has("document", "discovery", "history", "natgeo") -> R.drawable.cl_cam
            has("infantil", "kids", "desenho", "cartoon", "crianca") -> R.drawable.cl_kids
            has("variado", "variet", "music", "radio") -> R.drawable.cl_music
            else -> R.drawable.si_tv
        }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        if (Session.liveGroups().isEmpty() || Session.info == null) { finish(); return }
        groups = buildGroups()
        val dm = resources.displayMetrics
        val H = dm.heightPixels
        val W = dm.widthPixels

        val root = FrameLayout(this)
        root.background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
            intArrayOf(0xFF0A1330.toInt(), 0xFF150F38.toInt(), 0xFF070A16.toInt()))

        val padH = (W * 0.022f).toInt()
        val gap = (W * 0.016f).toInt()
        val leftW = maxOf(dp(170f), (W * 0.165f).toInt())
        val midW = (W * 0.335f).toInt()
        val rightW = W - padH * 2 - gap * 2 - leftW - midW
        val head = dp(56f)

        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.setPadding(padH, dp(14f), padH, dp(16f))

        // ================= esquerda: marca + categorias =================
        val left = LinearLayout(this)
        left.orientation = LinearLayout.VERTICAL
        val logo = ImageView(this)
        logo.setImageResource(R.drawable.logo_nav)
        logo.scaleType = ImageView.ScaleType.FIT_START
        logo.adjustViewBounds = true
        logo.setPadding(dp(6f), 0, 0, dp(6f))
        left.addView(logo, LinearLayout.LayoutParams(Ui.WRAP, head))
        val catPanel = FrameLayout(this)
        catPanel.background = sh(0x14FFFFFF, 18f, 0x22FFFFFF, 1f)
        catRv = RecyclerView(this)
        catRv.layoutManager = LinearLayoutManager(this)
        catRv.itemAnimator = null
        catRv.setHasFixedSize(true)
        catRv.clipToPadding = false
        catRv.setPadding(dp(8f), dp(10f), dp(8f), dp(10f))
        catPanel.addView(catRv, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        left.addView(catPanel, LinearLayout.LayoutParams(Ui.MATCH, 0, 1f))
        row.addView(left, LinearLayout.LayoutParams(leftW, Ui.MATCH))

        // ================= centro: grade de canais =================
        val mid = LinearLayout(this)
        mid.orientation = LinearLayout.VERTICAL
        val mh = LinearLayout(this)
        mh.orientation = LinearLayout.HORIZONTAL
        mh.gravity = Gravity.CENTER_VERTICAL
        gridLabel = label("GRADE DE CANAIS")
        gridLabel.setPadding(dp(4f), 0, 0, 0)
        mh.addView(gridLabel, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        val sb = ImageView(this)
        sb.setImageResource(R.drawable.si_search)
        sb.setColorFilter(Color.WHITE)
        sb.scaleType = ImageView.ScaleType.CENTER_INSIDE
        sb.setPadding(dp(9f), dp(9f), dp(9f), dp(9f))
        sb.isFocusable = true
        sb.isClickable = true
        sb.background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), sh(0x40FFFFFF, 19f, Color.WHITE, 2f))
            addState(intArrayOf(), sh(0x1AFFFFFF, 19f, 0x22FFFFFF, 1f))
        }
        sb.setOnClickListener { openSearch() }
        searchBtn = sb
        mh.addView(sb, LinearLayout.LayoutParams(dp(38f), dp(38f)))
        searchBox = Ui.edit(this, "Buscar canal")
        searchBox.visibility = View.GONE
        searchBox.imeOptions = EditorInfo.IME_ACTION_SEARCH
        searchBox.setOnEditorActionListener { _, _, _ -> focusChannels(); true }
        searchBox.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val q = s.toString().trim()
                if (q == query) return
                query = q
                searchRun?.let { Net.ui.removeCallbacks(it) }
                val r = Runnable { applyChannels() }
                searchRun = r
                Net.ui.postDelayed(r, 350)
            }
        })
        mh.addView(searchBox, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        mid.addView(mh, LinearLayout.LayoutParams(Ui.MATCH, head))

        val body = FrameLayout(this)
        chRv = RecyclerView(this)
        chRv.layoutManager = LinearLayoutManager(this)
        chRv.itemAnimator = null
        chRv.setHasFixedSize(true)
        chRv.setItemViewCacheSize(8)
        chRv.clipToPadding = false
        chRv.setPadding(0, dp(2f), 0, dp(8f))
        body.addView(chRv, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        emptyTxt = Ui.text(this, "", 13f, false, DIM)
        emptyTxt.gravity = Gravity.CENTER
        emptyTxt.setPadding(dp(24f), 0, dp(24f), 0)
        emptyTxt.visibility = View.GONE
        body.addView(emptyTxt, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        mid.addView(body, LinearLayout.LayoutParams(Ui.MATCH, 0, 1f))
        row.addView(mid, LinearLayout.LayoutParams(midW, Ui.MATCH).apply { leftMargin = gap })

        // ================= direita: preview + detalhes =================
        val right = LinearLayout(this)
        right.orientation = LinearLayout.VERTICAL
        val rh = label("PREVIEW EM TEMPO REAL")
        right.addView(rh, LinearLayout.LayoutParams(Ui.MATCH, head))

        val ph = minOf(rightW * 9 / 16, H - dp(14f + 16f + 56f + 34f + 176f)).coerceAtLeast(dp(120f))
        val pArea = FrameLayout(this)
        playerFrame = FrameLayout(this)
        playerFrame.background = ColorDrawable(Color.BLACK)
        playerFrame.clipToOutline = true
        playerFrame.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, o: Outline) { o.setRoundRect(0, 0, v.width, v.height, dp(14f).toFloat()) }
        }
        playerFrame.isFocusable = true
        playerFrame.isClickable = true
        playerFrame.foreground = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), sh(Color.TRANSPARENT, 14f, Color.WHITE, 3f))
            addState(intArrayOf(), sh(Color.TRANSPARENT, 14f))
        }
        previewView = LayoutInflater.from(this).inflate(R.layout.preview_player, null) as PlayerView
        playerFrame.addView(previewView, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        // OK no player: abre o canal atual em tela cheia
        playerFrame.setOnClickListener { channels.getOrNull(focusedIdx)?.let { openChannel(it) } }
        pArea.addView(playerFrame, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))

        // selo "PREVIEW AO VIVO • qualidade" (topo direito)
        val tagBox = LinearLayout(this)
        tagBox.orientation = LinearLayout.HORIZONTAL
        tagBox.gravity = Gravity.CENTER_VERTICAL
        tagBox.setPadding(dp(9f), dp(4f), dp(10f), dp(4f))
        tagBox.background = sh(0x99000000.toInt(), 8f, 0x33FFFFFF, 1f)
        tagBox.addView(Ui.text(this, "●", 9f, true, LIVE_RED))
        previewTag = Ui.text(this, "PREVIEW AO VIVO", 10f, true, Color.WHITE)
        previewTag.setPadding(dp(6f), 0, 0, 0)
        previewTag.maxLines = 1
        tagBox.addView(previewTag)
        pArea.addView(tagBox, FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.TOP or Gravity.END).apply {
            topMargin = dp(10f); rightMargin = dp(10f)
        })
        // canal que está tocando (topo esquerdo)
        playingTag = Ui.text(this, "", 10.5f, true, Color.WHITE)
        playingTag.setPadding(dp(9f), dp(4f), dp(10f), dp(4f))
        playingTag.background = sh(0x99000000.toInt(), 8f, 0x33FFFFFF, 1f)
        playingTag.maxLines = 1
        playingTag.ellipsize = TextUtils.TruncateAt.END
        playingTag.visibility = View.GONE
        pArea.addView(playingTag, FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.TOP or Gravity.START).apply {
            topMargin = dp(10f); leftMargin = dp(10f); rightMargin = dp(150f)
        })
        // dica quando o canal selecionado ainda não está na prévia
        hint = Ui.text(this, "Pressione OK para pré-visualizar", 11f, true, Color.WHITE)
        hint.setPadding(dp(12f), dp(5f), dp(12f), dp(5f))
        hint.background = sh(0xB3000000.toInt(), 10f)
        hint.visibility = View.GONE
        pArea.addView(hint, FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(14f) })

        muteBtn = ImageView(this)
        muteBtn.scaleType = ImageView.ScaleType.CENTER_INSIDE
        muteBtn.setPadding(dp(8f), dp(8f), dp(8f), dp(8f))
        muteBtn.setColorFilter(Color.WHITE)
        muteBtn.isFocusable = true
        muteBtn.isClickable = true
        muteBtn.setOnClickListener { setMuted(!muted) }
        pArea.addView(muteBtn, FrameLayout.LayoutParams(dp(36f), dp(36f), Gravity.START or Gravity.BOTTOM).apply {
            leftMargin = dp(10f); bottomMargin = dp(10f)
        })
        paintMute()
        right.addView(pArea, LinearLayout.LayoutParams(Ui.MATCH, ph))

        right.addView(label("DETALHES"), LinearLayout.LayoutParams(Ui.MATCH, dp(34f)))

        // ---- painel de detalhes ----
        val det = LinearLayout(this)
        det.orientation = LinearLayout.VERTICAL
        det.setPadding(dp(18f), dp(12f), dp(18f), dp(14f))
        det.background = sh(0x14FFFFFF, 18f, 0x22FFFFFF, 1f)

        val top = LinearLayout(this)
        top.orientation = LinearLayout.HORIZONTAL
        val titleCol = LinearLayout(this)
        titleCol.orientation = LinearLayout.VERTICAL
        detTitle = Ui.text(this, "", 19f, true, Color.WHITE)
        detTitle.maxLines = 1
        detTitle.ellipsize = TextUtils.TruncateAt.END
        detSub = Ui.text(this, "", 12f, false, DIM)
        detSub.maxLines = 1
        detSub.ellipsize = TextUtils.TruncateAt.END
        titleCol.addView(detTitle)
        titleCol.addView(detSub, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(2f) })
        top.addView(titleCol, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        nextCard = LinearLayout(this)
        nextCard.orientation = LinearLayout.VERTICAL
        nextCard.setPadding(dp(10f), dp(6f), dp(12f), dp(6f))
        nextCard.background = sh(0x1AFFFFFF, 10f, 0x22FFFFFF, 1f)
        nextCard.visibility = View.GONE
        nextCard.addView(Ui.text(this, "A SEGUIR", 9f, true, BLUE_L).apply { letterSpacing = 0.08f })
        nextTitle = Ui.text(this, "", 11.5f, true, Color.WHITE)
        nextTitle.maxLines = 1
        nextTitle.ellipsize = TextUtils.TruncateAt.END
        nextTime = Ui.text(this, "", 10.5f, false, DIM)
        nextTime.maxLines = 1
        nextCard.addView(nextTitle)
        nextCard.addView(nextTime)
        top.addView(nextCard, LinearLayout.LayoutParams(dp(150f), Ui.WRAP).apply { leftMargin = dp(12f) })
        det.addView(top, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))

        detDesc = Ui.text(this, "", 12f, false, SOFT)
        detDesc.maxLines = 2
        detDesc.ellipsize = TextUtils.TruncateAt.END
        det.addView(detDesc, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(8f) })
        chipRow = LinearLayout(this)
        chipRow.orientation = LinearLayout.HORIZONTAL
        det.addView(chipRow, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(8f) })
        det.addView(View(this), LinearLayout.LayoutParams(Ui.MATCH, 0, 1f))

        val btns = LinearLayout(this)
        btns.orientation = LinearLayout.HORIZONTAL
        btns.gravity = Gravity.CENTER_VERTICAL
        watchBtn = actionBtn(R.drawable.si_play, "ASSISTIR EM TELA CHEIA", true)
        favBtn = actionBtn(R.drawable.cl_star, "Favorito", false)
        guideBtn = actionBtn(R.drawable.si_list, "Guia de Programação", false)
        // o botão abre o canal que está TOCANDO na prévia (mesmo player, sem recarregar); sem prévia, o canal selecionado
        watchBtn.root.setOnClickListener { (previewItem ?: channels.getOrNull(focusedIdx))?.let { openChannel(it) } }
        favBtn.root.setOnClickListener { toggleFav() }
        guideBtn.root.setOnClickListener { showGuide() }
        btns.addView(watchBtn.root)
        btns.addView(favBtn.root, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { leftMargin = dp(10f) })
        btns.addView(guideBtn.root, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { leftMargin = dp(10f) })
        det.addView(btns, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(10f) })
        right.addView(det, LinearLayout.LayoutParams(Ui.MATCH, 0, 1f))
        row.addView(right, LinearLayout.LayoutParams(rightW, Ui.MATCH).apply { leftMargin = gap })

        root.addView(row, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        setContentView(root)

        // ESQUERDA volta para a grade de canais a partir do lado direito
        val toChannels = View.OnKeyListener { _, code, ev ->
            if (ev.action == KeyEvent.ACTION_DOWN && code == KeyEvent.KEYCODE_DPAD_LEFT) { focusChannelCell(); true } else false
        }
        playerFrame.setOnKeyListener(toChannels)
        watchBtn.root.setOnKeyListener(toChannels)
        muteBtn.setOnKeyListener(toChannels)

        catAdapter = CatAdapter()
        catRv.adapter = catAdapter
        selectCat(0)
        restoreLast()
        focusChannels()
        Net.ui.postDelayed(tickRun, 30000)
    }

    // ---------- som e busca ----------
    private fun paintMute() {
        muteBtn.setImageResource(if (muted) R.drawable.pf_mute else R.drawable.pf_vol)
        muteBtn.background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), sh(if (muted) 0xFFD32F2F.toInt() else 0x66FFFFFF, 18f, Color.WHITE, 2f))
            addState(intArrayOf(), sh(if (muted) 0xFFD32F2F.toInt() else 0x66000000, 18f))
        }
    }

    private fun setMuted(m: Boolean) {
        muted = m
        player?.volume = if (m) 0f else 1f
        paintMute()
    }

    private fun openSearch() {
        searchBtn.visibility = View.GONE
        gridLabel.visibility = View.GONE
        searchBox.visibility = View.VISIBLE
        searchBox.requestFocus()
    }

    private fun closeSearch() {
        searchRun?.let { Net.ui.removeCallbacks(it) }
        query = ""
        searchBox.setText("")
        searchBox.visibility = View.GONE
        gridLabel.visibility = View.VISIBLE
        searchBtn.visibility = View.VISIBLE
        applyChannels()
        searchBtn.requestFocus()
    }

    /** BACK: fecha a busca devolvendo o foco à lupa; na raiz da aba segue o fluxo padrão do app. */
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (searchBox.visibility == View.VISIBLE) { closeSearch(); return }
        @Suppress("DEPRECATION")
        super.onBackPressed()
    }

    // ---------- foco ----------
    private fun focusChannels() {
        chRv.postDelayed({ focusChannelCell() }, 250)
    }

    private fun focusChannelCell() {
        val vh = chRv.findViewHolderForAdapterPosition(focusedIdx) as? ChVH
        if (vh != null) { vh.root.requestFocus(); return }
        if (channels.isEmpty()) return
        // a célula ainda não existe (canal salvo fora da tela): rola até ela e foca em seguida
        chRv.scrollToPosition(focusedIdx.coerceIn(0, channels.size - 1))
        chRv.post {
            val v2 = (chRv.findViewHolderForAdapterPosition(focusedIdx) as? ChVH)
                ?: chRv.getChildAt(0)?.let { chRv.getChildViewHolder(it) as? ChVH }
            v2?.root?.requestFocus()
        }
    }

    /** Volta da grade para a categoria escolhida. */
    private fun focusCategoryRow() {
        val v = catRv.findViewHolderForAdapterPosition(catIdx)?.itemView
        if (v != null) v.requestFocus()
        else {
            catRv.scrollToPosition(catIdx)
            catRv.post { catRv.findViewHolderForAdapterPosition(catIdx)?.itemView?.requestFocus() }
        }
    }

    private fun selectCat(i: Int) {
        catIdx = i
        if (query.isNotEmpty()) { query = ""; searchBox.setText("") }
        applyChannels()
        refreshCats()
    }

    /** Canal que toca sozinho ao abrir a aba (o último que estava, ou o primeiro da lista). */
    private var autoKey = ""

    /** Abre já na categoria e no canal em que o usuário parou (por perfil). Sem histórico: primeiro canal. */
    private fun restoreLast() {
        val pid = Session.info?.id ?: return
        val (key, grp) = Store.lastLive(this, pid)
        val live = Session.catalog?.live ?: emptyList()
        if (key.isNotEmpty() && live.any { it.key == key }) {
            var gi = groups.indexOfFirst { it.first == grp }
            if (gi >= 0 && groups[gi].second.none { it.key == key }) gi = -1
            if (gi < 0) gi = 0
            if (gi != catIdx) selectCat(gi)
            val idx = channels.indexOfFirst { it.key == key }
            if (idx >= 0) { focusedIdx = idx; chRv.scrollToPosition(idx); updateDetails(); updateHint() }
            autoKey = key
        } else {
            autoKey = channels.firstOrNull()?.key ?: ""
        }
    }

    private fun applyChannels() {
        channels = if (query.length < 2) groups[catIdx].second
        else (Session.catalog?.live ?: emptyList()).filter { it.title.contains(query, true) }.take(300)
        focusedIdx = 0
        chAdapter = ChAdapter()
        chRv.adapter = chAdapter
        emptyTxt.visibility = if (channels.isEmpty()) View.VISIBLE else View.GONE
        emptyTxt.text = when {
            query.length >= 2 -> "Nenhum canal encontrado."
            groups[catIdx].first == FAV -> "Nenhum favorito ainda.\nEscolha um canal e aperte ★ Favorito."
            else -> "Nenhum canal nesta categoria."
        }
        updateDetails()
        updateHint()
    }

    /** Marca a categoria escolhida sem recriar as linhas (o foco não se perde). */
    private fun refreshCats() {
        for (k in 0 until catRv.childCount) {
            val vh = catRv.getChildViewHolder(catRv.getChildAt(k)) as? CatVH ?: continue
            paintCat(vh, vh.adapterPosition == catIdx)
        }
    }

    private fun paintCat(vh: CatVH, sel: Boolean) {
        vh.root.isSelected = sel
        vh.name.setTextColor(if (sel) Color.WHITE else 0xFFD5DAE6.toInt())
        vh.icon.setColorFilter(if (sel) BLUE_L else DIM)
    }

    // ---------- prévia ----------
    /** Mover o foco (D-pad) só guarda a seleção e atualiza os detalhes: nada é carregado até o usuário apertar OK. */
    private fun channelFocused(i: Int) {
        focusedIdx = i
        updateDetails()
        updateHint()
    }

    private fun rememberLast(x: Item) {
        val pid = Session.info?.id ?: return
        Store.setLastLive(this, pid, x.key, if (query.length >= 2) "Todos os canais" else groups[catIdx].first)
    }

    private fun startPreview(x: Item) {
        val p = player ?: return
        previewKey = x.key
        previewItem = x
        rememberLast(x)
        p.setMediaItem(MediaItem.fromUri(x.url))
        p.prepare()
        p.volume = if (muted) 0f else 1f
        p.playWhenReady = true
        paintPlaying()
        updateTech()
        updateHint()
    }

    /** Só o OK (DPAD_CENTER / ENTER / clique) reproduz: se o canal ainda não está na prévia, toca nela; se já está, abre em tela cheia. */
    private fun onChannelOk(pos: Int) {
        val x = channels.getOrNull(pos) ?: return
        focusedIdx = pos
        if (previewKey == x.key) openChannel(x) else startPreview(x)
    }

    /**
     * Tela cheia. Se este canal já está tocando na prévia, entrega o MESMO player para a tela cheia
     * (o canal continua de onde está, sem recarregar). Se não, libera a prévia e abre normalmente.
     */
    private fun openChannel(x: Item) {
        resumeKey = x.key
        rememberLast(x)
        val p = player
        if (p != null && previewKey == x.key && p.playerError == null && p.playbackState != Player.STATE_IDLE) {
            previewListener?.let { p.removeListener(it) }
            previewListener = null
            player = null            // o player passa a ser da tela cheia: esta tela não o libera mais
            previewKey = ""
            previewItem = null
            PlayerHandoff.offer(p, x.url)
        } else {
            releasePlayer()
        }
        PlayerActivity.start(this, x.key, x.title, x.poster, x.url, K_LIVE, groups[catIdx].first, true)
    }

    private fun releasePlayer() {
        previewKey = ""
        previewItem = null
        previewListener = null
        if (this::previewView.isInitialized) previewView.player = null
        player?.release()
        player = null
    }

    /** Destaca o cartão que está tocando na prévia e atualiza os selos do vídeo. */
    private fun paintPlaying() {
        for (k in 0 until chRv.childCount) {
            val vh = chRv.getChildViewHolder(chRv.getChildAt(k)) as? ChVH ?: continue
            vh.root.isSelected = vh.key == previewKey && previewKey.isNotEmpty()
        }
        val pi = previewItem
        if (pi == null) playingTag.visibility = View.GONE
        else {
            val n = Session.liveNumber(pi.key)
            playingTag.text = (if (n > 0) String.format(Locale.US, "%03d  ", n) else "") + pi.title
            playingTag.visibility = View.VISIBLE
        }
    }

    private fun updateHint() {
        val fx = channels.getOrNull(focusedIdx)
        hint.visibility = if (fx != null && fx.key != previewKey) View.VISIBLE else View.GONE
    }

    private fun qualityOf(h: Int): String = if (h >= 2000) "4K" else if (h > 0) "${h}p" else ""

    /** Selo do topo da prévia: resolução e quadros por segundo reais do vídeo que está tocando. */
    private fun updateTech() {
        var s = "PREVIEW AO VIVO"
        val f = player?.videoFormat
        if (f != null && f.height > 0) {
            s += "  •  " + qualityOf(f.height)
            if (f.frameRate > 1f) s += "  •  " + Math.round(f.frameRate) + " FPS"
        }
        previewTag.text = s
    }

    // ---------- detalhes ----------
    private fun chip(t: String): TextView = Ui.text(this, t, 10f, true, Color.WHITE).apply {
        setPadding(dp(9f), dp(4f), dp(9f), dp(4f))
        background = sh(0x1FFFFFFF, 6f, 0x33FFFFFF, 1f)
        maxLines = 1
    }

    /** Selos de qualidade: tirados do nome do canal e, se o canal está na prévia, do vídeo real. */
    private fun qualityChips(x: Item): List<String> {
        val t = x.title.uppercase(Locale.ROOT)
        val out = LinkedHashSet<String>()
        if (t.contains("4K") || t.contains("UHD")) out.add("4K UHD")
        else if (t.contains("FHD")) out.add("FULL HD")
        else if (Regex("\\bHD\\b").containsMatchIn(t)) out.add("HD")
        else if (Regex("\\bSD\\b").containsMatchIn(t)) out.add("SD")
        if (t.contains("HDR")) out.add("HDR")
        if (t.contains("HEVC") || t.contains("H265") || t.contains("H.265")) out.add("H.265")
        if (t.contains("60FPS") || t.contains("60 FPS")) out.add("60 FPS")
        if (x.key == previewKey) {
            val f = player?.videoFormat
            if (f != null && f.height > 0) {
                out.add(qualityOf(f.height))
                if (f.frameRate > 1f) out.add(Math.round(f.frameRate).toString() + " FPS")
            }
        }
        if (out.isEmpty()) out.add("AO VIVO")
        return out.take(4)
    }

    private fun paintFav(on: Boolean) {
        favBtn.icon.setColorFilter(if (on) GOLD else Color.WHITE)
        favBtn.label.setTextColor(if (on) GOLD else Color.WHITE)
    }

    private fun updateDetails() {
        if (!this::detTitle.isInitialized) return
        val x = channels.getOrNull(focusedIdx)
        chipRow.removeAllViews()
        if (x == null) {
            detTitle.text = "Nenhum canal"
            detSub.text = ""
            detDesc.text = ""
            nextCard.visibility = View.GONE
            paintFav(false)
            return
        }
        val n = Session.liveNumber(x.key)
        detTitle.text = if (n > 0) x.title + "  •  Canal " + String.format(Locale.US, "%03d", n) else x.title
        val sp = SpannableStringBuilder((x.group.ifEmpty { "Canal" }) + "  •  ")
        val st = sp.length
        sp.append("Ao Vivo")
        sp.setSpan(ForegroundColorSpan(LIVE_RED), st, sp.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        detSub.text = sp
        paintFav(Store.isFav(this, x.key))

        val nowSec = System.currentTimeMillis() / 1000
        val e = nowMap[x.key]
        if (e == null) {
            detDesc.text = "Carregando programação…"
            nextCard.visibility = View.GONE
            requestEpg(x, null)
        } else {
            val idx = e.indexOfFirst { it.isNow(nowSec) }.let { if (it < 0) 0 else it }
            val cur = e.getOrNull(idx)
            val nxt = e.getOrNull(idx + 1)
            if (cur == null || cur.title.isEmpty()) {
                detDesc.text = "Sem informações de programação para este canal."
            } else {
                val sb = StringBuilder("No ar: ").append(cur.title)
                if (cur.start > 0 && cur.end > cur.start) {
                    val min = ((cur.end - nowSec) / 60).coerceAtLeast(0)
                    sb.append("  (").append(span(cur)).append(")  •  ").append(min).append(" min restantes")
                }
                detDesc.text = sb.toString()
            }
            if (nxt != null && nxt.title.isNotEmpty()) {
                nextTitle.text = nxt.title
                nextTime.text = if (nxt.start > 0 && nxt.end > nxt.start) span(nxt) else ""
                nextCard.visibility = View.VISIBLE
            } else nextCard.visibility = View.GONE
        }
        for (t in qualityChips(x)) {
            chipRow.addView(chip(t), LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { rightMargin = dp(8f) })
        }
    }

    private fun toggleFav() {
        val x = channels.getOrNull(focusedIdx) ?: return
        val on = Store.toggleFav(this, x.key)
        groups = groups.dropLast(1) + Pair(FAV, favList())
        paintFav(on)
        Toast.makeText(this, if (on) "Adicionado aos favoritos" else "Removido dos favoritos", Toast.LENGTH_SHORT).show()
        // dentro de "Favoritos", remover o canal tira ele da lista
        if (!on && query.length < 2 && groups[catIdx].first == FAV) applyChannels()
    }

    private fun showGuide() {
        val x = channels.getOrNull(focusedIdx) ?: return
        val inf = Session.info ?: return
        if (inf.type != "xtream") {
            Toast.makeText(this, "Guia de programação indisponível para esta lista", Toast.LENGTH_SHORT).show()
            return
        }
        Toast.makeText(this, "Carregando guia…", Toast.LENGTH_SHORT).show()
        Net.extra.execute {
            val list = try { Loader.epgList(inf, x, 10) } catch (ex: Exception) { emptyList() }
            Net.ui.post {
                if (isFinishing) return@post
                val shown = list.filter { it.title.isNotEmpty() }
                if (shown.isEmpty()) {
                    Toast.makeText(this, "Sem guia de programação para este canal", Toast.LENGTH_SHORT).show()
                } else {
                    val nowSec = System.currentTimeMillis() / 1000
                    val noop: () -> Unit = {}
                    val opts = shown.map { p ->
                        val t = (if (p.start > 0 && p.end > p.start) span(p) + "   " else "") + p.title +
                            (if (p.isNow(nowSec)) "   (agora)" else "")
                        Pair(t, noop)
                    }
                    Ui.glassMenu(this, x.title, "Guia de programação", opts)
                }
            }
        }
    }

    // ---------- ciclo de vida ----------
    /** Player devolvido pela tela cheia (VOLTAR): a prévia segue tocando o mesmo canal, sem recarregar. */
    private fun adoptBack(): Boolean {
        val b = PlayerHandoff.takeBack() ?: return false
        val (p, key, _) = b
        val l = object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (player === p) { updateTech(); updateDetails() }
            }
        }
        p.addListener(l)
        previewListener = l
        p.volume = if (muted) 0f else 1f
        previewView.player = p
        player = p
        val x = Session.catalog?.byKey?.get(key)
        previewKey = key
        previewItem = x
        // zapeando na tela cheia o canal pode ter mudado: realinha a grade nele
        val idx = channels.indexOfFirst { it.key == key }
        if (idx >= 0) {
            focusedIdx = idx
            chRv.scrollToPosition(idx)
        }
        if (x != null) rememberLast(x)
        paintPlaying()
        updateTech()
        updateDetails()
        updateHint()
        focusChannels()
        return true
    }

    override fun onStart() {
        super.onStart()
        if (player == null && adoptBack()) return
        if (player == null) {
            val http = DefaultHttpDataSource.Factory().setUserAgent(UA).setAllowCrossProtocolRedirects(true)
                .setConnectTimeoutMs(10000).setReadTimeoutMs(15000)
            val p = ExoPlayer.Builder(this).setMediaSourceFactory(DefaultMediaSourceFactory(http)).build()
            p.volume = if (muted) 0f else 1f
            val l = object : Player.Listener {
                override fun onVideoSizeChanged(videoSize: VideoSize) {
                    if (player === p) { updateTech(); updateDetails() }
                }
            }
            p.addListener(l)
            previewListener = l
            previewView.player = p
            player = p
            previewKey = ""
            previewItem = null
            paintPlaying()
            updateTech()
            updateHint()
            // a prévia só aparece quando o usuário aperta OK num canal; ao voltar da tela cheia, retoma no canal que estava
            val rk = resumeKey
            resumeKey = ""
            if (rk.isNotEmpty()) {
                Net.ui.postDelayed({
                    if (!isFinishing && player === p && previewKey.isEmpty()) {
                        val x = Session.catalog?.byKey?.get(rk)
                        if (x != null) startPreview(x)
                    }
                }, 350)
            } else if (autoKey.isNotEmpty()) {
                // abriu a aba Canais: já toca o último canal (ou o primeiro) na prévia
                val ak = autoKey
                autoKey = ""
                Net.ui.postDelayed({
                    if (!isFinishing && player === p && previewKey.isEmpty()) {
                        val x = Session.catalog?.byKey?.get(ak)
                        if (x != null) startPreview(x)
                    }
                }, 350)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        LicenseGuard.start(this) {
            releasePlayer()
            LicenseGuard.kick(this)
        }
    }

    override fun onPause() {
        super.onPause()
        LicenseGuard.stop(this)
    }

    override fun onStop() {
        super.onStop()
        PlayerHandoff.clear()   // se a tela cheia não pegou o player, descarta
        if (previewKey.isNotEmpty()) autoKey = previewKey   // saiu do app: ao voltar, retoma o mesmo canal
        releasePlayer()
        paintPlaying()
        updateHint()
    }

    override fun onDestroy() {
        super.onDestroy()
        PlayerHandoff.clearBack()
        Net.ui.removeCallbacks(tickRun)
    }

    // ---------- categorias (painel à esquerda) ----------
    inner class CatAdapter : RecyclerView.Adapter<CatVH>() {
        override fun getItemCount() = groups.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): CatVH {
            val c = parent.context
            val root = LinearLayout(c)
            root.orientation = LinearLayout.HORIZONTAL
            root.gravity = Gravity.CENTER_VERTICAL
            root.layoutParams = RecyclerView.LayoutParams(Ui.MATCH, Ui.WRAP).apply {
                setMargins(0, dp(2f), 0, dp(2f))
            }
            root.minimumHeight = dp(40f)
            root.setPadding(dp(12f), dp(8f), dp(10f), dp(8f))
            root.isFocusable = true
            root.isClickable = true
            root.background = ProfileUi.states(c, 12f, 0x00000000, 0, 0x264D8DFF, BLUE, 0x404D8DFF, BLUE_L)
            val icon = ProfileUi.icon(c, R.drawable.si_tv, 18f, DIM)
            root.addView(icon)
            val name = Ui.text(c, "", 12.5f, true, Color.WHITE)
            name.maxLines = 2
            name.ellipsize = TextUtils.TruncateAt.END
            name.setPadding(dp(10f), 0, 0, 0)
            root.addView(name, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
            val vh = CatVH(root, icon, name)
            // passar o cursor pela categoria só move o foco; a lista só troca quando apertar OK (setOnClickListener no bind)
            root.setOnKeyListener { _, code, ev ->
                if (ev.action == KeyEvent.ACTION_DOWN && code == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    focusChannelCell()
                    true
                } else false
            }
            return vh
        }

        override fun onBindViewHolder(h: CatVH, i: Int) {
            val nm = groups[i].first
            h.name.text = catLabel(nm).uppercase(Locale.getDefault())
            h.icon.setImageResource(catIcon(nm))
            paintCat(h, i == catIdx)
            h.root.setOnClickListener { selectCat(i); focusChannels() }
        }
    }

    // ---------- grade de canais ----------
    inner class ChAdapter : RecyclerView.Adapter<ChVH>() {
        override fun getItemCount() = channels.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ChVH {
            val c = parent.context
            val root = LinearLayout(c)
            root.orientation = LinearLayout.HORIZONTAL
            root.gravity = Gravity.CENTER_VERTICAL
            root.layoutParams = RecyclerView.LayoutParams(Ui.MATCH, dp(60f)).apply {
                setMargins(dp(2f), dp(3f), dp(2f), dp(3f))
            }
            root.setPadding(dp(12f), 0, dp(14f), 0)
            root.isFocusable = true
            root.isClickable = true
            root.background = cardBg()

            val num = Ui.text(c, "", 12f, true, DIM)
            num.maxLines = 1
            root.addView(num, LinearLayout.LayoutParams(dp(32f), Ui.WRAP))

            val logoBox = FrameLayout(c)
            val logo = ImageView(c)
            logo.scaleType = ImageView.ScaleType.FIT_CENTER
            logo.setPadding(dp(2f), dp(2f), dp(2f), dp(2f))
            logoBox.addView(logo, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
            val logoTxt = Ui.text(c, "", 9f, true, Color.WHITE)
            logoTxt.gravity = Gravity.CENTER
            logoTxt.maxLines = 3
            logoTxt.ellipsize = TextUtils.TruncateAt.END
            logoBox.addView(logoTxt, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
            root.addView(logoBox, LinearLayout.LayoutParams(dp(44f), dp(38f)).apply { leftMargin = dp(4f); rightMargin = dp(12f) })

            val col = LinearLayout(c)
            col.orientation = LinearLayout.VERTICAL
            col.gravity = Gravity.CENTER_VERTICAL
            val r1 = LinearLayout(c)
            r1.orientation = LinearLayout.HORIZONTAL
            r1.gravity = Gravity.CENTER_VERTICAL
            val name = Ui.text(c, "", 14.5f, true, Color.WHITE)
            name.maxLines = 1
            name.ellipsize = TextUtils.TruncateAt.END
            val bar = progBar()
            val pct = Ui.text(c, "", 11.5f, true, Color.WHITE)
            pct.gravity = Gravity.END
            pct.maxLines = 1
            r1.addView(name, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
            r1.addView(bar, LinearLayout.LayoutParams(dp(52f), dp(4f)).apply { leftMargin = dp(8f) })
            r1.addView(pct, LinearLayout.LayoutParams(dp(36f), Ui.WRAP).apply { leftMargin = dp(6f) })
            val r2 = LinearLayout(c)
            r2.orientation = LinearLayout.HORIZONTAL
            r2.gravity = Gravity.CENTER_VERTICAL
            val prog = Ui.text(c, "", 11.5f, false, DIM)
            prog.maxLines = 1
            prog.ellipsize = TextUtils.TruncateAt.END
            val time = Ui.text(c, "", 10f, false, DIM)
            time.maxLines = 1
            r2.addView(prog, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
            r2.addView(time, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { leftMargin = dp(8f) })
            col.addView(r1, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
            col.addView(r2, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(3f) })
            root.addView(col, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))

            val vh = ChVH(root, num, logo, logoTxt, name, bar, pct, prog, time)
            root.setOnFocusChangeListener { _, f ->
                if (f) {
                    val pos = vh.adapterPosition
                    if (pos != RecyclerView.NO_POSITION) channelFocused(pos)
                }
            }
            root.setOnClickListener {
                val pos = vh.adapterPosition
                if (pos != RecyclerView.NO_POSITION) onChannelOk(pos)
            }
            root.setOnKeyListener { _, code, ev ->
                if (ev.action == KeyEvent.ACTION_DOWN) {
                    when (code) {
                        KeyEvent.KEYCODE_DPAD_LEFT -> { focusCategoryRow(); true }
                        KeyEvent.KEYCODE_DPAD_RIGHT -> { watchBtn.root.requestFocus(); true }
                        // no último canal ▼ para: o foco não sai da grade (nem cai em outra categoria)
                        KeyEvent.KEYCODE_DPAD_DOWN -> vh.adapterPosition >= channels.size - 1
                        else -> false
                    }
                } else false
            }
            return vh
        }

        override fun onBindViewHolder(h: ChVH, i: Int) {
            val x = channels[i]
            h.key = x.key
            h.root.isSelected = previewKey.isNotEmpty() && x.key == previewKey
            val n = Session.liveNumber(x.key)
            h.num.text = if (n > 0) String.format(Locale.US, "%03d", n) else ""
            if (x.poster.isNotEmpty()) {
                h.logoTxt.visibility = View.GONE
                h.logo.load(x.poster) { size(160, 120); crossfade(false) }
            } else {
                h.logo.setImageDrawable(null)
                h.logoTxt.visibility = View.VISIBLE
                h.logoTxt.text = x.title
            }
            applyNow(h, x)
        }
    }

    private fun span(p: EpgNow): String = fmt.format(Date(p.start * 1000)) + " - " + fmt.format(Date(p.end * 1000))

    /** Preenche programa, barra, % e horário do cartão; busca o guia quando ainda não tem. */
    private fun applyNow(h: ChVH, x: Item) {
        val e = nowMap[x.key]
        if (e == null) {
            fill(h, x, null)
            requestEpg(x, h)
            return
        }
        val nowSec = System.currentTimeMillis() / 1000
        val idx = e.indexOfFirst { it.isNow(nowSec) }.let { if (it < 0) 0 else it }
        fill(h, x, e.getOrNull(idx))
    }

    private fun fill(h: ChVH, x: Item, cur: EpgNow?) {
        h.name.text = x.title
        val nowSec = System.currentTimeMillis() / 1000
        if (cur == null || cur.title.isEmpty()) {
            h.prog.text = x.group
            h.bar.visibility = View.GONE
            h.pct.visibility = View.GONE
            h.time.text = ""
        } else {
            h.prog.text = cur.title
            if (cur.start > 0 && cur.end > cur.start) {
                h.bar.visibility = View.VISIBLE
                h.bar.progress = cur.progress(nowSec)
                h.pct.visibility = View.VISIBLE
                h.pct.text = (cur.progress(nowSec) / 10).toString() + "%"
                h.time.text = span(cur)
            } else {
                h.bar.visibility = View.GONE
                h.pct.visibility = View.GONE
                h.time.text = ""
            }
        }
    }

    /** Busca o guia do canal ([h] = cartão que pediu; some o pedido se o cartão já foi reciclado e o canal não é o selecionado). */
    private fun requestEpg(x: Item, h: ChVH?) {
        val inf = Session.info ?: return
        if (inf.type != "xtream") {
            nowMap[x.key] = emptyList()
            return
        }
        if (!pending.add(x.key)) return
        Net.extra.execute {
            if (h != null && h.key != x.key && channels.getOrNull(focusedIdx)?.key != x.key) {
                pending.remove(x.key)
                return@execute
            }
            val list = try { Loader.epgList(inf, x, 4) } catch (ex: Exception) { emptyList() }
            nowMap[x.key] = list
            pending.remove(x.key)
            Net.ui.post { if (!isFinishing) onEpg(x.key) }
        }
    }

    private fun onEpg(key: String) {
        for (k in 0 until chRv.childCount) {
            val vh = chRv.getChildViewHolder(chRv.getChildAt(k)) as? ChVH ?: continue
            if (vh.key == key) channels.getOrNull(vh.adapterPosition)?.let { applyNow(vh, it) }
        }
        if (channels.getOrNull(focusedIdx)?.key == key) updateDetails()
    }

    private fun refreshRows() {
        for (k in 0 until chRv.childCount) {
            val vh = chRv.getChildViewHolder(chRv.getChildAt(k)) as? ChVH ?: continue
            channels.getOrNull(vh.adapterPosition)?.let { applyNow(vh, it) }
        }
    }

    private companion object {
        const val FAV = "Favoritos"
    }
}
