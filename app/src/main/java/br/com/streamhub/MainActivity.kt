package br.com.streamhub

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.SystemClock
import android.text.InputType
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.LinearSmoothScroller
import androidx.recyclerview.widget.RecyclerView
import coil.load
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

/** Endereço do version.json no GitHub (didiotube-cell/StreamHubTV, branch main). */
private const val UPDATE_JSON_URL = "https://raw.githubusercontent.com/didiotube-cell/StreamHubTV/main/version.json"

class MainActivity : Activity(), PageHost {

    private lateinit var root: FrameLayout
    private var content: FrameLayout? = null
    private var nav: TopNav? = null
    private var pageRv: RecyclerView? = null
    private var pageAd: PageAdapter? = null
    private var tab = 0
    private var homeShown = false
    private var pendingName = ""
    private var pendingAvatar = 0
    private var pendingPhoto = ""
    private var tabRun: Runnable? = null
    private var heroPrevRun: Runnable? = null
    private var heroCards: List<Card> = emptyList()   // destaques que se alternam na Início (novidades da lista)
    private var heroIdx = 0
    private var heroRotRun: Runnable? = null
    private var lastAligned = -1
    private val REQ_FILE = 77
    private val REQ_PHOTO = 78
    private var photoCb: ((String) -> Unit)? = null
    private var blocked = false      // tela de ativação/bloqueio aberta
    private var heroTok = 0          // identifica o pedido de trailer do destaque (o mais novo vale)
    private var licOk = false        // ativação confirmada nesta sessão
    private var resumed = false      // tela em primeiro plano
    private val dialogs = ArrayList<android.app.Dialog>()   // diálogos abertos (fechados quando a licença cai)

    override val preview: PreviewHost by lazy { PreviewHost(this) }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        root = FrameLayout(this)
        root.setBackgroundColor(Ui.BG)
        setContentView(root)
        window.setBackgroundDrawable(null)   // o fundo já é pintado pela tela: evita desenhar a tela inteira duas vezes
        window.decorView.viewTreeObserver.addOnGlobalFocusChangeListener { old, nw -> onFocusMoved(old, nw) }
        Net.ui.postDelayed({ if (!isFinishing && !isDestroyed) preview.warm() }, 2500)
        start()
        AutoUpdater.verificar(this, UPDATE_JSON_URL)
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        AutoUpdater.retomar(this)
        AutoUpdater.reverificar(this, UPDATE_JSON_URL)
        if (blocked) return
        val pb = LicenseGuard.blocked
        if (pb != null && licOk) { showBlocked(pb); return }   // uma tela interna detectou o bloqueio
        preview.resume()
        Cloud.syncIfStale(this) { changed -> if (changed) afterCloudChange() }
        if (licOk) LicenseGuard.start(this) { showBlocked(it) }
        if (homeShown && Session.pendingTab >= 0) {
            val t = Session.pendingTab
            Session.pendingTab = -1
            if (t == 1) openChannels() else { tab = t; render(true) }
        } else if (Session.pendingTab == -2) {
            Session.pendingTab = -1
            showSettings()
        } else if (Session.dirty) {
            Session.dirty = false
            if (homeShown && (tab == 0 || tab == 4)) render()
        }
    }

    override fun onPause() {
        super.onPause()
        resumed = false
        LicenseGuard.stop(this)
        preview.stop()
        Cloud.flush(this)   // envia mudanças pendentes para a conta antes de sair do app
    }

    override fun onDestroy() {
        try { preview.release() } catch (e: Exception) { }
        super.onDestroy()
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    private var profilesShown = false

    private var loadAnim: android.animation.ValueAnimator? = null

    private fun setScreen(v: View) {
        loadAnim?.cancel()
        loadAnim = null
        profilesShown = false
        root.removeAllViews()
        root.addView(v, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
    }

    private fun dlg(): AlertDialog.Builder = object : AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert) {
        override fun create(): AlertDialog {
            val d = super.create()
            track(d)
            return d
        }
    }

    private fun track(d: android.app.Dialog) {
        dialogs.removeAll { !it.isShowing }
        dialogs.add(d)
    }

    private fun dismissDialogs() {
        for (d in dialogs.toList()) { try { d.dismiss() } catch (e: Exception) { } }
        dialogs.clear()
    }

    private fun newId() = UUID.randomUUID().toString().substring(0, 8)

    // ---------- início ----------
    private fun start() {
        verifyActivation()
    }

    /** Segue para o app normal (depois de a ativação ser confirmada). */
    private fun launchApp() {
        blocked = false
        if (Store.lists(this).isEmpty()) showWelcome() else showProfiles()
        Cloud.syncIfStale(this) { changed -> if (changed) afterCloudChange() }
    }

    // ---------- ativação por ID do aparelho (Gist) ----------
    private fun checkLicense(done: (License.Result) -> Unit) {
        Net.lic.execute {
            val r = try { License.check(this) } catch (e: Exception) { License.Result(License.Status.OFFLINE) }
            Net.ui.post { if (!isFinishing && !isDestroyed) done(r) }
        }
    }

    /** Confere o ID no Gist antes de liberar boas-vindas, perfis ou tela inicial. */
    private fun verifyActivation() {
        // conferência OK há pouco e licença salva ainda válida: abre os perfis já; o monitor (LicenseGuard) confere o Gist
        // logo em seguida e bloqueia na hora se o ID mudou
        if (License.recentOk(this)) {
            LicenseGuard.blocked = null
            licOk = true
            launchApp()
            if (resumed) LicenseGuard.start(this) { showBlocked(it) }
            return
        }
        showMsg("Verificando ativação…")
        checkLicense { r ->
            if (r.status == License.Status.OK) {
                LicenseGuard.blocked = null
                licOk = true
                launchApp()
                // a partir daqui o monitor confere o Gist a cada 60s enquanto o app estiver na tela
                if (resumed) LicenseGuard.start(this, false) { showBlocked(it) }
            } else showBlocked(r)
        }
    }

    private fun showBlocked(r: License.Result) {
        blocked = true
        licOk = false
        homeShown = false
        LicenseGuard.stop(this)
        LicenseGuard.blocked = r
        // para na hora qualquer prévia/vídeo, fecha menus abertos e tira o cursor das telas antigas
        preview.stop()
        heroTok++
        heroPrevRun?.let { Net.ui.removeCallbacks(it) }
        tabRun?.let { Net.ui.removeCallbacks(it) }
        dismissDialogs()
        Session.catalog = null
        Session.info = null
        val id = License.deviceId(this)
        val e = r.entry
        val title: String
        val msg: String
        when (r.status) {
            License.Status.EXPIRED -> {
                title = "Ativação vencida"
                msg = "A ativação deste aparelho venceu" + (if (e != null && e.validade.isNotEmpty()) " em " + License.formatDate(e.validade) else "") +
                    ". Envie o ID abaixo para renovar e depois toque em “Verificar novamente”."
            }
            License.Status.BLOCKED -> {
                title = "Aparelho bloqueado"
                msg = "Este ID está bloqueado ou inativo. Entre em contato para regularizar e depois toque em “Verificar novamente”."
            }
            License.Status.OFFLINE -> {
                title = "Não foi possível verificar a ativação"
                msg = "Sem conexão com a internet ou com o servidor de ativação. Confira a rede da TV e toque em “Verificar novamente”."
            }
            else -> {
                title = "Aparelho ainda não ativado"
                msg = "Este ID ainda não foi ativado. Envie o ID abaixo pelo WhatsApp para liberar o acesso e depois toque em “Verificar novamente”."
            }
        }

        val sc = ScrollView(this)
        sc.isFillViewport = true
        sc.isVerticalScrollBarEnabled = false
        sc.setBackgroundColor(0xFF0B0B0F.toInt())
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.gravity = Gravity.CENTER_HORIZONTAL
        col.setPadding(Ui.dp(this, 48f), Ui.dp(this, 28f), Ui.dp(this, 48f), Ui.dp(this, 28f))
        sc.addView(col, FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        val gap = { dp: Float -> LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { topMargin = Ui.dp(this@MainActivity, dp) } }

        val logo = ImageView(this)
        logo.setImageResource(R.drawable.logo_nav)
        logo.scaleType = ImageView.ScaleType.FIT_CENTER
        col.addView(logo, LinearLayout.LayoutParams(Ui.dp(this, 190f), Ui.dp(this, 111f)))
        val t = Ui.text(this, title, 26f, true, Color.WHITE)
        t.gravity = Gravity.CENTER
        col.addView(t, gap(14f))
        val m = Ui.text(this, msg, 16f, false, 0xFFC4C8D4.toInt())
        m.gravity = Gravity.CENTER
        m.maxWidth = Ui.dp(this, 620f)
        col.addView(m, gap(8f))

        val lbl = Ui.text(this, "ID DO APARELHO", 13f, true, Ui.DIM)
        lbl.letterSpacing = 0.12f
        col.addView(lbl, gap(22f))
        val idV = Ui.text(this, id, 44f, true, Color.WHITE)
        idV.typeface = android.graphics.Typeface.create(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.BOLD)
        idV.letterSpacing = 0.06f
        idV.gravity = Gravity.CENTER
        idV.setPadding(Ui.dp(this, 32f), Ui.dp(this, 14f), Ui.dp(this, 32f), Ui.dp(this, 14f))
        idV.background = Ui.rect(this, 0x22FFFFFF, 14f)
        col.addView(idV, gap(8f))

        if (e != null && e.cliente.isNotEmpty()) {
            val cl = Ui.text(this, "Cliente: " + e.cliente, 14f, false, Ui.DIM)
            cl.gravity = Gravity.CENTER
            col.addView(cl, gap(10f))
        }
        val ct = Ui.text(this, if (LIC_CONTATO.isNotEmpty()) "WhatsApp: $LIC_CONTATO" else "Envie o ID ao seu fornecedor pelo WhatsApp.", 18f, true, Color.WHITE)
        ct.gravity = Gravity.CENTER
        col.addView(ct, gap(12f))

        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER
        val retry = Ui.heroBtn(this, "Verificar novamente", true) { verifyActivation() }
        row.addView(retry)
        row.addView(Ui.heroBtn(this, "Copiar ID", false) {
            val cm = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            cm.setPrimaryClip(android.content.ClipData.newPlainText("ID do aparelho", id))
            toast("ID copiado: $id")
        }, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { leftMargin = Ui.dp(this@MainActivity, 16f) })
        row.addView(Ui.heroBtn(this, "Fechar o app", false) { finishAffinity() },
            LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { leftMargin = Ui.dp(this@MainActivity, 16f) })
        col.addView(row, gap(26f))

        // QR code do WhatsApp no cantinho (escaneie com o celular)
        val frameB = FrameLayout(this)
        frameB.addView(sc, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        val qrCard = LinearLayout(this)
        qrCard.orientation = LinearLayout.VERTICAL
        qrCard.gravity = Gravity.CENTER_HORIZONTAL
        qrCard.setPadding(Ui.dp(this, 8f), Ui.dp(this, 8f), Ui.dp(this, 8f), Ui.dp(this, 6f))
        qrCard.background = Ui.rect(this, Color.WHITE, 14f)
        val qr = ImageView(this)
        qr.setImageResource(R.drawable.qr_whatsapp)
        qr.scaleType = ImageView.ScaleType.FIT_CENTER
        qrCard.addView(qr, LinearLayout.LayoutParams(Ui.dp(this, 104f), Ui.dp(this, 104f)))
        val qt = Ui.text(this, "Chame no WhatsApp", 10f, true, Color.BLACK)
        qt.gravity = Gravity.CENTER
        qrCard.addView(qt)
        val qn = Ui.text(this, LIC_CONTATO, 10f, false, 0xFF333333.toInt())
        qn.gravity = Gravity.CENTER
        qrCard.addView(qn)
        frameB.addView(qrCard, FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.BOTTOM or Gravity.END).apply {
            setMargins(0, 0, Ui.dp(this@MainActivity, 20f), Ui.dp(this@MainActivity, 16f))
        })
        setScreen(frameB)
        retry.post { retry.requestFocus() }
    }

    private fun showMsg(s: String) {
        homeShown = false
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.gravity = Gravity.CENTER
        // logo Dnet TV pulsando (respira e brilha) enquanto a lista carrega
        val logo = ImageView(this)
        logo.setImageResource(R.drawable.logo_nav)
        logo.adjustViewBounds = true
        logo.scaleType = ImageView.ScaleType.FIT_CENTER
        col.addView(logo, LinearLayout.LayoutParams(Ui.dp(this, 300f), Ui.WRAP))
        // barrinha de brilho que vai e volta por baixo da logo
        val track = FrameLayout(this)
        track.background = Ui.rect(this, 0x22FFFFFF, 3f)
        val glow = View(this)
        glow.background = Ui.rect(this, 0xFFD9A441.toInt(), 3f)
        val trackW = Ui.dp(this, 180f)
        val glowW = Ui.dp(this, 56f)
        track.addView(glow, FrameLayout.LayoutParams(glowW, Ui.MATCH))
        col.addView(track, LinearLayout.LayoutParams(trackW, Ui.dp(this, 4f)).apply { topMargin = Ui.dp(this@MainActivity, 18f) })
        val t = Ui.text(this, s, 15f, false, Ui.DIM)
        t.gravity = Gravity.CENTER
        t.setPadding(0, Ui.dp(this, 14f), 0, 0)
        col.addView(t)
        setScreen(col)
        val an = android.animation.ValueAnimator.ofFloat(0f, 1f)
        an.duration = 1100
        an.repeatCount = android.animation.ValueAnimator.INFINITE
        an.repeatMode = android.animation.ValueAnimator.REVERSE
        an.interpolator = android.view.animation.AccelerateDecelerateInterpolator()
        an.addUpdateListener {
            val f = it.animatedValue as Float
            logo.scaleX = 0.94f + 0.08f * f
            logo.scaleY = 0.94f + 0.08f * f
            logo.alpha = 0.55f + 0.45f * f
            glow.translationX = (trackW - glowW) * f
        }
        loadAnim = an
        an.start()
    }

    private fun showError(info: ListInfo, msg: String) {
        homeShown = false
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.gravity = Gravity.CENTER
        col.setPadding(Ui.dp(this, 32f), 0, Ui.dp(this, 32f), 0)
        val t = Ui.text(this, "Não foi possível carregar o perfil \"${info.name}\".\n\n$msg", 16f, false, Color.WHITE)
        t.gravity = Gravity.CENTER
        col.addView(t)
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER
        row.setPadding(0, Ui.dp(this, 18f), 0, 0)
        row.addView(Ui.btn(this, "Tentar de novo") { openList(info, true) })
        row.addView(Ui.btn(this, "Trocar de perfil") { showProfiles() },
            LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { leftMargin = Ui.dp(this@MainActivity, 10f) })
        col.addView(row)
        setScreen(col)
    }

    /** Conta na nuvem (Cloud.kt / AccountUi.kt). */
    private fun showAccount() {
        AccountUi.show(this, { track(it) }) { afterCloudChange() }
    }

    /** A nuvem trouxe dados novos: recarrega a tela de perfis, se for a que está aberta. */
    private fun afterCloudChange() {
        if (isFinishing || isDestroyed) return
        if (profilesShown) showProfiles()
        else if (!homeShown && Store.lists(this).isNotEmpty() && Session.info == null) showProfiles()
    }

    /** Capas de filmes/séries em alta (TMDB) para o fundo da tela inicial; guarda a última lista para funcionar sem internet. */
    private fun loadWelcomePosters(done: (List<String>) -> Unit) {
        val sp = getSharedPreferences("welcome", MODE_PRIVATE)
        val saved = sp.getString("posters", "").orEmpty().split("|").filter { it.startsWith("/") }
        if (saved.isNotEmpty()) done(saved)
        if (TMDB_API_KEY.isEmpty()) return
        Net.bg.execute {
            val list = try {
                val o = org.json.JSONObject(Net.getQuick("https://api.themoviedb.org/3/trending/all/week?language=pt-BR&api_key=" + TMDB_API_KEY))
                val a = o.optJSONArray("results")
                val out = ArrayList<String>()
                if (a != null) for (i in 0 until a.length()) {
                    val pp = a.optJSONObject(i)?.optString("poster_path").orEmpty()
                    if (pp.startsWith("/")) out.add(pp)
                }
                out
            } catch (ex: Exception) { ArrayList<String>() }
            if (list.size >= 12 && list.take(24) != saved.take(24)) {
                sp.edit().putString("posters", list.take(40).joinToString("|")).apply()
                if (saved.isEmpty()) Net.ui.post { if (!isFinishing && !isDestroyed) done(list.take(40)) }
            }
        }
    }

    /** Botão em pílula da tela inicial: dourado (cheio) ou escuro com borda branca. Cresce e acende suave ao receber foco. */
    private fun welcomeBtn(label: String, gold: Boolean, onClick: () -> Unit): TextView {
        val t = TextView(this)
        t.text = label
        t.textSize = 20f
        t.typeface = android.graphics.Typeface.DEFAULT_BOLD
        t.gravity = Gravity.CENTER
        t.setPadding(Ui.dp(this, 34f), Ui.dp(this, 13f), Ui.dp(this, 34f), Ui.dp(this, 13f))
        t.isFocusable = true
        t.isClickable = true
        val strokeW = Ui.dp(this, 3f)
        val idleStroke = if (gold) 0x66FFFFFF else 0xB3FFFFFF.toInt()
        val bgd = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 1000f   // pílula perfeita: raio maior que a metade da altura = pontas sempre redondas
            if (gold) {
                orientation = GradientDrawable.Orientation.TOP_BOTTOM
                colors = intArrayOf(0xFFF6D98F.toInt(), 0xFFD9A441.toInt())
            } else setColor(0xFF0B0F1A.toInt())
            setStroke(strokeW, idleStroke)
        }
        t.background = bgd
        t.setTextColor(if (gold) 0xFF1A1206.toInt() else Color.WHITE)
        val ev = android.animation.ArgbEvaluator()
        var anim: android.animation.ValueAnimator? = null
        t.setOnFocusChangeListener { v, f ->
            anim?.cancel()
            val from = (v.tag as? Float) ?: if (f) 0f else 1f
            val to = if (f) 1f else 0f
            anim = android.animation.ValueAnimator.ofFloat(from, to).apply {
                duration = 220
                interpolator = android.view.animation.DecelerateInterpolator(1.6f)
                addUpdateListener { a ->
                    val k = a.animatedValue as Float
                    v.tag = k
                    val sc = 1f + 0.10f * k
                    v.scaleX = sc; v.scaleY = sc
                    v.translationZ = Ui.dp(this@MainActivity, 10f) * k
                    bgd.setStroke(strokeW, ev.evaluate(k, idleStroke, Color.WHITE) as Int)
                    if (!gold) bgd.setColor(ev.evaluate(k, 0xFF0B0F1A.toInt(), 0xFF1B2440.toInt()) as Int)
                }
                start()
            }
        }
        t.setOnClickListener { onClick() }
        return t
    }

    private fun showWelcome() {
        homeShown = false
        val frame = FrameLayout(this)
        frame.setBackgroundColor(Color.BLACK)
        frame.clipChildren = true

        // fundo: mosaico de capas inclinado (como na tela de entrada dos apps de streaming), bem escurecido
        val fallback = ImageView(this)
        fallback.scaleType = ImageView.ScaleType.CENTER_CROP
        fallback.setImageResource(R.drawable.banner)
        fallback.alpha = 0.35f
        frame.addView(fallback, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))

        val dm = resources.displayMetrics
        val mosaic = LinearLayout(this)
        mosaic.orientation = LinearLayout.VERTICAL
        val pw = Ui.dp(this, 128f)
        val ph = Ui.dp(this, 192f)
        val gap = Ui.dp(this, 8f)
        val cols = (dm.widthPixels * 1.18f / (pw + gap)).toInt() + 2
        val rows = (dm.heightPixels * 1.34f / (ph + gap)).toInt() + 2   // cobre a tela mesmo com a inclinação de 9° (antes 1,5x: ~40% mais capas à toa)
        val cells = ArrayList<ImageView>()
        for (r in 0 until rows) {
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            row.translationX = if (r % 2 == 0) 0f else -(pw / 2f)
            for (cc in 0 until cols) {
                val iv = ImageView(this)
                iv.scaleType = ImageView.ScaleType.CENTER_CROP
                iv.setBackgroundColor(0xFF1B1F2A.toInt())
                cells.add(iv)
                row.addView(iv, LinearLayout.LayoutParams(pw, ph).apply { setMargins(gap / 2, gap / 2, gap / 2, gap / 2) })
            }
            mosaic.addView(row)
        }
        val mw = cols * (pw + gap)
        val mh = rows * (ph + gap)
        val holder = FrameLayout(this)
        holder.addView(mosaic, FrameLayout.LayoutParams(mw, mh))
        holder.rotation = -9f
        holder.alpha = 0f
        holder.setLayerType(View.LAYER_TYPE_HARDWARE, null)   // o mosaico vira uma textura só: animar os botões não redesenha as capas a cada quadro
        frame.addView(holder, FrameLayout.LayoutParams(mw, mh, Gravity.CENTER))
        loadWelcomePosters { posters ->
            if (posters.isEmpty() || isFinishing || isDestroyed) return@loadWelcomePosters
            var ready = 0
            var shown = false
            val reveal = {
                if (!shown && !isFinishing && !isDestroyed) {
                    shown = true
                    holder.animate().alpha(1f).setDuration(450).withEndAction { fallback.visibility = View.GONE }.start()
                }
            }
            Net.ui.postDelayed({ reveal() }, 1500)   // não espera as últimas capas: mostra o que já chegou
            for ((i, iv) in cells.withIndex()) {
                val u = Img.tmdbBack(posters[(i * 7 + i / cols) % posters.size], "w342")   // w342: bem mais nítido que w185 neste tamanho
                iv.load(u) {
                    size(pw, ph)
                    listener(onSuccess = { _, _ -> ready++; if (ready >= 6) reveal() })
                }
            }
        }

        // escurece: o centro (logo e botões) fica bem legível
        val shade = View(this)
        shade.background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(0xCC000000.toInt(), 0xB3000000.toInt(), 0xCC000000.toInt()))
        frame.addView(shade, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))

        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.gravity = Gravity.CENTER_HORIZONTAL
        col.clipChildren = false
        col.clipToPadding = false
        val logo = ImageView(this)
        logo.setImageResource(R.drawable.logo_nav)
        logo.scaleType = ImageView.ScaleType.FIT_CENTER
        col.addView(logo, LinearLayout.LayoutParams(Ui.dp(this, 460f), Ui.dp(this, 270f)))
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER
        row.clipChildren = false
        row.clipToPadding = false
        row.setPadding(Ui.dp(this, 24f), Ui.dp(this, 16f), Ui.dp(this, 24f), Ui.dp(this, 16f))
        val create = welcomeBtn("Criar perfil", true) { showAddList(false, true) }
        row.addView(create, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { rightMargin = Ui.dp(this@MainActivity, 18f) })
        if (Cloud.configured) row.addView(welcomeBtn("Entrar com conta", false) { showAccount() })
        col.addView(row, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { topMargin = Ui.dp(this@MainActivity, 22f) })
        frame.addView(col, FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.CENTER))
        setScreen(frame)
        create.post { create.requestFocus() }
    }

    // catálogo do perfil em foco já montado em segundo plano: ao apertar OK o perfil abre sem esperar a leitura da lista
    @Volatile private var preId = ""
    @Volatile private var preCat: Catalog? = null
    private var preRun: Runnable? = null

    private fun prewarmProfile(info: ListInfo) {
        if (preId == info.id) return
        preRun?.let { Net.ui.removeCallbacks(it) }
        val r = Runnable {
            if (homeShown || isFinishing || isDestroyed || preId == info.id) return@Runnable
            if (Loader.cacheAgeMs(this, info) == Long.MAX_VALUE) return@Runnable   // sem cópia salva: nada para pré-montar
            preId = info.id
            preCat = null
            Net.bg.execute {
                val c = try { Loader.build(this, info, true) } catch (e: Exception) { null }
                if (preId == info.id) preCat = c
            }
        }
        preRun = r
        Net.ui.postDelayed(r, 350)   // só se o cursor parar no perfil (não a cada tecla)
    }

    // ---------- escolha de perfil (lista vertical, com prévia do que você estava vendo) ----------
    private fun showProfiles() {
        homeShown = false
        preview.stop()
        preId = ""
        preCat = null   // catálogo pré-montado vale só para esta visita (ex.: filtro dos pais pode ter mudado)
        val lists = Store.lists(this)
        if (lists.isEmpty()) { showWelcome(); return }
        val dm = resources.displayMetrics
        val frame = FrameLayout(this)
        frame.setBackgroundColor(Color.BLACK)
        val bgImg = ImageView(this)
        bgImg.scaleType = ImageView.ScaleType.CENTER_CROP
        bgImg.alpha = 0.75f
        frame.addView(bgImg, FrameLayout.LayoutParams((dm.widthPixels * 0.68f).toInt(), Ui.MATCH, Gravity.END))
        val fade = View(this)
        fade.background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(Color.BLACK, 0xCC000000.toInt(), 0x00000000))
        frame.addView(fade, FrameLayout.LayoutParams((dm.widthPixels * 0.75f).toInt(), Ui.MATCH, Gravity.START))
        val btm = View(this)
        btm.background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0x00000000, 0xDD000000.toInt()))
        frame.addView(btm, FrameLayout.LayoutParams(Ui.MATCH, (dm.heightPixels * 0.4f).toInt(), Gravity.BOTTOM))
        val bgTitle = Ui.text(this, "", 28f, true, Color.WHITE)
        val bgSub = Ui.text(this, "", 14f, false, 0xFFD0D0D0.toInt())
        val bgCol = LinearLayout(this)
        bgCol.orientation = LinearLayout.VERTICAL
        bgCol.gravity = Gravity.END
        bgCol.addView(bgTitle)
        bgCol.addView(bgSub)
        frame.addView(bgCol, FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.BOTTOM or Gravity.END).apply {
            setMargins(0, 0, Ui.dp(this@MainActivity, 36f), Ui.dp(this@MainActivity, 32f))
        })

        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(Ui.dp(this, 36f), Ui.dp(this, 22f), 0, 0)
        val logoTop = ImageView(this)
        logoTop.setImageResource(R.drawable.logo_nav)
        logoTop.scaleType = ImageView.ScaleType.FIT_START
        logoTop.adjustViewBounds = true
        col.addView(logoTop, LinearLayout.LayoutParams(Ui.WRAP, Ui.dp(this, 74f)))
        // canto superior direito: até quando o acesso ao app vale
        val lic = License.entry(this)
        if (lic != null) {
            val txt = License.accessText(lic.validade)
            if (txt.isNotEmpty()) {
                val soon = License.daysLeft(lic.validade) in 0..7
                val vtv = Ui.text(this, txt, 14f, true, if (soon) 0xFFFFD54F.toInt() else Color.WHITE)
                vtv.background = Ui.rect(this, 0xAA000000.toInt(), 18f)
                vtv.setPadding(Ui.dp(this, 16f), Ui.dp(this, 8f), Ui.dp(this, 16f), Ui.dp(this, 8f))
                val vbox = LinearLayout(this)
                vbox.orientation = LinearLayout.VERTICAL
                vbox.gravity = Gravity.END
                vbox.addView(vtv, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP))
                // faltando 3 dias ou menos: aviso logo embaixo da data
                val dl = License.daysLeft(lic.validade)
                if (dl in 0..3) {
                    val quando = if (dl == 0) "hoje" else if (dl == 1) "amanhã" else "em $dl dias"
                    val wtxt = "Seu acesso vence $quando. Renove para não ficar sem o app." +
                        (if (LIC_CONTATO.isNotEmpty()) "\nWhatsApp: $LIC_CONTATO" else "")
                    val wtv = Ui.text(this, wtxt, 12f, true, 0xFF1A1200.toInt())
                    wtv.gravity = Gravity.END
                    wtv.background = Ui.rect(this, 0xFFFFD54F.toInt(), 14f)
                    wtv.setPadding(Ui.dp(this, 14f), Ui.dp(this, 7f), Ui.dp(this, 14f), Ui.dp(this, 7f))
                    vbox.addView(wtv, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { topMargin = Ui.dp(this@MainActivity, 6f) })
                }
                frame.addView(vbox, FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.TOP or Gravity.END).apply {
                    setMargins(0, Ui.dp(this@MainActivity, 22f), Ui.dp(this@MainActivity, 36f), 0)
                })
            }
        }
        val sub = Ui.text(this, "Escolha um perfil", 13f, false, Color.WHITE)
        sub.setPadding(0, Ui.dp(this, 2f), 0, Ui.dp(this, 14f))
        col.addView(sub)
        val sc = ScrollView(this)
        sc.isVerticalScrollBarEnabled = false
        val list = LinearLayout(this)
        list.orientation = LinearLayout.VERTICAL
        list.setPadding(0, 0, 0, Ui.dp(this, 20f))
        sc.addView(list)
        col.addView(sc, LinearLayout.LayoutParams(Ui.WRAP, 0, 1f))
        if (Cloud.configured) {
            val acct = glassBtn(if (Cloud.loggedIn(this)) "Conta: " + Cloud.email(this) else "Entrar na conta") { showAccount() }
            acct.textSize = 14f
            acct.gravity = Gravity.CENTER_VERTICAL
            col.addView(acct, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { bottomMargin = Ui.dp(this@MainActivity, 18f) })
        }

        var focusRow: View? = null
        val act = Store.active(this)
        val all = ArrayList<ListInfo?>()
        all.addAll(lists)
        all.add(null)
        for (info in all) {
            val rowV = LinearLayout(this)
            rowV.orientation = LinearLayout.HORIZONTAL
            rowV.gravity = Gravity.CENTER_VERTICAL
            rowV.setPadding(0, Ui.dp(this, 5f), 0, Ui.dp(this, 5f))
            val pencil = ImageView(this)
            pencil.setImageResource(R.drawable.si_edit)
            val pp = Ui.dp(this, 8f)
            pencil.setPadding(pp, pp, pp, pp)
            pencil.setColorFilter(Color.WHITE)
            pencil.isFocusable = true
            pencil.isClickable = true
            pencil.visibility = View.INVISIBLE
            rowV.addView(pencil, LinearLayout.LayoutParams(Ui.dp(this, 36f), Ui.dp(this, 36f)))

            val av = FrameLayout(this)
            val avIdx = info?.avatar ?: 0
            val a = Ui.AVATARS[avIdx.coerceIn(0, Ui.AVATARS.size - 1)]
            val tv = TextView(this)
            tv.text = if (info == null) "+" else ""
            tv.gravity = Gravity.CENTER
            tv.textSize = 20f
            tv.typeface = android.graphics.Typeface.DEFAULT_BOLD
            tv.setTextColor(Color.WHITE)
            tv.background = if (info == null) Ui.rect(this, 0xFF2A2A30.toInt(), 8f) else AvatarDrawable(avIdx)
            av.addView(tv, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
            val photo = info?.photo ?: ""
            if (photo.isNotEmpty()) {
                val iv = ImageView(this)
                iv.scaleType = ImageView.ScaleType.CENTER_CROP
                iv.load(photo) { size(160, 160); crossfade(false) }
                av.addView(iv, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
            }
            if (info != null && info.pin.isNotEmpty()) {
                val lk = ImageView(this)
                lk.setImageResource(R.drawable.si_lock)
                lk.background = Ui.rect(this, 0xCC000000.toInt(), 9f)
                lk.setPadding(Ui.dp(this, 3f), Ui.dp(this, 3f), Ui.dp(this, 3f), Ui.dp(this, 3f))
                av.addView(lk, FrameLayout.LayoutParams(Ui.dp(this, 18f), Ui.dp(this, 18f), Gravity.BOTTOM or Gravity.END))
            }
            av.isFocusable = true
            av.isClickable = true
            val small = Ui.dp(this, 44f)
            val big = Ui.dp(this, 78f)
            rowV.addView(av, LinearLayout.LayoutParams(small, small).apply { leftMargin = Ui.dp(this@MainActivity, 6f) })
            val nm = Ui.text(this, info?.name ?: "Adicionar perfil", 24f, true, Color.WHITE)
            nm.visibility = View.GONE
            nm.setPadding(Ui.dp(this, 16f), 0, 0, 0)
            rowV.addView(nm)

            fun grow(on: Boolean) {
                val lp = av.layoutParams
                lp.width = if (on) big else small
                lp.height = if (on) big else small
                av.layoutParams = lp
                nm.visibility = if (on) View.VISIBLE else View.GONE
                av.foreground = Ui.rect(this, Color.TRANSPARENT, 8f, if (on) Color.WHITE else 0)
                if (!on) tv.alpha = 0.6f else tv.alpha = 1f
            }
            tv.alpha = 0.6f
            av.setOnFocusChangeListener { _, f ->
                grow(f)
                if (f) {
                    if (info != null) { pencil.visibility = View.VISIBLE; prewarmProfile(info) }
                    // prévia: o último título que esse perfil estava assistindo
                    val h = if (info == null) null else Store.history(this).firstOrNull { it.key.startsWith(info.id + "|") }
                    if (h != null && h.poster.isNotEmpty()) {
                        val tk = h.title.substringBefore(" – ")
                        fun showBg(b: TmdbBasic?) {
                            val u = when {
                                b != null && b.backdrop.isNotEmpty() -> Img.tmdbBack(b.backdrop, "w1280")
                                b != null && b.poster.isNotEmpty() -> Img.tmdbBack(b.poster, "w780")
                                else -> Img.hd(h.poster, false)
                            }
                            bgImg.load(u) { crossfade(true); allowRgb565(false) }
                        }
                        val tbp = Tmdb.peekBasic(this, tk, h.kind)
                        if (tbp != null) showBg(tbp)
                        else {
                            bgImg.setImageDrawable(null)
                            Tmdb.basic(this, tk, h.kind, 1) { r -> if (av.isFocused) showBg(r) }
                        }
                        bgTitle.text = h.title.substringBefore(" – ")
                        bgSub.text = "Continuar assistindo"
                    } else {
                        bgImg.setImageDrawable(null)
                        bgTitle.text = ""
                        bgSub.text = ""
                    }
                } else {
                    rowV.post { if (!av.isFocused && !pencil.isFocused) pencil.visibility = View.INVISIBLE }
                }
            }
            pencil.setOnFocusChangeListener { _, f ->
                pencil.setColorFilter(if (f) Ui.ACC else Color.WHITE)
                if (!f) rowV.post { if (!av.isFocused && !pencil.isFocused) pencil.visibility = View.INVISIBLE }
            }
            pencil.setOnClickListener { if (info != null) gatePin(info) { manageProfile(info) } }
            av.setOnClickListener { if (info == null) showAddList(true, false) else gatePin(info) { openList(info) } }
            list.addView(rowV)
            if (focusRow == null || (info != null && info.id == act)) focusRow = av
        }
        frame.addView(col, FrameLayout.LayoutParams(Ui.dp(this, 360f), Ui.MATCH, Gravity.START))
        setScreen(frame)
        profilesShown = true
        val fr = focusRow
        fr?.post { fr.requestFocus() }
    }

    private fun manageProfile(info: ListInfo) {
        val d = android.app.Dialog(this)
        track(d)
        d.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        val dm = resources.displayMetrics
        val panel = LinearLayout(this)
        panel.orientation = LinearLayout.VERTICAL
        panel.setPadding(Ui.dp(this, 24f), Ui.dp(this, 20f), Ui.dp(this, 24f), Ui.dp(this, 18f))
        panel.background = ProfileUi.shape(this, 0xF2121826.toInt(), 24f, 0x33FFFFFF, 1f)

        // cabeçalho: ícone, título, nome do perfil e tag "Perfil Ativo"
        val head = LinearLayout(this)
        head.orientation = LinearLayout.HORIZONTAL
        head.gravity = Gravity.CENTER_VERTICAL
        head.addView(ProfileUi.icon(this, R.drawable.pf_person, 30f, 0xFFC4CAD8.toInt()),
            LinearLayout.LayoutParams(Ui.dp(this, 30f), Ui.dp(this, 30f)).apply { rightMargin = Ui.dp(this@MainActivity, 14f) })
        val ht = LinearLayout(this)
        ht.orientation = LinearLayout.VERTICAL
        ht.addView(Ui.text(this, "EDITAR PERFIL", 21f, true, Color.WHITE).apply { letterSpacing = 0.03f })
        val sub = LinearLayout(this)
        sub.orientation = LinearLayout.HORIZONTAL
        sub.gravity = Gravity.CENTER_VERTICAL
        sub.addView(Ui.text(this, info.name, 14f, false, 0xFF98A0B3.toInt()))
        if (Store.active(this) == info.id) {
            sub.addView(Ui.text(this, "Perfil Ativo", 11f, true, 0xFF4ADE80.toInt()).apply {
                setPadding(Ui.dp(this@MainActivity, 10f), Ui.dp(this@MainActivity, 3f), Ui.dp(this@MainActivity, 10f), Ui.dp(this@MainActivity, 3f))
                background = ProfileUi.shape(this@MainActivity, 0x2622C55E, 10f, 0x5522C55E)
            }, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { leftMargin = Ui.dp(this@MainActivity, 10f) })
        }
        ht.addView(sub)
        head.addView(ht)
        panel.addView(head)
        val div = View(this)
        div.setBackgroundColor(0x22FFFFFF)
        panel.addView(div, LinearLayout.LayoutParams(Ui.MATCH, Ui.dp(this, 1f)).apply {
            topMargin = Ui.dp(this@MainActivity, 14f); bottomMargin = Ui.dp(this@MainActivity, 12f)
        })

        // opções em cartões largos
        val sleepBadge = if (Store.sleepOn(this, info.id)) "ATIVADO • " + Store.sleepMin(this, info.id) + " MIN" else "DESATIVADO"
        val list = LinearLayout(this)
        list.orientation = LinearLayout.VERTICAL
        val cards = ArrayList<View>()
        fun add(icon: Int, title: String, sub2: String, badge: String?, danger: Boolean, act: () -> Unit) {
            val c = ProfileUi.optionCard(this, icon, title, sub2, badge, danger) { d.dismiss(); act() }
            cards.add(c)
            list.addView(c, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { bottomMargin = Ui.dp(this@MainActivity, 8f) })
        }
        add(R.drawable.pf_edit, "Renomear", "Alterar nome do perfil", null, false) { renameProfile(info) }
        add(R.drawable.pf_db, "Editar lista (servidor, usuário, senha)", "Configurar URL, login e credenciais", null, false) { editSource(info) }
        add(R.drawable.pf_moon, "Modo Sono (Desligamento Programado)", "Programar temporizador para desligar", sleepBadge, false) { sleepDialog(info) }
        add(R.drawable.pf_image, "Trocar Ícone", "Escolher um ícone da galeria", null, false) { avatarProfile(info) }
        add(R.drawable.pf_camera, "Trocar Foto", "Link da imagem ou foto do aparelho", null, false) { photoProfile(info) }
        add(R.drawable.pf_key, "Senha do perfil", "Travar este perfil com um PIN de 4 números", if (info.pin.isNotEmpty()) "ATIVADA" else "DESATIVADA", false) { pinOptions(info) }
        add(R.drawable.si_refresh, "Verificar atualizações", "Buscar uma versão nova do app agora", null, false) { AutoUpdater.verificarManual(this, UPDATE_JSON_URL) }
        add(R.drawable.pf_delete, "Remover Perfil", "Excluir permanentemente este perfil", null, true) { removeProfile(info) }
        val scroll = ScrollView(this)
        scroll.isVerticalScrollBarEnabled = false
        scroll.clipToPadding = false
        scroll.addView(list)
        panel.addView(scroll, LinearLayout.LayoutParams(Ui.MATCH, 0, 1f))

        // rodapé: Voltar
        panel.addView(ProfileUi.pill(this, R.drawable.pf_back, "Voltar") { d.dismiss() },
            LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { topMargin = Ui.dp(this@MainActivity, 6f) })

        d.setContentView(panel)
        d.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        d.window?.setDimAmount(0.7f)
        val w = (dm.widthPixels * 0.62f).toInt().coerceAtLeast(Ui.dp(this, 460f)).coerceAtMost(dm.widthPixels)
        val h = minOf(Ui.dp(this, 580f), (dm.heightPixels * 0.94f).toInt())
        d.window?.setLayout(w, h)
        d.show()
        cards.firstOrNull()?.post { cards[0].requestFocus() }
    }

    // ---------- senha (PIN) do perfil, como na Netflix ----------
    private fun gatePin(info: ListInfo, act: () -> Unit) {
        if (info.pin.isEmpty()) { act(); return }
        pinPad("Perfil bloqueado", "Digite a senha de “" + info.name + "”",
            { p -> if (p == info.pin) null else "Senha incorreta. Tente de novo." }) { act() }
    }

    private fun savePin(info: ListInfo, p: String) {
        val l = Store.lists(this)
        l.firstOrNull { it.id == info.id }?.pin = p
        Store.saveLists(this, l)
        info.pin = p
        if (!homeShown) showProfiles()
    }

    private fun pinOptions(info: ListInfo) {
        fun create() {
            pinPad("Criar senha", "Escolha 4 números para o perfil “" + info.name + "”", { null }) { p1 ->
                pinPad("Confirmar senha", "Digite a senha de novo",
                    { p2 -> if (p2 == p1) null else "As senhas não conferem. Tente de novo." }) {
                    savePin(info, p1)
                    toast("Senha ativada. O perfil “" + info.name + "” agora pede a senha para entrar.")
                }
            }
        }
        if (info.pin.isEmpty()) { create(); return }
        pinPad("Senha atual", "Digite a senha de “" + info.name + "”",
            { p -> if (p == info.pin) null else "Senha incorreta. Tente de novo." }) {
            dlg().setTitle("Senha do perfil")
                .setItems(arrayOf("Alterar senha", "Remover senha")) { _, w ->
                    if (w == 0) create() else { savePin(info, ""); toast("Senha removida.") }
                }.setNegativeButton("Voltar", null).show()
        }
    }

    /** Teclado numérico de PIN navegável pelo D-pad (também aceita as teclas numéricas do controle). */
    private fun pinPad(title: String, subtitle: String, validate: (String) -> String?, onDone: (String) -> Unit) {
        val d = android.app.Dialog(this)
        track(d)
        d.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        var pin = ""
        var accepted = false
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.gravity = Gravity.CENTER_HORIZONTAL
        box.setPadding(Ui.dp(this, 28f), Ui.dp(this, 22f), Ui.dp(this, 28f), Ui.dp(this, 20f))
        box.background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xF2202733.toInt(), 0xF20C0F14.toInt())).apply {
            cornerRadius = Ui.dp(this@MainActivity, 26f).toFloat()
            setStroke(Ui.dp(this@MainActivity, 1f).coerceAtLeast(1), 0x44FFFFFF)
        }
        val tt = Ui.text(this, title, 22f, true, Color.WHITE)
        tt.gravity = Gravity.CENTER
        box.addView(tt)
        val msg = Ui.text(this, subtitle, 14f, false, 0xFFC9CDD6.toInt())
        msg.gravity = Gravity.CENTER
        msg.setPadding(0, Ui.dp(this, 6f), 0, Ui.dp(this, 14f))
        box.addView(msg)
        val dotsRow = LinearLayout(this)
        dotsRow.orientation = LinearLayout.HORIZONTAL
        dotsRow.gravity = Gravity.CENTER
        val dots = ArrayList<TextView>()
        for (i in 0 until 4) {
            val dt = Ui.text(this, "", 26f, true, Color.WHITE)
            dt.gravity = Gravity.CENTER
            dt.background = ProfileUi.shape(this, 0x22FFFFFF, 12f, 0x44FFFFFF, 1.5f)
            dots.add(dt)
            dotsRow.addView(dt, LinearLayout.LayoutParams(Ui.dp(this, 48f), Ui.dp(this, 54f)).apply {
                leftMargin = Ui.dp(this@MainActivity, 6f); rightMargin = Ui.dp(this@MainActivity, 6f)
            })
        }
        box.addView(dotsRow)
        fun paint() { for (i in 0 until 4) dots[i].text = if (i < pin.length) "●" else "" }
        fun add(dg: String) {
            if (pin.length >= 4) return
            pin += dg
            paint()
            if (pin.length == 4) {
                val err = validate(pin)
                if (err == null) {
                    accepted = true
                    val v = pin
                    d.dismiss()
                    onDone(v)
                } else {
                    msg.text = err
                    msg.setTextColor(0xFFFF6B6B.toInt())
                    pin = ""
                    paint()
                    dotsRow.animate().translationX(18f).setDuration(60).withEndAction {
                        dotsRow.animate().translationX(-18f).setDuration(80).withEndAction {
                            dotsRow.animate().translationX(0f).setDuration(60).start()
                        }.start()
                    }.start()
                }
            }
        }
        fun back() { if (pin.isNotEmpty()) { pin = pin.dropLast(1); paint() } }
        fun key(label: String, act: () -> Unit): TextView {
            val k = glassBtn(label) { act() }
            k.textSize = 20f
            k.setPadding(0, Ui.dp(this, 11f), 0, Ui.dp(this, 11f))
            return k
        }
        val keypad = LinearLayout(this)
        keypad.orientation = LinearLayout.VERTICAL
        var five: TextView? = null
        val kw = Ui.dp(this, 78f)
        fun rowOf(vararg ks: TextView): LinearLayout {
            val r = LinearLayout(this)
            r.orientation = LinearLayout.HORIZONTAL
            for (k in ks) r.addView(k, LinearLayout.LayoutParams(kw, Ui.WRAP).apply {
                leftMargin = Ui.dp(this@MainActivity, 5f); rightMargin = Ui.dp(this@MainActivity, 5f)
            })
            return r
        }
        for (rw0 in 0 until 3) {
            val ks = ArrayList<TextView>()
            for (cl in 1..3) {
                val n = (rw0 * 3 + cl).toString()
                val k = key(n) { add(n) }
                if (n == "5") five = k
                ks.add(k)
            }
            keypad.addView(rowOf(ks[0], ks[1], ks[2]), LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { topMargin = Ui.dp(this@MainActivity, 8f) })
        }
        keypad.addView(rowOf(key("⌫") { back() }, key("0") { add("0") }, key("✕") { d.dismiss() }),
            LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { topMargin = Ui.dp(this@MainActivity, 8f) })
        box.addView(keypad, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { topMargin = Ui.dp(this@MainActivity, 6f) })
        val hint = Ui.text(this, "Use as setas e OK, ou digite com o controle", 11f, false, 0xFF8A93A8.toInt())
        hint.gravity = Gravity.CENTER
        hint.setPadding(0, Ui.dp(this, 12f), 0, 0)
        box.addView(hint)
        val wrap = FrameLayout(this)
        wrap.setPadding(Ui.dp(this, 20f), Ui.dp(this, 16f), Ui.dp(this, 20f), Ui.dp(this, 16f))
        wrap.addView(box, FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP))
        d.setContentView(wrap)
        d.setCancelable(true)
        d.setOnKeyListener { _, code, ev ->
            if (ev.action != android.view.KeyEvent.ACTION_DOWN) false
            else if (code in android.view.KeyEvent.KEYCODE_0..android.view.KeyEvent.KEYCODE_9) { add((code - android.view.KeyEvent.KEYCODE_0).toString()); true }
            else if (code in android.view.KeyEvent.KEYCODE_NUMPAD_0..android.view.KeyEvent.KEYCODE_NUMPAD_9) { add((code - android.view.KeyEvent.KEYCODE_NUMPAD_0).toString()); true }
            else if (code == android.view.KeyEvent.KEYCODE_DEL) { back(); true }
            else false
        }
        d.window?.apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            setDimAmount(0.78f)
            setGravity(Gravity.CENTER)
        }
        d.show()
        five?.requestFocus()
    }

    private fun sleepLabel(info: ListInfo?): String {
        if (info == null) return "Modo Sono (Desligamento Programado)"
        return "Modo Sono (Desligamento Programado): " +
            (if (Store.sleepOn(this, info.id)) "ATIVADO, a cada " + Store.sleepMin(this, info.id) + " min" else "DESATIVADO")
    }

    /** Modo Sono do perfil: liga/desliga e escolhe de quantos em quantos minutos o vídeo pausa e pergunta se você ainda está assistindo. */
    private fun sleepDialog(info: ListInfo) {
        val on = Store.sleepOn(this, info.id)
        val cur = Store.sleepMin(this, info.id)
        val mins = intArrayOf(15, 30, 45, 60, 90, 120)
        val items = ArrayList<String>()
        items.add(if (on) "Desativar o Modo Sono" else "Ativar o Modo Sono")
        for (m in mins) items.add((if (m == cur) "✓  " else "     ") + "Pausar a cada " + m + " minutos")
        items.add("Apagar a TV de verdade (Acessibilidade): " + (if (SleepAccessibilityService.isActive()) "ATIVO" else "TOCAR PARA ATIVAR"))
        dlg().setTitle("Modo Sono • " + info.name + "\n" + (if (on) "ATIVADO (a cada $cur min)" else "DESATIVADO"))
            .setItems(items.toTypedArray()) { _, w ->
                if (w == mins.size + 1) {
                    DeviceBridge(this).abrirConfiguracoesAcessibilidade()
                    toast("Na lista de serviços, ligue \"Dnet TV - Modo Sono\". Sem isso, o Modo Sono só volta para a tela inicial.")
                } else if (w == 0) {
                    Store.setSleep(this, info.id, !on, cur)
                    toast(if (!on) "Modo Sono ATIVADO: o vídeo pausa a cada $cur minutos e pergunta se você ainda está assistindo."
                    else "Modo Sono DESATIVADO.")
                } else {
                    val m = mins[w - 1]
                    Store.setSleep(this, info.id, on, m)
                    toast("Tempo salvo: $m minutos" + (if (on) "." else " (o Modo Sono está DESATIVADO)."))
                }
            }.setNegativeButton("Voltar", null).show()
    }

    /** Edita os dados da lista do perfil (Xtream: servidor/usuário/senha; M3U e P2P: link). */
    private fun editSource(info: ListInfo) {
        if (info.type == "m3u" && info.url.startsWith("file:")) {
            toast("Este perfil usa um arquivo do aparelho. Para trocar, crie um perfil novo com outro arquivo.")
            return
        }
        val xt = info.type == "xtream"
        val pad = Ui.dp(this, 20f)
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(pad, Ui.dp(this, 8f), pad, 0)
        val fServer = Ui.edit(this, "Servidor (ex.: http://servidor.com:8080)")
        val fUser = Ui.edit(this, "Usuário")
        val fPass = Ui.edit(this, "Senha")
        val fUrl = Ui.edit(this, "Link da lista (http://...)")
        fServer.setText(info.server)
        fUser.setText(info.user)
        fPass.setText(info.pass)
        fUrl.setText(info.url)
        // campos vazios vêm preenchidos com os dados da ativação (o que já está salvo não é trocado)
        License.entry(this)?.let { lic ->
            if (fServer.text.isNullOrEmpty()) fServer.setText(lic.servidor)
            if (fUser.text.isNullOrEmpty()) fUser.setText(lic.usuario)
            if (fPass.text.isNullOrEmpty()) fPass.setText(lic.senha)
            if (fUrl.text.isNullOrEmpty()) fUrl.setText(lic.url)
        }
        fun lp() = LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { bottomMargin = Ui.dp(this@MainActivity, 8f) }
        if (xt) {
            col.addView(fServer, lp())
            col.addView(fUser, lp())
            col.addView(fPass, lp())
        } else {
            col.addView(fUrl, lp())
        }
        val sc = ScrollView(this)
        sc.addView(col)
        dlg().setTitle("Editar lista de " + info.name).setView(sc).setPositiveButton("Salvar") { _, _ ->
            val s = fServer.text.toString().trim()
            val u = fUser.text.toString().trim()
            val p = fPass.text.toString().trim()
            val l = fUrl.text.toString().trim()
            if (xt && (s.isEmpty() || u.isEmpty() || p.isEmpty())) {
                toast("Preencha servidor, usuário e senha")
            } else if (!xt && !l.startsWith("http", true)) {
                toast("Cole o link completo da lista (http://...)")
            } else {
                val all = Store.lists(this)
                val saved = all.firstOrNull { it.id == info.id }
                if (saved != null) {
                    if (xt) { saved.server = s; saved.user = u; saved.pass = p } else saved.url = l
                    Store.saveLists(this, all)
                }
                if (xt) { info.server = s; info.user = u; info.pass = p } else info.url = l
                // apaga a lista antiga salva, para carregar a nova da internet na próxima vez
                filesDir.listFiles()?.forEach { f ->
                    if (f.name.startsWith("cache_" + info.id + "_")) f.delete()
                }
                if (Session.info?.id == info.id) { Session.info = null; Session.catalog = null }
                toast("Lista salva. Abra o perfil para carregar com os novos dados.")
                if (!homeShown) showProfiles()
            }
        }.setNegativeButton("Cancelar", null).show()
    }

    private fun renameProfile(info: ListInfo) {
        val e = EditText(this)
        e.setText(info.name)
        e.setTextColor(Color.WHITE)
        dlg().setTitle("Renomear perfil").setView(e).setPositiveButton("Salvar") { _, _ ->
            val nm = e.text.toString().trim()
            if (nm.isNotEmpty()) {
                val l = Store.lists(this)
                l.firstOrNull { it.id == info.id }?.name = nm
                Store.saveLists(this, l)
                info.name = nm
                if (!homeShown) showProfiles()
            }
        }.setNegativeButton("Cancelar", null).show()
    }

    private fun photoProfile(info: ListInfo) {
        val e = EditText(this)
        e.setText(info.photo)
        e.hint = "Link da imagem (http://...) ou use \"Do aparelho\". Vazio = usar o ícone"
        e.setTextColor(Color.WHITE)
        fun save(u: String) {
            val l = Store.lists(this)
            l.firstOrNull { it.id == info.id }?.photo = u
            Store.saveLists(this, l)
            info.photo = u
            if (!homeShown) showProfiles()
        }
        dlg().setTitle("Foto do perfil").setView(e).setPositiveButton("Salvar") { _, _ ->
            save(e.text.toString().trim())
        }.setNeutralButton("Do aparelho") { _, _ -> pickLocalPhoto { save(it) } }
            .setNegativeButton("Cancelar", null).show()
    }

    /** Galeria de avatares (AvatarGallery.kt): grade com escolha visível + foto própria opcional. */
    private fun avatarProfile(info: ListInfo) {
        AvatarDialog.showFor(this, { track(it) }, info, { pickLocalPhoto(it) }) { if (!homeShown) showProfiles() }
    }

    private fun removeProfile(info: ListInfo) {
        dlg().setTitle("Remover perfil").setMessage("Remover \"${info.name}\" do app?")
            .setPositiveButton("Remover") { _, _ ->
                val l = Store.lists(this)
                l.removeAll { it.id == info.id }
                Store.saveLists(this, l)
                if (Session.info?.id == info.id) { Session.info = null; Session.catalog = null }
                showProfiles()
            }.setNegativeButton("Cancelar", null).show()
    }

    // ---------- criar perfil ----------
    private fun showAddList(canCancel: Boolean, first: Boolean) {
        homeShown = false
        // tela = rolagem (conteúdo) + barra de botões FIXA embaixo, para o Conectar/Cancelar nunca sumir
        val outer = LinearLayout(this)
        outer.orientation = LinearLayout.VERTICAL
        outer.background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
            intArrayOf(0xFF0A1020.toInt(), 0xFF101A2E.toInt(), 0xFF191433.toInt()))
        val sc = ScrollView(this)
        sc.isVerticalScrollBarEnabled = false
        outer.addView(sc, LinearLayout.LayoutParams(Ui.MATCH, 0, 1f))
        val page = LinearLayout(this)
        page.orientation = LinearLayout.VERTICAL
        page.setPadding(Ui.dp(this, 56f), Ui.dp(this, 32f), Ui.dp(this, 56f), Ui.dp(this, 32f))
        sc.addView(page)

        // cabeçalho
        val head = LinearLayout(this)
        head.orientation = LinearLayout.HORIZONTAL
        head.gravity = Gravity.CENTER_VERTICAL
        val hi = LinearLayout(this)
        hi.gravity = Gravity.CENTER
        hi.background = ProfileUi.shape(this, 0x22FFFFFF, 14f, 0x26FFFFFF)
        hi.addView(ProfileUi.icon(this, R.drawable.pf_person_add, 26f, Color.WHITE))
        head.addView(hi, LinearLayout.LayoutParams(Ui.dp(this, 52f), Ui.dp(this, 52f)).apply { rightMargin = Ui.dp(this@MainActivity, 16f) })
        val ht = LinearLayout(this)
        ht.orientation = LinearLayout.VERTICAL
        ht.addView(Ui.text(this, "Novo Perfil", 28f, true, Color.WHITE))
        ht.addView(Ui.text(this, "Adicione uma nova lista ou servidor de canais", 15f, false, 0xFF98A0B3.toInt()))
        head.addView(ht)
        page.addView(head)

        val body = LinearLayout(this)
        body.orientation = LinearLayout.HORIZONTAL
        page.addView(body, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = Ui.dp(this@MainActivity, 20f) })
        val left = LinearLayout(this)
        left.orientation = LinearLayout.VERTICAL
        val right = LinearLayout(this)
        right.orientation = LinearLayout.VERTICAL
        body.addView(left, LinearLayout.LayoutParams(0, Ui.WRAP, 0.46f).apply { rightMargin = Ui.dp(this@MainActivity, 40f) })
        body.addView(right, LinearLayout.LayoutParams(0, Ui.WRAP, 0.54f))

        // coluna esquerda: informações do perfil
        left.addView(ProfileUi.section(this, "INFORMAÇÕES DO PERFIL"))
        val nameF = ProfileUi.field(this, "Nome do perfil", R.drawable.pf_tag, "Ex: Meu Perfil, Sala, Xtream")
        val serverF = ProfileUi.field(this, "Servidor / URL", R.drawable.pf_link, "Ex: http://servidor.com:8080")
        val userF = ProfileUi.field(this, "Usuário", R.drawable.pf_person, "Digite o usuário")
        val passF = ProfileUi.field(this, "Senha", R.drawable.pf_key, "Digite a senha", true)
        val urlF = ProfileUi.field(this, "Link da lista", R.drawable.pf_link, "http://...")
        val photoF = ProfileUi.field(this, "Foto do perfil (opcional) — link ou do aparelho", R.drawable.pf_image, "URL da imagem (ou escolha abaixo)")
        val fName = nameF.edit
        val fServer = serverF.edit
        val fUser = userF.edit
        val fPass = passF.edit
        val fUrl = urlF.edit
        val fPhoto = photoF.edit
        fun lp() = LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { bottomMargin = Ui.dp(this@MainActivity, 12f) }
        for (f in listOf(nameF, serverF, userF, passF, urlF, photoF)) left.addView(f.group, lp())
        left.addView(ProfileUi.pill(this, R.drawable.pf_upload, "Escolher foto do aparelho") {
            pickLocalPhoto { fPhoto.setText(it) }
        }, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { bottomMargin = Ui.dp(this@MainActivity, 12f) })

        // dados vindos da ativação (Gist): só preenchem os campos; tudo continua livre para trocar
        val lic = License.entry(this)
        val licNote = if (lic != null && lic.hasSource()) "Campos preenchidos pela sua ativação. Você pode trocar por qualquer outro servidor ou link." else ""
        if (lic != null) {
            if (first && lic.cliente.isNotEmpty()) fName.setText(lic.cliente)
            fServer.setText(lic.servidor)
            fUser.setText(lic.usuario)
            fPass.setText(lic.senha)
            fUrl.setText(lic.url)
        }

        // coluna direita: tipo de lista
        var type = if (lic != null && lic.servidor.isEmpty() && lic.url.isNotEmpty()) "m3u" else "xtream"
        val types = listOf("xtream", "m3u", "file", "p2p")
        val note = Ui.text(this, "", 13f, false, Ui.DIM)
        val tbs = ArrayList<View>()
        fun refresh() {
            val x = type == "xtream"
            val u = type == "m3u" || type == "p2p"
            serverF.group.visibility = if (x) View.VISIBLE else View.GONE
            userF.group.visibility = if (x) View.VISIBLE else View.GONE
            passF.group.visibility = if (x) View.VISIBLE else View.GONE
            urlF.group.visibility = if (u) View.VISIBLE else View.GONE
            note.text = when (type) {
                "file" -> "Toque em Conectar para escolher o arquivo .m3u do aparelho."
                "p2p" -> "P2P Binstream: por enquanto a lista é carregada pelo link, como uma lista M3U. O protocolo P2P nativo ainda não está incluído."
                else -> licNote
            }
            for ((i, t) in tbs.withIndex()) t.isSelected = types[i] == type
        }
        right.addView(ProfileUi.section(this, "TIPO DE LISTA"))
        val typeRow = LinearLayout(this)
        typeRow.orientation = LinearLayout.HORIZONTAL
        typeRow.setPadding(Ui.dp(this, 3f), Ui.dp(this, 3f), Ui.dp(this, 3f), Ui.dp(this, 3f))
        val labels = listOf("Xtream Codes", "Lista M3U (link)", "Arquivo M3U", "P2P Binstream")
        val tIcons = listOf(R.drawable.pf_shuffle, R.drawable.pf_link, R.drawable.pf_upload, R.drawable.pf_share)
        for ((i, l) in labels.withIndex()) {
            val tb = ProfileUi.pill(this, tIcons[i], l) { type = types[i]; refresh() }
            tbs.add(tb)
            typeRow.addView(tb, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { rightMargin = Ui.dp(this@MainActivity, 10f) })
        }
        val typeScroll = android.widget.HorizontalScrollView(this)
        typeScroll.isHorizontalScrollBarEnabled = false
        typeScroll.clipToPadding = false
        typeScroll.addView(typeRow)
        right.addView(typeScroll, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { bottomMargin = Ui.dp(this@MainActivity, 20f) })

        // galeria de avatares (opções em Ui.AVATARS; grade em AvatarGallery.kt)
        right.addView(ProfileUi.section(this, "AVATAR DO PERFIL"))
        var avatar = 0
        val gallery = AvatarGallery(this, 0, "", false) { avatar = it }
        right.addView(gallery.view, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        // o campo "Link da foto" da esquerda alimenta a prévia da galeria; link com erro = o avatar escolhido aparece
        fPhoto.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(t: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(t: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(t: android.text.Editable?) { gallery.setPhoto(t?.toString().orEmpty()) }
        })
        right.addView(note, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { topMargin = Ui.dp(this@MainActivity, 14f) })

        // botões: Conectar (gradiente) e Cancelar (escuro)
        val buttons = LinearLayout(this)
        buttons.orientation = LinearLayout.HORIZONTAL
        buttons.setPadding(0, 0, 0, 0)
        val connect = ProfileUi.bigBtn(this, R.drawable.pf_link, "Conectar", true) {
            val name = fName.text.toString().trim()
            when (type) {
                "xtream" -> {
                    val s = fServer.text.toString().trim()
                    val u = fUser.text.toString().trim()
                    val p = fPass.text.toString().trim()
                    if (s.isEmpty() || u.isEmpty() || p.isEmpty()) {
                        toast("Preencha servidor, usuário e senha")
                    } else {
                        val host = s.removePrefix("http://").removePrefix("https://").substringBefore("/")
                        saveAndOpen(ListInfo(newId(), name.ifEmpty { host }, "xtream", s, u, p, "", avatar, fPhoto.text.toString().trim()))
                    }
                }
                "m3u", "p2p" -> {
                    val u = fUrl.text.toString().trim()
                    if (!u.startsWith("http", true)) toast("Cole o link completo da lista (http://...)")
                    else saveAndOpen(ListInfo(newId(), name.ifEmpty { if (type == "p2p") "P2P Binstream" else "Minha lista" },
                        if (type == "p2p") "p2p" else "m3u", "", "", "", u, avatar, fPhoto.text.toString().trim()))
                }
                else -> {
                    pendingName = name
                    pendingAvatar = avatar
                    pendingPhoto = fPhoto.text.toString().trim()
                    try {
                        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                            addCategory(Intent.CATEGORY_OPENABLE)
                            this.type = "*/*"
                        }, REQ_FILE)
                    } catch (e: ActivityNotFoundException) {
                        toast("Este aparelho não tem seletor de arquivos. Use o link da lista.")
                    }
                }
            }
        }
        buttons.addView(connect, LinearLayout.LayoutParams(0, Ui.dp(this, 52f), 1.7f))
        if (canCancel) {
            buttons.addView(ProfileUi.bigBtn(this, R.drawable.pf_cancel, "Cancelar", false) { showProfiles() },
                LinearLayout.LayoutParams(0, Ui.dp(this, 52f), 1f).apply { leftMargin = Ui.dp(this@MainActivity, 14f) })
        }
        val bar = LinearLayout(this)
        bar.orientation = LinearLayout.HORIZONTAL
        bar.gravity = Gravity.END
        bar.setPadding(Ui.dp(this, 56f), Ui.dp(this, 12f), Ui.dp(this, 56f), Ui.dp(this, 16f))
        bar.setBackgroundColor(0xCC0A1020.toInt())
        bar.addView(buttons, LinearLayout.LayoutParams(Ui.dp(this, 480f), Ui.WRAP))
        outer.addView(bar, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        refresh()
        setScreen(outer)
    }

    private fun saveAndOpen(info: ListInfo) {
        val l = Store.lists(this)
        l.add(info)
        Store.saveLists(this, l)
        Store.setActive(this, info.id)
        openList(info, true)
    }

    /** Escolhe uma imagem do aparelho (galeria/arquivos), reduz e guarda dentro do app; devolve "file://..." em [cb]. */
    private fun pickLocalPhoto(cb: (String) -> Unit) {
        photoCb = cb
        try {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                this.type = "image/*"
            }, REQ_PHOTO)
        } catch (e: ActivityNotFoundException) {
            photoCb = null
            toast("Este aparelho não tem seletor de arquivos. Use o link da imagem.")
        }
    }

    private fun importPhoto(uri: android.net.Uri) {
        val cb = photoCb ?: return
        photoCb = null
        Net.bg.execute {
            try {
                val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                contentResolver.openInputStream(uri)!!.use { android.graphics.BitmapFactory.decodeStream(it, null, o) }
                var s = 1
                while (o.outWidth / (s * 2) >= 512 && o.outHeight / (s * 2) >= 512) s *= 2
                val o2 = android.graphics.BitmapFactory.Options().apply { inSampleSize = s }
                val bmp = contentResolver.openInputStream(uri)!!.use { android.graphics.BitmapFactory.decodeStream(it, null, o2) }!!
                val dir = File(filesDir, "photos")
                dir.mkdirs()
                val f = File(dir, "p_" + newId() + ".jpg")
                FileOutputStream(f).use { bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, it) }
                Net.ui.post { if (!isFinishing && !isDestroyed) cb("file://" + f.absolutePath) }
            } catch (e: Exception) {
                Net.ui.post { toast("Não consegui ler essa imagem.") }
            }
        }
    }

    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (req == REQ_PHOTO) {
            val u = data?.data
            if (res == RESULT_OK && u != null) importPhoto(u) else photoCb = null
            return
        }
        if (req != REQ_FILE || res != RESULT_OK) return
        val uri = data?.data ?: return
        showMsg("Importando arquivo…")
        Net.bg.execute {
            try {
                val id = newId()
                val f = File(filesDir, "m3u_$id.m3u")
                contentResolver.openInputStream(uri)!!.use { i -> FileOutputStream(f).use { o -> i.copyTo(o) } }
                val nm = pendingName.ifEmpty { "Minha lista" }
                Net.ui.post { saveAndOpen(ListInfo(id, nm, "m3u", "", "", "", "file:" + f.absolutePath, pendingAvatar, pendingPhoto)) }
            } catch (e: Exception) {
                Net.ui.post { toast("Não consegui ler o arquivo."); showProfiles() }
            }
        }
    }

    // ---------- carregar lista ----------
    private fun openList(info: ListInfo, fresh: Boolean = false) {
        Session.info = info
        Store.setActive(this, info.id)
        val pre = if (!fresh && preId == info.id) preCat else null
        preId = ""
        preCat = null
        if (pre != null) {
            // catálogo já pronto: entra direto, sem tela de "Carregando…"
            Session.catalog = pre
            showHome()
            if (Loader.cacheAgeMs(this, info) > Loader.CACHE_TTL_MS) {
                Net.ui.postDelayed({
                    if (Session.info === info && !isFinishing && !isDestroyed) Net.bg.execute { revalidateList(info, pre) }
                }, 3000)
            }
            return
        }
        showMsg("Carregando…")
        Net.bg.execute {
            var cached: Catalog? = null
            try { if (!fresh) cached = Loader.build(this, info, true) } catch (e: Exception) { }
            val first = cached
            if (first == null) {
                revalidateList(info, null)
                return@execute
            }
            // 1) mostra já o catálogo salvo
            Net.ui.post { if (Session.info === info) { Session.catalog = first; showHome() } }
            // 2) atualiza em segundo plano depois que as primeiras capas apareceram (e só se a cópia já ficou velha)
            if (Loader.cacheAgeMs(this, info) > Loader.CACHE_TTL_MS) {
                Net.ui.postDelayed({
                    if (Session.info === info && !isFinishing && !isDestroyed) Net.bg.execute { revalidateList(info, first) }
                }, 3000)
            }
        }
    }

    /** Baixa a lista de novo (fora da tela principal) e só redesenha se algo mudou de verdade. */
    private fun revalidateList(info: ListInfo, first: Catalog?) {
        try {
            val net = Loader.build(this, info, false)
            Net.ui.post {
                if (net != null && Session.info === info && !blocked) {
                    val old = Session.catalog
                    Session.catalog = net
                    if (first == null) showHome()
                    else if (old != null && (old.live.size != net.live.size || old.movies.size != net.movies.size ||
                            old.series.size != net.series.size) && homeShown && tab != 4 && tab != 5 && !userNavigated()) render()
                }
            }
        } catch (e: Exception) {
            if (first == null) Net.ui.post { if (!blocked) showError(info, e.message ?: "Erro desconhecido") }
        }
    }


    // ---------- tela principal (estilo TV) ----------
    private fun openChannels() {
        if (Session.catalog != null) startActivity(Intent(this, ChannelsActivity::class.java))
    }

    private fun showHome() {
        val frame = FrameLayout(this)
        frame.background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(0xFF1A2633.toInt(), 0xFF0E1218.toInt(), Ui.BG, Ui.BG))
        val ct = FrameLayout(this)
        content = ct
        frame.addView(ct, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        val nv = TopNav(this, tab, { i ->
            if (i == 1) openChannels() else { tab = i; render(true) }
        }, { showProfiles() }, { askRefresh() })
        nav = nv
        frame.addView(nv.view, FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP, Gravity.TOP))
        setScreen(frame)
        homeShown = true
        lastHorizKeyAt = 0L
        lastVertKeyAt = 0L
        render(true)
        Session.catalog?.let { warmTrending(it) }
        maybeShowRefreshHint(frame, nv)
    }

    /** A cada 24 horas: balão embaixo do "Atualizar lista" lembrando de buscar novo conteúdo e melhorias. Não pega foco e some sozinho. */
    private fun maybeShowRefreshHint(frame: FrameLayout, nv: TopNav) {
        if (!Store.refreshHintDue(this)) return
        val anchor = nv.refreshAnchor() ?: return
        Net.ui.postDelayed({
            if (isFinishing || isDestroyed || !homeShown || nav !== nv || !anchor.isAttachedToWindow) return@postDelayed
            Store.markRefreshHint(this)
            val box = LinearLayout(this)
            box.orientation = LinearLayout.VERTICAL
            box.isFocusable = false
            box.isClickable = false
            val arrow = TextView(this)
            arrow.text = "▲"
            arrow.textSize = 11f
            arrow.setTextColor(0xFF1F2937.toInt())
            arrow.gravity = Gravity.END
            arrow.setPadding(0, 0, Ui.dp(this, 46f), 0)
            box.addView(arrow, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
            val card = LinearLayout(this)
            card.orientation = LinearLayout.VERTICAL
            card.background = Ui.rect(this, 0xFF1F2937.toInt(), 14f, 0x55FFFFFF)
            card.setPadding(Ui.dp(this, 16f), Ui.dp(this, 11f), Ui.dp(this, 16f), Ui.dp(this, 12f))
            card.addView(Ui.text(this, "Atualize a lista", 14f, true, Color.WHITE))
            val t2 = Ui.text(this, "Busque novos filmes, séries e canais e receba as melhorias mais recentes.", 12f, false, 0xFFC9CDD6.toInt())
            t2.setPadding(0, Ui.dp(this, 3f), 0, 0)
            card.addView(t2, LinearLayout.LayoutParams(Ui.dp(this, 250f), Ui.WRAP))
            box.addView(card)
            box.alpha = 0f
            val loc = IntArray(2)
            val floc = IntArray(2)
            anchor.getLocationInWindow(loc)
            frame.getLocationInWindow(floc)
            val right = loc[0] - floc[0] + anchor.width
            frame.addView(box, FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.TOP or Gravity.START).apply {
                topMargin = loc[1] - floc[1] + anchor.height + Ui.dp(this@MainActivity, 2f)
                leftMargin = 0
            })
            // alinha a borda direita do balão com a do botão (depois de medir)
            box.post { box.translationX = (right - box.width).toFloat().coerceAtLeast(0f) }
            box.animate().alpha(1f).setDuration(250).start()
            Net.ui.postDelayed({
                box.animate().alpha(0f).setDuration(350).withEndAction { try { frame.removeView(box) } catch (e: Exception) { } }.start()
            }, 12_000)
        }, 2500)   // espera a tela principal assentar
    }

    private fun render(grab: Boolean = false) {
        val ct = content ?: return
        nav?.select(tab)
        preview.stop()
        heroTok++
        heroPrevRun?.let { Net.ui.removeCallbacks(it) }
        heroRotRun?.let { Net.ui.removeCallbacks(it) }
        heroRotRun = null
        ct.removeAllViews()
        pageRv = null
        pageAd = null
        lastAligned = -1
        val cat = Session.catalog ?: return
        if (tab == 5) renderSearch(cat, ct) else renderPage(cat, ct, grab)
    }

    private fun renderPage(cat: Catalog, ct: FrameLayout, grab: Boolean) {
        val built = buildRows(cat)
        val hero = built.first
        val rows = built.second
        if (rows.isEmpty() && hero == null) {
            ct.addView(msg(if (tab == 4) "Sua Minha lista ainda está vazia.\nAdicione filmes, séries e canais pela tela do título e eles aparecem aqui, organizados."
                else "Nada por aqui. Confira se a lista tem esse tipo de conteúdo."))
            return
        }
        val navH = Ui.dp(this, 52f)
        val rv = RecyclerView(this)
        rv.layoutManager = PageLayoutManager(this)
        // o RecyclerView, ao perder o foco, procurava a próxima capa a partir da posição antiga (para baixo): desligado
        rv.setPreserveFocusAfterLayout(false)
        rv.clipChildren = false
        rv.clipToPadding = false
        // folga embaixo: até a última categoria sobe para a mesma linha do retângulo parado (como as outras)
        val rowMin = Ui.dp(this, CoverSize.PAGE_ROW_MIN)
        rv.setPadding(0, navH, 0, maxOf(Ui.dp(this, 60f), resources.displayMetrics.heightPixels - navH - rowMin))
        rv.itemAnimator = null
        rv.setItemViewCacheSize(3)
        val ad = PageAdapter(hero, rows, this, navH)
        rv.adapter = ad
        pageRv = rv
        pageAd = ad
        ct.addView(rv, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        // só as capas que aparecem agora (8 por linha nas 3 primeiras); o resto vai chegando depois, sem engasgar a rede
        for ((ri, r) in rows.withIndex()) if (!r.wide) {
            val first = r.cards.take(10)
            if (ri < 3) Img.prefetchCards(this, first, Ui.dp(this, CoverSize.NORMAL_W), Ui.dp(this, CoverSize.NORMAL_H))
            else Net.ui.postDelayed({
                if (pageRv === rv) Img.prefetchCards(this, first, Ui.dp(this, CoverSize.NORMAL_W), Ui.dp(this, CoverSize.NORMAL_H))
            }, 800L + 200L * ri)
        }
        if (hero != null) loadHeroExtra(hero)
        startHeroRotation()
        if (grab) focusInitial(rv, 300)
    }

    private fun focusInitial(rv: RecyclerView, delay: Long) {
        rv.postDelayed({
            val ad = pageAd
            val vh0 = rv.findViewHolderForAdapterPosition(0)
            if (ad != null && ad.hasHero && vh0 is PageAdapter.HeroVH) vh0.hero.playBtn.requestFocus()
            else {
                val vh = rv.findViewHolderForAdapterPosition(0)
                if (vh is PageAdapter.RowVH) {
                    val firstCard = vh.list.getChildAt(0)
                    if (firstCard != null) firstCard.requestFocus()
                    else if (delay < 1000) focusInitial(rv, delay + 400)
                    else nav?.focusSelected()
                } else if (delay < 1000) focusInitial(rv, delay + 400)
                else nav?.focusSelected()
            }
        }, delay)
    }

    /** O usuário já mexeu no controle nesta tela (ou desceu para as filas): redesenhar sozinho faria a página voltar ao começo. */
    private fun userNavigated(): Boolean = lastHorizKeyAt != 0L || lastVertKeyAt != 0L || lastAligned > 0

    /** Na Início o quadro grande passa pelas novidades da lista (capa do TMDB + logo do nome), uma a cada ~8 s. */
    private fun startHeroRotation() {
        heroRotRun?.let { Net.ui.removeCallbacks(it) }
        heroRotRun = null
        val list = heroCards
        if (tab != 0 || list.size < 2) return
        // já deixa a arte (banner e logo) das próximas no disco/memória, para a troca ser suave
        for (c in list) {
            val t = cardTitle(c); val k = cardKind(c)
            Tmdb.basic(this, t, k, 0) { b -> if (b.id != 0) Tmdb.art(this, t, k, 0) { a ->
                if (a.logo.isNotEmpty()) Img.warm(this, Img.artLogoBig(a.logo), Ui.dp(this, 340f), Ui.dp(this, 110f))
            } }
        }
        val tick = object : Runnable {
            override fun run() {
                if (isFinishing || isDestroyed || !homeShown || tab != 0 || pageRv == null) return
                var wait = 8000L
                val vh = pageAd?.heroVH
                if (!resumed || blocked || lastAligned > 0 || vh == null) {
                    wait = 3000L   // usuário desceu para as filas (ou app em segundo plano): espera
                } else if (preview.active) {
                    preview.stop()   // o trailer do primeiro destaque já passou da hora: segue o rodízio
                    rotateHero()
                } else rotateHero()
                Net.ui.postDelayed(this, wait)
            }
        }
        heroRotRun = tick
        Net.ui.postDelayed(tick, 9000)
    }

    private fun rotateHero() {
        val list = heroCards
        if (list.size < 2) return
        heroIdx = (heroIdx + 1) % list.size
        val c = list[heroIdx]
        pageAd?.rebindHero(c)
        val itm = c.data as? Item ?: return
        val inf = Session.info ?: return
        Loader.ensureExtra(inf, itm, Loader.HERO) { if (pageAd?.heroVH?.hero?.card === c) pageAd?.rebindHero(c) }
    }

    /** Busca banner HD, sinopse e trailer do destaque e liga a prévia em vídeo. */
    private fun loadHeroExtra(c: Card) {
        val itm = c.data as? Item ?: return
        val inf = Session.info ?: return
        Loader.ensureExtra(inf, itm, Loader.HERO) {
            pageAd?.rebindHero(c)
        }
    }

    private fun startHeroPreview(itm: Item) {
        val mode = Store.trailerMode(this)
        if (mode == 0 || itm.kind == K_LIVE) return
        heroPrevRun?.let { Net.ui.removeCallbacks(it) }
        val tok = ++heroTok
        val r = Runnable {
            // o trailer vem do TMDB (por nome); se não achar, usa o que a lista trouxe
            Tmdb.trailerId(this, itm.title, itm.kind) { tid ->
                val id = tid.ifEmpty { itm.trailer }
                val vh = pageAd?.heroVH
                if (id.isNotEmpty() && tok == heroTok && !blocked && vh != null && lastAligned <= 0 && tab != 5)
                    preview.play(vh.hero, id, mode == 2, 1, null, vh.hero.coverView)
            }
        }
        heroPrevRun = r
        Net.ui.postDelayed(r, 350)
    }

    // ---------- diálogo estilo vidro ----------
    private fun glassBtn(text: String, onClick: () -> Unit): TextView {
        val t = TextView(this)
        t.text = text
        t.textSize = 17f
        t.typeface = android.graphics.Typeface.DEFAULT_BOLD
        t.gravity = Gravity.CENTER
        t.setPadding(Ui.dp(this, 26f), Ui.dp(this, 12f), Ui.dp(this, 26f), Ui.dp(this, 12f))
        t.isFocusable = true
        t.isClickable = true
        fun style(f: Boolean) {
            val sh = GradientDrawable()
            sh.setColor(if (f) 0xFFFFFFFF.toInt() else 0x2EFFFFFF)
            sh.cornerRadius = Ui.dp(this, 14f).toFloat()
            if (!f) sh.setStroke(1, 0x44FFFFFF)
            t.background = sh
            t.setTextColor(if (f) Color.BLACK else Color.WHITE)
        }
        style(false)
        t.setOnFocusChangeListener { _, f -> style(f) }
        t.setOnClickListener { onClick() }
        return t
    }

    private fun glassDialog(title: String, msg: String, okLabel: String, focusOk: Boolean,
                            onOk: () -> Unit, onCancel: () -> Unit = {}) {
        val d = android.app.Dialog(this)
        track(d)
        d.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        var accepted = false
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(Ui.dp(this, 30f), Ui.dp(this, 26f), Ui.dp(this, 30f), Ui.dp(this, 24f))
        box.background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xF2202733.toInt(), 0xF20C0F14.toInt())).apply {
            cornerRadius = Ui.dp(this@MainActivity, 26f).toFloat()
            setStroke(Ui.dp(this@MainActivity, 1f).coerceAtLeast(1), 0x44FFFFFF)
        }
        box.elevation = Ui.dp(this, 24f).toFloat()
        val tt = Ui.text(this, title, 22f, true, Color.WHITE)
        tt.gravity = Gravity.CENTER
        box.addView(tt)
        val mm = Ui.text(this, msg, 15f, false, 0xFFC9CDD6.toInt())
        mm.gravity = Gravity.CENTER
        mm.setPadding(0, Ui.dp(this, 12f), 0, Ui.dp(this, 22f))
        box.addView(mm)
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER
        val bOk = glassBtn(okLabel) { accepted = true; d.dismiss(); onOk() }
        val bNo = glassBtn("Cancelar") { d.dismiss() }
        row.addView(bOk)
        row.addView(bNo, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { leftMargin = Ui.dp(this@MainActivity, 14f) })
        box.addView(row)
        val wrap = FrameLayout(this)
        wrap.setPadding(Ui.dp(this, 24f), Ui.dp(this, 24f), Ui.dp(this, 24f), Ui.dp(this, 24f))
        wrap.addView(box, FrameLayout.LayoutParams(Ui.dp(this, 480f), Ui.WRAP))
        d.setContentView(wrap)
        d.setCancelable(true)
        d.setOnDismissListener { if (!accepted) onCancel() }
        d.window?.apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            setDimAmount(0.7f)
            setGravity(Gravity.CENTER)
        }
        d.show()
        (if (focusOk) bOk else bNo).requestFocus()
    }

    // ---------- atualizar lista IPTV ----------
    private fun askRefresh() {
        val info = Session.info ?: return
        glassDialog("Atualizar lista IPTV?",
            "Buscar agora novos filmes, séries, canais e correções no servidor de “${info.name}”. Seus perfis e seu histórico são mantidos.",
            "Atualizar agora", true, { refreshList(info) }, { nav?.focusRefresh() })
    }

    private fun refreshList(info: ListInfo) {
        showMsg("Atualizando lista…\nBuscando canais, filmes e séries no servidor")
        Net.bg.execute {
            // guarda o cache antigo: se a rede falhar, ele volta e nada se perde
            val moved = ArrayList<Pair<File, File>>()
            filesDir.listFiles()?.forEach { f ->
                if (f.name.startsWith("cache_" + info.id + "_") && f.name.endsWith(".txt")) {
                    val b = File(filesDir, f.name + ".bak")
                    if (f.renameTo(b)) moved.add(Pair(f, b))
                }
            }
            try {
                val net = Loader.build(this, info, false)
                if (net == null) throw Exception("Lista vazia")
                moved.forEach { it.second.delete() }
                Net.ui.post {
                    Loader.seriesCache.clear()
                    if (Session.info === info) {
                        Session.catalog = net
                        showHome()
                        Store.markRefreshHint(this)
                        toast("Lista atualizada: ${net.live.size} canais · ${net.movies.size} filmes · ${net.series.size} séries")
                    }
                }
            } catch (e: Exception) {
                moved.forEach { (f, b) -> f.delete(); b.renameTo(f) }
                Net.ui.post {
                    if (Session.catalog != null) showHome()
                    toast("Não foi possível atualizar agora: " + (e.message ?: "erro de conexão") + ". A lista anterior foi mantida.")
                }
            }
        }
    }

    // ---------- PageHost ----------
    override fun onCardLong(c: Card): Boolean {
        val h = c.data as? Hist ?: return false
        val nm = if (h.kind == K_SERIES && h.title.contains(" – ")) h.title.substringBefore(" – ") else h.title
        glassDialog("Remover do Continuar assistindo?",
            "“$nm” sai desta lista e o progresso salvo dele é apagado. O resto do seu histórico continua igual.",
            "Remover", false, {
                Store.removeContinue(this, h)
                toast("Removido do Continuar assistindo")
                if (homeShown) render(true)
            })
        return true
    }

    override fun onCard(c: Card) {
        val d = c.data
        if (d is Item) startActivity(Intent(this, DetailActivity::class.java).putExtra("key", d.key))
        else if (d is Hist) {
            val si = if (d.series.isNotEmpty()) Session.catalog?.byKey?.get(d.series) else null
            if (si != null) startActivity(Intent(this, DetailActivity::class.java).putExtra("key", si.key))
            else PlayerActivity.start(this, d.key, d.title, d.poster, d.url, d.kind)
        }
    }

    override fun onHeroPlay(c: Card) {
        val d = c.data
        if (d is Item && d.direct) PlayerActivity.start(this, d.key, d.title, d.poster, d.url, d.kind) else onCard(c)
    }

    override fun onHeroInfo(c: Card) = onCard(c)

    /** Rola a página para deixar a fila selecionada no topo, como nas TVs de streaming. */
    override fun onRowFocus(pos: Int) {
        val rv = pageRv ?: return
        if (pos < 0 || pos == lastAligned) return
        lastAligned = pos
        if (pos > 0) {
            preview.stop()
            heroTok++
            heroPrevRun?.let { Net.ui.removeCallbacks(it) }   // saiu do destaque: cancela a prévia que ia começar
        }
        // fila de destino já montada (o normal ao apertar ▲ ▼): desloca em UM movimento suave e previsível até o topo.
        // Como a altura de cada fila é fixa, a distância não muda durante a descida, e com a tecla segurada cada novo
        // pedido só recalcula a partir de onde a página está agora (sem salto nem pisca).
        val target = rv.findViewHolderForAdapterPosition(pos)?.itemView
        if (target != null) {
            val dy = target.top - rv.paddingTop
            // tecla segurada (pedidos em sequência): movimento mais curto; toque único: um pouco mais longo e suave
            val nowMs = SystemClock.uptimeMillis()
            val held = nowMs - lastRowScrollAt < 320
            lastRowScrollAt = nowMs
            if (dy != 0) rv.smoothScrollBy(0, dy, FocusFx.EASE, if (held) FocusFx.SCROLL_FAST_MS else FocusFx.SCROLL_MS)
            return
        }
        // ainda não montada (salto grande): usa o rolador suave padrão até ela
        val sc = object : LinearSmoothScroller(this) {
            override fun getVerticalSnapPreference(): Int = SNAP_TO_START
            override fun calculateSpeedPerPixel(displayMetrics: DisplayMetrics): Float = 28f / displayMetrics.densityDpi
        }
        sc.targetPosition = pos
        rv.layoutManager?.startSmoothScroll(sc)
    }

    private var lastRowScrollAt = 0L

    override fun onCardFocused(c: Card) {
        // os dados extras (banner, sinopse, trailer) são buscados pelo próprio cartão ao ser selecionado
    }

    // ---------- filas ----------
    private fun card(x: Item): Card = Card(x.title, x.poster, x.kind, x, backdrop = x.backdrop)

    private fun histCard(h: Hist): Card {
        val p = if (h.dur > 0) (h.pos.toFloat() / h.dur.toFloat()).coerceIn(0f, 1f) else 0f
        val it = Session.catalog?.byKey?.get(if (h.series.isNotEmpty()) h.series else h.key)
        return Card(h.title, h.poster, h.kind, h, progress = p, backdrop = it?.backdrop ?: "")
    }

    /** Continuar assistindo: UMA entrada por filme e UMA por série (o episódio em que você parou). */
    private fun continueCards(kindOnly: Int = -1): List<Card> {
        val info = Session.info ?: return emptyList()
        val seen = HashSet<String>()
        val out = ArrayList<Card>()
        for (h in Store.history(this)) {
            if (!h.key.startsWith(info.id + "|")) continue
            if (kindOnly >= 0 && ((kindOnly == K_MOVIE && h.kind != K_MOVIE) || (kindOnly == K_SERIES && h.kind != K_SERIES))) continue
            val id = when {
                h.series.isNotEmpty() -> h.series
                h.kind == K_SERIES && h.title.contains(" – ") -> "s:" + h.title.substringBefore(" – ")
                else -> h.key
            }
            if (!seen.add(id)) continue
            out.add(histCard(h))
            if (out.size >= 30) break
        }
        return out
    }

    private fun becauseRow(cat: Catalog, kindOnly: Int): Row? {
        val info = Session.info ?: return null
        for (h in Store.history(this)) {
            if (!h.key.startsWith(info.id + "|")) continue
            val x = cat.byKey[if (h.series.isNotEmpty()) h.series else h.key] ?: continue
            if (kindOnly >= 0 && x.kind != kindOnly) continue
            val sim = cat.all(x.kind).filter { it.group == x.group && it.key != x.key }.take(30)
            if (sim.size >= 3) return Row("Porque você assistiu " + x.title, sim.map { card(it) }, false)
        }
        return null
    }

    /** Só as primeiras [max] categorias viram linhas, e só 30 capas cada: o resto é montado quando o usuário troca de aba. */
    private fun categoryRows(cat: Catalog, kind: Int, max: Int): List<Row> {
        val groups = cat.groups(kind)
        val out = ArrayList<Row>()
        var n = 0
        for ((g, l) in groups) {
            if (n++ >= max) break
            out.add(Row(g, l.take(30).map { card(it) }, false))
        }
        return out
    }

    // ---------- filmes e séries em alta (TMDB) que existem na lista do perfil ----------
    private var trendFor: Catalog? = null
    private var trendMovies: List<Card> = emptyList()
    private var trendSeries: List<Card> = emptyList()
    private var trendBusy: Catalog? = null

    /** Cruza o "em alta" do TMDB com o catálogo (em segundo plano). Pronto, a Início ganha as linhas "em alta". */
    private fun warmTrending(cat: Catalog) {
        if (trendFor === cat || trendBusy === cat) return
        trendBusy = cat
        Net.bg.execute {
            val tr = try { Tmdb.trending(this) } catch (e: Exception) { null }
            var mv: List<Card> = emptyList()
            var sr: List<Card> = emptyList()
            if (tr != null) {
                fun match(kind: Int, wanted: List<List<String>>): List<Card> {
                    val rank = HashMap<String, Int>()
                    for ((i, names) in wanted.withIndex()) for (n in names) {
                        val k = normTitle(n)
                        if (k.length >= 2 && !rank.containsKey(k)) rank[k] = i
                    }
                    val best = HashMap<Int, Item>()   // posição no ranking -> item da lista
                    for (x in cat.all(kind)) {
                        val r = rank[normTitle(Tmdb.clean(x.title).first)] ?: continue
                        if (!best.containsKey(r)) best[r] = x
                    }
                    return best.toSortedMap().values.take(20).map { card(it) }
                }
                mv = match(K_MOVIE, tr.movies)
                sr = match(K_SERIES, tr.series)
            }
            Net.ui.post {
                if (trendBusy === cat) trendBusy = null
                if (isFinishing || isDestroyed || Session.catalog !== cat) return@post
                trendFor = cat
                trendMovies = mv
                trendSeries = sr
                // a Início só se redesenha sozinha se o usuário ainda não mexeu no controle (senão o foco dele se perderia)
                if (homeShown && tab == 0 && (mv.isNotEmpty() || sr.isNotEmpty()) &&
                    !userNavigated()) render(true)
            }
        }
    }

    private fun buildRows(cat: Catalog): Pair<Card?, List<Row>> {
        val rows = ArrayList<Row>()
        var hero: Card? = null
        val recent = cat.recent
        Session.newKeys.clear()
        for (x in recent) Session.newKeys.add(x.key)
        when (tab) {
            0 -> {
                val cont = continueCards()
                if (cont.isNotEmpty()) rows.add(Row("Continuar assistindo", cont, false))
                // cada título aparece em UMA fila só da Início: o que já saiu numa fila de cima não repete nas de baixo
                val shown = HashSet<String>()
                fun keyOf(c: Card): String = cardItem(c)?.key ?: c.title
                fun uniq(r: Row, min: Int): Row? {
                    val l = r.cards.filter { keyOf(it) !in shown }
                    if (l.size < min) return null
                    for (c in l) shown.add(keyOf(c))
                    return Row(r.title, l, r.wide, r.ranked)
                }
                heroCards = recent.filter { it.kind != K_LIVE }.take(8).map { card(it) }
                heroIdx = 0
                if (recent.isNotEmpty()) {
                    hero = heroCards.firstOrNull() ?: card(recent[0])
                    // Top 10 = as 10 mais novas; "Adicionados recentemente" (mais abaixo) = as seguintes
                    uniq(Row("Top 10 em novidades", recent.take(10).map { card(it) }, false, true), 1)?.let { rows.add(it) }
                }
                if (trendFor === cat) {
                    uniq(Row("Filmes em alta", trendMovies, false), 4)?.let { rows.add(it) }
                    uniq(Row("Séries em alta", trendSeries, false), 4)?.let { rows.add(it) }
                }
                if (recent.isNotEmpty()) uniq(Row("Adicionados recentemente", recent.map { card(it) }, false), 4)?.let { rows.add(it) }
                becauseRow(cat, -1)?.let { r -> uniq(r, 3)?.let { rows.add(it) } }
                for (k in intArrayOf(K_MOVIE, K_SERIES)) {
                    var n = 0
                    for (r in categoryRows(cat, k, 14)) {
                        if (n >= 4) break
                        uniq(r, 4)?.let { rows.add(it); n++ }
                    }
                }
            }
            2, 3 -> {
                val kind = if (tab == 2) K_MOVIE else K_SERIES
                val list = cat.all(kind)
                val cont = continueCards(kind)
                if (list.isNotEmpty()) hero = card(list.maxByOrNull { it.added }!!)
                if (cont.isNotEmpty()) rows.add(Row("Continuar assistindo", cont, false))
                becauseRow(cat, kind)?.let { rows.add(it) }
                rows.addAll(categoryRows(cat, kind, 40))
            }
            else -> {
                // MINHA LISTA, em ordem fixa e sem repetir título: 1) onde parei  2) progresso das séries  3) favoritos
                val cont = continueCards()
                if (cont.isNotEmpty()) rows.add(Row("Continuar assistindo", cont, false))
                val pid = Session.info?.id ?: ""
                val done = Store.seriesDoneKeys(this, pid)
                val f = Store.favs(this)
                val shown = HashSet<String>()
                fun add(title: String, items: List<Item>, wide: Boolean = false) {
                    val l = items.filter { shown.add(it.key) }
                    if (l.isNotEmpty()) rows.add(Row(title + "  ·  " + l.size, l.map { card(it) }, wide))
                }
                // séries em andamento: começou e ainda não terminou (o mais recente primeiro)
                val seenS = HashSet<String>()
                val watching = ArrayList<Item>()
                for (h in Store.history(this)) {
                    if (!h.key.startsWith("$pid|") || h.series.isEmpty()) continue
                    val sx = cat.byKey[h.series] ?: continue
                    if (sx.kind == K_SERIES && sx.key !in done && seenS.add(sx.key)) watching.add(sx)
                }
                add("Séries em andamento", watching)
                // séries concluídas (com o selo verde "Série Completa Assistida" na capa)
                add("Séries concluídas", cat.all(K_SERIES).filter { it.key in done })
                // favoritos, por tipo (o que já saiu acima não repete)
                add("Filmes favoritos", cat.all(K_MOVIE).filter { it.key in f })
                add("Séries favoritas", cat.all(K_SERIES).filter { it.key in f })
                add("Canais favoritos", cat.all(K_LIVE).filter { it.key in f }, true)
            }
        }
        return Pair(hero, rows)
    }

    private fun msg(s: String): View {
        val t = Ui.text(this, s, 16f, false, Ui.DIM)
        t.gravity = Gravity.CENTER
        t.setPadding(Ui.dp(this, 40f), Ui.dp(this, 90f), Ui.dp(this, 40f), Ui.dp(this, 24f))
        return t
    }

    // ---------- busca com teclado na tela ----------
    private fun renderSearch(cat: Catalog, ct: FrameLayout) {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.setPadding(Ui.dp(this, 28f), Ui.dp(this, 62f), Ui.dp(this, 24f), Ui.dp(this, 10f))

        val left = LinearLayout(this)
        left.orientation = LinearLayout.VERTICAL
        val queryTv = Ui.text(this, "Digite para buscar", 14f, true, Ui.DIM)
        queryTv.maxLines = 1
        queryTv.setPadding(Ui.dp(this, 4f), 0, 0, Ui.dp(this, 8f))
        left.addView(queryTv)

        val right = LinearLayout(this)
        right.orientation = LinearLayout.VERTICAL
        val head = Ui.text(this, "Recomendações para sua busca", 20f, true, Color.WHITE)
        head.setPadding(Ui.dp(this, 6f), 0, 0, Ui.dp(this, 8f))
        right.addView(head)
        val grid = RecyclerView(this)
        grid.layoutManager = GridLayoutManager(this, 4)
        grid.clipChildren = false
        grid.clipToPadding = false
        grid.setPadding(0, 0, 0, Ui.dp(this, 64f))
        right.addView(grid, LinearLayout.LayoutParams(Ui.MATCH, 0, 1f))

        var q = ""
        var catName = ""
        var run: Runnable? = null
        val cats = listOf(
            Pair("Comédias", listOf("comédia", "comedia", "comedy")), Pair("Ação", listOf("ação", "acao", "action")),
            Pair("Infantil", listOf("infantil", "kids", "anim", "desenho")), Pair("Terror", listOf("terror", "horror")),
            Pair("Documentários", listOf("document")), Pair("Anime", listOf("anime"))
        )

        fun show(cards: List<Card>, title: String) {
            head.text = title
            grid.adapter = CardAdapter(cards, false, { onCard(it) }, null, false, false, false, null)
        }

        fun refreshResults() {
            queryTv.text = if (q.isEmpty()) "Digite para buscar" else q
            val qq = q.lowercase()
            if (qq.isEmpty() && catName.isEmpty()) {
                val rec = cat.recent.take(24).map { card(it) }
                show(rec, "Recomendações para sua busca")
                return
            }
            Net.bg.execute {
                val kws = cats.firstOrNull { it.first == catName }?.second ?: emptyList()
                val out = ArrayList<Card>()
                val seenT = HashSet<String>()
                loop@ for (k in 1..2) for (x in cat.all(k)) {
                    val okQ = qq.isEmpty() || x.title.lowercase().contains(qq)
                    val g = x.group.lowercase()
                    val okC = kws.isEmpty() || kws.any { g.contains(it) }
                    if (okQ && okC && seenT.add(k.toString() + normTitle(x.title))) {
                        out.add(card(x))
                        if (out.size >= 60) break@loop
                    }
                }
                Net.ui.post {
                    show(out, if (out.isEmpty()) "Nada encontrado" else if (catName.isNotEmpty() && qq.isEmpty()) catName else "Resultados para \"$q\"")
                }
            }
        }

        fun changed() {
            run?.let { Net.ui.removeCallbacks(it) }
            val r = Runnable { refreshResults() }
            run = r
            Net.ui.postDelayed(r, 250)
            queryTv.text = if (q.isEmpty()) "Digite para buscar" else q
        }

        fun key(label: String, w: Int, onClick: () -> Unit): TextView {
            val t = TextView(this)
            t.text = label
            t.textSize = 15f
            t.typeface = android.graphics.Typeface.DEFAULT_BOLD
            t.gravity = Gravity.CENTER
            t.setTextColor(Color.WHITE)
            t.isFocusable = true
            t.isClickable = true
            t.background = Ui.rect(this, 0x22FFFFFF, 4f)
            t.setOnFocusChangeListener { v, f ->
                (v as TextView).setTextColor(if (f) Color.BLACK else Color.WHITE)
                v.background = Ui.rect(this, if (f) 0xFFFFFFFF.toInt() else 0x22FFFFFF, 4f)
            }
            t.setOnClickListener { onClick() }
            t.layoutParams = LinearLayout.LayoutParams(w, Ui.dp(this, 34f)).apply { setMargins(Ui.dp(this@MainActivity, 2f), Ui.dp(this@MainActivity, 2f), Ui.dp(this@MainActivity, 2f), Ui.dp(this@MainActivity, 2f)) }
            return t
        }

        val kw = Ui.dp(this, 36f)
        val r0 = LinearLayout(this)
        r0.orientation = LinearLayout.HORIZONTAL
        r0.addView(key("espaço", kw * 3 + Ui.dp(this, 8f)) { if (q.isNotEmpty() && !q.endsWith(" ")) { q += " "; catName = ""; changed() } })
        val bs = key("", kw * 3 + Ui.dp(this, 8f)) { if (q.isNotEmpty()) { q = q.dropLast(1); changed() } }
        bs.text = "⌫  apagar"
        r0.addView(bs)
        left.addView(r0)
        val chars = "abcdefghijklmnopqrstuvwxyz1234567890"
        var firstKey: View? = null
        var i = 0
        while (i < chars.length) {
            val rr = LinearLayout(this)
            rr.orientation = LinearLayout.HORIZONTAL
            for (j in i until minOf(i + 6, chars.length)) {
                val ch = chars[j]
                val kv = key(ch.toString(), kw) { q += ch; catName = ""; changed() }
                if (firstKey == null) firstKey = kv
                rr.addView(kv)
            }
            left.addView(rr)
            i += 6
        }
        val cl = LinearLayout(this)
        cl.orientation = LinearLayout.VERTICAL
        cl.setPadding(0, Ui.dp(this, 10f), 0, 0)
        for (c in cats) {
            val t = TextView(this)
            t.text = c.first
            t.textSize = 14f
            t.setTextColor(0xFFD8D8D8.toInt())
            t.setPadding(Ui.dp(this, 8f), Ui.dp(this, 6f), Ui.dp(this, 8f), Ui.dp(this, 6f))
            t.isFocusable = true
            t.isClickable = true
            t.setOnFocusChangeListener { v, f ->
                (v as TextView).setTextColor(if (f) Color.BLACK else 0xFFD8D8D8.toInt())
                v.background = Ui.rect(this, if (f) 0xFFFFFFFF.toInt() else 0, 4f)
            }
            t.setOnClickListener { catName = c.first; q = ""; queryTv.text = c.first; refreshResults() }
            cl.addView(t)
        }
        left.addView(cl)

        // teclado + categorias passam da altura da tela: ficam dentro de uma rolagem que acompanha o foco do controle
        left.setPadding(0, 0, 0, Ui.dp(this, 56f))
        val leftScroll = ScrollView(this)
        leftScroll.isVerticalScrollBarEnabled = false
        leftScroll.overScrollMode = View.OVER_SCROLL_NEVER
        leftScroll.addView(left, FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        row.addView(leftScroll, LinearLayout.LayoutParams(Ui.dp(this, 252f), Ui.MATCH))
        row.addView(right, LinearLayout.LayoutParams(0, Ui.MATCH, 1f).apply { leftMargin = Ui.dp(this@MainActivity, 18f) })
        ct.addView(row)
        refreshResults()
        val fk = firstKey
        fk?.post { fk.requestFocus() }
    }

    // ---------- configurações ----------
    private fun showSettings() {
        val tm = Store.trailerMode(this)
        val tl = when (tm) { 1 -> "SEM SOM"; 2 -> "COM SOM"; else -> "DESLIGADA (só imagem)" }
        val af = Store.antiFreeze(this)
        val items = arrayOf("Trocar de perfil", "Adicionar perfil", "Atualizar lista agora", "Renomear perfil atual",
            "Remover perfil atual", "Prévia em vídeo (trailer): $tl", "Controle dos pais", "Limpar histórico",
            "Anti-travas do player: " + (if (af) "LIGADO (nível " + (Store.antiLevel(this) + 1) + " de 3)" else "DESLIGADO"), sleepLabel(Session.info),
            if (Cloud.loggedIn(this)) "Conta: " + Cloud.email(this) + " (sincronizar / sair)" else "Conta: entrar ou criar conta", "Sobre")
        dlg().setTitle("Configurações").setItems(items) { _, w ->
            when (w) {
                0 -> showProfiles()
                1 -> showAddList(true, false)
                2 -> Session.info?.let { openList(it, true) }
                3 -> Session.info?.let { renameProfile(it) }
                4 -> Session.info?.let { removeProfile(it) }
                5 -> {
                    val nm = (tm + 1) % 3
                    Store.setTrailerMode(this, nm)
                    toast(when (nm) {
                        1 -> "Prévia SEM SOM ligada: o destaque, o cartão aberto e a tela do título tocam o trailer (quando a lista trouxer)."
                        2 -> "Prévia COM SOM ligada: o destaque, o cartão aberto e a tela do título tocam o trailer (quando a lista trouxer)."
                        else -> "Prévia desligada: só imagens."
                    })
                }
                6 -> parentalMenu()
                7 -> { Store.clearHist(this); if (homeShown) render(); toast("Histórico limpo") }
                8 -> {
                    Store.setAntiFreeze(this, !af)
                    if (!af) Store.setAntiLevel(this, 0)
                    toast(if (!af) "Anti-travas LIGADO: canais, filmes e séries guardam mais vídeo antes de tocar e, se travar, o player se reforça sozinho (abre um pouco mais devagar, trava menos)."
                    else "Anti-travas DESLIGADO: o player abre o mais rápido possível.")
                }
                9 -> Session.info?.let { sleepDialog(it) }
                10 -> showAccount()
                else -> dlg().setTitle("Dnet TV 2.2")
                    .setMessage("Player de listas IPTV. O app não traz canais nem conteúdo: você adiciona a sua própria lista." +
                        "\n\nID do aparelho: " + License.deviceId(this) +
                        (License.entry(this)?.let { if (it.validade.isNotEmpty()) "\nAtivo até " + License.formatDate(it.validade) else "" } ?: ""))
                    .setPositiveButton("OK", null).show()
            }
        }.show()
    }

    private fun askPin(title: String, ok: (String) -> Unit) {
        val e = EditText(this)
        e.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        e.hint = "PIN de 4 dígitos"
        e.setTextColor(Color.WHITE)
        dlg().setTitle(title).setView(e).setPositiveButton("OK") { _, _ -> ok(e.text.toString()) }
            .setNegativeButton("Cancelar", null).show()
    }

    private fun parentalMenu() {
        if (!Store.parentalOn(this)) {
            askPin("Crie um PIN (4 dígitos) para ligar") { pin ->
                if (pin.length == 4) {
                    Store.setPin(this, pin)
                    Store.setParental(this, true)
                    toast("Controle dos pais ligado: categorias adultas ficam escondidas")
                    Session.info?.let { openList(it) }
                } else toast("Use exatamente 4 dígitos")
            }
        } else {
            askPin("Digite o PIN para desligar") { pin ->
                if (pin == Store.pin(this)) {
                    Store.setParental(this, false)
                    toast("Controle dos pais desligado")
                    Session.info?.let { openList(it) }
                } else toast("PIN incorreto")
            }
        }
    }

    @Deprecated("Deprecated in Java")
    private var lastBackAt = 0L

    override fun onBackPressed() {
        if (blocked) { askExit(); return }
        if (homeShown && tab != 0) { tab = 0; render(true); return }
        // na escolha de perfil o VOLTAR nunca abre perfil: só segue para a saída
        if (!homeShown && !profilesShown && Session.catalog != null && Session.info != null) { showHome(); return }
        // na primeira tela: 1º VOLTAR avisa, 2º VOLTAR abre o menu de saída
        val now = SystemClock.elapsedRealtime()
        if (now - lastBackAt < 2500) { lastBackAt = 0L; askExit() }
        else {
            lastBackAt = now
            toast("Aperte VOLTAR de novo para sair")
        }
    }

    /** Menu de saída (VOLTAR duas vezes na primeira tela): vidro escuro, botões grandes e foco nítido no D-pad. */
    private fun askExit() {
        val d = android.app.Dialog(this)
        track(d)
        d.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.gravity = Gravity.CENTER_HORIZONTAL
        box.setPadding(Ui.dp(this, 32f), Ui.dp(this, 26f), Ui.dp(this, 32f), Ui.dp(this, 26f))
        box.background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xF2222A38.toInt(), 0xF20B0E14.toInt())).apply {
            cornerRadius = Ui.dp(this@MainActivity, 28f).toFloat()
            setStroke(Ui.dp(this@MainActivity, 1f).coerceAtLeast(1), 0x44FFFFFF)
        }
        box.elevation = Ui.dp(this, 24f).toFloat()
        val logo = ImageView(this)
        logo.setImageResource(R.drawable.logo_nav)
        logo.scaleType = ImageView.ScaleType.FIT_CENTER
        box.addView(logo, LinearLayout.LayoutParams(Ui.dp(this, 120f), Ui.dp(this, 34f)))
        val tt = Ui.text(this, "O que você quer fazer?", 22f, true, Color.WHITE)
        tt.gravity = Gravity.CENTER
        tt.setPadding(0, Ui.dp(this, 12f), 0, Ui.dp(this, 4f))
        box.addView(tt)
        val sub = Ui.text(this, "Escolha uma opção", 13f, false, 0xFF98A0B3.toInt())
        sub.gravity = Gravity.CENTER
        sub.setPadding(0, 0, 0, Ui.dp(this, 18f))
        box.addView(sub)
        fun opt(label: String, act: () -> Unit): TextView {
            val b = glassBtn(label) { d.dismiss(); act() }
            b.gravity = Gravity.CENTER_VERTICAL
            b.setPadding(Ui.dp(this, 22f), Ui.dp(this, 13f), Ui.dp(this, 22f), Ui.dp(this, 13f))
            box.addView(b, LinearLayout.LayoutParams(Ui.dp(this, 340f), Ui.WRAP).apply { topMargin = Ui.dp(this@MainActivity, 8f) })
            return b
        }
        val first = opt("Continuar no app") { }
        opt("Sair e deixar aberto") { moveTaskToBack(true) }
        opt("Fechar o app") { finishAffinity() }
        val wrap = FrameLayout(this)
        wrap.setPadding(Ui.dp(this, 24f), Ui.dp(this, 20f), Ui.dp(this, 24f), Ui.dp(this, 20f))
        wrap.addView(box, FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP))
        d.setContentView(wrap)
        d.setCancelable(true)
        d.window?.apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            setDimAmount(0.75f)
            setGravity(Gravity.CENTER)
        }
        d.show()
        first.requestFocus()
    }

    // ---------- trava anti-pulo: se o foco sair da fila sozinho depois de ◀ ▶, volta para a capa certa ----------
    private var lastRow: RecyclerView? = null
    private var lastRowPos = -1
    private var lastHorizKeyAt = 0L
    private var lastVertKeyAt = 0L
    private var restoringFocus = false

    private var lastFocusInRow = false

    private fun horizRecent(): Boolean {
        val now = System.currentTimeMillis()
        // ◀ ▶ foi a última tecla (e não houve ▲ ▼ há pouco, que também mexe o foco sozinho)
        return now - lastHorizKeyAt < 700 && lastHorizKeyAt > lastVertKeyAt && now - lastVertKeyAt > 450
    }

    private fun onFocusMoved(old: View?, nw: View?) {
        if (!homeShown || restoringFocus || !resumed || blocked) return
        val nrv = if (nw != null) rowRecyclerOf(nw) else null
        if (nw != null && nrv != null) {
            val prev = lastRow
            // com ◀ ▶ o foco nunca muda de fila: se caiu em outra, volta para a capa certa
            if (prev != null && nrv !== prev && lastFocusInRow && prev.isAttachedToWindow && horizRecent()) {
                restoreRowFocus()
                return
            }
            val item = nrv.findContainingItemView(nw)
            if (item != null) {
                val ps = nrv.getChildAdapterPosition(item)
                if (ps >= 0) { lastRow = nrv; lastRowPos = ps }
            }
            lastFocusInRow = true
            return
        }
        // o foco saiu das filas (menu do topo, destaque ou ficou sem foco) sem o usuário ter apertado ▲:
        // acontece quando a capa focada sai da tela durante a animação; devolve o foco para a capa
        if (lastFocusInRow && horizRecent()) {
            restoreRowFocus()
            return
        }
        lastFocusInRow = false
    }

    private fun restoreRowFocus() {
        val rv = lastRow ?: return
        val pos = lastRowPos
        if (pos < 0 || !rv.isAttachedToWindow) return
        restoringFocus = true
        var tries = 0
        fun attempt() {
            val lm = rv.layoutManager as? RowLayoutManager
            val v = lm?.findViewByPosition(pos)
            if (v != null && v.requestFocus()) {
                restoringFocus = false
                lastFocusInRow = true
                return
            }
            if (lm != null && tries == 0) rv.scrollToPosition(pos)
            if (++tries < 12 && rv.isAttachedToWindow) rv.postDelayed({ attempt() }, 16)
            else restoringFocus = false
        }
        rv.post { attempt() }
    }

    // ---------- setas dentro das filas: tratadas aqui, para o foco nunca pular para outro lugar ----------
    private fun rowRecyclerOf(v: View): RecyclerView? {
        var p = v.parent
        while (p != null) {
            if (p is RecyclerView && p.layoutManager is RowLayoutManager) return p
            p = p.parent
        }
        return null
    }

    private fun focusRowNear(vh: RecyclerView.ViewHolder?, cx: Int): Boolean {
        val row = vh as? PageAdapter.RowVH ?: return false
        return (row.list.layoutManager as? RowLayoutManager)?.focusNear(cx) ?: false
    }

    /** ▲ ▼ entre filas: vai para a capa da outra fila que está na mesma posição da tela. */
    private fun rowVertical(f: View, rowRv: RecyclerView, down: Boolean): Boolean {
        val page = pageRv ?: return false
        val ad = pageAd ?: return false
        var itemV: View = rowRv
        var p = itemV.parent
        while (p is View && p !== page) {
            itemV = p
            p = itemV.parent
        }
        if (p !== page) return false
        val pos = page.getChildAdapterPosition(itemV)
        if (pos < 0) return false
        val target = if (down) pos + 1 else pos - 1
        if (target < 0) return false
        if (target >= ad.itemCount) return true
        val loc = IntArray(2)
        f.getLocationOnScreen(loc)
        val cx = loc[0] + f.width / 2
        val vh = page.findViewHolderForAdapterPosition(target)
        if (vh == null) {
            page.scrollToPosition(target)
            focusRowWhenReady(target, cx, 0)
            return true
        }
        if (vh is PageAdapter.HeroVH) { vh.hero.playBtn.requestFocus(); return true }
        if (vh !is PageAdapter.RowVH) return false
        if (!focusRowNear(vh, cx)) focusRowWhenReady(target, cx, 0)
        return true
    }

    /** Espera a fila de destino ficar montada (poucos quadros) e só então passa o foco, sem deixar o foco "voltar". */
    private fun focusRowWhenReady(target: Int, cx: Int, tries: Int) {
        val page = pageRv ?: return
        val vh = page.findViewHolderForAdapterPosition(target)
        if (vh is PageAdapter.HeroVH) { vh.hero.playBtn.requestFocus(); return }
        if (vh != null && focusRowNear(vh, cx)) return
        if (tries < 14) page.postDelayed({ focusRowWhenReady(target, cx, tries + 1) }, 16)
    }

    private var guardRun: Runnable? = null

    /** Rede de segurança: ~150 ms depois de ◀ ▶, se o foco não está mais em nenhuma fila, devolve para a capa. */
    private fun guardFocus() {
        val rv = pageRv ?: return
        guardRun?.let { rv.removeCallbacks(it) }
        val r = Runnable {
            if (!homeShown || !resumed || blocked || restoringFocus) return@Runnable
            val f = currentFocus
            if (lastFocusInRow && horizRecent() && (f == null || rowRecyclerOf(f) == null)) restoreRowFocus()
        }
        guardRun = r
        rv.postDelayed(r, 150)
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val k = e.keyCode
        if (homeShown && pageRv != null &&
            (k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_DPAD_RIGHT ||
                k == KeyEvent.KEYCODE_DPAD_UP || k == KeyEvent.KEYCODE_DPAD_DOWN)) {
            val f = currentFocus
            if (e.action == KeyEvent.ACTION_DOWN) {
                if (k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_DPAD_RIGHT) lastHorizKeyAt = System.currentTimeMillis()
                else lastVertKeyAt = System.currentTimeMillis()
            }
            // sem foco nenhum (perdeu durante a animação): devolve para a última capa em vez de deixar pular para o topo
            if (f == null && (k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_DPAD_RIGHT) && lastRow != null) {
                if (e.action == KeyEvent.ACTION_DOWN) restoreRowFocus()
                return true
            }
            val rowRv = if (f != null) rowRecyclerOf(f) else null
            val lm = rowRv?.layoutManager as? RowLayoutManager
            if (f != null && rowRv != null && lm != null) {
                if (k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    if (e.action == KeyEvent.ACTION_DOWN) {
                        lm.move(f, k == KeyEvent.KEYCODE_DPAD_RIGHT)
                        guardFocus()
                    }
                    return true
                }
                if (e.action == KeyEvent.ACTION_DOWN && rowVertical(f, rowRv, k == KeyEvent.KEYCODE_DPAD_DOWN)) return true
            }
        }
        return super.dispatchKeyEvent(e)
    }
}
