package br.com.streamhub

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.util.TreeMap

object Loader {
    private val adult = Regex("adult|xxx|\\+18|18\\+|porn|sexo|erotic|er[óo]tic|hentai", RegexOption.IGNORE_CASE)
    private val epRegex = Regex("s\\d{1,2}\\s?e\\d{1,3}", RegexOption.IGNORE_CASE)

    /**
     * Validade da cópia salva da lista: dentro desse prazo o app só lê o arquivo local (abre na hora);
     * passou disso, abre com a cópia e atualiza em segundo plano. "Atualizar lista" ignora o prazo.
     */
    const val CACHE_TTL_MS = 30L * 60 * 1000

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun firstUrl(o: JSONObject, name: String): String {
        val a = o.optJSONArray(name)
        if (a != null) return if (a.length() > 0) a.optString(0) else ""
        val s = o.optString(name)
        return if (s == "null") "" else s
    }

    /** Extrai o código do vídeo do YouTube (aceita link ou só o código). */
    fun ytId(s: String): String {
        val t = s.trim()
        if (t.isEmpty() || t == "null") return ""
        if (!t.contains("/") && !t.contains("?")) return if (t.length in 8..16) t else ""
        return Regex("(?:v=|youtu\\.be/|embed/)([A-Za-z0-9_-]{6,15})").find(t)?.groupValues?.get(1) ?: ""
    }

    private fun cacheFile(c: Context, name: String) = File(c.filesDir, "cache_$name.txt")

    /** preferCache = só lê o que já foi salvo; senão busca na rede (e salva). */
    private fun res(c: Context, name: String, url: String, preferCache: Boolean): String? {
        val f = cacheFile(c, name)
        if (preferCache) return if (f.exists()) f.readText() else null
        return try {
            val t = if (url.startsWith("file:")) File(url.substring(5)).readText() else Net.get(url)
            f.writeText(t)
            t
        } catch (e: Exception) {
            if (f.exists()) f.readText() else throw e
        }
    }

    /**
     * Como [res], mas devolve o ARQUIVO (o download vai direto para o disco e é lido em fluxo, sem montar um texto de dezenas de MB).
     * preferCache = só usa a cópia salva (null se não houver).
     */
    private fun fileFor(c: Context, name: String, url: String, preferCache: Boolean): File? {
        val f = cacheFile(c, name)
        if (preferCache) return if (f.exists()) f else null
        return try {
            if (url.startsWith("file:")) File(url.substring(5)).copyTo(f, true) else Net.download(url, f)
            f
        } catch (e: Exception) {
            if (f.exists()) f else throw e
        }
    }

    /**
     * Lê um arquivo JSON que é uma lista de objetos, em fluxo (JsonReader): sem criar milhares de JSONObject.
     * Cada objeto vira um mapa campo -> texto (listas viram o 1º elemento; null vira vazio).
     */
    private fun forEachObj(f: File, cb: (HashMap<String, String>) -> Unit) {
        try {
            f.bufferedReader(Charsets.UTF_8, 64 * 1024).use { r ->
                val jr = android.util.JsonReader(r)
                jr.isLenient = true
                if (jr.peek() != android.util.JsonToken.BEGIN_ARRAY) throw JSONException("não é uma lista")
                jr.beginArray()
                while (jr.hasNext()) {
                    if (jr.peek() != android.util.JsonToken.BEGIN_OBJECT) { jr.skipValue(); continue }
                    val m = HashMap<String, String>(16)
                    jr.beginObject()
                    while (jr.hasNext()) {
                        val k = jr.nextName()
                        when (jr.peek()) {
                            android.util.JsonToken.STRING, android.util.JsonToken.NUMBER -> m[k] = jr.nextString()
                            android.util.JsonToken.BOOLEAN -> m[k] = jr.nextBoolean().toString()
                            android.util.JsonToken.NULL -> jr.nextNull()
                            android.util.JsonToken.BEGIN_ARRAY -> {
                                jr.beginArray()
                                var first = ""
                                var i = 0
                                while (jr.hasNext()) {
                                    if (i == 0 && jr.peek() == android.util.JsonToken.STRING) first = jr.nextString() else jr.skipValue()
                                    i++
                                }
                                jr.endArray()
                                m[k] = first
                            }
                            else -> jr.skipValue()
                        }
                    }
                    jr.endObject()
                    cb(m)
                }
                jr.endArray()
            }
        } catch (e: java.io.IOException) {
            throw JSONException(e.message ?: "JSON inválido")
        } catch (e: IllegalStateException) {
            throw JSONException(e.message ?: "JSON inválido")
        }
    }

    private fun catsOf(f: File?): HashMap<String, String> {
        val m = HashMap<String, String>()
        if (f == null) return m
        try { forEachObj(f) { o -> m[o["category_id"] ?: ""] = o["category_name"] ?: "" } } catch (e: Exception) { }
        return m
    }

    /** Há quanto tempo (ms) a lista foi baixada; Long.MAX_VALUE se ainda não há cópia salva. */
    fun cacheAgeMs(c: Context, info: ListInfo): Long {
        val f = cacheFile(c, info.id + (if (info.type == "xtream") "_ls" else "_m3u"))
        return if (f.exists()) System.currentTimeMillis() - f.lastModified() else Long.MAX_VALUE
    }

    fun base(info: ListInfo): String {
        var s = info.server.trim().trimEnd('/')
        if (!s.startsWith("http", true)) s = "http://$s"
        return s
    }

    fun api(info: ListInfo) = base(info) + "/player_api.php?username=" + enc(info.user) + "&password=" + enc(info.pass)

    fun build(c: Context, info: ListInfo, preferCache: Boolean): Catalog? {
        val cat = try {
            if (info.type == "xtream") buildXtream(c, info, preferCache) else buildM3u(c, info, preferCache)
        } catch (e: JSONException) {
            throw Exception("Resposta inválida do servidor. Confira o endereço, o usuário e a senha.")
        } ?: return null
        if (Store.parentalOn(c)) {
            val bad = HashMap<String, Boolean>()   // o regex roda uma vez por categoria, não uma vez por item
            for (l in listOf(cat.live, cat.movies, cat.series)) l.removeAll { bad.getOrPut(it.group) { adult.containsMatchIn(it.group) } }
        }
        dedupe(cat)
        cat.index()
        return cat
    }

    /**
     * Tira repetidos que o servidor/lista manda: o mesmo item duas vezes (mesma chave) e, em filmes e séries,
     * o mesmo título repetido dentro da mesma categoria. Canais ao vivo só perdem os idênticos.
     */
    private fun dedupe(cat: Catalog) {
        for (l in listOf(cat.live, cat.movies, cat.series)) {
            val keys = HashSet<String>()
            l.removeAll { !keys.add(it.key) }
        }
        for (l in listOf(cat.movies, cat.series)) {
            val seen = HashSet<String>()
            l.removeAll { it.title.isNotBlank() && !seen.add(it.group + "\u0000" + normTitle(it.title)) }
        }
    }

    private fun cats(t: String): HashMap<String, String> {
        val m = HashMap<String, String>()
        try {
            val a = JSONArray(t)
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                m[o.optString("category_id")] = o.optString("category_name")
            }
        } catch (e: Exception) { }
        return m
    }

    private fun buildXtream(c: Context, info: ListInfo, pc: Boolean): Catalog? {
        val b = base(info)
        val u = enc(info.user)
        val p = enc(info.pass)
        val a = api(info)
        // as 6 partes da lista (ao vivo, filmes, séries e suas categorias) baixam AO MESMO TEMPO, direto para o disco
        val parts = listOf("_ls" to "get_live_streams", "_lc" to "get_live_categories", "_vs" to "get_vod_streams",
            "_vc" to "get_vod_categories", "_ss" to "get_series", "_sc" to "get_series_categories")
        val files = arrayOfNulls<File>(parts.size)
        if (pc) {
            for ((i, pt) in parts.withIndex()) files[i] = fileFor(c, info.id + pt.first, "", true)
        } else {
            val futs = parts.map { pt ->
                Net.dl.submit(java.util.concurrent.Callable { fileFor(c, info.id + pt.first, "$a&action=" + pt.second, false) })
            }
            for (i in parts.indices) {
                try { files[i] = futs[i].get() }
                catch (e: java.util.concurrent.ExecutionException) { if (i == 0) throw (e.cause as? Exception ?: e) }   // sem a lista ao vivo: erro (como antes)
            }
        }
        val liveF = files[0] ?: return null
        val liveC = catsOf(files[1])
        val movC = catsOf(files[3])
        val serC = catsOf(files[5])
        val cat = Catalog()

        forEachObj(liveF) { o ->
            val id = o["stream_id"] ?: ""
            cat.live.add(Item(info.id + "|0|" + id, K_LIVE, id, o["name"] ?: "", o["stream_icon"] ?: "",
                liveC[o["category_id"] ?: ""] ?: "Sem categoria",
                "$b/live/$u/$p/$id.m3u8", epgId = o["epg_channel_id"] ?: ""))
        }
        files[2]?.let { f ->
            try {
                forEachObj(f) { o ->
                    val id = o["stream_id"] ?: ""
                    val ext = (o["container_extension"] ?: "").ifEmpty { "mp4" }
                    cat.movies.add(Item(info.id + "|1|" + id, K_MOVIE, id, o["name"] ?: "", o["stream_icon"] ?: "",
                        movC[o["category_id"] ?: ""] ?: "Sem categoria",
                        "$b/movie/$u/$p/$id.$ext", rating = o["rating"] ?: "",
                        added = o["added"]?.toLongOrNull() ?: 0L))
                }
            } catch (e: Exception) { }
        }
        files[4]?.let { f ->
            try {
                forEachObj(f) { o ->
                    val id = o["series_id"] ?: ""
                    val bd = o["backdrop_path"] ?: ""
                    cat.series.add(Item(info.id + "|2|" + id, K_SERIES, id, o["name"] ?: "", o["cover"] ?: "",
                        serC[o["category_id"] ?: ""] ?: "Sem categoria", "",
                        plot = o["plot"] ?: "", rating = o["rating"] ?: "", direct = false,
                        added = o["last_modified"]?.toLongOrNull() ?: 0L, backdrop = if (bd == "null") "" else bd))
                }
            } catch (e: Exception) { }
        }
        return cat
    }

    private fun buildM3u(c: Context, info: ListInfo, pc: Boolean): Catalog? {
        val f = fileFor(c, info.id + "_m3u", info.url, pc) ?: return null
        // lê linha a linha direto do arquivo (listas M3U passam de 50 MB): nunca monta o texto inteiro na memória
        return f.bufferedReader(Charsets.UTF_8, 64 * 1024).useLines { parseM3uLines(info.id, it) }
    }

    /** Valor de key="..." na linha (indexOf em vez de regex: ~10x mais rápido em listas com 100 mil itens). */
    private fun attr(line: String, key: String): String {
        val i = line.indexOf(key)
        if (i < 0) return ""
        val s = i + key.length
        val e = line.indexOf('"', s)
        return if (e < 0) "" else line.substring(s, e)
    }

    private const val A_LOGO = "tvg-logo=\""
    private const val A_GROUP = "group-title=\""
    private const val A_ID = "tvg-id=\""
    private const val A_NAME = "tvg-name=\""

    private fun classify(url: String, group: String, title: String, gflags: HashMap<String, Int>): Int {
        if (url.contains("/series/")) return K_SERIES
        // o que depende só da categoria é calculado uma vez por categoria (bit 1 = série, bit 2 = filme)
        val fl = gflags.getOrPut(group) {
            val g = group.lowercase()
            (if (g.contains("série") || g.contains("serie") || g.contains("temporada")) 1 else 0) or
                (if (g.contains("filme") || g.contains("movie") || g.contains("vod")) 2 else 0)
        }
        if ((fl and 1) != 0 || epRegex.containsMatchIn(title)) return K_SERIES
        if (url.contains("/movie/") || (fl and 2) != 0) return K_MOVIE
        return K_LIVE
    }

    fun parseM3u(listId: String, text: String): Catalog = parseM3uLines(listId, text.lineSequence())

    private fun parseM3uLines(listId: String, lines: Sequence<String>): Catalog {
        val cat = Catalog()
        val gflags = HashMap<String, Int>()
        var title = ""
        var logo = ""
        var group = ""
        var tvg = ""
        var n = 0
        for (raw in lines) {
            val line = raw.trim()
            if (line.startsWith("#EXTINF")) {
                title = line.substringAfterLast(",", "").trim()
                logo = attr(line, A_LOGO)
                group = attr(line, A_GROUP)
                tvg = attr(line, A_ID)
                if (title.isEmpty()) title = attr(line, A_NAME)
            } else if (line.isNotEmpty() && !line.startsWith("#")) {
                n++
                val kind = classify(line, group, title, gflags)
                val id = "h" + Integer.toHexString(line.hashCode())
                val x = Item(listId + "|" + kind + "|" + id, kind, id, title.ifEmpty { "Item $n" }, logo,
                    group.ifEmpty { "Sem categoria" }, line, epgId = tvg)
                when (kind) {
                    K_LIVE -> cat.live.add(x)
                    K_MOVIE -> cat.movies.add(x)
                    else -> cat.series.add(x)
                }
                title = ""; logo = ""; group = ""; tvg = ""
            }
        }
        return cat
    }

    // ---------- detalhes sob demanda ----------
    fun seriesInfo(info: ListInfo, item: Item, quick: Boolean = false): SeriesData {
        val url = api(info) + "&action=get_series_info&series_id=" + enc(item.id)
        val o = JSONObject(if (quick) Net.getQuick(url) else Net.get(url))
        val inf = o.optJSONObject("info")
        val plot = inf?.optString("plot").orEmpty().ifEmpty { item.plot }
        val poster = inf?.optString("cover").orEmpty().ifEmpty { item.poster }
        val b = base(info)
        val u = enc(info.user)
        val p = enc(info.pass)
        val seasons = TreeMap<Int, ArrayList<Episode>>()

        fun add(e: JSONObject, hint: Int) {
            val id = e.optString("id")
            if (id.isEmpty()) return
            val ext = e.optString("container_extension").ifEmpty { "mp4" }
            val ei = e.optJSONObject("info")
            val s = e.optInt("season", hint)
            seasons.getOrPut(s) { ArrayList() }.add(Episode(
                info.id + "|ep|" + id, e.optString("title").ifEmpty { "Episódio" }, "$b/series/$u/$p/$id.$ext",
                s, e.optInt("episode_num"), ei?.optString("movie_image").orEmpty(),
                ei?.optString("plot").orEmpty(), ei?.optString("duration").orEmpty()))
        }

        val eps = o.opt("episodes")
        if (eps is JSONObject) {
            val ks = eps.keys()
            while (ks.hasNext()) {
                val k = ks.next()
                val arr = eps.optJSONArray(k) ?: continue
                for (i in 0 until arr.length()) add(arr.getJSONObject(i), k.toIntOrNull() ?: 1)
            }
        } else if (eps is JSONArray) {
            for (s in 0 until eps.length()) {
                val arr = eps.optJSONArray(s) ?: continue
                for (i in 0 until arr.length()) add(arr.getJSONObject(i), s + 1)
            }
        }
        for (l in seasons.values) l.sortBy { it.num }
        val meta = listOf(inf?.optString("releaseDate").orEmpty().take(4), inf?.optString("genre").orEmpty())
            .filter { it.isNotEmpty() && it != "null" }.joinToString("  ·  ")
        val cast = inf?.optString("cast").orEmpty().let { if (it == "null") "" else it }
        val sd = SeriesData(plot, poster, seasons, inf?.let { firstUrl(it, "backdrop_path") }.orEmpty(),
            ytId(inf?.optString("youtube_trailer").orEmpty()), meta, cast)
        seriesCache[item.key] = sd
        return sd
    }

    fun vodInfo(info: ListInfo, item: Item): Extra {
        val o = JSONObject(Net.getQuick(api(info) + "&action=get_vod_info&vod_id=" + enc(item.id)))
        val i = o.optJSONObject("info") ?: return Extra("", "", "", "")
        val plot = i.optString("plot").ifEmpty { i.optString("description") }
        val meta = listOf(i.optString("releasedate"), i.optString("genre"), i.optString("duration"))
            .filter { it.isNotEmpty() && it != "null" }.joinToString("  ·  ")
        val bd = firstUrl(i, "backdrop_path").ifEmpty { i.optString("movie_image") }
        val cast = i.optString("cast").let { if (it == "null") "" else it }
        return Extra(if (plot == "null") "" else plot, bd, ytId(i.optString("youtube_trailer")), meta, cast)
    }

    val seriesCache = HashMap<String, SeriesData>()

    /** Prioridade dos pedidos de dados extras: segundo plano < cartão em foco < destaque. */
    const val BG = 0
    const val FOCUS = 1
    const val HERO = 2

    private val waiters = HashMap<String, ArrayList<() -> Unit>>()   // quem espera cada item
    private val started = HashSet<String>()                          // itens que já estão sendo baixados
    private val pending = ArrayList<ExtraJob>()                      // pedidos na fila, ainda não iniciados
    private val jobSeq = java.util.concurrent.atomic.AtomicLong()

    private class ExtraJob(val info: ListInfo, val item: Item, val prio: Int) : Runnable, Comparable<ExtraJob> {
        val seq = Loader.jobSeq.incrementAndGet()
        @Volatile var cancelled = false

        // maior prioridade primeiro; entre iguais, o pedido mais novo (o que o usuário olha agora)
        override fun compareTo(other: ExtraJob): Int =
            if (prio != other.prio) other.prio.compareTo(prio) else other.seq.compareTo(seq)

        override fun run() = Loader.runExtra(this)
    }

    private fun runExtra(j: ExtraJob) {
        val item = j.item
        val key = item.key
        synchronized(waiters) {
            pending.remove(j)
            if (j.cancelled) return
            if (item.extraLoaded || !started.add(key)) return
        }
        try {
            if (item.kind == K_MOVIE) {
                val e = vodInfo(j.info, item)
                if (e.backdrop.isNotEmpty()) item.backdrop = e.backdrop
                if (item.plot.isEmpty()) item.plot = e.plot
                if (e.trailer.isNotEmpty()) item.trailer = e.trailer
                item.meta = e.meta
                item.cast = e.cast
            } else {
                val sd = seriesCache[item.key] ?: seriesInfo(j.info, item, true)
                if (sd.backdrop.isNotEmpty() && item.backdrop.isEmpty()) item.backdrop = sd.backdrop
                if (item.plot.isEmpty()) item.plot = sd.plot
                if (sd.trailer.isNotEmpty()) item.trailer = sd.trailer
                item.meta = sd.meta
                item.cast = sd.cast
            }
        } catch (x: Exception) { }
        val cbs: List<() -> Unit>
        synchronized(waiters) {
            item.extraLoaded = true
            started.remove(key)
            cbs = waiters.remove(key)?.toList() ?: emptyList()
        }
        Net.ui.post { for (cb in cbs) cb() }
    }

    /**
     * Busca (uma vez) banner HD, sinopse, elenco e trailer de um filme ou série do Xtream e avisa quando chegar.
     * O item em foco passa na frente da fila; ao focar outro cartão, os pedidos antigos que ainda não começaram são cancelados.
     */
    fun ensureExtra(info: ListInfo, item: Item, prio: Int = BG, done: () -> Unit) {
        if (item.kind == K_LIVE || info.type != "xtream") { done(); return }
        val (now, job) = synchronized(waiters) {
            if (item.extraLoaded) Pair(true, null) else Pair(false, queueLocked(info, item, prio, done))
        }
        if (now) done()
        else if (job != null) Net.meta.execute(job)
    }

    /** Põe o pedido na fila (chamar com o lock de [waiters]). Devolve o job novo, ou null se já havia um igual ou melhor. */
    private fun queueLocked(info: ListInfo, item: Item, prio: Int, done: () -> Unit): ExtraJob? {
        if (prio == FOCUS) {
            // o usuário mudou de cartão: o que estava esperando na fila (menos o destaque) perde o sentido
            val iter = pending.iterator()
            while (iter.hasNext()) {
                val p = iter.next()
                if (p.prio < HERO) { p.cancelled = true; waiters.remove(p.item.key); iter.remove() }
            }
        }
        val w = waiters[item.key]
        if (w != null) {
            w.add(done)
            val q = pending.firstOrNull { it.item.key == item.key }
            if (q != null && q.prio < prio) {
                q.cancelled = true
                pending.remove(q)
                val nj = ExtraJob(info, item, prio)
                pending.add(nj)
                return nj
            }
            return null
        }
        waiters[item.key] = arrayListOf(done)
        val nj = ExtraJob(info, item, prio)
        pending.add(nj)
        return nj
    }

    /** Programa de agora e os próximos, com horário de início e fim (em segundos). */
    fun epgList(info: ListInfo, item: Item, limit: Int = 3): List<EpgNow> {
        val o = JSONObject(Net.get(api(info) + "&action=get_short_epg&stream_id=" + enc(item.id) + "&limit=" + limit))
        val a = o.optJSONArray("epg_listings") ?: return emptyList()
        val out = ArrayList<EpgNow>()
        for (i in 0 until a.length()) {
            val e = a.getJSONObject(i)
            val raw = e.optString("title")
            val t = try { String(Base64.decode(raw, Base64.DEFAULT), Charsets.UTF_8) } catch (x: Exception) { raw }
            var s = e.optString("start_timestamp").toLongOrNull() ?: 0L
            var en = e.optString("stop_timestamp").toLongOrNull() ?: 0L
            if (s == 0L) s = epgTs(e.optString("start"))
            if (en == 0L) en = epgTs(e.optString("end"))
            out.add(EpgNow(t.trim(), s, en))
        }
        return out
    }

    private fun epgTs(s: String): Long = try {
        java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).parse(s)!!.time / 1000
    } catch (x: Exception) { 0L }

    /** Guia de programação curto (agora e próximos) de um canal do Xtream. */
    fun epg(info: ListInfo, item: Item, limit: Int = 3): List<String> {
        val o = JSONObject(Net.get(api(info) + "&action=get_short_epg&stream_id=" + enc(item.id) + "&limit=" + limit))
        val a = o.optJSONArray("epg_listings") ?: return emptyList()
        val out = ArrayList<String>()
        for (i in 0 until a.length()) {
            val e = a.getJSONObject(i)
            val raw = e.optString("title")
            val title = try { String(Base64.decode(raw, Base64.DEFAULT), Charsets.UTF_8) } catch (x: Exception) { raw }
            val st = e.optString("start")
            val hh = if (st.length >= 16) st.substring(11, 16) else ""
            out.add((if (hh.isEmpty()) "" else "$hh  ") + title.trim())
        }
        return out
    }
}

/** Um programa do guia: título, início e fim em segundos (0 = não informado). */
class EpgNow(val title: String, val start: Long, val end: Long) {
    fun isNow(nowSec: Long): Boolean = start in 1..nowSec && end > nowSec
    fun progress(nowSec: Long): Int =
        if (start > 0 && end > start) (((nowSec - start).toFloat() / (end - start).toFloat()) * 1000f).toInt().coerceIn(0, 1000) else 0
}
