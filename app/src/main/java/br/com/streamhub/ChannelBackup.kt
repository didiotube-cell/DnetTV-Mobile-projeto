package br.com.streamhub

import java.text.Normalizer
import java.util.Locale

/**
 * Acha o mesmo canal em outra fonte da lista (link reserva): compara o nome-base normalizado,
 * sem qualidade (FHD, HD, SD, 4K, H265...), sem [ALT]/[RESERVA]/(backup), sem prefixo de país ("BR:", "BR |")
 * e sem número de SERVIDOR (SRV2, Server 2, S2, "#2", "alt 2"). Número solto no fim do nome é do canal
 * (Telecine 2, Sport TV 3, HBO 2) e por isso NÃO é removido.
 */
object ChannelBackup {
    private val brackets = Regex("""[\[\(\{][^\]\)\}]*[\]\)\}]""")
    private val countryPrefix = Regex("""^\s*[a-z]{2,3}\s*[:|\-]+\s*""")
    private val quality = Regex(
        """\b(fhd|uhd|qhd|4k|8k|hd|sd|hevc|h\.?26[45]|x26[45]|1080p?|720p?|480p?|2160p?|60\s?fps|50\s?fps|raw|alt|alternativo|alternativa|reserva|backup|bkp)\b"""
    )
    private val server = Regex("""\b(srv|server|servidor|sv|s|alt|backup|reserva|link|fonte|src)\s*#?\s*\d+\b|#\s*\d+\b""")
    private val junk = Regex("""[^a-z0-9 ]""")

    private var mapFor: Catalog? = null
    private var mapSize = -1
    private var map: Map<String, List<Item>> = emptyMap()

    /** Nome-base de um canal, sem acento, minúsculo e sem os sufixos de qualidade/servidor. */
    fun baseName(title: String): String {
        var s = Normalizer.normalize(title, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase(Locale.ROOT)
        s = brackets.replace(s, " ")
        s = countryPrefix.replace(s, "")
        s = server.replace(s, " ")
        s = quality.replace(s, " ")
        s = junk.replace(s, " ")
        return s.trim().replace(Regex("\\s+"), " ")
    }

    private fun index(cat: Catalog): Map<String, List<Item>> {
        if (mapFor !== cat || mapSize != cat.live.size) {
            val m = HashMap<String, ArrayList<Item>>()
            for (x in cat.live) {
                val k = baseName(x.title)
                if (k.length >= 2) m.getOrPut(k) { ArrayList() }.add(x)
            }
            map = m
            mapSize = cat.live.size
            mapFor = cat
        }
        return map
    }

    /** Próximo link reserva do mesmo canal que ainda não foi tentado (chaves em [tried]); null se não há mais nenhum. */
    fun next(cat: Catalog?, current: Item?, tried: Set<String>): Item? {
        if (cat == null || current == null) return null
        val list = index(cat)[baseName(current.title)] ?: return null
        val usedUrls = HashSet<String>()
        for (k in tried) cat.byKey[k]?.let { usedUrls.add(it.url) }
        usedUrls.add(current.url)
        return list.firstOrNull { it.key !in tried && it.url.isNotEmpty() && it.url !in usedUrls }
    }
}
