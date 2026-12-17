package br.com.streamhub

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.StateListDrawable
import android.os.SystemClock
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import coil.load

object Ui {
    const val BG = 0xFF141414.toInt()
    const val ACC = 0xFFE31B23.toInt()
    const val DIM = 0xFFA0A0B0.toInt()
    const val CARD = 0xFF222226.toInt()
    const val LEFT = 76f   // largura da barra lateral (dp)

    const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
    const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

    fun dp(c: Context, v: Float): Int = (v * c.resources.displayMetrics.density).toInt()

    fun rect(c: Context, color: Int, radius: Float, stroke: Int = 0): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(c, radius).toFloat()
            if (stroke != 0) setStroke(dp(c, 3f), stroke)
        }

    /** Fundo com anel de foco desenhado por cima, sempre inteiro dentro do próprio botão (nunca é cortado). */
    fun ring(c: Context, fill: Int, radius: Float, ringColor: Int, widthDp: Float = 3f): Drawable {
        val base = GradientDrawable().apply { setColor(fill); cornerRadius = dp(c, radius).toFloat() }
        if (ringColor == 0) return base
        val over = GradientDrawable().apply {
            setColor(Color.TRANSPARENT)
            cornerRadius = dp(c, radius).toFloat()
            setStroke(dp(c, widthDp).coerceAtLeast(2), ringColor)
        }
        return LayerDrawable(arrayOf<Drawable>(base, over))
    }

    fun text(c: Context, s: String, sp: Float, bold: Boolean, color: Int): TextView = TextView(c).apply {
        text = s
        textSize = sp
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    fun btn(c: Context, label: String, onClick: () -> Unit): TextView = TextView(c).apply {
        text = label
        setTextColor(Color.WHITE)
        textSize = 15f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setPadding(dp(c, 16f), dp(c, 10f), dp(c, 16f), dp(c, 10f))
        isFocusable = true
        isClickable = true
        background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), rect(c, ACC, 10f))
            addState(intArrayOf(android.R.attr.state_pressed), rect(c, ACC, 10f))
            addState(intArrayOf(), rect(c, 0x33FFFFFF, 10f))
        }
        setOnClickListener { onClick() }
    }

    fun edit(c: Context, hint: String): EditText = EditText(c).apply {
        this.hint = hint
        setHintTextColor(0xFF70707C.toInt())
        setTextColor(Color.WHITE)
        textSize = 16f
        isSingleLine = true
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        setPadding(dp(c, 14f), dp(c, 12f), dp(c, 14f), dp(c, 12f))
        background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), ring(c, 0x33FFFFFF, 10f, ACC))
            addState(intArrayOf(), rect(c, 0x22FFFFFF, 10f))
        }
    }

    /** Botão grande do destaque (Assistir / Mais informações). */
    fun heroBtn(c: Context, label: String, primary: Boolean, onClick: () -> Unit): TextView {
        val t = TextView(c)
        t.text = label
        t.textSize = 17f
        t.typeface = Typeface.DEFAULT_BOLD
        t.gravity = Gravity.CENTER
        t.setPadding(dp(c, 26f), dp(c, 12f), dp(c, 26f), dp(c, 12f))
        t.isFocusable = true
        t.isClickable = true
        fun style(f: Boolean) {
            val white = f || primary
            t.background = ring(c, if (white) 0xFFFFFFFF.toInt() else 0x99555555.toInt(), 8f, if (f) ACC else 0)
            t.setTextColor(if (white) Color.BLACK else Color.WHITE)
        }
        style(false)
        t.setOnFocusChangeListener { _, f -> style(f) }
        t.setOnClickListener { onClick() }
        return t
    }

    /** Aba do menu superior. */
    fun navTab(c: Context, label: String, onClick: () -> Unit): TextView {
        val t = TextView(c)
        t.text = label
        t.textSize = 17f
        t.typeface = Typeface.DEFAULT_BOLD
        t.setTextColor(0xFFB3B3B3.toInt())
        t.gravity = Gravity.CENTER
        t.setPadding(dp(c, 14f), dp(c, 8f), dp(c, 14f), dp(c, 8f))
        t.isFocusable = true
        t.isClickable = true
        t.background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), rect(c, 0x40FFFFFF, 8f))
            addState(intArrayOf(), rect(c, 0x00000000, 8f))
        }
        t.setOnClickListener { onClick() }
        return t
    }

    /** Botão redondo só com ícone (barra lateral e tela do filme). */
    fun iconBtn(c: Context, res: Int, idle: Int, onClick: () -> Unit): ImageView {
        val iv = ImageView(c)
        iv.setImageResource(res)
        val p = dp(c, 11f)
        iv.setPadding(p, p, p, p)
        iv.setColorFilter(Color.WHITE)
        iv.isFocusable = true
        iv.isClickable = true
        iv.background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.WHITE) })
            addState(intArrayOf(), GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(idle) })
        }
        iv.setOnFocusChangeListener { v, f ->
            (v as ImageView).setColorFilter(if (f) Color.BLACK else Color.WHITE)
            v.animate().scaleX(if (f) 1.1f else 1f).scaleY(if (f) 1.1f else 1f).setDuration(100).start()
        }
        iv.setOnClickListener { onClick() }
        return iv
    }

    private fun pillShape(c: Context, fill: Int, stroke: Int): GradientDrawable = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(c, 30f).toFloat()
        if (stroke != 0) setStroke(dp(c, 2f), stroke)
    }

    fun pillSel(c: Context, t: TextView, sel: Boolean) {
        t.background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), pillShape(c, Color.WHITE, 0))
            addState(intArrayOf(), pillShape(c, Color.TRANSPARENT, if (sel) Color.WHITE else 0))
        }
    }

    /** Aba em forma de pílula (Episódios, Você também pode gostar, Extras). */
    fun pill(c: Context, label: String, onClick: () -> Unit): TextView {
        val t = TextView(c)
        t.text = label
        t.textSize = 16f
        t.typeface = Typeface.DEFAULT_BOLD
        t.setTextColor(Color.WHITE)
        t.gravity = Gravity.CENTER
        t.setPadding(dp(c, 18f), dp(c, 9f), dp(c, 18f), dp(c, 9f))
        t.isFocusable = true
        t.isClickable = true
        pillSel(c, t, false)
        t.setOnFocusChangeListener { v, f -> (v as TextView).setTextColor(if (f) Color.BLACK else Color.WHITE) }
        t.setOnClickListener { onClick() }
        return t
    }

    /** Personagem de perfil: cor de fundo + estilo de olhos, boca e detalhe (desenhado em [AvatarDrawable]). */
    class AvatarDef(val name: String, val color: Int, val eyes: Int, val mouth: Int, val extra: Int = 0)

    val AVATARS = listOf(
        AvatarDef("Azul", 0xFF2D6CDF.toInt(), 0, 0), AvatarDef("Vermelho", 0xFFE50914.toInt(), 1, 1),
        AvatarDef("Amarelo", 0xFFFFC21A.toInt(), 2, 0, 1), AvatarDef("Verde", 0xFF2EBD59.toInt(), 7, 5),
        AvatarDef("Laranja", 0xFFFF7A1A.toInt(), 3, 2), AvatarDef("Roxo", 0xFF8E44D6.toInt(), 1, 0, 1),
        AvatarDef("Rosa", 0xFFFF5FA2.toInt(), 2, 7, 1), AvatarDef("Turquesa", 0xFF12B5B0.toInt(), 0, 6, 2),
        AvatarDef("Descolado", 0xFF1E88E5.toInt(), 4, 0), AvatarDef("Dorminhoco", 0xFF5C6BC0.toInt(), 6, 4),
        AvatarDef("Surpreso", 0xFFE91E63.toInt(), 7, 4), AvatarDef("Bigodudo", 0xFF8D6E63.toInt(), 1, 0, 3),
        AvatarDef("Gatinho", 0xFFFFB300.toInt(), 1, 7, 5), AvatarDef("Topetudo", 0xFF00ACC1.toInt(), 0, 0, 4),
        AvatarDef("Sardento", 0xFFFF8A65.toInt(), 1, 0, 6), AvatarDef("Alienígena", 0xFF7CB342.toInt(), 7, 3),
        AvatarDef("Feliz", 0xFFFDD835.toInt(), 2, 1), AvatarDef("Maroto", 0xFF3949AB.toInt(), 3, 6, 2),
        AvatarDef("Zangado", 0xFFD32F2F.toInt(), 0, 3, 7), AvatarDef("Sonhador", 0xFF7E57C2.toInt(), 6, 7, 1),
        AvatarDef("Língua de fora", 0xFF26A69A.toInt(), 3, 2, 1), AvatarDef("Noite", 0xFF263238.toInt(), 1, 0),
        AvatarDef("Radical", 0xFFEF5350.toInt(), 4, 1), AvatarDef("Ursinho", 0xFFA1887F.toInt(), 1, 7, 5),
        AvatarDef("Sorridente", 0xFF42A5F5.toInt(), 2, 5), AvatarDef("Esperto", 0xFF66BB6A.toInt(), 7, 6)
    )

    /** Ícone quadrado de perfil (rostinho estilo Netflix). */
    fun avatar(c: Context, idx: Int, sizeDp: Float): TextView {
        val t = TextView(c)
        t.background = AvatarDrawable(idx)
        return t
    }

    /** Menu de vidro escuro (segurar OK em temporada/episódio): botões grandes, foco branco nítido no D-pad. */
    fun glassMenu(a: android.app.Activity, title: String, sub: String, options: List<Pair<String, () -> Unit>>) {
        val d = android.app.Dialog(a)
        d.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        val box = LinearLayout(a)
        box.orientation = LinearLayout.VERTICAL
        box.gravity = Gravity.CENTER_HORIZONTAL
        box.setPadding(dp(a, 30f), dp(a, 24f), dp(a, 30f), dp(a, 22f))
        box.background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xF2222A38.toInt(), 0xF20B0E14.toInt())).apply {
            cornerRadius = dp(a, 26f).toFloat()
            setStroke(dp(a, 1f).coerceAtLeast(1), 0x44FFFFFF)
        }
        box.elevation = dp(a, 24f).toFloat()
        val tt = text(a, title, 21f, true, Color.WHITE)
        tt.gravity = Gravity.CENTER
        box.addView(tt)
        val ss = text(a, sub, 13f, false, 0xFF98A0B3.toInt())
        ss.gravity = Gravity.CENTER
        ss.setPadding(0, dp(a, 4f), 0, dp(a, 16f))
        box.addView(ss)
        var first: TextView? = null
        fun btn(label: String, act: () -> Unit) {
            val b = TextView(a)
            b.text = label
            b.textSize = 17f
            b.typeface = Typeface.DEFAULT_BOLD
            b.gravity = Gravity.CENTER
            b.setPadding(dp(a, 22f), dp(a, 13f), dp(a, 22f), dp(a, 13f))
            b.isFocusable = true
            b.isClickable = true
            fun style(f: Boolean) {
                val sh = GradientDrawable()
                sh.setColor(if (f) 0xFFFFFFFF.toInt() else 0x2EFFFFFF)
                sh.cornerRadius = dp(a, 14f).toFloat()
                if (!f) sh.setStroke(1, 0x44FFFFFF)
                b.background = sh
                b.setTextColor(if (f) Color.BLACK else Color.WHITE)
            }
            style(false)
            b.setOnFocusChangeListener { _, f -> style(f) }
            b.setOnClickListener { d.dismiss(); act() }
            if (first == null) first = b
            box.addView(b, LinearLayout.LayoutParams(dp(a, 380f), WRAP).apply { topMargin = dp(a, 8f) })
        }
        for ((label, act) in options) btn(label, act)
        btn("Cancelar") { }
        val wrap = FrameLayout(a)
        wrap.setPadding(dp(a, 24f), dp(a, 20f), dp(a, 24f), dp(a, 20f))
        wrap.addView(box, FrameLayout.LayoutParams(WRAP, WRAP))
        d.setContentView(wrap)
        d.setCancelable(true)
        d.window?.apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            setDimAmount(0.75f)
            setGravity(Gravity.CENTER)
        }
        d.show()
        first?.requestFocus()
    }

    /** Barra de progresso vermelha (episódios e "Continuar assistindo"). */
    fun progressBar(c: Context): ProgressBar {
        val pb = ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal)
        pb.max = 1000
        val bgD = GradientDrawable().apply { setColor(0x80FFFFFF.toInt()) }
        val fgD = ClipDrawable(GradientDrawable().apply { setColor(ACC) }, Gravity.START, ClipDrawable.HORIZONTAL)
        val ld = LayerDrawable(arrayOf<Drawable>(bgD, fgD))
        ld.setId(0, android.R.id.background)
        ld.setId(1, android.R.id.progress)
        pb.progressDrawable = ld
        return pb
    }

    private val TITLE_FAMILIES = arrayOf(
        "sans-serif-black", "sans-serif-condensed", "serif", "casual", "cursive", "monospace",
        "sans-serif-light", "sans-serif-thin", "serif-monospace", "sans-serif-medium", "sans-serif", "sans-serif-smallcaps"
    )
    private val TITLE_STYLES = intArrayOf(Typeface.BOLD, Typeface.NORMAL, Typeface.BOLD_ITALIC, Typeface.BOLD, Typeface.ITALIC, Typeface.BOLD)
    private val TITLE_SCALE = floatArrayOf(0.84f, 0.92f, 1f, 1f, 1.1f, 1.2f)
    private val TITLE_SPACING = floatArrayOf(0f, 0.03f, 0.08f, 0.14f, -0.02f, 0.05f)
    private val TITLE_SKEW = floatArrayOf(0f, 0f, 0f, -0.22f)
    private val TITLE_COLORS = intArrayOf(
        0xFFFFFFFF.toInt(), 0xFFFFFFFF.toInt(), 0xFFFFFFFF.toInt(), 0xFFF6DC8E.toInt(), 0xFFBFE3FF.toInt(),
        0xFFFF9A8F.toInt(), 0xFFBDF5CF.toInt(), 0xFFFFD1A8.toInt(), 0xFFE2C8FF.toInt()
    )

    /**
     * Título de filme/série no estilo Netflix: fonte condensada, alta e pesada, em caixa alta e branca.
     */
    fun titleStyle(tv: TextView, group: String, title: String, kind: Int) {
        // título estilo Netflix: condensada, alta, pesada, caixa alta, branco de alto contraste
        tv.typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
        tv.paint.isFakeBoldText = true
        tv.paint.textSkewX = 0f
        tv.textScaleX = 0.94f
        tv.letterSpacing = 0.01f
        tv.setTextColor(Color.WHITE)
        tv.setShadowLayer(8f, 0f, 3f, 0xCC000000.toInt())
        tv.text = title.uppercase()
    }

    fun fmtTime(ms: Long): String {
        val s = ms / 1000
        val h = s / 3600
        val m = (s % 3600) / 60
        val sec = s % 60
        return if (h > 0) String.format("%d:%02d:%02d", h, m, sec) else String.format("%d:%02d", m, sec)
    }
}

/** Barra lateral de ícones (Buscar, Início, Canais, Filmes, Séries, Minha lista, Configurações). */
class Sidebar(
    private val c: Context,
    private var sel: Int,
    onPick: (Int) -> Unit,
    onFocusPick: ((Int) -> Unit)?,
    onSettings: () -> Unit
) {
    val view = LinearLayout(c)
    private val icons = arrayOfNulls<ImageView>(7)
    private var lastLossAt = 0L
    private var lastLossIdx = -1
    private var refreshBtn: View? = null

    init {
        view.orientation = LinearLayout.VERTICAL
        view.gravity = Gravity.CENTER
        val res = intArrayOf(R.drawable.si_home, R.drawable.si_tv, R.drawable.si_movie, R.drawable.si_series,
            R.drawable.si_list, R.drawable.si_search, R.drawable.si_settings)
        for (i in intArrayOf(5, 0, 1, 2, 3, 4, 6)) {
            val iv = Ui.iconBtn(c, res[i], 0) { if (i == 6) onSettings() else onPick(i) }
            iv.setOnFocusChangeListener { _, f ->
                tint(i, f)
                if (f) {
                    // só troca de aba quando você anda entre os ícones (não quando o foco chega de fora)
                    val now = SystemClock.uptimeMillis()
                    if (i != 6 && lastLossIdx >= 0 && lastLossIdx != i && now - lastLossAt < 300) onFocusPick?.invoke(i)
                } else {
                    lastLossAt = SystemClock.uptimeMillis()
                    lastLossIdx = i
                }
            }
            icons[i] = iv
            val lp = LinearLayout.LayoutParams(Ui.dp(c, 46f), Ui.dp(c, 46f))
            lp.topMargin = Ui.dp(c, 9f)
            lp.bottomMargin = Ui.dp(c, 9f)
            view.addView(iv, lp)
            tint(i, false)
        }
    }

    private fun tint(i: Int, focused: Boolean) {
        icons[i]?.setColorFilter(if (focused) Color.BLACK else if (i == sel) Color.WHITE else 0xFF8C8C8C.toInt())
    }

    fun focusSelected() {
        icons.getOrNull(sel)?.requestFocus()
    }

    fun select(i: Int) {
        sel = i
        for (k in 0 until 7) tint(k, icons[k]?.isFocused == true)
    }
}

/** Número grande só com contorno (fila Top 10). */
class OutlineNumber(c: Context, private var txt: String) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    fun setText(t: String) {
        if (t != txt) { txt = t; invalidate() }
    }

    init {
        p.style = Paint.Style.STROKE
        p.strokeWidth = Ui.dp(c, 2f).toFloat()
        p.color = 0xFFA8A8A8.toInt()
        p.textSize = Ui.dp(c, 120f).toFloat()
        p.typeface = Typeface.DEFAULT_BOLD
    }

    override fun onDraw(cv: Canvas) {
        cv.drawText(txt, Ui.dp(context, 4f).toFloat(), height - Ui.dp(context, 14f).toFloat(), p)
    }
}

/** Menu do topo: busca, abas e perfil (como nas TVs de streaming). */
class TopNav(
    private val c: Context,
    private var sel: Int,
    onPick: (Int) -> Unit,
    onProfile: () -> Unit,
    onRefresh: () -> Unit = {}
) {
    val view = LinearLayout(c)
    private val items = arrayOfNulls<View>(6)
    private val labels = arrayOf("Início", "Canais", "Filmes", "Séries", "Minha lista", "")
    private var refreshBtn: View? = null

    init {
        view.orientation = LinearLayout.HORIZONTAL
        view.gravity = Gravity.CENTER_VERTICAL
        view.setPadding(Ui.dp(c, 24f), Ui.dp(c, 8f), Ui.dp(c, 24f), Ui.dp(c, 8f))
        view.background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xE6000000.toInt(), 0x00000000))

        // perfil (canto esquerdo)
        val info = Session.info
        val prof = FrameLayout(c)
        val av = Ui.avatar(c, info?.avatar ?: 0, 30f)
        prof.addView(av, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        val photo = info?.photo ?: ""
        if (photo.isNotEmpty()) {
            val iv = ImageView(c)
            iv.scaleType = ImageView.ScaleType.CENTER_CROP
            iv.load(photo) { size(160, 160); crossfade(false) }   // mesmo tamanho da tela de perfis: sai da memória, sem baixar/decodificar de novo
            prof.addView(iv, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        }
        prof.isFocusable = true
        prof.isClickable = true
        prof.setOnFocusChangeListener { _, f -> prof.foreground = Ui.rect(c, Color.TRANSPARENT, 8f, if (f) Color.WHITE else 0) }
        prof.setOnClickListener { onProfile() }
        view.addView(prof, LinearLayout.LayoutParams(Ui.dp(c, 30f), Ui.dp(c, 30f)))
        view.addView(View(c), LinearLayout.LayoutParams(0, 1, 1f))

        for (id in intArrayOf(5, 0, 3, 2, 1, 4)) {
            val v: View
            if (id == 5) {
                val iv = ImageView(c)
                iv.setImageResource(R.drawable.si_search)
                val pd = Ui.dp(c, 9f)
                iv.setPadding(pd, pd, pd, pd)
                v = iv
            } else {
                val t = TextView(c)
                t.text = labels[id]
                t.textSize = 15f
                t.typeface = Typeface.DEFAULT_BOLD
                t.gravity = Gravity.CENTER
                t.setPadding(Ui.dp(c, 16f), Ui.dp(c, 7f), Ui.dp(c, 16f), Ui.dp(c, 7f))
                v = t
            }
            v.isFocusable = true
            v.isClickable = true
            v.setOnClickListener { onPick(id) }
            // passar o foco só destaca o botão; a aba muda quando apertar OK
            v.setOnFocusChangeListener { _, _ -> refresh() }
            items[id] = v
            val lp = if (id == 5) LinearLayout.LayoutParams(Ui.dp(c, 38f), Ui.dp(c, 38f)) else LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP)
            lp.leftMargin = Ui.dp(c, 4f)
            lp.rightMargin = Ui.dp(c, 4f)
            view.addView(v, lp)
        }
        view.addView(View(c), LinearLayout.LayoutParams(0, 1, 1f))

        // botão discreto "Atualizar lista" ao lado da marca
        val rb = LinearLayout(c)
        rb.orientation = LinearLayout.HORIZONTAL
        rb.gravity = Gravity.CENTER_VERTICAL
        rb.setPadding(Ui.dp(c, 12f), Ui.dp(c, 6f), Ui.dp(c, 14f), Ui.dp(c, 6f))
        val rIc = ImageView(c)
        rIc.setImageResource(R.drawable.si_refresh)
        rb.addView(rIc, LinearLayout.LayoutParams(Ui.dp(c, 20f), Ui.dp(c, 20f)))
        val rTx = TextView(c)
        rTx.text = "Atualizar lista"
        rTx.textSize = 13f
        rTx.typeface = Typeface.DEFAULT_BOLD
        rTx.setPadding(Ui.dp(c, 6f), 0, 0, 0)
        rb.addView(rTx)
        fun rStyle(f: Boolean) {
            val sh = GradientDrawable()
            sh.setColor(if (f) 0xFFFFFFFF.toInt() else 0x26FFFFFF)
            sh.cornerRadius = Ui.dp(c, 20f).toFloat()
            if (!f) sh.setStroke(1, 0x33FFFFFF)
            rb.background = sh
            val fg = if (f) Color.BLACK else Color.WHITE
            rIc.setColorFilter(fg)
            rTx.setTextColor(fg)
        }
        rStyle(false)
        rb.isFocusable = true
        rb.isClickable = true
        rb.setOnFocusChangeListener { _, f -> rStyle(f) }
        rb.setOnClickListener { onRefresh() }
        refreshBtn = rb
        view.addView(rb, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { rightMargin = Ui.dp(c, 14f) })

        // marca do app (canto direito)
        val brand = ImageView(c)
        brand.setImageResource(R.drawable.logo_nav)
        brand.scaleType = ImageView.ScaleType.FIT_CENTER
        brand.adjustViewBounds = true
        view.addView(brand, LinearLayout.LayoutParams(Ui.WRAP, Ui.dp(c, 36f)))
        refresh()
    }

    fun refresh() {
        for (id in 0 until 6) {
            val v = items[id] ?: continue
            val f = v.isFocused
            val bg = if (f) 0xFFFFFFFF.toInt() else if (id == sel) 0x44FFFFFF else 0
            val shape = GradientDrawable()
            shape.setColor(bg)
            shape.cornerRadius = Ui.dp(c, 22f).toFloat()
            v.background = shape
            val fg = if (f) Color.BLACK else Color.WHITE
            if (v is TextView) v.setTextColor(fg) else if (v is ImageView) v.setColorFilter(fg)
        }
    }

    fun select(i: Int) {
        sel = i
        refresh()
    }

    fun focusSelected() {
        items.getOrNull(sel)?.requestFocus()
    }

    fun focusRefresh() { refreshBtn?.requestFocus() }

    /** O botão "Atualizar lista" (âncora do aviso que aparece embaixo dele). */
    fun refreshAnchor(): View? = refreshBtn

    fun hasFocus(): Boolean = items.any { it?.isFocused == true } || refreshBtn?.isFocused == true
}
