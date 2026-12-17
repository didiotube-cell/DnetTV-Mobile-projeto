package br.com.streamhub

const val K_LIVE = 0
const val K_MOVIE = 1
const val K_SERIES = 2

class Item(
    val key: String,
    val kind: Int,
    val id: String,
    val title: String,
    val poster: String,
    val group: String,
    val url: String,            // link direto (canal, filme, item de M3U); vazio para série do Xtream
    var plot: String = "",
    val rating: String = "",
    val epgId: String = "",
    val direct: Boolean = true, // false = série do Xtream (precisa buscar temporadas)
    val added: Long = 0L,
    var backdrop: String = ""
) {
    var trailer: String = ""
    var meta: String = ""
    var cast: String = ""
    var extraLoaded: Boolean = false
}

class Extra(val plot: String, val backdrop: String, val trailer: String, val meta: String, val cast: String = "")

class Episode(
    val key: String, val title: String, val url: String,
    val season: Int, val num: Int, val poster: String, val plot: String, val duration: String
)

class SeriesData(
    val plot: String, val poster: String, val seasons: Map<Int, List<Episode>>,
    val backdrop: String = "", val trailer: String = "",
    val meta: String = "", val cast: String = ""
)

class ListInfo(
    val id: String, var name: String, val type: String,
    var server: String, var user: String, var pass: String, var url: String,
    var avatar: Int = 0,
    var photo: String = "",
    var pin: String = ""
)

/** Título normalizado (sem acento, caixa, espaços e pontuação) para achar o mesmo filme repetido. */
fun normTitle(s: String): String {
    val d = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD)
    val sb = StringBuilder(d.length)
    for (ch in d) if (ch.isLetterOrDigit()) sb.append(ch.lowercaseChar())
    return sb.toString()
}

class Catalog {
    val live = ArrayList<Item>()
    val movies = ArrayList<Item>()
    val series = ArrayList<Item>()
    val byKey = HashMap<String, Item>()

    fun all(kind: Int): List<Item> = when (kind) {
        K_LIVE -> live
        K_MOVIE -> movies
        else -> series
    }

    /** Os 40 mais novos (filmes + séries): calculado uma vez por catálogo, não a cada troca de aba. */
    val recent: List<Item> by lazy {
        val seen = HashSet<String>()
        (movies + series).sortedByDescending { it.added }.filter { seen.add(it.kind.toString() + normTitle(it.title)) }.take(40)
    }

    private val grp = HashMap<Int, LinkedHashMap<String, ArrayList<Item>>>()

    /** Itens de [kind] agrupados por categoria (na ordem da lista), montado uma vez. */
    fun groups(kind: Int): LinkedHashMap<String, ArrayList<Item>> = grp.getOrPut(kind) {
        val m = LinkedHashMap<String, ArrayList<Item>>()
        for (x in all(kind)) m.getOrPut(x.group) { ArrayList() }.add(x)
        m
    }

    fun index() {
        byKey.clear()
        for (l in listOf(live, movies, series)) for (x in l) byKey[x.key] = x
    }
}

class Hist(
    val key: String, val title: String, val poster: String, val url: String,
    val kind: Int, val pos: Long, val dur: Long, val time: Long,
    val series: String = ""
)

object Session {
    var catalog: Catalog? = null
    var info: ListInfo? = null
    var pendingTab = -1   // -2 = abrir configurações
    var dirty = false     // histórico mudou
    var queue: List<Episode> = emptyList()   // episódios da série em reprodução
    var queueTitle = ""
    var queuePoster = ""
    var queueKey = ""
    val newKeys = HashSet<String>()   // títulos adicionados recentemente (selo)

    private var nFor: Catalog? = null
    private var nMap = HashMap<String, Int>()

    /** Número do canal (posição na lista de canais ao vivo, começando em 1). */
    fun liveNumber(key: String): Int {
        val c = catalog ?: return 0
        if (nFor !== c) {
            val m = HashMap<String, Int>()
            for ((i, x) in c.live.withIndex()) m[x.key] = i + 1
            nMap = m
            nFor = c
        }
        return nMap[key] ?: 0
    }

    private var gFor: Catalog? = null
    private var gCache: List<Pair<String, List<Item>>> = emptyList()

    /** Canais ao vivo agrupados por categoria (a primeira é "Todos os canais"). */
    fun liveGroups(): List<Pair<String, List<Item>>> {
        val c = catalog ?: return emptyList()
        if (gFor !== c) {
            val m = LinkedHashMap<String, ArrayList<Item>>()
            for (x in c.live) m.getOrPut(x.group) { ArrayList() }.add(x)
            val out = ArrayList<Pair<String, List<Item>>>()
            out.add(Pair("Todos os canais", c.live))
            for ((k, v) in m) out.add(Pair(k, v))
            gCache = out
            gFor = c
        }
        return gCache
    }
}
