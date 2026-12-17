package br.com.streamhub

import android.content.Context
import coil.imageLoader
import coil.request.ImageRequest

/** Escolhe o tamanho certo de cada imagem: capas leves e banners em HD. */
object Img {
    private val tmdb = Regex("(image\\.tmdb\\.org/t/p/)[^/]+/")

    private fun isTmdb(u: String) = u.contains("image.tmdb.org/t/p/")

    /** TVs/boxes de tela menor não precisam da capa grande: w185 baixa e decodifica bem mais rápido. */
    private val cardSize: String by lazy {
        val d = android.content.res.Resources.getSystem().displayMetrics.density
        if (d * 108f <= 240f) "w185" else "w342"
    }

    /** Capa de cartão: leve e rápida. */
    fun card(u: String): String = if (isTmdb(u)) tmdb.replace(u, "\$1" + cardSize + "/") else u

    /** Miniatura de episódio. */
    fun thumb(u: String): String = if (isTmdb(u)) tmdb.replace(u, "\$1w300/") else u

    /** Imagem do cartão aberto (banner de tamanho médio). */
    fun back(u: String): String = if (isTmdb(u)) tmdb.replace(u, "\$1w780/") else u

    /** Banner grande (destaque e tela do título): HD. */
    fun hd(u: String, isBackdrop: Boolean): String =
        if (isTmdb(u)) tmdb.replace(u, if (isBackdrop) "\$1w1280/" else "\$1w780/") else u

    /** Capa do TMDB (caminho que começa com "/") no tamanho leve de cartão. */
    fun tmdbCard(path: String): String = "https://image.tmdb.org/t/p/" + cardSize + path

    /** Banner do TMDB em [size] (w300, w780, w1280). */
    fun tmdbBack(path: String, size: String): String = "https://image.tmdb.org/t/p/" + size + path

    /** Banner (16:9) e logo do título vindos do TMDB (caminho começa com "/"). */
    fun artBack(path: String): String = "https://image.tmdb.org/t/p/w780" + path
    fun artLogo(path: String): String = "https://image.tmdb.org/t/p/w300" + path
    fun artLogoBig(path: String): String = "https://image.tmdb.org/t/p/w500" + path

    /** Logo (arte do nome) do filme/série no TMDB. [cb] só é chamado se existir, na thread da tela, com o link da imagem. */
    fun titleLogo(c: Context, title: String, kind: Int, cb: (String) -> Unit) {
        if (title.isEmpty() || kind == K_LIVE) return
        val pa = Tmdb.peekArt(c, title, kind)
        if (pa != null) { if (pa.logo.isNotEmpty()) cb(artLogoBig(pa.logo)); return }
        Tmdb.art(c, title, kind) { a -> if (a.logo.isNotEmpty()) cb(artLogoBig(a.logo)) }
    }

    /** Pré-carga das capas dos cartões: pergunta ao TMDB (fila de baixa prioridade) e já baixa a imagem. */
    fun prefetchCards(c: Context, cards: List<Card>, w: Int, h: Int) {
        val app = c.applicationContext
        for (cd in cards) {
            if (cd.kind == K_LIVE) continue
            val t = cardTitle(cd)
            val k = cardKind(cd)
            Tmdb.basic(app, t, k, 0) { b ->
                val u = if (b.poster.isNotEmpty()) tmdbCard(b.poster) else if (cd.poster.isNotEmpty()) card(cd.poster) else ""
                if (u.isNotEmpty()) app.imageLoader.enqueue(ImageRequest.Builder(app).data(u).size(w, h).allowRgb565(true).build())
            }
        }
    }

    // banners/logos que já terminaram de baixar e decodificar (estão na memória): entram no cartão na mesma hora, sem atraso
    private val warmed = HashSet<String>()

    fun isWarm(u: String): Boolean = u.isNotEmpty() && warmed.contains(u)

    /** Baixa e decodifica a imagem em segundo plano no tamanho em que o cartão vai usar. */
    fun warm(c: Context, u: String, w: Int, h: Int) {
        if (u.isEmpty()) return
        val app = c.applicationContext
        app.imageLoader.enqueue(ImageRequest.Builder(app).data(u).size(w, h).listener(onSuccess = { _, _ ->
            if (warmed.size > 400) warmed.clear()
            warmed.add(u)
        }).build())
    }

    /**
     * Chamado assim que o app abre (antes mesmo da conferência de ativação): baixa e decodifica as fotos dos perfis
     * e deixa em disco o fundo de prévia de cada perfil, para a tela "Escolha um perfil" aparecer já completa.
     */
    fun warmProfiles(c: Context) {
        val app = c.applicationContext
        val lists = try { Store.lists(app) } catch (e: Exception) { return }
        val hist = try { Store.history(app) } catch (e: Exception) { emptyList() }
        for (info in lists) {
            if (info.photo.isNotEmpty())
                app.imageLoader.enqueue(ImageRequest.Builder(app).data(info.photo).size(160, 160).build())
            val h = hist.firstOrNull { it.key.startsWith(info.id + "|") } ?: continue
            val tk = h.title.substringBefore(" – ")
            Tmdb.basic(app, tk, h.kind, 0) { b ->
                val u = when {
                    b.backdrop.isNotEmpty() -> tmdbBack(b.backdrop, "w1280")
                    b.poster.isNotEmpty() -> tmdbBack(b.poster, "w780")
                    h.poster.isNotEmpty() -> hd(h.poster, false)
                    else -> ""
                }
                if (u.isNotEmpty()) app.imageLoader.enqueue(
                    ImageRequest.Builder(app).data(u).memoryCachePolicy(coil.request.CachePolicy.DISABLED).build())
            }
        }
    }

    /** Já baixa as imagens para aparecerem na hora. */
    fun prefetch(c: Context, urls: List<String>, w: Int, h: Int) {
        for (u in urls) {
            if (u.isEmpty()) continue
            c.imageLoader.enqueue(ImageRequest.Builder(c).data(card(u)).size(w, h).build())
        }
    }
}
