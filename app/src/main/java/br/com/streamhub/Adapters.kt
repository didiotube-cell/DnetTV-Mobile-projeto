package br.com.streamhub

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Rect
import android.view.animation.DecelerateInterpolator
import android.view.animation.PathInterpolator
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.imageLoader
import coil.load
import coil.request.ImageRequest
import kotlin.math.min

/** Marca quando a última capa recebeu foco: com a tecla segurada (foco andando rápido) as animações ficam curtas/instantâneas. */
object FocusPace {
    @Volatile var lastGain = 0L
    fun fast(): Boolean = android.os.SystemClock.uptimeMillis() - lastGain < 220
    fun mark() { lastGain = android.os.SystemClock.uptimeMillis() }
}

private val EASE = PathInterpolator(0.2f, 0f, 0f, 1f)

/**
 * AJUSTES DA ANIMAÇÃO DE FOCO (estilo Netflix): mexa só aqui para mudar a intensidade do zoom, a cor/espessura da borda e a velocidade.
 *  - SCALE: zoom do cartão com foco (1.04 = +4%; fica dentro da margem de 4 dp da fila, então nunca é cortado)
 *  - BORDER_*: borda do cartão com foco (desenhada por dentro do cartão)
 *  - SCROLL_MS / SCROLL_FAST_MS: rolagem vertical entre categorias (toque único / tecla segurada), na curva cubic-bezier(0.22, 1, 0.36, 1)
 */
object FocusFx {
    const val SCALE = 1.04f
    /** Zoom do cartão enquanto o trailer toca. 1f = sem zoom (o vídeo do WebView pode ficar preto em cartão com zoom em algumas TVs). Para manter o zoom, ponha igual a SCALE. */
    const val TRAILER_SCALE = SCALE   // mesmo tamanho com ou sem trailer (antes encolhia um pouco quando o trailer começava)
    const val SCALE_MS = 240L
    const val BORDER_DP = 3f
    val BORDER_COLOR: Int = 0xFFFFFFFF.toInt()
    const val SCROLL_MS = 300
    const val SCROLL_FAST_MS = 220
    val EASE = PathInterpolator(0.22f, 1f, 0.36f, 1f)
}

/**
 * Tamanhos (dp) das capas nas filas da página inicial: ~15% maiores que antes (108x160 -> 124x184, cartão aberto 284 -> 326).
 * Um só lugar para tudo (capa, cartão aberto, altura FIXA da fila, folga do fim), assim nada precisa ser recalculado durante as animações.
 */
object CoverSize {
    const val NORMAL_W = 124f
    const val NORMAL_H = 184f
    const val WIDE_W = 202f
    const val WIDE_H = 114f
    const val BIG_W = 258f
    const val BIG_H = 145f
    const val EXP_W = 326f
    const val LIST_V_PAD = 16f      // 2 x margem da capa (4) + 2 x padding vertical da fila (4)
    const val PAGE_ROW_MIN = 300f   // título + fila + info (altura fixa): usado na folga de baixo da página

    fun rowH(c: Context, wide: Boolean): Int = Ui.dp(c, (if (wide) WIDE_H else NORMAL_H) + LIST_V_PAD)
}

class Card(
    val title: String, val poster: String, val kind: Int, val data: Any,
    val progress: Float = 0f, val watched: Boolean = false, val backdrop: String = ""
)

/** O filme/série do catálogo por trás do cartão (no "Continuar assistindo" o dado é o histórico). */
fun cardItem(cd: Card): Item? {
    val d = cd.data
    if (d is Item) return d
    if (d is Hist) return Session.catalog?.byKey?.get(if (d.series.isNotEmpty()) d.series else d.key)
    return null
}

/** Nome usado para buscar a capa no TMDB (no histórico de episódio fica só o nome da série). */
fun cardTitle(cd: Card): String = cardItem(cd)?.title ?: cd.title.substringBefore(" – ")

fun cardKind(cd: Card): Int = cardItem(cd)?.kind ?: cd.kind

class Row(val title: String, val cards: List<Card>, val wide: Boolean, val ranked: Boolean = false)

interface PageHost {
    val preview: PreviewHost
    fun onCard(c: Card)
    fun onHeroPlay(c: Card)
    fun onHeroInfo(c: Card)
    fun onRowFocus(pos: Int)
    fun onCardFocused(c: Card)
    fun onCardLong(c: Card): Boolean = false
}

/**
 * Fila horizontal de capas. As setas ◀ ▶ sempre vão para a capa vizinha (nunca pulam para o começo da fila
 * quando a próxima capa ainda está fora da tela) e a fila já deixa uma tela de capas montada à frente.
 */
/** Página com as filas: mantém as filas vizinhas (acima e abaixo) já montadas, para ▲ ▼ nunca perder o foco. */
class PageLayoutManager(c: android.content.Context) : LinearLayoutManager(c) {
    @Suppress("OVERRIDE_DEPRECATION")
    override fun getExtraLayoutSpace(state: RecyclerView.State): Int = (if (height > 0) height else 1080) * 3 / 4

    override fun calculateExtraLayoutSpace(state: RecyclerView.State, extraLayoutSpace: IntArray) {
        val h = (if (height > 0) height else 1080) * 3 / 4
        extraLayoutSpace[0] = h
        extraLayoutSpace[1] = h
    }
}

class RowLayoutManager(c: Context, private val rv: RecyclerView) : LinearLayoutManager(c, LinearLayoutManager.HORIZONTAL, false) {

    @Suppress("OVERRIDE_DEPRECATION")
    override fun getExtraLayoutSpace(state: RecyclerView.State): Int = (if (width > 0) width else 1280) * 4 / 5

    override fun calculateExtraLayoutSpace(state: RecyclerView.State, extraLayoutSpace: IntArray) {
        val w = if (width > 0) width else 1280
        extraLayoutSpace[0] = w / 3
        extraLayoutSpace[1] = w * 4 / 5
    }

    // ---------- retângulo parado + capas deslizando (técnica "FLIP": layout muda uma vez, o movimento é só transformação) ----------
    private val beforeLeft = HashMap<Int, Float>()
    private val beforeWidth = HashMap<Int, Int>()
    private var armed = false
    private var armedAt = 0L
    private var armedFast = false
    private var slideAnim: ValueAnimator? = null

    private val preDraw = object : ViewTreeObserver.OnPreDrawListener {
        override fun onPreDraw(): Boolean {
            val vo = rv.viewTreeObserver
            if (vo.isAlive) vo.removeOnPreDrawListener(this)
            armed = false
            runSlide()
            return true
        }
    }

    /** Guarda onde cada capa está na tela AGORA (antes de o foco mudar a largura/rolagem). Chamado uma vez por quadro. */
    fun beginSlide() {
        if (!rv.isAttachedToWindow || rv.width == 0) return
        val now = android.os.SystemClock.uptimeMillis()
        if (armed && now - armedAt < 120) return
        armed = true
        armedAt = now
        armedFast = FocusPace.fast()
        slideAnim?.cancel()
        slideAnim = null
        beforeLeft.clear()
        beforeWidth.clear()
        for (i in 0 until childCount) {
            val v = getChildAt(i) ?: continue
            val p = getPosition(v)
            if (p < 0) continue
            beforeLeft[p] = v.left + v.translationX
            beforeWidth[p] = v.width
        }
        val vo = rv.viewTreeObserver
        if (vo.isAlive) {
            vo.removeOnPreDrawListener(preDraw)
            vo.addOnPreDrawListener(preDraw)
        }
    }

    /** Depois do layout (antes de desenhar): o retângulo do cartão aberto fica parado; a capa que chega entra de dentro para o lugar. */
    private fun runSlide() {
        if (!rv.isAttachedToWindow) { beforeLeft.clear(); beforeWidth.clear(); return }
        val n = childCount
        val vs = arrayOfNulls<View>(n)
        val nums = arrayOfNulls<View>(n)
        val imgs = arrayOfNulls<View>(n)
        val dv = FloatArray(n)
        val di = FloatArray(n)
        val dn = FloatArray(n)
        var m = 0
        var shift = 0f
        for (i in 0 until n) {
            val v = getChildAt(i) ?: continue
            val vh = rv.getChildViewHolder(v) as? CardAdapter.VH
            v.translationX = 0f
            vh?.img?.translationX = 0f
            val num = vh?.outer?.tag as? View
            num?.translationX = 0f
            val pos = getPosition(v)
            val prev = beforeLeft[pos]
            val open = vh != null && vh.expanded && vh.root.isFocused
            var delta = 0f
            var inner = 0f
            var numD = 0f
            if (prev != null) {
                delta = prev - v.left
                if (open) {
                    // cartão aberto que acabou de receber o foco: o retângulo NÃO anda; só a capa dentro dele entra deslizando
                    val prevOuterW = beforeWidth[pos] ?: v.width
                    val prevRootW = prevOuterW - (v.width - vh!!.root.width)
                    inner = delta + (prevRootW - vh.root.width) / 2f
                    // banner já dentro do retângulo: ele fica parado junto com o retângulo (só as outras capas deslizam)
                    if (vh.bannerUrl.isNotEmpty()) inner = 0f
                    numD = delta
                    delta = 0f
                } else shift = delta
            } else if (!open) delta = shift
            if (Math.abs(delta) < 0.5f && Math.abs(inner) < 0.5f) continue
            vs[m] = v
            nums[m] = if (open) num else null
            imgs[m] = if (open) vh?.img else null
            dv[m] = delta
            di[m] = inner
            dn[m] = numD
            m++
        }
        beforeLeft.clear()
        beforeWidth.clear()
        if (m == 0) return
        val cnt = m
        val step = { p: Float ->
            for (k in 0 until cnt) {
                val d = dv[k] * p
                vs[k]?.translationX = d
                nums[k]?.translationX = dn[k] * p
                imgs[k]?.translationX = di[k] * p
            }
        }
        step(1f)
        val a = ValueAnimator.ofFloat(1f, 0f)
        a.duration = if (armedFast) 170L else 300L
        a.interpolator = EASE
        a.addUpdateListener { step(it.animatedValue as Float) }
        slideAnim = a
        a.start()
    }

    /** Em vez de a fila andar em animação de rolagem, ela salta (1 layout) e o movimento é feito por transformação: o retângulo fica sempre no mesmo lugar. */
    override fun requestChildRectangleOnScreen(parent: RecyclerView, child: View, rect: Rect, immediate: Boolean, focusedChildVisible: Boolean): Boolean {
        beginSlide()
        val lm = (child.layoutParams as? ViewGroup.MarginLayoutParams)?.leftMargin ?: 0
        val dx = child.left - lm - paddingLeft
        if (dx == 0) return false
        if (parent.isComputingLayout) parent.smoothScrollBy(dx, 0, EASE, 200)
        else parent.scrollBy(dx, 0)
        return true
    }

    override fun onInterceptFocusSearch(focused: View, direction: Int): View? {
        if (direction != View.FOCUS_RIGHT && direction != View.FOCUS_LEFT) return null
        val item = findContainingItemView(focused) ?: return null
        val pos = getPosition(item)
        if (pos < 0) return null
        val next = if (direction == View.FOCUS_RIGHT) pos + 1 else pos - 1
        if (next < 0 || next >= itemCount) return focused   // fim (ou começo) da fila: o foco fica onde está
        val v = findViewByPosition(next)
        if (v != null) return v
        // a próxima capa ainda não foi montada: rola até ela e passa o foco assim que aparecer
        scrollToPosition(next)
        focusWhenMounted(next, 0)
        return focused
    }

    /** Anda uma capa para a direita/esquerda dentro da fila. No fim (ou no começo) da fila o foco fica onde está. */
    fun move(focused: View, right: Boolean) {
        val item = findContainingItemView(focused) ?: return
        val pos = getPosition(item)
        if (pos < 0) return
        val next = if (right) pos + 1 else pos - 1
        if (next < 0 || next >= itemCount) return
        val v = findViewByPosition(next)
        if (v != null) {
            v.requestFocus()
            return
        }
        scrollToPosition(next)
        focusWhenMounted(next, 0)
    }

    /** Espera a capa [pos] ser montada (alguns quadros) e só então passa o foco. */
    private fun focusWhenMounted(pos: Int, tries: Int) {
        val v = findViewByPosition(pos)
        if (v != null) { v.requestFocus(); return }
        if (tries < 12 && rv.isAttachedToWindow) rv.postDelayed({ focusWhenMounted(pos, tries + 1) }, 16)
    }

    /** ▲ ▼ entre filas: foca a capa que está no retângulo parado da esquerda (a da mesma posição da tela). [cx] não é mais usado. */
    @Suppress("UNUSED_PARAMETER")
    fun focusNear(cx: Int): Boolean {
        var best: View? = null
        var bl = Int.MAX_VALUE
        for (i in 0 until childCount) {
            val ch = getChildAt(i) ?: continue
            val l = ch.left - paddingLeft
            if (l <= -ch.width / 2) continue   // capa que já saiu pela esquerda
            if (l < bl) {
                bl = l
                best = ch
            }
        }
        return best?.requestFocus() ?: false
    }
}

/** Texto do tipo "Comédia · 2017 · 1h34" mostrado embaixo do cartão aberto. */
fun cardMeta(c: Card): String {
    val itm = c.data as? Item
    if (itm != null) {
        if (itm.meta.isNotEmpty()) return itm.meta
        val kindName = when (itm.kind) { K_LIVE -> "Canal ao vivo"; K_MOVIE -> "Filme"; else -> "Série" }
        val r = if (itm.rating.isNotEmpty() && itm.rating != "0" && itm.rating != "null") "★ " + itm.rating else ""
        return listOf(itm.group, kindName, r).filter { it.isNotEmpty() }.joinToString("  ·  ")
    }
    val h = c.data as? Hist
    if (h != null && h.dur > 0) return "Continuar de " + Ui.fmtTime(h.pos) + " de " + Ui.fmtTime(h.dur)
    return ""
}

class CardAdapter(
    private val cards: List<Card>,
    private val wide: Boolean,
    private val click: (Card) -> Unit,
    private val onFocus: ((Card) -> Unit)? = null,
    private val big: Boolean = false,
    private val ranked: Boolean = false,
    private val expandable: Boolean = !wide,
    private val preview: PreviewHost? = null,
    private val onLong: ((Card) -> Boolean)? = null,
    private val rowMode: Boolean = false   // true nas filas da página inicial (capas maiores); as grades de busca/detalhe seguem no tamanho antigo
) : RecyclerView.Adapter<CardAdapter.VH>() {

    class VH(
        val outer: FrameLayout, val root: FrameLayout, val img: ImageView, val shade: View,
        val label: TextView, val titleTv: TextView, val badges: TextView,
        val bar: ProgressBar, val check: TextView
    ) : RecyclerView.ViewHolder(outer) {
        var noPoster = false
        var done: TextView? = null
        var card: Card? = null
        var baseW = 0
        var expW = 0
        var h = 0
        var fetch: Runnable? = null
        var prev: Runnable? = null
        var grow: Runnable? = null
        var ahead: Runnable? = null
        var expanded = false
        var logo: ImageView? = null      // logo do título (TMDB) no canto do cartão aberto
        var logoShown = false
        var artBd = false                // banner do TMDB está no cartão
        var small = false                // trailer rodando: nome/logo encolhidos no canto
        var artRun: Runnable? = null
        var bannerUrl = ""               // banner (TMDB) que está no cartão aberto
    }

    private var sharedLabel: TextView? = null

    init { setHasStableIds(true) }

    override fun getItemId(position: Int): Long = position.toLong()

    /** Cada formato de cartão tem o seu tipo: o pool compartilhado nunca entrega um cartão de tamanho errado. */
    override fun getItemViewType(position: Int): Int = (if (wide) 1 else 0) + (if (ranked) 2 else 0)

    /** Capas que já foram pedidas à frente (não pede de novo a cada vez que a capa volta para a tela). */
    private val prefetched = HashSet<Int>()

    /** O filme/série do catálogo por trás do cartão (no "Continuar assistindo" o dado é o histórico). */
    private fun itemOf(cd: Card): Item? = cardItem(cd)

    private fun backdropOf(cd: Card): String = itemOf(cd)?.backdrop?.ifEmpty { cd.backdrop } ?: cd.backdrop

    private fun posterUrl(cd: Card): String = when {
        cd.poster.isEmpty() -> ""
        big -> Img.thumb(cd.poster)
        wide -> cd.poster
        else -> Img.card(cd.poster)
    }

    /** Troca a largura do cartão de uma vez (1 layout). O movimento suave é feito depois, por transformação, na fila (ver RowLayoutManager). */
    private fun setW(root: View, to: Int) {
        val lp = root.layoutParams
        if (lp.width == to) return
        lp.width = to
        root.layoutParams = lp
    }

    /** Selo verde "Série Completa Assistida" nas séries que você terminou neste perfil. */
    private fun showDone(vh: VH, cd: Card) {
        val it0 = itemOf(cd)
        val ok = it0 != null && it0.kind == K_SERIES && Store.seriesDone(vh.root.context, Session.info?.id ?: "", it0.key)
        vh.done?.visibility = if (ok) View.VISIBLE else View.GONE
    }

    private fun loadCover(vh: VH, url: String) {
        vh.bannerUrl = ""
        if (url.isEmpty()) { vh.img.setImageDrawable(null); return }
        vh.img.load(url) { size(vh.baseW, vh.h); crossfade(false); allowRgb565(true) }
    }

    /** Capa do TMDB; a da lista IPTV só entra quando o TMDB não tem a capa. */
    private fun coverFor(cd: Card, b: TmdbBasic): String =
        if (b.poster.isNotEmpty()) Img.tmdbCard(b.poster) else if (cd.poster.isNotEmpty()) Img.card(cd.poster) else ""

    private fun showPoster(vh: VH, cd: Card) {
        vh.img.scaleType = if ((wide && !big) || vh.expanded) ImageView.ScaleType.FIT_CENTER else ImageView.ScaleType.CENTER_CROP
        if (wide || cd.kind == K_LIVE) {   // canais: logo da lista
            vh.bannerUrl = ""
            val u = posterUrl(cd)
            if (u.isNotEmpty()) vh.img.load(u) { size(vh.baseW, vh.h); crossfade(false) } else vh.img.setImageDrawable(null)
            return
        }
        val ctx = vh.root.context
        val t = cardTitle(cd)
        val k = cardKind(cd)
        val tb = Tmdb.peekBasic(ctx, t, k)
        if (tb != null) { loadCover(vh, coverFor(cd, tb)); return }
        // ainda não sabemos o que o TMDB tem: o cartão fica vazio (não mostra a capa da lista) até a resposta chegar
        vh.bannerUrl = ""
        vh.img.setImageDrawable(null)
        Tmdb.basic(ctx, t, k, 1) { r ->
            if (vh.card === cd) {
                if (vh.expanded && vh.root.isFocused) applyBanner(vh, cd, r) else loadCover(vh, coverFor(cd, r))
            }
        }
    }

    /** Banner do cartão aberto: do TMDB (sem texto, se já tivermos); o da lista só se o TMDB não tiver nenhum. */
    private fun applyBanner(vh: VH, cd: Card, tb: TmdbBasic, fade: Boolean = true) {
        val ctx = vh.root.context
        val art = Tmdb.peekArt(ctx, cardTitle(cd), cardKind(cd))
        val own = backdropOf(cd)
        val url = when {
            art != null && art.backdrop.isNotEmpty() -> Img.artBack(art.backdrop)
            tb.backdrop.isNotEmpty() -> Img.tmdbBack(tb.backdrop, "w780")
            own.isNotEmpty() -> Img.back(own)
            else -> ""
        }
        if (url.isEmpty() || url == vh.bannerUrl) return
        vh.bannerUrl = url
        vh.artBd = true
        vh.img.scaleType = ImageView.ScaleType.CENTER_CROP
        val keep = vh.img.drawable
        vh.img.load(url) {
            size(vh.expW, vh.h)
            if (fade) crossfade(160) else crossfade(false)
            placeholder(keep)
            listener(onError = { _, _ -> if (vh.root.isFocused && vh.card === cd) { vh.bannerUrl = ""; vh.artBd = false; showPoster(vh, cd) } })
        }
        decorate(vh, cd, true)
    }

    private fun badgeText(itm: Item?): String {
        if (itm == null) return ""
        val parts = ArrayList<String>()
        if (Session.newKeys.contains(itm.key)) parts.add("Adicionado recentemente")
        if (itm.rating.isNotEmpty() && itm.rating != "0" && itm.rating != "null") parts.add("★ " + itm.rating)
        return parts.joinToString("    ")
    }

    private fun decorate(vh: VH, cd: Card, on: Boolean) {
        val show = on && (backdropOf(cd).isNotEmpty() || vh.artBd)
        val v = if (show) View.VISIBLE else View.GONE
        vh.shade.visibility = v
        // nome (ou logo do TMDB) no canto esquerdo do cartão aberto
        vh.titleTv.visibility = if (show && !vh.logoShown) View.VISIBLE else View.GONE
        vh.logo?.visibility = if (show && vh.logoShown) View.VISIBLE else View.GONE
        if (show) {
            val itm = itemOf(cd)
            val lp = vh.titleTv.layoutParams as FrameLayout.LayoutParams
            lp.width = maxOf(Ui.dp(vh.root.context, 150f), (vh.expW * 0.62f).toInt())
            vh.titleTv.layoutParams = lp
            Ui.titleStyle(vh.titleTv, itm?.group ?: "", Tmdb.clean(cd.title).first.ifEmpty { cd.title }, cd.kind)
            val b = badgeText(itm)
            vh.badges.text = b
            vh.badges.visibility = if (b.isEmpty()) View.GONE else View.VISIBLE
        } else vh.badges.visibility = View.GONE
    }

    /** Volta o cartão ao estado normal: sem logo, sem nome encolhido, sem pedido de arte pendente. */
    private fun resetArt(vh: VH) {
        vh.artRun?.let { vh.root.removeCallbacks(it) }
        vh.logoShown = false
        vh.artBd = false
        vh.bannerUrl = ""
        vh.small = false
        vh.titleTv.animate().cancel()
        vh.titleTv.scaleX = 1f
        vh.titleTv.scaleY = 1f
        vh.logo?.let { it.animate().cancel(); it.scaleX = 1f; it.scaleY = 1f; it.visibility = View.GONE }
    }

    /** Trailer rodando: o nome (ou logo) diminui para o canto do retângulo, como na Netflix. */
    private fun shrinkTitle(vh: VH, small: Boolean) {
        vh.small = small
        val v: View = (if (vh.logoShown) vh.logo else vh.titleTv) ?: return
        v.animate().cancel()
        v.pivotX = 0f
        v.pivotY = v.height.toFloat()
        val sc = if (small) 0.6f else 1f
        v.animate().scaleX(sc).scaleY(sc).setDuration(500).setInterpolator(EASE).start()
    }

    /** Com o seletor parado em cima, busca no TMDB o banner sem texto e o logo do título (para não cortar o nome). */
    private fun scheduleArt(vh: VH, cd: Card) {
        vh.artRun?.let { vh.root.removeCallbacks(it) }
        val itm = itemOf(cd) ?: return
        if (itm.kind == K_LIVE) return
        val ctx = vh.root.context
        val r = Runnable {
            if (vh.root.isFocused && vh.card === cd)
                Tmdb.art(ctx, itm.title, itm.kind) { art ->
                    if (vh.root.isFocused && vh.card === cd) applyArt(vh, cd, art)
                }
        }
        vh.artRun = r
        vh.root.postDelayed(r, 260)
    }

    private fun applyArt(vh: VH, cd: Card, art: TmdbArt, fade: Boolean = true) {
        val ctx = vh.root.context
        val textless = art.backdrop.isNotEmpty()
        // o banner do TMDB já está no cartão; aqui só trocamos pelo sem texto (ou, se faltou banner, pelo melhor 16:9 do TMDB)
        val path = when {
            textless -> art.backdrop
            art.anyBackdrop.isNotEmpty() && !vh.artBd && backdropOf(cd).isEmpty() -> art.anyBackdrop
            else -> ""
        }
        if (path.isNotEmpty()) {
            val url = Img.artBack(path)
            val had = vh.artBd
            if (url != vh.bannerUrl) {
                vh.bannerUrl = url
                vh.artBd = true
                vh.img.scaleType = ImageView.ScaleType.CENTER_CROP
                val keep = vh.img.drawable
                vh.img.load(url) {
                    size(vh.expW, vh.h)
                    if (fade) crossfade(160) else crossfade(false)
                    placeholder(keep)
                }
            }
            vh.artBd = true
            if (!had) decorate(vh, cd, true)
            if (vh.small) { vh.badges.visibility = View.GONE; vh.done?.visibility = View.GONE }
        }
        // logo do título (no lugar do texto) só junto do banner sem texto
        val iv = vh.logo
        if (textless && art.logo.isNotEmpty() && iv != null) {
            iv.load(Img.artLogo(art.logo)) {
                size(Ui.dp(ctx, 170f), Ui.dp(ctx, 56f))
                listener(onSuccess = { _, _ ->
                    if (vh.root.isFocused && vh.card === cd) {
                        vh.logoShown = true
                        vh.shade.visibility = View.VISIBLE
                        vh.titleTv.visibility = View.GONE
                        iv.visibility = View.VISIBLE
                        if (vh.small) iv.post {
                            iv.pivotX = 0f
                            iv.pivotY = iv.height.toFloat()
                            iv.scaleX = 0.6f
                            iv.scaleY = 0.6f
                        }
                    }
                })
            }
        }
    }

    private fun schedulePreview(vh: VH, cd: Card) {
        vh.prev?.let { vh.root.removeCallbacks(it) }
        val itm = itemOf(cd) ?: return
        val ctx = vh.root.context
        val mode = Store.trailerMode(ctx)
        if (preview == null || mode == 0) return
        if (itm.kind == K_LIVE) return
        val r = Runnable {
            if (vh.root.isFocused && vh.card === cd)
              // todos os filmes/séries tentam trailer: até 3 do TMDB (pt-BR/en-US) + o da lista, na ordem; se um não puder ser embutido, vai para o próximo
              Tmdb.trailerIds(ctx, itm.title, itm.kind) { tids ->
                if (vh.root.isFocused && vh.card === cd) {
                    val ids = (tids + itm.trailer).filter { it.isNotEmpty() }.distinct()
                    if (ids.isNotEmpty()) playTrailer(vh, cd, ids, 0)
                    else if (!itm.extraLoaded) {
                        // ainda sem nenhum código: busca os dados extras do título e tenta de novo uma vez
                        val inf = Session.info
                        if (inf != null) Loader.ensureExtra(inf, itm, Loader.FOCUS) {
                            if (vh.root.isFocused && vh.card === cd && itm.trailer.isNotEmpty()) playTrailer(vh, cd, listOf(itm.trailer), 0)
                        }
                    }
                }
              }
        }
        vh.prev = r
        vh.root.postDelayed(r, 900)
    }

    /** Toca [ids][n]; se o vídeo falhar antes de aparecer (bloqueado para embutir, removido, tempo esgotado) tenta o próximo da lista. */
    private fun playTrailer(vh: VH, cd: Card, ids: List<String>, n: Int) {
        val host = preview ?: return
        if (n >= ids.size) return
        val mode = Store.trailerMode(vh.root.context)
        var shown = false
        if (vh.outer.scaleX != FocusFx.TRAILER_SCALE) {
            vh.outer.animate().cancel()
            vh.outer.animate().scaleX(FocusFx.TRAILER_SCALE).scaleY(FocusFx.TRAILER_SCALE).setDuration(FocusFx.SCALE_MS).setInterpolator(FocusFx.EASE).start()
        }
        host.play(vh.root, ids[n], mode == 2, 1, { vis ->
            if (vh.card === cd) {
                if (vis) {
                    shown = true
                    // vídeo rodando: fica só o nome no canto esquerdo (como na Netflix); selos somem
                    vh.badges.visibility = View.GONE
                    vh.done?.visibility = View.GONE
                    shrinkTitle(vh, true)
                } else if (vh.root.isFocused) {
                    decorate(vh, cd, true)
                    showDone(vh, cd)
                    shrinkTitle(vh, false)
                    // nunca chegou a aparecer: tenta o próximo trailer (fora do callback, que roda dentro do stop())
                    if (!shown && n + 1 < ids.size) Net.ui.post {
                        if (vh.root.isFocused && vh.card === cd) playTrailer(vh, cd, ids, n + 1)
                    }
                }
            }
        }, vh.img)
    }

    private fun expand(vh: VH, cd: Card, instant: Boolean = false) {
        vh.expanded = true
        setW(vh.root, vh.expW)
        // enquanto o banner não chega a capa aparece inteira (sem zoom que corta o título)
        vh.img.scaleType = if (vh.artBd) ImageView.ScaleType.CENTER_CROP else ImageView.ScaleType.FIT_CENTER
        val ctx = vh.root.context
        val tb = if (cd.kind == K_LIVE) null else Tmdb.peekBasic(ctx, cardTitle(cd), cardKind(cd))
        val art = if (cd.kind == K_LIVE) null else Tmdb.peekArt(ctx, cardTitle(cd), cardKind(cd))
        vh.grow?.let { vh.root.removeCallbacks(it) }
        val artUrl = if (art != null && art.backdrop.isNotEmpty()) Img.artBack(art.backdrop) else ""
        val basicUrl = if (tb != null && tb.backdrop.isNotEmpty()) Img.tmdbBack(tb.backdrop, "w780") else ""
        if (art != null && artUrl.isNotEmpty() && Img.isWarm(artUrl)) {
            // banner (e logo) já estão na memória: o retângulo abre na hora com o banner dentro, sem esperar nem trocar depois
            applyArt(vh, cd, art, false)
        } else if (tb != null && artUrl.isEmpty() && basicUrl.isNotEmpty() && Img.isWarm(basicUrl)) {
            applyBanner(vh, cd, tb, false)
        } else if (tb != null) {
            val r = Runnable { if (vh.root.isFocused && vh.card === cd) applyBanner(vh, cd, tb) }
            vh.grow = r
            // ainda não estava na memória: entra depois que a capa chegou no retângulo (com a tecla segurada espera mais)
            vh.root.postDelayed(r, if (instant) 170L else 230L)
        }   // se o TMDB ainda não respondeu, o banner entra assim que a resposta chegar (ver showPoster)
        decorate(vh, cd, true)
        schedulePreview(vh, cd)
        scheduleArt(vh, cd)
    }

    private fun collapse(vh: VH, cd: Card, instant: Boolean = false) {
        val hadBanner = vh.bannerUrl.isNotEmpty() || vh.artBd
        vh.prev?.let { vh.root.removeCallbacks(it) }
        vh.grow?.let { vh.root.removeCallbacks(it) }
        preview?.stop()
        resetArt(vh)
        if (!vh.expanded && vh.root.layoutParams.width == vh.baseW) return
        vh.expanded = false
        setW(vh.root, vh.baseW)
        decorate(vh, cd, false)
        vh.img.scaleType = if (wide && !big) ImageView.ScaleType.FIT_CENTER else ImageView.ScaleType.CENTER_CROP
        if (hadBanner) showPoster(vh, cd)
    }

    /** Já busca (em segundo plano) o banner das próximas capas, para o cartão abrir na hora ao chegar nelas. */
    private fun warmAhead(vh: VH) {
        val p = vh.adapterPosition
        if (p < 0) return
        warmRange(vh.root.context, p - 1, p + 3)
    }

    val isWide: Boolean get() = wide

    /**
     * Pré-carrega (rede + decodificação) o banner sem texto e o logo das capas [from]..[to],
     * para o retângulo abrir na hora já com o banner dentro quando o foco chegar nelas.
     */
    fun warmRange(ctx: Context, from: Int, to: Int) {
        if (wide) return
        val inf = Session.info
        val w = Ui.dp(ctx, if (rowMode) CoverSize.EXP_W else 284f)
        val h = Ui.dp(ctx, if (rowMode) CoverSize.NORMAL_H else 160f)
        for (j in maxOf(0, from)..min(to, cards.size - 1)) {
            val cd = cards[j]
            val itm = cardItem(cd) ?: continue
            if (itm.kind == K_LIVE) continue
            Tmdb.basic(ctx, itm.title, itm.kind, 0) { b ->
                if (b.backdrop.isNotEmpty()) Img.warm(ctx, Img.tmdbBack(b.backdrop, "w780"), w, h)
                // banner da lista só se o TMDB não tiver
                else if (inf != null && !itm.extraLoaded) Loader.ensureExtra(inf, itm) {
                    if (itm.backdrop.isNotEmpty()) Img.warm(ctx, Img.back(itm.backdrop), w, h)
                }
            }
            Tmdb.art(ctx, itm.title, itm.kind, 0) { a ->
                if (a.backdrop.isNotEmpty()) {
                    Img.warm(ctx, Img.artBack(a.backdrop), w, h)
                    if (a.logo.isNotEmpty()) Img.warm(ctx, Img.artLogo(a.logo), Ui.dp(ctx, 170f), Ui.dp(ctx, 56f))
                }
            }
            if (inf != null && !itm.extraLoaded) Loader.ensureExtra(inf, itm) { }
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val c = parent.context
        val baseW = if (rowMode) Ui.dp(c, if (wide) (if (big) CoverSize.BIG_W else CoverSize.WIDE_W) else CoverSize.NORMAL_W)
                    else Ui.dp(c, if (wide) (if (big) 224f else 176f) else 108f)
        val h = if (rowMode) Ui.dp(c, if (wide) (if (big) CoverSize.BIG_H else CoverSize.WIDE_H) else CoverSize.NORMAL_H)
                else Ui.dp(c, if (wide) (if (big) 126f else 99f) else 160f)
        val expW = Ui.dp(c, if (rowMode) CoverSize.EXP_W else 284f)
        val m = Ui.dp(c, 4f)
        val numW = Ui.dp(c, 40f)

        val outer = FrameLayout(c)
        outer.layoutParams = RecyclerView.LayoutParams(Ui.WRAP, Ui.WRAP)
        outer.clipChildren = false
        if (ranked) {
            val num = OutlineNumber(c, "")
            outer.addView(num, FrameLayout.LayoutParams(Ui.dp(c, 90f), h + 2 * m))
            outer.tag = num
        }
        val root = FrameLayout(c)
        root.layoutParams = FrameLayout.LayoutParams(baseW, h).apply {
            setMargins(m + (if (ranked) numW else 0), m, m, m)
        }
        root.isFocusable = true
        root.isClickable = true
        root.background = Ui.rect(c, Ui.CARD, 8f)
        root.clipToOutline = true
        root.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, o: Outline) { o.setRoundRect(0, 0, v.width, v.height, Ui.dp(c, 8f).toFloat()) }
        }
        root.foreground = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), GradientDrawable().apply {
                setColor(Color.TRANSPARENT)
                cornerRadius = Ui.dp(c, 8f).toFloat()
                setStroke(Ui.dp(c, FocusFx.BORDER_DP).coerceAtLeast(1), FocusFx.BORDER_COLOR)
            })
            addState(intArrayOf(), Ui.rect(c, Color.TRANSPARENT, 8f))
            setEnterFadeDuration(0)
            setExitFadeDuration(0)
        }
        val img = ImageView(c)
        val fitLogo = wide && !big
        img.scaleType = if (fitLogo) ImageView.ScaleType.FIT_CENTER else ImageView.ScaleType.CENTER_CROP
        if (fitLogo) img.setPadding(m * 2, m * 2, m * 2, m * 2)
        root.addView(img, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))

        val shade = View(c)
        shade.background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0x00000000, 0xDD000000.toInt()))
        shade.visibility = View.GONE
        root.addView(shade, FrameLayout.LayoutParams(Ui.MATCH, (h * 0.55f).toInt(), Gravity.BOTTOM))

        val titleTv = Ui.text(c, "", 20f, true, Color.WHITE)
        titleTv.maxLines = 2
        titleTv.visibility = View.GONE
        titleTv.setShadowLayer(6f, 0f, 2f, Color.BLACK)
        root.addView(titleTv, FrameLayout.LayoutParams(Ui.dp(c, 150f), Ui.WRAP, Gravity.BOTTOM or Gravity.START).apply {
            setMargins(Ui.dp(c, 10f), 0, 0, Ui.dp(c, 10f))
        })
        val logoIv = ImageView(c)
        logoIv.adjustViewBounds = true
        logoIv.maxWidth = (expW * 0.6f).toInt()
        logoIv.maxHeight = Ui.dp(c, 56f)
        logoIv.scaleType = ImageView.ScaleType.FIT_CENTER
        logoIv.visibility = View.GONE
        root.addView(logoIv, FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.BOTTOM or Gravity.START).apply {
            setMargins(Ui.dp(c, 10f), 0, 0, Ui.dp(c, 10f))
        })
        val badges = Ui.text(c, "", 10f, true, Color.WHITE)
        badges.background = Ui.rect(c, 0xCC000000.toInt(), 5f)
        badges.setPadding(Ui.dp(c, 7f), Ui.dp(c, 3f), Ui.dp(c, 7f), Ui.dp(c, 3f))
        badges.visibility = View.GONE
        root.addView(badges, FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.BOTTOM or Gravity.END).apply {
            setMargins(0, 0, Ui.dp(c, 8f), Ui.dp(c, 10f))
        })

        val label = sharedLabel ?: TextView(c).also { sharedLabel = it }

        val bar = Ui.progressBar(c)
        bar.visibility = View.GONE
        root.addView(bar, FrameLayout.LayoutParams(Ui.MATCH, Ui.dp(c, 4f), Gravity.BOTTOM))

        val check = TextView(c)
        check.text = "✓"
        check.setTextColor(Color.WHITE)
        check.textSize = 12f
        check.gravity = Gravity.CENTER
        check.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xCC000000.toInt()) }
        check.visibility = View.GONE
        root.addView(check, FrameLayout.LayoutParams(Ui.dp(c, 22f), Ui.dp(c, 22f), Gravity.TOP or Gravity.END).apply {
            setMargins(0, m, m, 0)
        })
        val doneTv = TextView(c)
        doneTv.text = "✓ Série Completa Assistida"
        doneTv.setTextColor(Color.WHITE)
        doneTv.textSize = 8f
        doneTv.typeface = android.graphics.Typeface.DEFAULT_BOLD
        doneTv.gravity = Gravity.CENTER
        doneTv.maxLines = 2
        doneTv.setBackgroundColor(0xE61FAF61.toInt())
        doneTv.setPadding(Ui.dp(c, 4f), Ui.dp(c, 3f), Ui.dp(c, 4f), Ui.dp(c, 3f))
        doneTv.visibility = View.GONE
        root.addView(doneTv, FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP, Gravity.TOP))
        outer.addView(root)

        val vh = VH(outer, root, img, shade, label, titleTv, badges, bar, check)
        vh.done = doneTv
        vh.logo = logoIv
        val lc = onLong
        if (lc != null) {
            root.setOnLongClickListener { val x = vh.card; if (x != null) lc(x) else false }
            root.setOnKeyListener { _, code, ev ->
                if (code == KeyEvent.KEYCODE_MENU && ev.action == KeyEvent.ACTION_DOWN) { val x = vh.card; if (x != null) lc(x) else false } else false
            }
        }
        vh.baseW = baseW
        vh.expW = expW
        vh.h = h
        root.setOnFocusChangeListener { v, f ->
            val fastNow = FocusPace.fast()
            val cd = vh.card
            if (cd != null) {
                label.visibility = View.GONE // nome sobreposto removido
                if (rowMode) {
                    // zoom suave do cartão com foco: cresce a partir da borda esquerda do cartão (o alinhamento com a fila não muda) e volta ao sair
                    val o = vh.outer
                    o.pivotX = vh.root.left.toFloat()
                    o.pivotY = o.height / 2f
                    val sc = if (f) FocusFx.SCALE else 1f
                    o.animate().cancel()
                    o.animate().scaleX(sc).scaleY(sc).setDuration(if (fastNow) FocusFx.SCALE_MS * 2 / 3 else FocusFx.SCALE_MS)
                        .setInterpolator(FocusFx.EASE).start()
                }
                if (expandable) {
                    // guarda a posição das capas ANTES de a largura/rolagem mudarem (a fila anima só por transformação)
                    (vh.outer.parent as? RecyclerView)?.let { (it.layoutManager as? RowLayoutManager)?.beginSlide() }
                    vh.outer.translationZ = if (f) 2f else 0f   // o retângulo aberto fica sempre por cima das capas que passam
                    vh.fetch?.let { v.removeCallbacks(it) }
                    vh.grow?.let { v.removeCallbacks(it) }
                    vh.ahead?.let { v.removeCallbacks(it) }
                    if (f) {
                        val it0 = itemOf(cd)
                        val inf = Session.info
                        val needFetch = it0 != null && inf != null && it0.kind != K_LIVE && !it0.extraLoaded
                        // o cartão já começa a deslizar/abrir na hora (junto com a fila), sem "fechar e abrir" de novo
                        if (backdropOf(cd).isNotEmpty() || (it0 != null && it0.kind != K_LIVE)) expand(vh, cd, fastNow)
                        if (needFetch && it0 != null && inf != null) {
                            // busca banner, sinopse e trailer; quando chegar, troca para o banner e liga a prévia
                            val r = Runnable {
                                Loader.ensureExtra(inf, it0, Loader.FOCUS) {
                                    if (vh.root.isFocused && vh.card === cd) {
                                        expand(vh, cd)
                                        onFocus?.invoke(cd)
                                    }
                                }
                            }
                            vh.fetch = r
                            v.postDelayed(r, 60)
                        }
                        val ah = Runnable { if (vh.root.isFocused && vh.card === cd) warmAhead(vh) }
                        vh.ahead = ah
                        v.postDelayed(ah, 160)
                    } else collapse(vh, cd, fastNow)
                }
                if (f) {
                    FocusPace.mark()
                    onFocus?.invoke(cd)
                }
            }
        }
        return vh
    }

    override fun onBindViewHolder(h: VH, i: Int) {
        val cd = cards[i]
        h.card = cd
        h.noPoster = cd.poster.isEmpty()
        resetMotion(h)
        h.fetch?.let { h.root.removeCallbacks(it) }
        h.prev?.let { h.root.removeCallbacks(it) }
        h.grow?.let { h.root.removeCallbacks(it) }
        h.ahead?.let { h.root.removeCallbacks(it) }
        h.expanded = false
        resetArt(h)
        val lp = h.root.layoutParams
        if (lp.width != h.baseW) { lp.width = h.baseW; h.root.layoutParams = lp }
        decorate(h, cd, false)
        h.label.visibility = View.GONE // nome sobreposto removido
        h.img.alpha = if (cd.watched) 0.5f else 1f
        showDone(h, cd)
        h.check.visibility = if (cd.watched && h.done?.visibility != View.VISIBLE) View.VISIBLE else View.GONE
        if (cd.progress > 0.01f && !cd.watched) {
            h.bar.visibility = View.VISIBLE
            h.bar.progress = (cd.progress * 1000).toInt()
        } else h.bar.visibility = View.GONE
        (h.outer.tag as? OutlineNumber)?.setText((i + 1).toString())
        showPoster(h, cd)
        val ctx = h.root.context
        val ahead = ArrayList<Card>()
        for (j in (i + 1)..min(i + 3, cards.size - 1)) if (prefetched.add(j)) ahead.add(cards[j])
        if (ahead.isNotEmpty()) {
            if (wide) for (cj in ahead) {
                val u = posterUrl(cj)
                if (u.isNotEmpty()) ctx.imageLoader.enqueue(ImageRequest.Builder(ctx).data(u).size(h.baseW, h.h).build())
            } else Img.prefetchCards(ctx, ahead, h.baseW, h.h)
        }
        h.root.setOnClickListener { click(cd) }
    }

    private fun resetMotion(h: VH) {
        h.outer.animate().cancel()
        h.outer.scaleX = 1f
        h.outer.scaleY = 1f
        h.outer.translationX = 0f
        h.outer.translationZ = 0f
        h.img.translationX = 0f
        (h.outer.tag as? View)?.translationX = 0f
    }

    override fun onViewRecycled(h: VH) {
        resetMotion(h)
        h.fetch?.let { h.root.removeCallbacks(it) }
        h.prev?.let { h.root.removeCallbacks(it) }
        h.grow?.let { h.root.removeCallbacks(it) }
        h.ahead?.let { h.root.removeCallbacks(it) }
        h.artRun?.let { h.root.removeCallbacks(it) }
        super.onViewRecycled(h)
    }

    override fun getItemCount() = cards.size
}

/** Cartão grande de destaque no começo da página (cantos arredondados, botões Assistir / Mais informações). */
class HeroCard(c: Context, host: PageHost) : FrameLayout(c) {
    private val img = ImageView(c)
    val coverView: View get() = img
    private val tag = Ui.text(c, "", 11f, true, 0xFFD0D0D0.toInt())
    private val title = Ui.text(c, "", 40f, true, Color.WHITE)
    private val logoIv = ImageView(c)   // arte do nome (TMDB) no lugar do texto
    private val meta = TextView(c)
    private val plot = Ui.text(c, "", 15f, false, 0xFFEDEDED.toInt())
    private val badge = Ui.text(c, "★  Achamos que você vai gostar!", 12f, true, Color.WHITE)
    val playBtn: TextView
    val infoBtn: TextView
    private var lastUrl = ""
    var card: Card? = null

    init {
        val dm = c.resources.displayMetrics
        val r = Ui.dp(c, 16f).toFloat()
        background = Ui.rect(c, 0xFF101015.toInt(), 16f)
        clipToOutline = true
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, o: Outline) { o.setRoundRect(0, 0, v.width, v.height, r) }
        }
        img.scaleType = ImageView.ScaleType.CENTER_CROP
        addView(img, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        val left = View(c)
        left.background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(0xEE000000.toInt(), 0x88000000.toInt(), 0x00000000))
        addView(left, FrameLayout.LayoutParams((dm.widthPixels * 0.7f).toInt(), Ui.MATCH, Gravity.START))
        val bottom = View(c)
        bottom.background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0x00000000, 0xCC000000.toInt()))
        addView(bottom, FrameLayout.LayoutParams(Ui.MATCH, (dm.heightPixels * 0.3f).toInt(), Gravity.BOTTOM))

        val col = LinearLayout(c)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(Ui.dp(c, 26f), 0, 0, Ui.dp(c, 22f))
        col.addView(tag)
        title.maxLines = 2
        title.setPadding(0, Ui.dp(c, 4f), 0, Ui.dp(c, 4f))
        title.setShadowLayer(8f, 0f, 2f, Color.BLACK)
        col.addView(title)
        logoIv.adjustViewBounds = true
        logoIv.scaleType = ImageView.ScaleType.FIT_START
        logoIv.maxWidth = Ui.dp(c, 340f)
        logoIv.maxHeight = Ui.dp(c, 110f)
        logoIv.visibility = View.GONE
        col.addView(logoIv, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { topMargin = Ui.dp(c, 4f); bottomMargin = Ui.dp(c, 6f) })
        meta.textSize = 13f
        meta.setTextColor(0xFFE0E0E0.toInt())
        meta.setPadding(0, 0, 0, Ui.dp(c, 6f))
        col.addView(meta)
        plot.maxLines = 2
        col.addView(plot)
        val btns = LinearLayout(c)
        btns.orientation = LinearLayout.HORIZONTAL
        btns.setPadding(0, Ui.dp(c, 14f), 0, 0)
        playBtn = Ui.heroBtn(c, "▶  Assistir", true) { card?.let { host.onHeroPlay(it) } }
        infoBtn = Ui.heroBtn(c, "Mais informações", false) { card?.let { host.onHeroInfo(it) } }
        btns.addView(playBtn)
        btns.addView(infoBtn, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { leftMargin = Ui.dp(c, 10f) })
        col.addView(btns)
        addView(col, FrameLayout.LayoutParams((dm.widthPixels * 0.52f).toInt(), Ui.WRAP, Gravity.BOTTOM or Gravity.START))

        badge.background = Ui.rect(c, 0xCC000000.toInt(), 6f)
        badge.setPadding(Ui.dp(c, 10f), Ui.dp(c, 6f), Ui.dp(c, 10f), Ui.dp(c, 6f))
        addView(badge, FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.BOTTOM or Gravity.END).apply {
            setMargins(0, 0, Ui.dp(c, 16f), Ui.dp(c, 18f))
        })
    }

    fun bind(hr: Card) {
        card = hr
        val itm = hr.data as? Item
        tag.text = when (hr.kind) {
            K_LIVE -> "C A N A L   A O   V I V O"
            K_MOVIE -> "F I L M E"
            else -> "S É R I E"
        }
        Ui.titleStyle(title, itm?.group ?: "", hr.title, hr.kind)
        title.visibility = View.VISIBLE
        logoIv.visibility = View.GONE
        if (hr.kind != K_LIVE) {
            Img.titleLogo(context, cardTitle(hr), cardKind(hr)) { u ->
                if (card === hr) logoIv.load(u) {
                    crossfade(true)
                    listener(onSuccess = { _, _ -> if (card === hr) { title.visibility = View.GONE; logoIv.visibility = View.VISIBLE } })
                }
            }
        }
        meta.text = cardMeta(hr)
        plot.text = itm?.plot ?: ""
        plot.visibility = if (plot.text.isEmpty()) View.GONE else View.VISIBLE
        if (hr.kind == K_LIVE) { showHero(hr, null); return }
        val tb = Tmdb.peekBasic(context, cardTitle(hr), cardKind(hr))
        if (tb != null) showHero(hr, tb)
        else {
            // o destaque espera o TMDB responder (não mostra a imagem da lista antes); se a rede falhar, usa a da lista
            lastUrl = ""
            img.setImageDrawable(null)
            Tmdb.basic(context, cardTitle(hr), cardKind(hr), 1) { r -> if (card === hr) showHero(hr, r) }
        }
    }

    /** Imagens possíveis do destaque, da melhor para a pior (se uma falhar ao baixar, tenta a próxima: nunca fica escuro). */
    private fun heroUrls(hr: Card, b: TmdbBasic?, art: TmdbArt?): List<String> {
        val itm = hr.data as? Item
        val out = ArrayList<String>()
        if (art != null) {
            if (art.backdrop.isNotEmpty()) out.add(Img.tmdbBack(art.backdrop, "w1280"))
            if (art.anyBackdrop.isNotEmpty()) out.add(Img.tmdbBack(art.anyBackdrop, "w1280"))
        }
        if (b != null) {
            if (b.backdrop.isNotEmpty()) out.add(Img.tmdbBack(b.backdrop, "w1280"))
            if (b.poster.isNotEmpty()) out.add(Img.tmdbBack(b.poster, "w780"))
        }
        val bd = itm?.backdrop ?: ""
        if (bd.isNotEmpty()) out.add(Img.hd(bd, true))
        if (hr.poster.isNotEmpty()) out.add(Img.hd(hr.poster, false))
        return out.filter { it.isNotEmpty() }.distinct()
    }

    /** Banner do TMDB (sem texto quando existir); a imagem da lista só entra se o TMDB não tiver nenhuma. */
    private fun showHero(hr: Card, b: TmdbBasic?) {
        val art = if (b != null && b.id != 0) Tmdb.peekArt(context, cardTitle(hr), cardKind(hr)) else null
        loadHero(heroUrls(hr, b, art))
        // ainda não temos o banner sem texto: busca e troca quando chegar
        if (b != null && b.id != 0 && art == null) {
            Tmdb.art(context, cardTitle(hr), cardKind(hr)) { a ->
                if (card === hr && a.backdrop.isNotEmpty()) loadHero(heroUrls(hr, b, a))
            }
        }
    }

    private fun loadHero(urls: List<String>) {
        val first = urls.firstOrNull() ?: ""
        if (first == lastUrl) return
        lastUrl = first
        if (first.isEmpty()) { img.setImageDrawable(null); return }
        tryHero(urls, 0)
    }

    private fun tryHero(urls: List<String>, i: Int) {
        val dm = resources.displayMetrics
        val root = urls[0]
        img.load(urls[i]) {
            size((dm.widthPixels * 0.9f).toInt(), (dm.heightPixels * 0.67f).toInt()); crossfade(true); allowRgb565(false)
            listener(onError = { _, _ -> if (lastUrl == root && i + 1 < urls.size) tryHero(urls, i + 1) })
        }
    }
}

/** Página: destaque + filas. Mostra sinopse embaixo do cartão selecionado. */
class PageAdapter(
    private var hero: Card?,
    private val rows: List<Row>,
    private val host: PageHost,
    private val navH: Int
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    class RowVH(
        val root: LinearLayout, val title: TextView, val list: RecyclerView,
        val info: LinearLayout, val meta: TextView, val plot: TextView
    ) : RecyclerView.ViewHolder(root) {
        var infoRun: Runnable? = null
    }

    class HeroVH(val box: FrameLayout, val hero: HeroCard) : RecyclerView.ViewHolder(box)

    private val pool = RecyclerView.RecycledViewPool().apply {
        setMaxRecycledViews(0, 40)   // capa comum
        setMaxRecycledViews(1, 20)   // cartão largo (canais)
        setMaxRecycledViews(2, 14)   // capa com número (Top 10)
        setMaxRecycledViews(3, 8)
    }
    private val savedFirst = HashMap<Int, Int>()   // em que capa cada fila estava (volta igual ao descer e subir)
    private var lastRow: RowVH? = null
    var heroVH: HeroVH? = null
    val hasHero: Boolean get() = hero != null
    private val off: Int get() = if (hero != null) 1 else 0

    override fun getItemViewType(position: Int) = if (hero != null && position == 0) 0 else 1

    override fun getItemCount() = rows.size + off

    fun rebindHero(c: Card) {
        hero = c
        heroVH?.hero?.bind(c)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val c = parent.context
        val dm = c.resources.displayMetrics
        if (viewType == 0) {
            val box = FrameLayout(c)
            val hh = (dm.heightPixels * 0.67f).toInt()
            box.layoutParams = RecyclerView.LayoutParams(Ui.MATCH, hh + Ui.dp(c, 12f))
            box.setPadding(Ui.dp(c, 22f), Ui.dp(c, 6f), Ui.dp(c, 22f), 0)
            val hc = HeroCard(c, host)
            box.addView(hc, FrameLayout.LayoutParams(Ui.MATCH, hh))
            val oldPlay = hc.playBtn.onFocusChangeListener
            hc.playBtn.setOnFocusChangeListener { v, g ->
                oldPlay?.onFocusChange(v, g)
                if (g) host.onRowFocus(0)
            }
            val oldInfo = hc.infoBtn.onFocusChangeListener
            hc.infoBtn.setOnFocusChangeListener { v, g ->
                oldInfo?.onFocusChange(v, g)
                if (g) host.onRowFocus(0)
            }
            return HeroVH(box, hc)
        }
        val root = LinearLayout(c)
        root.orientation = LinearLayout.VERTICAL
        root.layoutParams = RecyclerView.LayoutParams(Ui.MATCH, Ui.WRAP)
        root.clipChildren = false
        val title = Ui.text(c, "", 17f, true, 0xFFE8E8E8.toInt())
        title.setPadding(Ui.dp(c, 28f), Ui.dp(c, 12f), Ui.dp(c, 16f), Ui.dp(c, 2f))
        root.addView(title)
        val list = RecyclerView(c)
        val lm = RowLayoutManager(c, list)
        lm.initialPrefetchItemCount = 8
        list.layoutManager = lm
        list.setRecycledViewPool(pool)
        list.itemAnimator = null
        list.clipChildren = false
        list.clipToPadding = false
        // folga no fim: até a última capa da fila consegue chegar no retângulo parado da esquerda
        val endPad = maxOf(Ui.dp(c, 40f), dm.widthPixels - Ui.dp(c, 24f) - Ui.dp(c, CoverSize.EXP_W) - Ui.dp(c, 8f))
        list.setPadding(Ui.dp(c, 24f), Ui.dp(c, 4f), endPad, Ui.dp(c, 4f))
        list.setHasFixedSize(true)
        root.addView(list, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        val info = LinearLayout(c)
        info.orientation = LinearLayout.VERTICAL
        info.setPadding(Ui.dp(c, 30f), Ui.dp(c, 4f), Ui.dp(c, 30f), Ui.dp(c, 8f))
        val meta = Ui.text(c, "", 12f, true, 0xFFE0E0E0.toInt())
        val plot = Ui.text(c, "", 13f, false, 0xFFB5B5B5.toInt())
        // altura FIXA (1 linha + 3 linhas, mesmo com texto curto): a fila de baixo nunca se mexe enquanto você passa pelas capas
        meta.setLines(1)
        meta.ellipsize = android.text.TextUtils.TruncateAt.END
        plot.setLines(3)
        plot.ellipsize = android.text.TextUtils.TruncateAt.END
        info.addView(meta)
        info.addView(plot, LinearLayout.LayoutParams((dm.widthPixels * 0.62f).toInt(), Ui.WRAP))
        // sempre ocupa a mesma altura (1 linha + 3 linhas): só o alpha muda, então nenhuma fila encolhe/estica ao descer ou subir
        info.alpha = 0f
        root.addView(info)
        return RowVH(root, title, list, info, meta, plot)
    }

    override fun onBindViewHolder(h: RecyclerView.ViewHolder, position: Int) {
        val hr = hero
        if (h is HeroVH && hr != null) {
            heroVH = h
            h.hero.bind(hr)
        } else if (h is RowVH) {
            val r = rows[position - off]
            val isCont = r.title == "Continuar assistindo"
            h.title.text = if (isCont) r.title + "    ·  segure OK para remover" else r.title
            h.info.animate().cancel()
            h.info.alpha = 0f
            // altura fixa da fila (capa + margens + espaçamento): o Android não precisa medir a fila de novo a cada animação
            val rowH = CoverSize.rowH(h.list.context, r.wide)
            val llp = h.list.layoutParams
            if (llp.height != rowH) { llp.height = rowH; h.list.layoutParams = llp }
            h.list.adapter = CardAdapter(r.cards, r.wide, { host.onCard(it) }, { cd ->
                val prev = lastRow
                val rowChanged = prev !== h
                if (prev != null && prev !== h) {
                    prev.infoRun?.let { prev.root.removeCallbacks(it) }
                    fadeInfo(prev, false)
                }
                lastRow = h
                h.infoRun?.let { h.root.removeCallbacks(it) }
                val upd = Runnable {
                    h.meta.text = cardMeta(cd)
                    h.plot.text = (cd.data as? Item)?.plot ?: ""
                    // sem texto: continua ocupando o mesmo espaço (alpha 0), para nada embaixo se mexer
                    fadeInfo(h, !(h.meta.text.isEmpty() && h.plot.text.isEmpty()))
                }
                // na mesma fila o texto troca só quando o foco assenta (sem refazer o texto a cada capa que passa)
                if (rowChanged) {
                    upd.run()
                    // já prepara os banners das filas de cima e de baixo (as capas que ficam na linha do retângulo)
                    warmRun?.let { Net.ui.removeCallbacks(it) }
                    val wr = Runnable { warmNeighbors(h) }
                    warmRun = wr
                    Net.ui.postDelayed(wr, 350)
                } else { h.infoRun = upd; h.root.postDelayed(upd, 110) }
                host.onRowFocus(h.adapterPosition)
                host.onCardFocused(cd)
            }, false, r.ranked, !r.wide, host.preview, if (isCont) ({ cd: Card -> host.onCardLong(cd) }) else null, true)
            val sp = savedFirst[position]
            if (sp != null && sp > 0) (h.list.layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(sp, 0)
        }
    }

    override fun onViewRecycled(h: RecyclerView.ViewHolder) {
        if (h is RowVH) {
            val f = (h.list.layoutManager as? LinearLayoutManager)?.findFirstVisibleItemPosition() ?: -1
            val p = h.layoutPosition
            if (p >= 0 && f >= 0) savedFirst[p] = f
        }
        super.onViewRecycled(h)
    }

    private var warmRun: Runnable? = null

    /** Banners das capas que ficam na linha do retângulo nas filas vizinhas: ▲ ▼ já chega com o banner aberto. */
    private fun warmNeighbors(h: RowVH) {
        val page = h.root.parent as? RecyclerView ?: return
        val p = h.adapterPosition
        if (p < 0) return
        for (np in intArrayOf(p - 1, p + 1)) {
            val nv = page.findViewHolderForAdapterPosition(np) as? RowVH ?: continue
            val ca = nv.list.adapter as? CardAdapter ?: continue
            val lm = nv.list.layoutManager as? LinearLayoutManager ?: continue
            val f = lm.findFirstVisibleItemPosition()
            if (f >= 0) ca.warmRange(nv.root.context, f, f + 2)
        }
    }

    /** Atualiza a sinopse embaixo do cartão quando os dados extras chegam. */
    fun refreshInfo(c: Card) {
        val h = lastRow ?: return
        h.meta.text = cardMeta(c)
        h.plot.text = (c.data as? Item)?.plot ?: ""
        fadeInfo(h, !(h.meta.text.isEmpty() && h.plot.text.isEmpty()))
    }

    /** Transição suave só de alpha: a altura da área de info nunca muda. */
    private fun fadeInfo(h: RowVH, on: Boolean) {
        val a = if (on) 1f else 0f
        h.info.animate().cancel()
        if (h.info.alpha == a) return
        h.info.animate().alpha(a).setDuration(if (on) 160L else 110L).start()
    }

    override fun onViewDetachedFromWindow(h: RecyclerView.ViewHolder) {
        if (h is HeroVH) host.preview.stop()
        super.onViewDetachedFromWindow(h)
    }
}
