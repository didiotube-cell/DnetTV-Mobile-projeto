package br.com.streamhub

import android.os.Handler
import android.os.Looper
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.PriorityBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Lista de clientes ativados (GitHub Gist). Cada chave é o ID do aparelho (DNET-XXXXXXXX). */
const val GIST_CLIENTES_URL = "https://gist.githubusercontent.com/didiotube-cell/17c39a1ddd416ad76926574430afea5a/raw/clientes.json"

const val UA = "Mozilla/5.0 (Linux; Android 11) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36"

/** Tarefa da fila [Net.tmdb]. */
class TmdbJob(val prio: Int, private val body: () -> Unit) : Runnable, Comparable<TmdbJob> {
    private val seq = counter.incrementAndGet()
    override fun run() = body()
    override fun compareTo(other: TmdbJob): Int =
        if (prio != other.prio) other.prio.compareTo(prio)
        else if (prio > 0) other.seq.compareTo(seq) else seq.compareTo(other.seq)
    companion object { private val counter = java.util.concurrent.atomic.AtomicLong() }
}

/** Resposta sem cache: o texto e a hora do servidor (0 se ele não informou). */
class Fresh(val body: String, val serverTime: Long)

object Net {
    val bg = Executors.newFixedThreadPool(3)
    /** Busca de banner, sinopse e trailer dos títulos (separada, para não esperar o resto). */
    val extra = Executors.newFixedThreadPool(5)
    /** Metadados/trailer do título em foco: threads rápidas e fila por prioridade (o item em foco passa na frente). */
    val meta = ThreadPoolExecutor(4, 4, 30L, TimeUnit.SECONDS, PriorityBlockingQueue<Runnable>()).apply { allowCoreThreadTimeOut(true) }
    /**
     * Consultas de capa/banner ao TMDB: fila por prioridade. O que o usuário está olhando agora (prio 1) passa na frente
     * e o mais novo primeiro; a pré-carga (prio 0) segue a ordem em que foi pedida.
     */
    val tmdb = ThreadPoolExecutor(6, 6, 30L, TimeUnit.SECONDS, PriorityBlockingQueue<Runnable>()).apply { allowCoreThreadTimeOut(true) }

    /** Downloads das partes da lista (ao vivo, filmes, séries...) em paralelo; pool próprio para nunca travar esperando outro. */
    val dl = Executors.newCachedThreadPool()

    /** Conferência da licença: fila própria, para nunca esperar atrás de download de lista. */
    val lic = Executors.newSingleThreadExecutor()
    val ui = Handler(Looper.getMainLooper())

    /** Baixa um texto seguindo redirecionamentos (inclusive de http para https). */
    fun get(start: String, connectMs: Int = 15000, readMs: Int = 60000): String {
        var u = start
        for (i in 0 until 6) {
            val con = URL(u).openConnection() as HttpURLConnection
            con.connectTimeout = connectMs
            con.readTimeout = readMs
            con.instanceFollowRedirects = false
            con.setRequestProperty("User-Agent", UA)
            val code = con.responseCode
            if (code in 300..399) {
                val loc = con.getHeaderField("Location")
                con.disconnect()
                if (loc == null) throw Exception("Redirecionamento inválido")
                u = URL(URL(u), loc).toString()
                continue
            }
            if (code !in 200..299) {
                con.disconnect()
                throw Exception("O servidor respondeu com erro $code")
            }
            try {
                return con.inputStream.bufferedReader().use { it.readText() }
            } finally {
                con.disconnect()
            }
        }
        throw Exception("Redirecionamentos demais")
    }

    /**
     * Baixa direto para o arquivo [dest] (sem montar o texto gigante na memória). Grava num .part e só troca ao terminar:
     * se a conexão cair, a cópia antiga continua intacta.
     */
    fun download(start: String, dest: java.io.File, connectMs: Int = 15000, readMs: Int = 60000) {
        var u = start
        for (i in 0 until 6) {
            val con = URL(u).openConnection() as HttpURLConnection
            con.connectTimeout = connectMs
            con.readTimeout = readMs
            con.instanceFollowRedirects = false
            con.setRequestProperty("User-Agent", UA)
            val code = con.responseCode
            if (code in 300..399) {
                val loc = con.getHeaderField("Location")
                con.disconnect()
                if (loc == null) throw Exception("Redirecionamento inválido")
                u = URL(URL(u), loc).toString()
                continue
            }
            if (code !in 200..299) {
                con.disconnect()
                throw Exception("O servidor respondeu com erro $code")
            }
            val tmp = java.io.File(dest.parentFile, dest.name + ".part")
            try {
                con.inputStream.use { ins -> tmp.outputStream().buffered(64 * 1024).use { out -> ins.copyTo(out, 64 * 1024) } }
                if (!tmp.renameTo(dest)) { tmp.copyTo(dest, true); tmp.delete() }
                return
            } catch (e: Exception) {
                tmp.delete()
                throw e
            } finally {
                con.disconnect()
            }
        }
        throw Exception("Redirecionamentos demais")
    }

    /** Para consultas pequenas (metadados, trailer): timeouts curtos, sem esperar um servidor lento. */
    fun getQuick(start: String): String = get(start, 6000, 8000)

    /**
     * GET sempre direto da rede (sem cache), seguindo redirecionamentos.
     * Usado na validação de ativação: devolve também a hora informada pelo servidor (cabeçalho Date).
     */
    fun getFresh(start: String): Fresh {
        var u = start
        for (i in 0 until 6) {
            val con = URL(u).openConnection() as HttpURLConnection
            con.connectTimeout = 6000
            con.readTimeout = 8000
            con.useCaches = false
            con.defaultUseCaches = false
            con.instanceFollowRedirects = false
            con.setRequestProperty("User-Agent", UA)
            con.setRequestProperty("Cache-Control", "no-cache, no-store, max-age=0")
            con.setRequestProperty("Pragma", "no-cache")
            val code = con.responseCode
            if (code in 300..399) {
                val loc = con.getHeaderField("Location")
                con.disconnect()
                if (loc == null) throw Exception("Redirecionamento inválido")
                u = URL(URL(u), loc).toString()
                continue
            }
            if (code !in 200..299) {
                con.disconnect()
                throw Exception("O servidor respondeu com erro $code")
            }
            try {
                val date = con.date
                val text = con.inputStream.bufferedReader().use { it.readText() }
                return Fresh(text, date)
            } finally {
                con.disconnect()
            }
        }
        throw Exception("Redirecionamentos demais")
    }

    /** Baixa o clientes.json do Gist (cache desativado; o parâmetro t evita cópia velha em CDN/proxy). */
    fun fetchClientes(): Fresh = getFresh(GIST_CLIENTES_URL + "?t=" + System.currentTimeMillis())
}
