package br.com.streamhub

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.method.PasswordTransformationMethod
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** Componentes visuais das telas "Novo Perfil" e "Editar Perfil" (tema escuro, vidro, foco nítido). */
object ProfileUi {
    val FOCUS = 0xFFFFFFFF.toInt()

    fun shape(c: Context, fill: Int, radiusDp: Float, stroke: Int = 0, strokeDp: Float = 1f): GradientDrawable =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = Ui.dp(c, radiusDp).toFloat()
            if (stroke != 0) setStroke(Ui.dp(c, strokeDp).coerceAtLeast(1), stroke)
        }

    /** Fundo com 3 estados: foco (borda branca), selecionado e normal. */
    fun states(c: Context, r: Float, normal: Int, normalStroke: Int, sel: Int = normal, selStroke: Int = normalStroke,
               foc: Int = 0x33FFFFFF, focStroke: Int = FOCUS): StateListDrawable = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_focused), shape(c, foc, r, focStroke, 2f))
        addState(intArrayOf(android.R.attr.state_selected), shape(c, sel, r, selStroke, 1.5f))
        addState(intArrayOf(), shape(c, normal, r, normalStroke, 1f))
    }

    fun icon(c: Context, res: Int, sizeDp: Float, tint: Int = 0xFFB8BECC.toInt()): ImageView = ImageView(c).apply {
        setImageResource(res)
        setColorFilter(tint)
        layoutParams = LinearLayout.LayoutParams(Ui.dp(c, sizeDp), Ui.dp(c, sizeDp))
    }

    fun section(c: Context, s: String): TextView = Ui.text(c, s, 12f, true, 0xFF8A93A8.toInt()).apply {
        letterSpacing = 0.08f
        setPadding(0, 0, 0, Ui.dp(c, 8f))
    }

    class Field(val group: LinearLayout, val edit: EditText)

    /** Campo escuro com ícone interno; password=true mostra o olho para exibir/ocultar a senha. */
    fun field(c: Context, label: String, iconRes: Int, hint: String, password: Boolean = false): Field {
        val g = LinearLayout(c)
        g.orientation = LinearLayout.VERTICAL
        g.addView(Ui.text(c, label, 14f, false, Color.WHITE).apply { setPadding(Ui.dp(c, 2f), 0, 0, Ui.dp(c, 6f)) })
        val box = LinearLayout(c)
        box.orientation = LinearLayout.HORIZONTAL
        box.gravity = Gravity.CENTER_VERTICAL
        box.setPadding(Ui.dp(c, 14f), 0, Ui.dp(c, 10f), 0)
        val normal = shape(c, 0x22FFFFFF, 12f, 0x1FFFFFFF)
        val focused = shape(c, 0x33FFFFFF, 12f, FOCUS, 2f)
        box.background = normal
        box.addView(icon(c, iconRes, 20f, 0xFF9AA3B8.toInt()))
        val e = Ui.edit(c, hint)
        e.background = null
        e.setPadding(Ui.dp(c, 10f), Ui.dp(c, 13f), Ui.dp(c, 6f), Ui.dp(c, 13f))
        e.setOnFocusChangeListener { _, f -> box.background = if (f) focused else normal }
        box.addView(e, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        if (password) {
            e.transformationMethod = PasswordTransformationMethod.getInstance()
            val eye = icon(c, R.drawable.pf_eye, 22f, 0xFF9AA3B8.toInt())
            eye.isFocusable = true
            eye.isClickable = true
            eye.setPadding(Ui.dp(c, 6f), Ui.dp(c, 6f), Ui.dp(c, 6f), Ui.dp(c, 6f))
            eye.layoutParams = LinearLayout.LayoutParams(Ui.dp(c, 38f), Ui.dp(c, 38f))
            var shown = false
            eye.setOnClickListener {
                shown = !shown
                e.transformationMethod = if (shown) null else PasswordTransformationMethod.getInstance()
                e.setSelection(e.text.length)
                eye.setColorFilter(if (shown) 0xFF22D3EE.toInt() else 0xFF9AA3B8.toInt())
            }
            eye.setOnFocusChangeListener { _, f -> box.background = if (f) focused else normal }
            box.addView(eye)
        }
        g.addView(box, LinearLayout.LayoutParams(Ui.MATCH, Ui.dp(c, 50f)))
        return Field(g, e)
    }

    /** Botão estilo pílula (tipo de lista). */
    fun pill(c: Context, iconRes: Int, label: String, onClick: () -> Unit): LinearLayout {
        val p = LinearLayout(c)
        p.orientation = LinearLayout.HORIZONTAL
        p.gravity = Gravity.CENTER_VERTICAL
        p.setPadding(Ui.dp(c, 16f), Ui.dp(c, 9f), Ui.dp(c, 18f), Ui.dp(c, 9f))
        p.isFocusable = true
        p.isClickable = true
        p.background = states(c, 22f, 0x14FFFFFF, 0x26FFFFFF, 0x33FFFFFF, 0x99FFFFFF.toInt())
        p.addView(icon(c, iconRes, 17f, Color.WHITE))
        p.addView(Ui.text(c, label, 14f, true, Color.WHITE).apply { setPadding(Ui.dp(c, 8f), 0, 0, 0) })
        p.setOnClickListener { onClick() }
        return p
    }

    /** Botão grande: gradiente azul/roxo (primário) ou escuro (secundário), com ícone. */
    fun bigBtn(c: Context, iconRes: Int, label: String, primary: Boolean, onClick: () -> Unit): LinearLayout {
        val b = LinearLayout(c)
        b.orientation = LinearLayout.HORIZONTAL
        b.gravity = Gravity.CENTER
        b.isFocusable = true
        b.isClickable = true
        val r = Ui.dp(c, 12f).toFloat()
        fun grad(stroke: Int, w: Int) = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
            if (primary) intArrayOf(0xFF1FC8E3.toInt(), 0xFF6F6AF0.toInt()) else intArrayOf(0x33FFFFFF, 0x33FFFFFF)).apply {
            cornerRadius = r
            if (stroke != 0) setStroke(w, stroke)
        }
        b.background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), grad(FOCUS, Ui.dp(c, 3f)))
            addState(intArrayOf(), grad(if (primary) 0x55FFFFFF else 0x33FFFFFF, Ui.dp(c, 1f)))
        }
        b.addView(icon(c, iconRes, 20f, Color.WHITE))
        b.addView(Ui.text(c, label, 17f, true, Color.WHITE).apply { setPadding(Ui.dp(c, 10f), 0, 0, 0) })
        b.setOnClickListener { onClick() }
        return b
    }

    /** Cartão largo do painel "Editar perfil": ícone, título, subtítulo e selo opcional. */
    fun optionCard(c: Context, iconRes: Int, title: String, sub: String, badge: String?, danger: Boolean, onClick: () -> Unit): LinearLayout {
        val row = LinearLayout(c)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(Ui.dp(c, 16f), Ui.dp(c, 10f), Ui.dp(c, 16f), Ui.dp(c, 10f))
        row.isFocusable = true
        row.isClickable = true
        row.background = if (danger) states(c, 14f, 0x30B71C1C, 0x55FF5252, foc = 0x55B71C1C, focStroke = 0xFFFF8A80.toInt())
        else states(c, 14f, 0x1FFFFFFF, 0x26FFFFFF)
        val tint = if (danger) 0xFFFF6B6B.toInt() else 0xFFC4CAD8.toInt()
        row.addView(icon(c, iconRes, 22f, tint), LinearLayout.LayoutParams(Ui.dp(c, 22f), Ui.dp(c, 22f)).apply { rightMargin = Ui.dp(c, 16f) })
        val tx = LinearLayout(c)
        tx.orientation = LinearLayout.VERTICAL
        tx.addView(Ui.text(c, title, 16f, true, if (danger) 0xFFFF6B6B.toInt() else Color.WHITE))
        tx.addView(Ui.text(c, sub, 12f, false, 0xFF98A0B3.toInt()))
        row.addView(tx, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        if (badge != null) {
            row.addView(Ui.text(c, badge, 11f, true, Color.WHITE).apply {
                setPadding(Ui.dp(c, 12f), Ui.dp(c, 5f), Ui.dp(c, 12f), Ui.dp(c, 5f))
                background = shape(c, 0x26FFFFFF, 14f, 0x55FFFFFF)
                typeface = Typeface.DEFAULT_BOLD
            })
        }
        row.setOnClickListener { onClick() }
        return row
    }
}
