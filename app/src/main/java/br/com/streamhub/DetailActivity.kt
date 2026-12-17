package br.com.streamhub

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Outline
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.load

class EpVH(
    val root: LinearLayout, val thumb: FrameLayout, val img: ImageView, val num: TextView,
    val bar: ProgressBar, val check: TextView, val title: TextView, val plot: TextView, val dur: TextView
) : RecyclerView.ViewHolder(root)

/** Tela do título: menu à esquerda (Assistir, Episódios e mais, Mais títulos como este) sobre o trailer/banner. */
class DetailActivity : Activity() {

    private class MI(val root: LinearLayout, val icon: ImageView, val label: TextView)

    private var item: Item? = null
    private var info: ListInfo? = null
    private lateinit var bg: ImageView
    private lateinit var previewBox: FrameLayout
    private lateinit var page: FrameLayout
    private val preview by lazy { PreviewHost(this) }
    private var trailerId = ""
    private var tmdbTrailer = ""   // trailer achado no TMDB (tem prioridade sobre o da lista)
    private var sd: SeriesData? = null
    private var curPage = 0
    private var curSeason = -1
    private var fullPlot = ""
    private var extraDone = false

    // referências da página principal (atualizadas quando os dados chegam)
    private var plotTv: TextView? = null
    private var metaTv: TextView? = null
    private var castTv: TextView? = null
    private var playMi: MI? = null
    private var epMi: MI? = null
    private var listMi: MI? = null
    private var thumbs: List<ImageView> = emptyList()

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val inf = Session.info
        val x = Session.catalog?.byKey?.get(intent.getStringExtra("key") ?: "")
        if (x == null || inf == null) { finish(); return }
        item = x
        info = inf
        val dm = resources.displayMetrics

        val root = FrameLayout(this)
        root.setBackgroundColor(Ui.BG)
        bg = ImageView(this)
        bg.scaleType = ImageView.ScaleType.CENTER_CROP
        root.addView(bg, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        loadBg()
        previewBox = FrameLayout(this)
        root.addView(previewBox, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        val left = View(this)
        left.background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(0xF5000000.toInt(), 0xB0000000.toInt(), 0x00000000))
        root.addView(left, FrameLayout.LayoutParams((dm.widthPixels * 0.72f).toInt(), Ui.MATCH, Gravity.START))
        val bottom = View(this)
        bottom.background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0x00000000, 0xEE000000.toInt()))
        root.addView(bottom, FrameLayout.LayoutParams(Ui.MATCH, (dm.heightPixels * 0.4f).toInt(), Gravity.BOTTOM))
        page = FrameLayout(this)
        root.addView(page, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        setContentView(root)

        if (x.trailer.isNotEmpty()) trailerId = x.trailer
        showMain()
        loadExtras(x, inf)
        loadTmdbTrailer(x)
    }

    /** Procura o trailer no TMDB pelo nome do título; funciona em qualquer tipo de lista (Xtream, M3U...). */
    private fun loadTmdbTrailer(x: Item) {
        if (x.kind == K_LIVE) return
        Tmdb.trailerId(this, x.title, x.kind) { tid ->
            if (isFinishing || tid.isEmpty()) return@trailerId
            tmdbTrailer = tid
            trailerId = tid
            refreshMain()
            startBgTrailer()
        }
    }

    private var bgTmdb = false   // o fundo já é do TMDB (não troca mais pelo da lista)
    private var bgUrl = ""

    private fun setBgUrl(url: String, quick: String = "") {
        if (url.isEmpty() || url == bgUrl) return
        bgUrl = url
        val loadHd = { bg.load(url) { placeholder(bg.drawable); crossfade(true); allowRgb565(false) } }
        if (quick.isNotEmpty() && quick != url && bg.drawable == null) {
            // abre na hora com a arte do TMDB em tamanho médio (a mesma do cartão da home, já no disco) e troca pela HD sem piscar
            bg.load(quick) {
                crossfade(false); allowRgb565(false)
                listener(onSuccess = { _, _ -> if (bgUrl == url) loadHd() }, onError = { _, _ -> if (bgUrl == url) loadHd() })
            }
        } else loadHd()
    }

    /** Fundo da tela do título: banner do TMDB (sem texto quando existir); a imagem da lista só se o TMDB não tiver nenhuma. */
    private fun loadBg() {
        val x = item ?: return
        if (bgTmdb) return
        if (x.kind == K_LIVE) {
            setBgUrl(if (x.backdrop.isNotEmpty()) Img.hd(x.backdrop, true) else Img.hd(x.poster, false))
            return
        }
        val tb = Tmdb.peekBasic(this, x.title, x.kind)
        if (tb != null) applyBg(x, tb)
        else Tmdb.basic(this, x.title, x.kind, 1) { r -> if (!isFinishing && !isDestroyed) applyBg(x, r) }
    }

    private fun applyBg(x: Item, tb: TmdbBasic) {
        val art = if (tb.id != 0) Tmdb.peekArt(this, x.title, x.kind) else null
        val url = when {
            art != null && art.backdrop.isNotEmpty() -> Img.tmdbBack(art.backdrop, "w1280")
            tb.backdrop.isNotEmpty() -> Img.tmdbBack(tb.backdrop, "w1280")
            tb.poster.isNotEmpty() -> Img.tmdbBack(tb.poster, "w780")
            x.backdrop.isNotEmpty() -> Img.hd(x.backdrop, true)
            else -> Img.hd(x.poster, false)
        }
        if (tb.backdrop.isNotEmpty() || tb.poster.isNotEmpty()) bgTmdb = true
        val quick = when {
            art != null && art.backdrop.isNotEmpty() -> Img.artBack(art.backdrop)
            tb.backdrop.isNotEmpty() -> Img.tmdbBack(tb.backdrop, "w780")
            else -> ""
        }
        setBgUrl(url, quick)
        // banner sem texto: melhor para o título por cima
        if (tb.id != 0 && art == null) {
            Tmdb.art(this, x.title, x.kind) { a ->
                if (!isFinishing && !isDestroyed && a.backdrop.isNotEmpty()) setBgUrl(Img.tmdbBack(a.backdrop, "w1280"))
            }
        }
    }

    // ---------- blocos de interface ----------
    private fun menuItem(icon: Int, text: String, onClick: () -> Unit): MI {
        val root = LinearLayout(this)
        root.orientation = LinearLayout.HORIZONTAL
        root.gravity = Gravity.CENTER_VERTICAL
        root.setPadding(Ui.dp(this, 14f), Ui.dp(this, 9f), Ui.dp(this, 22f), Ui.dp(this, 9f))
        val iv = ImageView(this)
        iv.setImageResource(icon)
        iv.setColorFilter(0xFFD0D0D0.toInt())
        root.addView(iv, LinearLayout.LayoutParams(Ui.dp(this, 22f), Ui.dp(this, 22f)))
        val tv = Ui.text(this, text, 16f, true, 0xFFD0D0D0.toInt())
        tv.setPadding(Ui.dp(this, 12f), 0, 0, 0)
        root.addView(tv)
        root.isFocusable = true
        root.isClickable = true
        root.background = Ui.rect(this, 0, 8f)
        root.setOnFocusChangeListener { _, f ->
            root.background = Ui.rect(this, if (f) 0xFFFFFFFF.toInt() else 0, 8f)
            tv.setTextColor(if (f) Color.BLACK else 0xFFD0D0D0.toInt())
            iv.setColorFilter(if (f) Color.BLACK else 0xFFD0D0D0.toInt())
        }
        root.setOnClickListener { onClick() }
        return MI(root, iv, tv)
    }

    private fun chip(t: String): TextView {
        val tv = Ui.text(this, t, 12f, true, Color.WHITE)
        tv.setPadding(Ui.dp(this, 6f), Ui.dp(this, 1f), Ui.dp(this, 6f), Ui.dp(this, 1f))
        tv.background = Ui.rect(this, Color.TRANSPARENT, 3f, 0xFFB3B3B3.toInt())
        return tv
    }

    private fun kindName(x: Item) = when (x.kind) { K_LIVE -> "C A N A L"; K_MOVIE -> "F I L M E"; else -> "S É R I E" }

    // ---------- página 0: informações e menu ----------
    private fun showMain() {
        val x = item ?: return
        curPage = 0
        bg.alpha = 1f
        page.removeAllViews()
        val dm = resources.displayMetrics
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(Ui.dp(this, 40f), Ui.dp(this, 34f), 0, Ui.dp(this, 20f))

        col.addView(Ui.text(this, kindName(x), 11f, true, 0xFFD0D0D0.toInt()))
        val title = Ui.text(this, x.title, 44f, true, Color.WHITE)
        title.maxLines = 2
        title.setShadowLayer(8f, 0f, 2f, Color.BLACK)
        Ui.titleStyle(title, x.group, x.title, x.kind)
        title.setPadding(0, Ui.dp(this, 4f), 0, Ui.dp(this, 8f))
        col.addView(title, LinearLayout.LayoutParams((dm.widthPixels * 0.5f).toInt(), Ui.WRAP))
        // arte do nome vinda do TMDB no lugar do texto (se o TMDB não tiver, fica o texto)
        val logo = ImageView(this)
        logo.adjustViewBounds = true
        logo.scaleType = ImageView.ScaleType.FIT_START
        logo.maxWidth = (dm.widthPixels * 0.38f).toInt()
        logo.maxHeight = Ui.dp(this, 120f)
        logo.visibility = View.GONE
        col.addView(logo, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { bottomMargin = Ui.dp(this@DetailActivity, 8f) })
        Img.titleLogo(this, x.title, x.kind) { u ->
            if (!isFinishing && !isDestroyed) {
                logo.load(u) {
                    crossfade(true)
                    listener(onSuccess = { _, _ -> if (!isFinishing && !isDestroyed) { title.visibility = View.GONE; logo.visibility = View.VISIBLE } })
                }
            }
        }

        val metaRow = LinearLayout(this)
        metaRow.orientation = LinearLayout.HORIZONTAL
        metaRow.gravity = Gravity.CENTER_VERTICAL
        val mt = Ui.text(this, metaLine(x), 13f, true, 0xFFE0E0E0.toInt())
        metaTv = mt
        metaRow.addView(mt)
        metaRow.addView(chip("HD"), LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { leftMargin = Ui.dp(this@DetailActivity, 10f) })
        val cc = ImageView(this)
        cc.setImageResource(R.drawable.si_cc)
        cc.setColorFilter(Color.WHITE)
        metaRow.addView(cc, LinearLayout.LayoutParams(Ui.dp(this, 18f), Ui.dp(this, 18f)).apply { leftMargin = Ui.dp(this@DetailActivity, 8f) })
        col.addView(metaRow)

        if (x.rating.isNotEmpty() && x.rating != "0" && x.rating != "null") {
            val ar = LinearLayout(this)
            ar.orientation = LinearLayout.HORIZONTAL
            ar.gravity = Gravity.CENTER_VERTICAL
            ar.setPadding(0, Ui.dp(this, 6f), 0, 0)
            ar.addView(chip("★ " + x.rating))
            ar.addView(Ui.text(this, x.group, 12f, false, 0xFFCFCFCF.toInt()),
                LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { leftMargin = Ui.dp(this@DetailActivity, 8f) })
            col.addView(ar)
        }

        val pl = Ui.text(this, x.plot, 14f, false, 0xFFE8E8E8.toInt())
        pl.maxLines = 4
        pl.setPadding(0, Ui.dp(this, 10f), 0, Ui.dp(this, 6f))
        plotTv = pl
        col.addView(pl, LinearLayout.LayoutParams((dm.widthPixels * 0.5f).toInt(), Ui.WRAP))
        val cs = Ui.text(this, if (x.cast.isEmpty()) "" else "Elenco: " + x.cast, 12f, false, Ui.DIM)
        cs.maxLines = 2
        castTv = cs
        col.addView(cs, LinearLayout.LayoutParams((dm.widthPixels * 0.5f).toInt(), Ui.WRAP))

        // avaliação: 👎 👍 ❤
        val rate = LinearLayout(this)
        rate.orientation = LinearLayout.HORIZONTAL
        rate.setPadding(0, Ui.dp(this, 12f), 0, Ui.dp(this, 8f))
        val defs = listOf(Pair(R.drawable.si_thumb_down, -1), Pair(R.drawable.si_thumb_up, 1), Pair(R.drawable.si_heart, 2))
        val tl = ArrayList<ImageView>()
        for ((res, v) in defs) {
            val btn = Ui.iconBtn(this, res, 0x22FFFFFF) { }
            fun paint(f: Boolean) {
                btn.setColorFilter(if (f) Color.BLACK else if (Store.rating(this, x.key) == v) Ui.ACC else Color.WHITE)
            }
            btn.setOnClickListener {
                Store.setRating(this, x.key, if (Store.rating(this, x.key) == v) 0 else v)
                paint(true)
                Toast.makeText(this, "Avaliação salva", Toast.LENGTH_SHORT).show()
            }
            btn.setOnFocusChangeListener { _, f -> paint(f) }
            paint(false)
            tl.add(btn)
            rate.addView(btn, LinearLayout.LayoutParams(Ui.dp(this, 40f), Ui.dp(this, 40f)).apply { rightMargin = Ui.dp(this@DetailActivity, 10f) })
        }
        thumbs = tl
        col.addView(rate)

        // menu
        val pm = menuItem(R.drawable.si_play, playText(x)) { playMain() }
        playMi = pm
        col.addView(pm.root)
        if (x.kind == K_SERIES && !x.direct) {
            val em = menuItem(R.drawable.si_series, "Episódios e mais") { showEpisodes() }
            epMi = em
            col.addView(em.root)
        } else if (x.kind == K_MOVIE) {
            col.addView(menuItem(R.drawable.si_trailer, "Trailers e mais") { openTrailer() }.root)
        }
        col.addView(menuItem(R.drawable.si_grid, "Mais títulos como este") { showSimilar() }.root)
        val lm = menuItem(R.drawable.si_add, listText(x)) { toggleList() }
        listMi = lm
        col.addView(lm.root)

        page.addView(col, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        pm.root.post { pm.root.requestFocus() }
        startBgTrailer()
    }

    private fun metaLine(x: Item): String {
        val s = sd
        val parts = ArrayList<String>()
        if (x.meta.isNotEmpty()) parts.add(x.meta)
        else if (s != null && s.meta.isNotEmpty()) parts.add(s.meta)
        if (s != null && s.seasons.isNotEmpty()) {
            val eps = s.seasons.values.sumOf { it.size }
            parts.add(if (s.seasons.size > 1) s.seasons.size.toString() + " temporadas" else eps.toString() + " episódios")
        }
        if (parts.isEmpty()) parts.add(x.group)
        return parts.joinToString("  ·  ")
    }

    /** "34 min" / "1h 12min": o ponto em que você parou. */
    private fun minText(ms: Long): String {
        val m = (ms / 60_000L).toInt()
        return when {
            m < 1 -> "menos de 1 min"
            m < 60 -> "$m min"
            m % 60 == 0 -> (m / 60).toString() + "h"
            else -> (m / 60).toString() + "h " + (m % 60) + "min"
        }
    }

    /** Já passou de 95% (terminou)? Aí o botão volta a ser "Assistir". */
    private fun resumable(key: String): Long {
        val pos = Store.getPos(this, key)
        val dur = Store.getDur(this, key)
        return if (pos > 10_000 && !(dur > 0 && pos >= dur * 0.95)) pos else 0L
    }

    private fun playText(x: Item): String {
        if (x.direct) {
            val pos = if (x.kind != K_LIVE) resumable(x.key) else 0L
            return if (pos > 0) "Continuar de " + minText(pos) else "Assistir"
        }
        val s = sd ?: return "Carregando…"
        val ep = nextEp(s) ?: return "Sem episódios"
        val pos = resumable(ep.key)
        return if (pos > 0) "Continuar T" + ep.season + " E" + ep.num + " · " + minText(pos)
        else "Assistir episódio " + (if (ep.season > 1) "T" + ep.season + " E" else "") + ep.num
    }

    private fun listText(x: Item) = if (Store.isFav(this, x.key)) "Remover da Minha lista" else "Adicionar à Minha lista"

    private fun refreshMain() {
        val x = item ?: return
        if (curPage != 0) return
        playMi?.label?.text = playText(x)
        listMi?.label?.text = listText(x)
        metaTv?.text = metaLine(x)
        plotTv?.text = x.plot
        castTv?.text = if (x.cast.isEmpty()) "" else "Elenco: " + x.cast
    }

    // ---------- dados ----------
    private fun loadExtras(x: Item, inf: ListInfo) {
        if (inf.type != "xtream") return
        Net.bg.execute {
            try {
                when (x.kind) {
                    K_MOVIE -> {
                        val e = Loader.vodInfo(inf, x)
                        Net.ui.post {
                            if (e.backdrop.isNotEmpty()) x.backdrop = e.backdrop
                            if (e.plot.isNotEmpty()) x.plot = e.plot
                            if (e.trailer.isNotEmpty()) x.trailer = e.trailer
                            x.meta = e.meta
                            x.cast = e.cast
                            x.extraLoaded = true
                            if (tmdbTrailer.isEmpty()) trailerId = e.trailer.ifEmpty { trailerId }
                            fullPlot = x.plot
                            loadBg()
                            refreshMain()
                            startBgTrailer()
                        }
                    }
                    K_LIVE -> {
                        val e = Loader.epg(inf, x)
                        Net.ui.post {
                            if (e.isNotEmpty()) {
                                x.plot = "Agora:  " + e[0] + (if (e.size > 1) "\n\nDepois:  " + e.drop(1).joinToString("\n") else "")
                                plotTv?.maxLines = 6
                                refreshMain()
                            }
                        }
                    }
                    else -> if (!x.direct) {
                        val s = Loader.seriesCache[x.key] ?: Loader.seriesInfo(inf, x)
                        Net.ui.post {
                            sd = s
                            if (s.backdrop.isNotEmpty()) x.backdrop = s.backdrop
                            if (s.plot.isNotEmpty()) x.plot = s.plot
                            if (s.trailer.isNotEmpty()) x.trailer = s.trailer
                            x.meta = s.meta
                            x.cast = s.cast
                            x.extraLoaded = true
                            if (tmdbTrailer.isEmpty()) trailerId = s.trailer.ifEmpty { trailerId }
                            fullPlot = x.plot
                            loadBg()
                            refreshMain()
                            startBgTrailer()
                        }
                    }
                }
            } catch (e: Exception) {
                if (!x.direct) Net.ui.post { playMi?.label?.text = "Indisponível" }
            }
        }
    }

    private fun nextEp(s: SeriesData): Episode? {
        val all = s.seasons.values.flatten()
        if (all.isEmpty()) return null
        for (h in Store.history(this)) {
            val e = all.firstOrNull { it.key == h.key }
            if (e != null) return e
        }
        return all[0]
    }

    // ---------- trailer de fundo ----------
    private fun startBgTrailer() {
        val mode = Store.trailerMode(this)
        if (mode == 0 || trailerId.isEmpty() || curPage != 0 || preview.active) return
        val id = trailerId
        Net.ui.postDelayed({
            if (!isFinishing && curPage == 0 && !preview.active) preview.play(previewBox, id, mode == 2, 0, null, bg)
        }, 400)
    }

    private fun openTrailer() {
        if (trailerId.isEmpty()) {
            Toast.makeText(this, "Não encontramos trailer para este título.", Toast.LENGTH_LONG).show()
            return
        }
        preview.stop()
        TrailerActivity.start(this, trailerId, item?.title ?: "")
    }

    // ---------- ações ----------
    private fun playMain() {
        val x = item ?: return
        preview.stop()
        if (x.direct) {
            PlayerActivity.start(this, x.key, x.title, x.poster, x.url, x.kind)
        } else {
            val s = sd ?: return
            val e = nextEp(s) ?: return
            playEpisode(e)
        }
    }

    private fun playEpisode(e: Episode) {
        val x = item ?: return
        preview.stop()
        Session.queue = sd?.seasons?.values?.flatten() ?: emptyList()
        Session.queueTitle = x.title
        Session.queuePoster = x.poster
        Session.queueKey = x.key
        PlayerActivity.start(this, e.key, x.title + " – T" + e.season + " E" + e.num, x.poster, e.url, K_SERIES)
    }

    private fun toggleList() {
        val x = item ?: return
        Store.toggleFav(this, x.key)
        listMi?.label?.text = listText(x)
    }

    // ---------- página 1: episódios ----------
    private fun showEpisodes() {
        val x = item ?: return
        val s = sd
        if (s == null || s.seasons.isEmpty()) {
            Toast.makeText(this, "Os episódios ainda estão carregando.", Toast.LENGTH_SHORT).show()
            return
        }
        curPage = 1
        preview.stop()
        bg.alpha = 0.28f
        page.removeAllViews()
        val dm = resources.displayMetrics
        val rowH = LinearLayout(this)
        rowH.orientation = LinearLayout.HORIZONTAL
        rowH.setPadding(Ui.dp(this, 36f), Ui.dp(this, 28f), Ui.dp(this, 24f), Ui.dp(this, 16f))

        val leftC = LinearLayout(this)
        leftC.orientation = LinearLayout.VERTICAL
        leftC.addView(Ui.text(this, kindName(x), 10f, true, 0xFFD0D0D0.toInt()))
        val t = Ui.text(this, x.title, 28f, true, Color.WHITE)
        t.maxLines = 2
        Ui.titleStyle(t, x.group, x.title, x.kind)
        leftC.addView(t)
        // logo da série (TMDB) no lugar do nome em texto
        val epLogo = ImageView(this)
        epLogo.adjustViewBounds = true
        epLogo.scaleType = ImageView.ScaleType.FIT_START
        epLogo.maxWidth = (dm.widthPixels * 0.22f).toInt()
        epLogo.maxHeight = Ui.dp(this, 84f)
        epLogo.visibility = View.GONE
        leftC.addView(epLogo, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { topMargin = Ui.dp(this@DetailActivity, 2f) })
        Img.titleLogo(this, x.title, x.kind) { u ->
            if (!isFinishing && !isDestroyed) epLogo.load(u) {
                crossfade(true)
                listener(onSuccess = { _, _ -> if (!isFinishing && !isDestroyed) { t.visibility = View.GONE; epLogo.visibility = View.VISIBLE } })
            }
        }
        val sm = Ui.text(this, metaLine(x), 12f, true, 0xFFD8D8D8.toInt())
        sm.setPadding(0, Ui.dp(this, 4f), 0, Ui.dp(this, 16f))
        leftC.addView(sm)

        val rv = RecyclerView(this)
        rv.layoutManager = LinearLayoutManager(this)
        rv.clipChildren = false
        rv.clipToPadding = false
        rv.setPadding(0, 0, 0, Ui.dp(this, 40f))
        rv.itemAnimator = null
        rv.setItemViewCacheSize(6)
        val hist = Store.history(this).associateBy { it.key }
        val firstEp = nextEp(s)
        if (curSeason !in s.seasons.keys) curSeason = firstEp?.season ?: s.seasons.keys.first()

        val seasonViews = ArrayList<Pair<Int, LinearLayout>>()
        // coluna da esquerda rola na vertical: qualquer quantidade de temporadas cabe (equivale a overflow-y:auto)
        val leftScroll = android.widget.ScrollView(this)
        leftScroll.isVerticalScrollBarEnabled = false
        leftScroll.isFillViewport = false
        leftScroll.clipToPadding = false
        leftScroll.isFocusable = false
        leftScroll.setPadding(0, 0, 0, Ui.dp(this, 24f))
        // equivale a scrollIntoView({block:'nearest', behavior:'smooth'})
        fun keepInView(v: View) {
            val r = android.graphics.Rect()
            v.getDrawingRect(r)
            leftScroll.offsetDescendantRectToMyCoords(v, r)
            val pad = Ui.dp(this, 12f)
            val top = leftScroll.scrollY
            val bottom = top + leftScroll.height - leftScroll.paddingBottom
            if (r.top - pad < top) leftScroll.smoothScrollTo(0, (r.top - pad).coerceAtLeast(0))
            else if (r.bottom + pad > bottom) leftScroll.smoothScrollTo(0, r.bottom + pad - (leftScroll.height - leftScroll.paddingBottom))
        }
        fun paintSeasons(focused: Int) {
            for ((n, v) in seasonViews) {
                val on = n == curSeason
                v.background = Ui.rect(this, if (n == focused) 0xFFFFFFFF.toInt() else if (on) 0x44FFFFFF else 0, 8f)
                for (k in 0 until v.childCount) (v.getChildAt(k) as? TextView)?.setTextColor(if (n == focused) Color.BLACK else Color.WHITE)
            }
        }

        // marcar / remover "assistido" (segurar OK numa temporada ou num episódio)
        fun markEps(list: List<Episode>, on: Boolean) {
            for (e in list) {
                Store.setWatched(this, e.key, on)
                Store.removeHist(this, e.key)
            }
        }
        fun epMenu(e: Episode) {
            val watched = Store.isWatched(this, e.key)
            val eps = s.seasons[e.season] ?: emptyList()
            val opts = ArrayList<Pair<String, () -> Unit>>()
            if (!watched) opts.add("Marcar como assistido" to { markEps(listOf(e), true); pendEp = e.key; showEpisodes() })
            else opts.add("Remover marcação de assistido" to { markEps(listOf(e), false); pendEp = e.key; showEpisodes() })
            opts.add("Marcar até aqui como assistidos" to {
                markEps(eps.filter { it.num <= e.num }, true); pendEp = e.key; showEpisodes()
            })
            Ui.glassMenu(this, "Episódio " + e.num, e.title, opts)
        }
        fun seasonMenu(n: Int) {
            val eps = s.seasons[n] ?: emptyList()
            val wc = eps.count { Store.isWatched(this, it.key) }
            Ui.glassMenu(this, if (s.seasons.size == 1) x.title else "Temporada $n", "${eps.size} episódios  ·  $wc assistidos", listOf(
                "Marcar tudo como assistido" to { markEps(eps, true); pendSeason = n; showEpisodes() },
                "Remover marcações de assistido" to { markEps(eps, false); pendSeason = n; showEpisodes() }
            ))
        }

        fun fill(season: Int, focusIdx: Int) {
            curSeason = season
            val eps = s.seasons[season] ?: emptyList()
            val ad = EpAdapter(eps, hist, { playEpisode(it) }, { epMenu(it) })
            rv.adapter = ad
            // prévia real de cada episódio (TMDB); até chegar usa a imagem da lista
            Tmdb.stills(this, x.title, season) { m ->
                if (!isFinishing && !isDestroyed && rv.adapter === ad && m.isNotEmpty()) ad.setStills(m)
            }
            paintSeasons(-1)
            if (focusIdx >= 0) {
                rv.scrollToPosition(focusIdx)
                rv.postDelayed({ rv.findViewHolderForAdapterPosition(focusIdx)?.itemView?.requestFocus() }, 150)
            }
        }

        var selRun: Runnable? = null
        for (n in s.seasons.keys) {
            val cnt = s.seasons[n]?.size ?: 0
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL
            row.setPadding(Ui.dp(this, 12f), Ui.dp(this, 9f), Ui.dp(this, 12f), Ui.dp(this, 9f))
            val a = Ui.text(this, if (s.seasons.size == 1) x.title else "Temporada $n", 14f, true, Color.WHITE)
            a.maxLines = 1
            row.addView(a, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
            row.addView(Ui.text(this, "$cnt episódios", 12f, false, Color.WHITE))
            row.isFocusable = true
            row.isClickable = true
            row.setOnFocusChangeListener { _, f ->
                paintSeasons(if (f) n else -1)
                if (f) keepInView(row)
                if (f && n != curSeason) {
                    selRun?.let { Net.ui.removeCallbacks(it) }
                    val r = Runnable { fill(n, -1); paintSeasons(n) }
                    selRun = r
                    Net.ui.postDelayed(r, 200)
                }
            }
            row.setOnClickListener { fill(n, 0) }
            row.setOnLongClickListener { seasonMenu(n); true }
            row.setOnKeyListener { _, code, ev ->
                if (code == android.view.KeyEvent.KEYCODE_MENU && ev.action == android.view.KeyEvent.ACTION_DOWN) { seasonMenu(n); true } else false
            }
            seasonViews.add(Pair(n, row))
            leftC.addView(row, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { bottomMargin = Ui.dp(this@DetailActivity, 4f) })
        }
        if (trailerId.isNotEmpty()) {
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            row.setPadding(Ui.dp(this, 12f), Ui.dp(this, 9f), Ui.dp(this, 12f), Ui.dp(this, 9f))
            row.addView(Ui.text(this, "Trailers e mais", 14f, true, Color.WHITE), LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
            row.addView(Ui.text(this, "1 vídeo", 12f, false, Color.WHITE))
            row.isFocusable = true
            row.isClickable = true
            row.setOnFocusChangeListener { _, f -> if (f) keepInView(row)
                row.background = Ui.rect(this, if (f) 0xFFFFFFFF.toInt() else 0, 8f)
                for (k in 0 until row.childCount) (row.getChildAt(k) as? TextView)?.setTextColor(if (f) Color.BLACK else Color.WHITE) }
            row.setOnClickListener { openTrailer() }
            leftC.addView(row, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        }
        // progresso da série: quantos episódios você já assistiu
        val allEps = s.seasons.values.flatten()
        val total = allEps.size
        val done = allEps.count { Store.isWatched(this, it.key) }
        val progT = Ui.text(this, "Progresso da série", 14f, true, Color.WHITE)
        progT.setPadding(Ui.dp(this, 12f), Ui.dp(this, 22f), 0, Ui.dp(this, 6f))
        leftC.addView(progT)
        val progRow = LinearLayout(this)
        progRow.orientation = LinearLayout.HORIZONTAL
        progRow.gravity = Gravity.CENTER_VERTICAL
        progRow.setPadding(Ui.dp(this, 12f), 0, Ui.dp(this, 12f), 0)
        val progBar = Ui.progressBar(this)
        progBar.progress = if (total > 0) done * 1000 / total else 0
        progRow.addView(progBar, LinearLayout.LayoutParams(0, Ui.dp(this, 6f), 1f))
        val progCount = Ui.text(this, "$done de $total assistidos", 12f, false, 0xFFD8D8D8.toInt())
        progCount.setPadding(Ui.dp(this, 12f), 0, 0, 0)
        progRow.addView(progCount)
        leftC.addView(progRow, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        val rest = total - done
        val progRest = Ui.text(this, if (total > 0 && rest <= 0) "Série concluída" else "Faltam $rest episódios para terminar", 11f, false, 0xFFB0B0B0.toInt())
        progRest.setPadding(Ui.dp(this, 12f), Ui.dp(this, 5f), 0, 0)
        leftC.addView(progRest)
        val holdHint = Ui.text(this, "Segure OK numa temporada ou episódio para marcar como assistido", 11f, false, 0xFF8A93A8.toInt())
        holdHint.setPadding(Ui.dp(this, 12f), Ui.dp(this, 14f), 0, 0)
        leftC.addView(holdHint)
        leftScroll.addView(leftC, FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        rowH.addView(leftScroll, LinearLayout.LayoutParams((dm.widthPixels * 0.30f).toInt(), Ui.MATCH))
        rowH.addView(rv, LinearLayout.LayoutParams(0, Ui.MATCH, 1f).apply { leftMargin = Ui.dp(this@DetailActivity, 20f) })
        page.addView(rowH, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        val idx = if (firstEp != null && firstEp.season == curSeason) (s.seasons[curSeason]?.indexOfFirst { it.key == firstEp.key } ?: 0).coerceAtLeast(0) else 0
        if (pendSeason >= 0) {
            val ps = pendSeason
            pendSeason = -1
            fill(curSeason, -1)
            seasonViews.firstOrNull { it.first == ps }?.second?.let { v -> v.postDelayed({ v.requestFocus() }, 150) }
        } else if (pendEp.isNotEmpty()) {
            val pk = pendEp
            pendEp = ""
            fill(curSeason, (s.seasons[curSeason]?.indexOfFirst { it.key == pk } ?: 0).coerceAtLeast(0))
        } else fill(curSeason, idx)
    }

    private var pendSeason = -1
    private var pendEp = ""

    inner class EpAdapter(
        private val eps: List<Episode>,
        private val hist: Map<String, Hist>,
        private val click: (Episode) -> Unit,
        private val longClick: (Episode) -> Unit = {}
    ) : RecyclerView.Adapter<EpVH>() {

        override fun getItemCount() = eps.size

        private var stills: Map<Int, String> = emptyMap()
        fun setStills(m: Map<Int, String>) {
            stills = m
            notifyItemRangeChanged(0, eps.size)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): EpVH {
            val c = parent.context
            val root = LinearLayout(c)
            root.orientation = LinearLayout.HORIZONTAL
            root.layoutParams = RecyclerView.LayoutParams(Ui.MATCH, Ui.WRAP).apply { setMargins(0, Ui.dp(c, 4f), 0, Ui.dp(c, 4f)) }
            root.setPadding(Ui.dp(c, 6f), Ui.dp(c, 6f), Ui.dp(c, 6f), Ui.dp(c, 6f))
            root.isFocusable = true
            root.isClickable = true
            val thumb = FrameLayout(c)
            thumb.background = Ui.rect(c, Ui.CARD, 8f)
            thumb.clipToOutline = true
            thumb.outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(v: View, o: Outline) { o.setRoundRect(0, 0, v.width, v.height, Ui.dp(c, 8f).toFloat()) }
            }
            val img = ImageView(c)
            img.scaleType = ImageView.ScaleType.CENTER_CROP
            thumb.addView(img, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
            val sh = View(c)
            sh.background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0x00000000, 0xCC000000.toInt()))
            thumb.addView(sh, FrameLayout.LayoutParams(Ui.MATCH, Ui.dp(c, 40f), Gravity.BOTTOM))
            val num = Ui.text(c, "", 12f, true, Color.WHITE)
            thumb.addView(num, FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.BOTTOM or Gravity.START).apply {
                setMargins(Ui.dp(c, 8f), 0, 0, Ui.dp(c, 8f))
            })
            val bar = Ui.progressBar(c)
            bar.visibility = View.GONE
            thumb.addView(bar, FrameLayout.LayoutParams(Ui.MATCH, Ui.dp(c, 4f), Gravity.BOTTOM))
            val check = TextView(c)
            check.text = "✓ ASSISTIDO"
            check.setTextColor(Color.WHITE)
            check.textSize = 10f
            check.typeface = android.graphics.Typeface.DEFAULT_BOLD
            check.gravity = Gravity.CENTER
            check.setPadding(Ui.dp(c, 8f), Ui.dp(c, 3f), Ui.dp(c, 8f), Ui.dp(c, 3f))
            check.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = Ui.dp(c, 6f).toFloat()
                setColor(0xFF1FAF61.toInt())
            }
            check.visibility = View.GONE
            thumb.addView(check, FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.TOP or Gravity.END).apply {
                setMargins(0, Ui.dp(c, 6f), Ui.dp(c, 6f), 0)
            })
            root.addView(thumb, LinearLayout.LayoutParams(Ui.dp(c, 190f), Ui.dp(c, 107f)))
            val tcol = LinearLayout(c)
            tcol.orientation = LinearLayout.VERTICAL
            tcol.setPadding(Ui.dp(c, 14f), Ui.dp(c, 2f), Ui.dp(c, 6f), 0)
            val title = Ui.text(c, "", 15f, true, Color.WHITE)
            title.maxLines = 1
            val plot = Ui.text(c, "", 12f, false, 0xFFBDBDBD.toInt())
            plot.maxLines = 3
            plot.setPadding(0, Ui.dp(c, 3f), 0, 0)
            val dur = Ui.text(c, "", 12f, false, 0xFF9A9A9A.toInt())
            dur.setPadding(0, Ui.dp(c, 3f), 0, 0)
            tcol.addView(title)
            tcol.addView(plot)
            tcol.addView(dur)
            root.addView(tcol, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
            root.setOnFocusChangeListener { _, f ->
                thumb.foreground = Ui.rect(c, Color.TRANSPARENT, 8f, if (f) Color.WHITE else 0)
            }
            return EpVH(root, thumb, img, num, bar, check, title, plot, dur)
        }

        override fun onBindViewHolder(h: EpVH, i: Int) {
            val e = eps[i]
            val x = item
            h.num.text = "Episódio " + e.num
            h.title.text = e.title
            h.plot.text = e.plot
            h.dur.text = if (e.duration.isNotEmpty() && e.duration != "null") "(" + e.duration + ")" else ""
            val fb = if (x != null && x.backdrop.isNotEmpty()) x.backdrop else (x?.poster ?: "")
            val still = stills[e.num]
            val u = if (still != null) Img.tmdbBack(still, "w300") else e.poster.ifEmpty { fb }
            if (u.isNotEmpty()) h.img.load(if (still != null) u else Img.thumb(u)) { size(Ui.dp(h.root.context, 190f), Ui.dp(h.root.context, 107f)); crossfade(false) }
            else h.img.setImageDrawable(null)
            val ph = hist[e.key]
            val pr = if (ph != null && ph.dur > 0) (ph.pos.toFloat() / ph.dur.toFloat()).coerceIn(0f, 1f) else 0f
            val watched = Store.isWatched(h.root.context, e.key)
            // "assistindo" = o episódio que você começou e ainda não terminou (amarelo)
            val watching = !watched && ph != null && ph.pos >= 10_000
            h.img.alpha = 1f
            val badge = h.check.background as? GradientDrawable
            if (watched) {
                h.check.text = "✓ ASSISTIDO"
                h.check.setTextColor(Color.WHITE)
                badge?.setColor(0xFF1FAF61.toInt())
                h.check.visibility = View.VISIBLE
            } else if (watching) {
                h.check.text = "ASSISTINDO"
                h.check.setTextColor(Color.BLACK)
                badge?.setColor(0xFFFACC15.toInt())
                h.check.visibility = View.VISIBLE
            } else h.check.visibility = View.GONE
            if (watching && pr > 0.01f) { h.bar.visibility = View.VISIBLE; h.bar.progress = (pr * 1000).toInt() } else h.bar.visibility = View.GONE
            h.root.setOnClickListener { click(e) }
            // segurar OK (ou tecla MENU) no episódio: marcar/remover como assistido
            h.root.setOnLongClickListener { longClick(e); true }
            h.root.setOnKeyListener { _, code, ev ->
                if (code == android.view.KeyEvent.KEYCODE_MENU && ev.action == android.view.KeyEvent.ACTION_DOWN) { longClick(e); true } else false
            }
        }
    }

    // ---------- página 2: mais títulos como este ----------
    private fun showSimilar() {
        val x = item ?: return
        val cat = Session.catalog ?: return
        curPage = 2
        preview.stop()
        bg.alpha = 0.2f
        page.removeAllViews()
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(Ui.dp(this, 40f), Ui.dp(this, 30f), Ui.dp(this, 30f), 0)
        col.addView(Ui.text(this, "Mais títulos como este", 24f, true, Color.WHITE))
        var sim = cat.all(x.kind).filter { it.group == x.group && it.key != x.key }.take(40)
        if (sim.size < 6) sim = cat.all(x.kind).filter { it.key != x.key }.take(40)
        val cards = sim.map { Card(it.title, it.poster, it.kind, it, backdrop = it.backdrop) }
        val grid = RecyclerView(this)
        grid.layoutManager = GridLayoutManager(this, 6)
        grid.clipChildren = false
        grid.clipToPadding = false
        grid.setPadding(0, Ui.dp(this, 14f), 0, Ui.dp(this, 40f))
        grid.adapter = CardAdapter(cards, false, { c ->
            val d = c.data
            if (d is Item) startActivity(Intent(this, DetailActivity::class.java).putExtra("key", d.key))
        }, null, false, false, false, null)
        col.addView(grid, LinearLayout.LayoutParams(Ui.MATCH, 0, 1f))
        page.addView(col, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        grid.postDelayed({ grid.getChildAt(0)?.requestFocus() }, 200)
    }

    @Deprecated("Deprecated in Java")
    /** Controle remoto: ▶/⏸ pausa e continua o trailer do fundo; (som: ligar/desligar a prévia em Configurações). */
    override fun dispatchKeyEvent(ev: android.view.KeyEvent): Boolean {
        if (ev.action == android.view.KeyEvent.ACTION_DOWN && ev.repeatCount == 0 && preview.active &&
            (ev.keyCode == android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || ev.keyCode == android.view.KeyEvent.KEYCODE_MEDIA_PAUSE)) {
            preview.togglePause()
            return true
        }
        return super.dispatchKeyEvent(ev)
    }

    override fun onBackPressed() {
        if (curPage != 0) showMain() else super.onBackPressed()
    }

    override fun onPause() {
        super.onPause()
        LicenseGuard.stop(this)
        preview.stop()
    }

    override fun onResume() {
        super.onResume()
        LicenseGuard.start(this) { preview.stop(); LicenseGuard.kick(this) }
        if (item != null && curPage == 0) {
            refreshMain()
            startBgTrailer()
        } else if (item != null && curPage == 1) {
            showEpisodes()   // volta do player: atualiza "assistido", "assistindo" e o progresso
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        preview.release()
    }
}
