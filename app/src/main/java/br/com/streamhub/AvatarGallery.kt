package br.com.streamhub

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.StateListDrawable
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.Window
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import coil.load

/**
 * ====================  GALERIA DE AVATARES  ====================
 *
 *  ONDE FICAM AS OPÇÕES DE AVATAR: a lista [Ui.AVATARS] (arquivo Ui.kt). Cada linha é um personagem
 *  (nome, cor, olhos, boca, detalhe) desenhado por Avatars.kt. Acrescentou uma linha lá → ela aparece aqui sozinha.
 *
 *  AJUSTES DA GRADE (aqui embaixo):  [COLUMNS] = quantos por linha  ·  [TILE_DP] = tamanho de cada avatar.
 *
 *  Escolha: o avatar escolhido fica com anel + selo ✓; o foco do controle remoto é a borda branca.
 *  Foto própria: campo com o link da imagem. Se o link falhar (ou ficar vazio), o avatar escolhido aparece na hora.
 *  O que for escolhido vai para o perfil (ListInfo.avatar / ListInfo.photo) e, com a conta ligada, para a nuvem.
 */
class AvatarGallery(
    private val ctx: Context,
    avatar: Int,
    photo: String,
    /** true = a galeria traz o seu próprio campo de link; false = outro campo da tela (ex.: "Link da foto") alimenta [setPhoto]. */
    ownPhotoField: Boolean,
    /** Abre o seletor de imagem do aparelho; o resultado ("file://...") chega no callback. null = sem o botão. */
    private val pickLocal: (((String) -> Unit) -> Unit)? = null,
    private val onPick: (Int) -> Unit = {}
) {
    companion object {
        const val COLUMNS = 6        // avatares por linha
        const val TILE_DP = 60f      // tamanho de cada avatar (dp)
        const val PREVIEW_DP = 92f   // tamanho da prévia grande
    }

    var avatar: Int = avatar.coerceIn(0, Ui.AVATARS.size - 1)
        private set
    var photo: String = photo
        private set

    val view = LinearLayout(ctx)
    val photoEdit: EditText?

    private val tiles = ArrayList<FrameLayout>()
    private val previewBg = TextView(ctx)
    private val previewImg = ImageView(ctx)
    private val previewName = Ui.text(ctx, "", 14f, true, Color.WHITE)

    init {
        view.orientation = LinearLayout.VERTICAL

        // prévia: avatar por baixo, foto (se houver e carregar) por cima
        val pv = LinearLayout(ctx)
        pv.orientation = LinearLayout.HORIZONTAL
        pv.gravity = Gravity.CENTER_VERTICAL
        val box = FrameLayout(ctx)
        box.addView(previewBg, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        previewImg.scaleType = ImageView.ScaleType.CENTER_CROP
        box.addView(previewImg, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        box.clipToOutline = true
        box.outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, Ui.dp(ctx, 14f).toFloat()) }
        }
        pv.addView(box, LinearLayout.LayoutParams(Ui.dp(ctx, PREVIEW_DP), Ui.dp(ctx, PREVIEW_DP)))
        val pt = LinearLayout(ctx)
        pt.orientation = LinearLayout.VERTICAL
        pt.setPadding(Ui.dp(ctx, 14f), 0, 0, 0)
        pt.addView(Ui.text(ctx, "Avatar escolhido", 12f, true, 0xFF8A93A8.toInt()))
        pt.addView(previewName)
        pv.addView(pt)
        view.addView(pv, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { bottomMargin = Ui.dp(ctx, 12f) })

        // grade
        var row: LinearLayout? = null
        for (i in Ui.AVATARS.indices) {
            if (i % COLUMNS == 0) {
                row = LinearLayout(ctx)
                row.orientation = LinearLayout.HORIZONTAL
                view.addView(row, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { bottomMargin = Ui.dp(ctx, 10f) })
            }
            val tile = FrameLayout(ctx)
            tile.isFocusable = true
            tile.isClickable = true
            val face = TextView(ctx)
            tile.addView(face, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH).apply { setMargins(Ui.dp(ctx, 3f), Ui.dp(ctx, 3f), Ui.dp(ctx, 3f), Ui.dp(ctx, 3f)) })
            val check = Ui.text(ctx, "✓", 12f, true, Color.WHITE)
            check.gravity = Gravity.CENTER
            check.background = ProfileUi.shape(ctx, 0xFF22C55E.toInt(), 9f)
            check.visibility = View.GONE
            tile.addView(check, FrameLayout.LayoutParams(Ui.dp(ctx, 20f), Ui.dp(ctx, 20f), Gravity.BOTTOM or Gravity.END))
            tile.foreground = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_focused), ProfileUi.shape(ctx, Color.TRANSPARENT, 14f, Color.WHITE, 3f))
            }
            tile.setOnClickListener { pick(i) }
            tiles.add(tile)
            row!!.addView(tile, LinearLayout.LayoutParams(Ui.dp(ctx, TILE_DP), Ui.dp(ctx, TILE_DP)).apply { rightMargin = Ui.dp(ctx, 8f) })
        }

        if (ownPhotoField) {
            val f = ProfileUi.field(ctx, "Foto própria (opcional) — link ou do aparelho", R.drawable.pf_image, "https://... (vazio = usar o avatar)")
            f.edit.setText(photo)
            f.edit.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) { setPhoto(s?.toString().orEmpty()) }
            })
            view.addView(f.group, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = Ui.dp(ctx, 4f) })
            pickLocal?.let { pl ->
                view.addView(ProfileUi.pill(ctx, R.drawable.pf_upload, "Escolher foto do aparelho") {
                    pl { f.edit.setText(it) }
                }, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { topMargin = Ui.dp(ctx, 8f) })
            }
            photoEdit = f.edit
        } else photoEdit = null

        refresh()
    }

    fun pick(i: Int) {
        avatar = i.coerceIn(0, Ui.AVATARS.size - 1)
        refresh()
        onPick(avatar)
    }

    /** Atualiza a foto mostrada na prévia (o link em si é guardado em [photo]). */
    fun setPhoto(url: String) {
        val u = url.trim()
        if (u == photo) return
        photo = u
        refreshPhoto()
    }

    private fun refresh() {
        for ((i, t) in tiles.withIndex()) {
            val sel = i == avatar
            (t.getChildAt(0) as TextView).background = AvatarDrawable(i, sel)
            t.getChildAt(0).alpha = if (sel) 1f else 0.62f
            t.getChildAt(1).visibility = if (sel) View.VISIBLE else View.GONE
        }
        previewBg.background = AvatarDrawable(avatar)
        previewName.text = Ui.AVATARS[avatar].name
        refreshPhoto()
    }

    private fun refreshPhoto() {
        previewImg.setImageDrawable(null)   // enquanto carrega (ou se falhar) aparece o avatar que está por baixo
        if (photo.startsWith("http", true) || photo.startsWith("file:", true)) previewImg.load(photo) { size(240, 240); crossfade(true) }
    }

    /** Foca o avatar escolhido (para o controle remoto já abrir em cima dele). */
    fun focusSelected() { tiles.getOrNull(avatar)?.requestFocus() }
}

/** Diálogo "Trocar ícone" do perfil. */
object AvatarDialog {
    /**
     * Diálogo "Trocar ícone" do perfil: galeria + foto própria + Salvar/Cancelar.
     * [onSaved] roda depois de gravar (a tela de trás deve recarregar).
     */
    fun showFor(act: Activity, track: (Dialog) -> Unit, info: ListInfo, pickLocal: ((String) -> Unit) -> Unit, onSaved: () -> Unit) {
        val d = Dialog(act)
        track(d)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val panel = LinearLayout(act)
        panel.orientation = LinearLayout.VERTICAL
        panel.setPadding(Ui.dp(act, 26f), Ui.dp(act, 20f), Ui.dp(act, 26f), Ui.dp(act, 18f))
        panel.background = ProfileUi.shape(act, 0xF2121826.toInt(), 24f, 0x33FFFFFF, 1f)
        panel.addView(Ui.text(act, "ESCOLHA O AVATAR", 20f, true, Color.WHITE).apply { letterSpacing = 0.03f })
        panel.addView(Ui.text(act, info.name, 13f, false, 0xFF98A0B3.toInt()), LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { bottomMargin = Ui.dp(act, 12f) })
        val g = AvatarGallery(act, info.avatar, info.photo, true, pickLocal)
        val sc = ScrollView(act)
        sc.isVerticalScrollBarEnabled = false
        sc.addView(g.view)
        panel.addView(sc, LinearLayout.LayoutParams(Ui.WRAP, 0, 1f))
        val btns = LinearLayout(act)
        btns.orientation = LinearLayout.HORIZONTAL
        btns.addView(ProfileUi.bigBtn(act, R.drawable.pf_link, "Salvar", true) {
            val l = Store.lists(act)
            l.firstOrNull { it.id == info.id }?.let { it.avatar = g.avatar; it.photo = g.photo }
            Store.saveLists(act, l)
            info.avatar = g.avatar
            info.photo = g.photo
            d.dismiss()
            onSaved()
        }, LinearLayout.LayoutParams(0, Ui.dp(act, 50f), 1.5f))
        btns.addView(ProfileUi.bigBtn(act, R.drawable.pf_cancel, "Cancelar", false) { d.dismiss() },
            LinearLayout.LayoutParams(0, Ui.dp(act, 50f), 1f).apply { leftMargin = Ui.dp(act, 12f) })
        panel.addView(btns, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = Ui.dp(act, 14f) })
        val wrap = FrameLayout(act)
        wrap.setPadding(Ui.dp(act, 16f), Ui.dp(act, 12f), Ui.dp(act, 16f), Ui.dp(act, 12f))
        val h = (act.resources.displayMetrics.heightPixels * 0.92f).toInt()
        wrap.addView(panel, FrameLayout.LayoutParams(Ui.dp(act, 560f), h.coerceAtMost(Ui.dp(act, 620f))))
        d.setContentView(wrap)
        d.window?.apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            setDimAmount(0.78f)
            setGravity(Gravity.CENTER)
        }
        d.show()
        g.view.post { g.focusSelected() }
    }
}
