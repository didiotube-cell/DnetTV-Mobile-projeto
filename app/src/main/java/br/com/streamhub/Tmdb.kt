package br.com.streamhub

import android.content.Context
import org.json.JSONObject
import java.net.URLEncoder

/** Chave (v3) da API do TMDB: https://www.themoviedb.org/settings/api. Sem chave, a prévia usa o trailer que a lista já trouxer. */
const val TMDB_API_KEY = "c5b00186b108c8bcd0e23ac5bd444f7e"

/** Arte do título no TMDB: banner sem texto, melhor banner qualquer e logo do título (caminhos do TMDB; "" se não houver). */
class TmdbArt(val backdrop: String, val anyBackdrop: String, val logo: String)

/** Capa (poster) e banner padrão do título no TMDB, vindos da própria busca (caminhos que começam com "/"; "" = não tem). */
class TmdbBasic(val id: Int, val poster: String, val backdrop: String)

/** Em alta na semana: cada posição é um título, com os nomes que ele tem (pt-BR e original), do mais popular para o menos. */
class Trending(val movies: List<List<String>>, val series: List<List<String>>)

/** Acha o trailer oficial no TMDB pelo nome limpo do título e guarda o resultado (memória + disco). */
object Tmdb {
    private const val TREND_PREFS = "tmdb_trending"
    private const val TREND_TTL = 12L * 3600_000L

    private fun parseTrend(s: String): Trending? = try {
        val o = JSONObject(s)
        fun lst(k: String): List<List<String>> {
            val a = o.optJSONArray(k) ?: return emptyList()
            return (0 until a.length()).map { i ->
                val b = a.getJSONArray(i)
                (0 until b.length()).map { b.getString(it) }
            }
        }
        Trending(lst("m"), lst("t"))
    } catch (e: Exception) { null }

    /**
     * Filmes e séries em alta (TMDB, semana). Bloqueante: chame fora da thread da tela.
     * Usa a cópia salva por 12 h; sem internet devolve a última cópia, mesmo velha.
     */
    fun trending(ctx: Context): Trending? {
        if (TMDB_API_KEY.isEmpty()) return null
        val sp = ctx.applicationContext.getSharedPreferences(TREND_PREFS, Context.MODE_PRIVATE)
        val saved = sp.getString("json", null)
        val ts = sp.getLong("ts", 0L)
        if (saved != null && System.currentTimeMillis() - ts < TREND_TTL) parseTrend(saved)?.let { return it }
        try {
            fun fetch(kind: String): org.json.JSONArray {
                val u = "https://api.themoviedb.org/3/trending/" + kind + "/week?language=pt-BR&api_key=" + TMDB_API_KEY
                return JSONObject(Net.getQuick(u)).optJSONArray("results") ?: org.json.JSONArray()
            }
            fun names(a: org.json.JSONArray, f1: String, f2: String): org.json.JSONArray {
                val out = org.json.JSONArray()
                for (i in 0 until a.length()) {
                    val o = a.optJSONObject(i) ?: continue
                    val n = org.json.JSONArray()
                    for (f in listOf(f1, f2)) { val v = o.optString(f); if (v.isNotEmpty()) n.put(v) }
                    if (n.length() > 0) out.put(n)
                }
                return out
            }
            val m = names(fetch("movie"), "title", "original_title")
            val t = names(fetch("tv"), "name", "original_name")
            if (m.length() > 0 || t.length() > 0) {
                val json = JSONObject().put("m", m).put("t", t).toString()
                sp.edit().putString("json", json).putLong("ts", System.currentTimeMillis()).apply()
                return parseTrend(json)
            }
        } catch (e: Exception) { }
        return saved?.let { parseTrend(it) }
    }

    private const val PREFS = "tmdb_trailers2"
    private val mem = HashMap<String, String>()
    private val waiting = HashMap<String, ArrayList<(String) -> Unit>>()

    private val bracket = Regex("""[\[\(\{][^\]\)\}]*[\]\)\}]""")
    private val lang = Regex("""^\s*[A-Za-z]{2,4}\s*\|\s*""")
    private val epTail = Regex("""(?i)\bs\d{1,2}\s?e\d{1,3}\b.*$|\btemporada\s*\d+.*$|\bs\d{1,2}\b\s*$""")
    private val junk = Regex(
        """(?i)\b(4k|uhd|fhd|hd|sd|hdr|hevc|x26[45]|h26[45]|1080p|720p|480p|2160p|web-?dl|web-?rip|blu-?ray|bdrip|dvdrip|hdtv|dual|dublado|dub|legendado|leg|nacional|pt-?br|multi|completo)\b"""
    )
    private val yearRx = Regex("""\b(19|20)\d{2}\b""")

    /** Tira ano, qualidade, idioma e tags do nome vindo da lista. Retorna (nome limpo, ano ou ""). */
    private val cleanCache = java.util.concurrent.ConcurrentHashMap<String, Pair<String, String>>()

    fun clean(raw: String): Pair<String, String> {
        cleanCache[raw]?.let { return it }
        val r = cleanNow(raw)
        if (cleanCache.size > 6000) cleanCache.clear()
        cleanCache[raw] = r
        return r
    }

    private fun cleanNow(raw: String): Pair<String, String> {
        val year = yearRx.findAll(raw).lastOrNull()?.value.orEmpty()
        var t = raw
        t = lang.replace(t, "")
        t = bracket.replace(t, " ")
        t = epTail.replace(t, " ")
        t = junk.replace(t, " ")
        val noYear = t.replace(yearRx, " ").replace(Regex("""\s+"""), " ").trim(' ', '-', '–', '|', '.', ':', '_')
        t = if (noYear.isNotEmpty()) noYear else t.replace(Regex("""\s+"""), " ").trim(' ', '-', '|', '_')
        return Pair(t, year)
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    /** Devolve na thread da interface o código do vídeo do YouTube ("" se não houver). */
    fun trailerId(ctx: Context, title: String, kind: Int, cb: (String) -> Unit) =
        trailerAll(ctx, title, kind) { cb(it.substringBefore(',')) }

    /** Como [trailerId], mas devolve até 3 códigos (o melhor primeiro): se o primeiro não puder ser embutido, o app tenta o próximo. */
    fun trailerIds(ctx: Context, title: String, kind: Int, cb: (List<String>) -> Unit) =
        trailerAll(ctx, title, kind) { cb(it.split(',').filter { k -> k.isNotEmpty() }) }

    private fun trailerAll(ctx: Context, title: String, kind: Int, cb: (String) -> Unit) {
        val (name, year) = clean(title)
        if (TMDB_API_KEY.isEmpty() || name.isEmpty()) { cb(""); return }
        val key = (if (kind == K_SERIES) "tv:" else "movie:") + name.lowercase() + ":" + year
        val app = ctx.applicationContext
        synchronized(mem) {
            val m = mem[key] ?: app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(key, null)?.also { mem[key] = it }
            if (m != null) { Net.ui.post { cb(m) }; return }
            val w = waiting[key]
            if (w != null) { w.add(cb); return }
            waiting[key] = arrayListOf(cb)
        }
        Net.extra.execute {
            var id = ""
            var ok = true
            try { id = lookup(name, year, kind == K_SERIES) } catch (e: Exception) { ok = false }
            val cbs: List<(String) -> Unit>
            synchronized(mem) {
                // falha de rede não fica guardada (tenta de novo depois); "sem trailer" fica
                if (ok) {
                    mem[key] = id
                    // só o que achou fica salvo no disco; "sem trailer" vale só nesta sessão (tenta de novo depois)
                    if (id.isNotEmpty()) app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(key, id).apply()
                }
                cbs = waiting.remove(key) ?: arrayListOf()
            }
            Net.ui.post { for (c in cbs) c(id) }
        }
    }

    // ---------- capa + banner (TMDB primeiro; a lista IPTV só entra se o TMDB não tiver) ----------
    private const val BASIC_PREFS = "tmdb_basic1"
    private const val NEG_TTL = 3L * 24 * 3600 * 1000   // "não achei" vale 3 dias
    private val basicMem = HashMap<String, TmdbBasic>()
    private val basicWaiting = HashMap<String, ArrayList<(TmdbBasic) -> Unit>>()
    private val noBasic = TmdbBasic(0, "", "")
    private val keyCache = java.util.concurrent.ConcurrentHashMap<String, String>()

    private fun keyOf(title: String, kind: Int): String {
        val ck = kind.toString() + "|" + title
        keyCache[ck]?.let { return it }
        val (name, year) = clean(title)
        val k = if (name.isEmpty()) "" else (if (kind == K_SERIES) "tv:" else "movie:") + name.lowercase() + ":" + year
        if (keyCache.size > 6000) keyCache.clear()
        keyCache[ck] = k
        return k
    }

    private fun str(o: JSONObject, k: String): String = if (o.isNull(k)) "" else o.optString(k)

    private fun parseBasic(sv: String): TmdbBasic? {
        if (sv.startsWith("-|")) {
            val ts = sv.substring(2).toLongOrNull() ?: 0L
            return if (System.currentTimeMillis() - ts < NEG_TTL) noBasic else null
        }
        val p = sv.split("|")
        return TmdbBasic(p.getOrElse(0) { "0" }.toIntOrNull() ?: 0, p.getOrElse(1) { "" }, p.getOrElse(2) { "" })
    }

    /** Só olha o que já está guardado (memória/disco), sem rede. null = ainda não sabemos; vazio = o TMDB não tem. */
    fun peekBasic(ctx: Context, title: String, kind: Int): TmdbBasic? {
        if (TMDB_API_KEY.isEmpty() || kind == K_LIVE) return noBasic
        val key = keyOf(title, kind)
        if (key.isEmpty()) return noBasic
        synchronized(basicMem) {
            basicMem[key]?.let { return it }
            val sv = ctx.applicationContext.getSharedPreferences(BASIC_PREFS, Context.MODE_PRIVATE).getString(key, null) ?: return null
            val b = parseBasic(sv) ?: return null
            basicMem[key] = b
            return b
        }
    }

    private fun storeBasic(app: Context, key: String, b: TmdbBasic) {
        synchronized(basicMem) {
            basicMem[key] = b
            val v = if (b.id == 0) "-|" + System.currentTimeMillis() else b.id.toString() + "|" + b.poster + "|" + b.backdrop
            app.getSharedPreferences(BASIC_PREFS, Context.MODE_PRIVATE).edit().putString(key, v).apply()
        }
    }

    /**
     * Devolve na thread da interface a capa e o banner do TMDB. Se a rede falhar, devolve "vazio" (a tela usa a imagem
     * da lista) sem guardar, para tentar de novo depois. [prio] 1 = o que está na tela agora, 0 = pré-carga.
     */
    fun basic(ctx: Context, title: String, kind: Int, prio: Int, cb: (TmdbBasic) -> Unit) {
        val got = peekBasic(ctx, title, kind)
        if (got != null) { Net.ui.post { cb(got) }; return }
        val key = keyOf(title, kind)
        val app = ctx.applicationContext
        synchronized(basicMem) {
            val w = basicWaiting[key]
            if (w != null) { w.add(cb); return }
            basicWaiting[key] = arrayListOf(cb)
        }
        val (name, year) = clean(title)
        Net.tmdb.execute(TmdbJob(prio) {
            var res: TmdbBasic? = peekBasic(app, title, kind)
            if (res == null) {
                res = try { fetchBasic(name, year, kind == K_SERIES).also { storeBasic(app, key, it) } } catch (e: Exception) { null }
            }
            val cbs: List<(TmdbBasic) -> Unit>
            synchronized(basicMem) { cbs = basicWaiting.remove(key) ?: arrayListOf() }
            val out = res ?: noBasic
            Net.ui.post { for (c in cbs) c(out) }
        })
    }

    private fun fetchBasic(name: String, year: String, tv: Boolean): TmdbBasic {
        val kind = if (tv) "tv" else "movie"
        val base = "https://api.themoviedb.org/3/"
        val yp = if (year.isEmpty()) "" else (if (tv) "&first_air_date_year=" else "&year=") + year
        val q = base + "search/" + kind + "?api_key=" + TMDB_API_KEY + "&language=pt-BR&include_adult=false&query=" + enc(name)
        var res = JSONObject(Net.getQuick(q + yp)).optJSONArray("results")
        if ((res == null || res.length() == 0) && yp.isNotEmpty()) res = JSONObject(Net.getQuick(q)).optJSONArray("results")
        if (res == null || res.length() == 0) return noBasic
        // o primeiro resultado que tenha capa
        var pick: JSONObject? = null
        for (i in 0 until minOf(5, res.length())) {
            val o = res.getJSONObject(i)
            if (str(o, "poster_path").isNotEmpty()) { pick = o; break }
        }
        val o = pick ?: res.getJSONObject(0)
        val id = o.optInt("id", 0)
        if (id == 0) return noBasic
        val poster = str(o, "poster_path")
        val back = str(o, "backdrop_path")
        return if (poster.isEmpty() && back.isEmpty()) noBasic else TmdbBasic(id, poster, back)
    }

    // ---------- arte (banner sem texto + logo) ----------
    private const val ART_PREFS = "tmdb_art1"
    private val artMem = HashMap<String, TmdbArt>()
    private val artWaiting = HashMap<String, ArrayList<(TmdbArt) -> Unit>>()
    private val noArt = TmdbArt("", "", "")

    /** Só olha a arte já guardada (memória/disco), sem rede. null = ainda não sabemos. */
    fun peekArt(ctx: Context, title: String, kind: Int): TmdbArt? {
        if (TMDB_API_KEY.isEmpty() || kind == K_LIVE) return noArt
        val key = keyOf(title, kind)
        if (key.isEmpty()) return noArt
        synchronized(artMem) {
            artMem[key]?.let { return it }
            val sv = ctx.applicationContext.getSharedPreferences(ART_PREFS, Context.MODE_PRIVATE).getString(key, null) ?: return null
            val p = sv.split("|")
            val m = TmdbArt(p.getOrElse(0) { "" }, p.getOrElse(1) { "" }, p.getOrElse(2) { "" })
            artMem[key] = m
            return m
        }
    }

    /** Devolve na thread da interface a arte do título (guardada em memória e disco). */
    fun art(ctx: Context, title: String, kind: Int, prio: Int = 1, cb: (TmdbArt) -> Unit) {
        val got = peekArt(ctx, title, kind)
        if (got != null) { Net.ui.post { cb(got) }; return }
        val key = keyOf(title, kind)
        val (name, year) = clean(title)
        val app = ctx.applicationContext
        synchronized(artMem) {
            val w = artWaiting[key]
            if (w != null) { w.add(cb); return }
            artWaiting[key] = arrayListOf(cb)
        }
        Net.tmdb.execute(TmdbJob(prio) {
            var a = noArt
            var ok = true
            try {
                var b = peekBasic(app, title, kind)
                if (b == null) {
                    b = fetchBasic(name, year, kind == K_SERIES)
                    storeBasic(app, key, b)
                }
                if (b.id != 0) a = fetchImages(b.id, kind == K_SERIES)
            } catch (e: Exception) { ok = false }
            val cbs: List<(TmdbArt) -> Unit>
            synchronized(artMem) {
                if (ok) {
                    artMem[key] = a
                    // só o que achou fica salvo no disco; "sem arte" vale só nesta sessão
                    if (a.backdrop.isNotEmpty() || a.anyBackdrop.isNotEmpty() || a.logo.isNotEmpty())
                        app.getSharedPreferences(ART_PREFS, Context.MODE_PRIVATE).edit()
                            .putString(key, a.backdrop + "|" + a.anyBackdrop + "|" + a.logo).apply()
                }
                cbs = artWaiting.remove(key) ?: arrayListOf()
            }
            val res = a
            Net.ui.post { for (c in cbs) c(res) }
        })
    }

    // ---------- prévia real de cada episódio (still do TMDB) ----------
    private const val STILL_PREFS = "tmdb_stills1"
    private val stillMem = HashMap<String, Map<Int, String>>()
    private val stillWaiting = HashMap<String, ArrayList<(Map<Int, String>) -> Unit>>()

    private fun parseStills(s: String): Map<Int, String> {
        val m = HashMap<Int, String>()
        for (p in s.split(";")) {
            val i = p.indexOf('=')
            if (i > 0) p.substring(0, i).toIntOrNull()?.let { m[it] = p.substring(i + 1) }
        }
        return m
    }

    /** Imagens (still) dos episódios da temporada: número do episódio -> caminho TMDB. Vazio se não houver. Resposta na thread da tela. */
    fun stills(ctx: Context, title: String, season: Int, cb: (Map<Int, String>) -> Unit) {
        if (TMDB_API_KEY.isEmpty() || title.isEmpty()) return
        val key = keyOf(title, K_SERIES) + "#" + season
        val app = ctx.applicationContext
        synchronized(stillMem) {
            stillMem[key]?.let { got -> Net.ui.post { cb(got) }; return }
            app.getSharedPreferences(STILL_PREFS, Context.MODE_PRIVATE).getString(key, null)?.let { sv ->
                val got = parseStills(sv)
                stillMem[key] = got
                Net.ui.post { cb(got) }
                return
            }
            val w = stillWaiting[key]
            if (w != null) { w.add(cb); return }
            stillWaiting[key] = arrayListOf(cb)
        }
        val (name, year) = clean(title)
        Net.tmdb.execute(TmdbJob(1) {
            var out: Map<Int, String> = emptyMap()
            var ok = true
            try {
                var b = peekBasic(app, title, K_SERIES)
                if (b == null) {
                    b = fetchBasic(name, year, true)
                    storeBasic(app, keyOf(title, K_SERIES), b)
                }
                if (b.id != 0) {
                    val o = JSONObject(Net.getQuick("https://api.themoviedb.org/3/tv/" + b.id + "/season/" + season + "?api_key=" + TMDB_API_KEY + "&language=pt-BR"))
                    val a = o.optJSONArray("episodes")
                    val m = HashMap<Int, String>()
                    if (a != null) for (i in 0 until a.length()) {
                        val e = a.getJSONObject(i)
                        val p = e.optString("still_path")
                        if (p.isNotEmpty() && p != "null") m[e.optInt("episode_number")] = p
                    }
                    out = m
                }
            } catch (e: Exception) { ok = false }
            val cbs: List<(Map<Int, String>) -> Unit>
            synchronized(stillMem) {
                if (ok) {
                    stillMem[key] = out
                    if (out.isNotEmpty()) app.getSharedPreferences(STILL_PREFS, Context.MODE_PRIVATE).edit()
                        .putString(key, out.entries.joinToString(";") { it.key.toString() + "=" + it.value }).apply()
                }
                cbs = stillWaiting.remove(key) ?: arrayListOf()
            }
            val res = out
            Net.ui.post { for (c in cbs) c(res) }
        })
    }

    private fun fetchImages(id: Int, tv: Boolean): TmdbArt {
        val kind = if (tv) "tv" else "movie"
        val base = "https://api.themoviedb.org/3/"
        val o = JSONObject(Net.getQuick(base + kind + "/" + id + "/images?api_key=" + TMDB_API_KEY + "&include_image_language=pt,en,null"))
        val bds = o.optJSONArray("backdrops")
        var textless = ""
        var textlessScore = -1.0
        var any = ""
        var anyScore = -1.0
        if (bds != null) for (i in 0 until bds.length()) {
            val b = bds.getJSONObject(i)
            val path = b.optString("file_path")
            if (path.isEmpty()) continue
            val ar = b.optDouble("aspect_ratio", 1.78)
            if (ar < 1.6 || ar > 1.95) continue   // só 16:9 (cabe no cartão sem cortar)
            val v = b.optDouble("vote_average", 0.0)
            val noLang = b.isNull("iso_639_1") || b.optString("iso_639_1").isEmpty()
            if (noLang && v > textlessScore) { textlessScore = v; textless = path }
            if (v > anyScore) { anyScore = v; any = path }
        }
        val lgs = o.optJSONArray("logos")
        var logo = ""
        var logoScore = -1.0
        if (lgs != null) for (i in 0 until lgs.length()) {
            val l = lgs.getJSONObject(i)
            val path = l.optString("file_path")
            if (path.isEmpty() || !path.endsWith(".png", true)) continue
            val lang = if (l.isNull("iso_639_1")) "" else l.optString("iso_639_1")
            val base0 = when (lang) { "pt" -> 30.0; "en" -> 20.0; "" -> 10.0; else -> -1.0 }
            if (base0 < 0) continue
            val sc = base0 + l.optDouble("vote_average", 0.0)
            if (sc > logoScore) { logoScore = sc; logo = path }
        }
        return TmdbArt(textless, any, logo)
    }

    /** Procura o trailer: nome completo e depois sem subtítulo; busca em pt-BR e en-US; vídeos em pt-BR e en-US. Devolve até 3 códigos separados por vírgula. */
    private fun lookup(name: String, year: String, tv: Boolean): String {
        val kind = if (tv) "tv" else "movie"
        val base = "https://api.themoviedb.org/3/"
        var netFail = false
        fun jget(url: String): JSONObject? = try { JSONObject(Net.getQuick(url)) } catch (e: Exception) { netFail = true; null }
        fun search(q: String, lg: String, withYear: Boolean): org.json.JSONArray? {
            val yp = if (!withYear || year.isEmpty()) "" else (if (tv) "&first_air_date_year=" else "&year=") + year
            return jget(base + "search/" + kind + "?api_key=" + TMDB_API_KEY + "&language=" + lg + "&query=" + enc(q) + yp)?.optJSONArray("results")
        }
        val names = ArrayList<String>()
        names.add(name)
        val short = name.substringBefore(":").substringBefore(" - ").trim()
        if (short.length >= 3 && short != name) names.add(short)
        val keys = LinkedHashSet<String>()
        loop@ for (nm in names) {
            for (lg in arrayOf("pt-BR", "en-US")) {
                var res = search(nm, lg, true)
                if ((res == null || res.length() == 0) && year.isNotEmpty()) res = search(nm, lg, false)
                if (res == null || res.length() == 0) continue
                // tenta os 5 primeiros resultados até achar um que tenha vídeo (em português e, se faltar, em inglês)
                for (i in 0 until minOf(5, res.length())) {
                    val tmdbId = res.getJSONObject(i).optInt("id", 0)
                    if (tmdbId == 0) continue
                    for (vl in arrayOf("pt-BR", "en-US")) {
                        val vj = jget(base + kind + "/" + tmdbId + "/videos?api_key=" + TMDB_API_KEY + "&language=" + vl + "&include_video_language=pt,en,null")
                        if (vj != null) keys.addAll(bestVideos(vj.optJSONArray("results")))
                        if (keys.isNotEmpty()) break@loop
                    }
                }
            }
        }
        // falha de rede sem nenhum resultado: não guarda "sem trailer" (tenta de novo depois)
        if (keys.isEmpty() && netFail) throw java.io.IOException("tmdb")
        return keys.take(3).joinToString(",")
    }

    /** Ordena os vídeos do YouTube: Trailer > Teaser > Clip > outros (um filme sem trailer oficial ainda toca algo). */
    private fun bestVideos(vids: org.json.JSONArray?): List<String> {
        if (vids == null) return emptyList()
        val scored = ArrayList<Pair<Int, String>>()
        for (i in 0 until vids.length()) {
            val v = vids.getJSONObject(i)
            if (v.optString("site") != "YouTube") continue
            val k = v.optString("key")
            if (k.isEmpty()) continue
            var s = when (v.optString("type")) { "Trailer" -> 20; "Teaser" -> 12; "Clip" -> 6; else -> 2 }
            if (v.optBoolean("official", false)) s += 5
            if (v.optString("iso_639_1") == "pt") s += 3
            scored.add(Pair(s, k))
        }
        return scored.sortedByDescending { it.first }.map { it.second }.distinct().take(3)
    }}
