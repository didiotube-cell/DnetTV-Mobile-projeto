package br.com.streamhub

import androidx.media3.exoplayer.ExoPlayer

/**
 * Entrega o player da prévia (aba Canais) para a tela cheia sem recarregar o canal:
 * a prévia oferece o ExoPlayer já tocando e o PlayerActivity o adota em vez de criar outro.
 */
object PlayerHandoff {
    private var p: ExoPlayer? = null
    private var url: String = ""

    fun offer(player: ExoPlayer, url: String) {
        clear()
        p = player
        this.url = url
    }

    /** Pega o player oferecido se for do mesmo link; senão devolve null (o chamador cria o seu). */
    fun take(url: String): ExoPlayer? {
        val x = p
        if (x != null && this.url == url) {
            p = null
            this.url = ""
            return x
        }
        return null
    }

    // ---- volta da tela cheia para a prévia: o player continua tocando, sem recarregar ----
    private var bp: ExoPlayer? = null
    private var bKey: String = ""
    private var bUrl: String = ""

    fun giveBack(player: ExoPlayer, key: String, url: String) {
        bp?.release()
        bp = player
        bKey = key
        bUrl = url
    }

    /** Devolve (player, chave do canal, link) se a tela cheia deixou o player para a prévia; senão null. */
    fun takeBack(): Triple<ExoPlayer, String, String>? {
        val x = bp ?: return null
        val r = Triple(x, bKey, bUrl)
        bp = null; bKey = ""; bUrl = ""
        return r
    }

    fun clearBack() {
        bp?.release()
        bp = null; bKey = ""; bUrl = ""
    }

    /** Descarta uma oferta que ninguém pegou (evita player vazando). */
    fun clear() {
        p?.release()
        p = null
        url = ""
    }
}
