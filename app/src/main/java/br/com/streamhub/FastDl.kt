package br.com.streamhub

import android.content.Context
import android.net.Uri
import android.os.Environment
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Downloader rápido do celular: divide o arquivo em blocos de 8 MB e baixa vários blocos ao mesmo tempo
 * (várias conexões HTTP com "Range"). O DownloadManager do Android usa UMA conexão só, e a maioria dos
 * servidores IPTV limita a velocidade por conexão — com 6 conexões o download costuma ficar 3 a 6x mais rápido.
 *
 * - Até 2 arquivos ao mesmo tempo; os outros esperam na fila (status 1).
 * - Se o servidor não aceitar "Range", baixa com uma conexão só. Se recusar conexões extras (403/429/458...),
 *   as conexões que sobraram terminam o serviço (diminui a paralelização sozinho).
 * - Mesma interface do DownloadManager para o HTML: status 1/2/8/16, bytes feitos/total, caminho file://.
 */
object FastDl {
    const val UA = "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36 VLC/3.0.20"
    private const val CONN = 6
    private const val BLOCK = 8L * 1024 * 1024
    private const val MIN_PARALLEL = 8L * 1024 * 1024

    class Job(val id: String, val url: String, val file: File) {
        @Volatile var status = 1          // 1 na fila, 2 baixando, 8 concluído, 16 falhou
        @Volatile var total = 0L
        @Volatile var reason = 0
        @Volatile var cancelled = false
        val done = AtomicLong(0)
    }

    private class HttpErr(val code: Int) : IOException("HTTP $code")
    private class Cancelled : IOException("cancelado")
    private class Conn(val c: HttpURLConnection, val url: String)
    private class Probe(val url: String, val total: Long, val ranges: Boolean)

    private val jobs = ConcurrentHashMap<String, Job>()
    private val failedUrls: MutableSet<String> = Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())
    private val pool = Executors.newFixedThreadPool(2)
    private val seq = AtomicInteger(0)

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("fastdl", Context.MODE_PRIVATE)

    private fun save(ctx: Context, j: Job) {
        try {
            val st = if (j.status == 8) 8 else j.status
            prefs(ctx).edit().putString(j.id, "$st|${j.total}|${Uri.fromFile(j.file)}").apply()
        } catch (_: Exception) {}
    }

    fun hasFailed(url: String): Boolean = failedUrls.contains(url)

    fun active(): List<Job> = jobs.values.filter { it.status == 1 || it.status == 2 }

    /** Começa (ou enfileira) um download. Devolve o id ("f...") usado depois em info()/remove(). */
    fun start(ctx: Context, url: String, name: String): String {
        val app = ctx.applicationContext
        val dir = app.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: app.filesDir
        dir.mkdirs()
        val id = "f" + System.currentTimeMillis() + "x" + seq.incrementAndGet()
        val j = Job(id, url, File(dir, name))
        jobs[id] = j
        save(app, j)
        pool.execute { run(app, j) }
        return id
    }

    fun remove(ctx: Context, id: String) {
        val j = jobs.remove(id)
        if (j != null) {
            j.cancelled = true
            try { j.file.delete() } catch (_: Exception) {}
        } else {
            // download concluído em uma sessão anterior: apaga o arquivo pelo caminho guardado
            try {
                val s = prefs(ctx).getString(id, null)
                val p = s?.split("|", limit = 3)?.getOrNull(2)
                val path = if (p != null) Uri.parse(p).path else null
                if (path != null) File(path).delete()
            } catch (_: Exception) {}
        }
        try { prefs(ctx).edit().remove(id).apply() } catch (_: Exception) {}
    }

    /** {"status":1|2|8|16,"done":bytes,"total":bytes,"path":"file://...","reason":código} */
    fun info(ctx: Context, id: String): String {
        val o = JSONObject()
        try {
            val j = jobs[id]
            if (j != null) {
                o.put("status", j.status)
                o.put("done", j.done.get())
                o.put("total", j.total)
                o.put("path", if (j.status == 8) Uri.fromFile(j.file).toString() else "")
                o.put("reason", j.reason)
            } else {
                val s = prefs(ctx).getString(id, null)
                if (s != null) {
                    val a = s.split("|", limit = 3)
                    val st = a.getOrNull(0)?.toIntOrNull() ?: 16
                    val total = a.getOrNull(1)?.toLongOrNull() ?: 0L
                    val path = a.getOrNull(2) ?: ""
                    val exists = path.isNotEmpty() && File(Uri.parse(path).path ?: "").exists()
                    if (st == 8 && exists) {
                        o.put("status", 8); o.put("done", total); o.put("total", total); o.put("path", path)
                    } else {
                        // o app foi fechado no meio do download (ou o arquivo foi apagado): precisa baixar de novo
                        o.put("status", 16); o.put("done", 0); o.put("total", total); o.put("path", ""); o.put("reason", 0)
                    }
                }
            }
        } catch (_: Exception) {}
        return o.toString()
    }

    // ------------------------------------------------------------------ execução

    private fun run(ctx: Context, j: Job) {
        try {
            if (j.cancelled) throw Cancelled()
            j.status = 2
            val p = probe(j.url)
            j.total = if (p.total > 0) p.total else 0L
            val free = j.file.parentFile?.usableSpace ?: Long.MAX_VALUE
            if (p.total > 0 && free < p.total + 64L * 1024 * 1024) {
                j.reason = 1006
                throw IOException("sem espaço")
            }
            if (p.ranges && p.total >= MIN_PARALLEL) parallel(j, p) else single(j, p)
            if (j.cancelled) throw Cancelled()
            if (j.total <= 0L) j.total = j.done.get()
            j.done.set(j.total)
            j.status = 8
        } catch (e: Exception) {
            j.status = 16
            try { j.file.delete() } catch (_: Exception) {}
            if (!j.cancelled) {
                if (j.reason == 0 && e is HttpErr) j.reason = e.code
                failedUrls.add(j.url)   // na próxima tentativa deste link usa o DownloadManager
            }
        } finally {
            save(ctx, j)
        }
    }

    private fun open(start: String, range: String?): Conn {
        var cur = start
        for (i in 0..7) {
            val c = URL(cur).openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = 15000
            c.readTimeout = 30000
            c.setRequestProperty("User-Agent", UA)
            c.setRequestProperty("Accept", "*/*")
            c.setRequestProperty("Accept-Encoding", "identity")
            if (range != null) c.setRequestProperty("Range", range)
            val code = c.responseCode
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                val loc = c.getHeaderField("Location")
                c.disconnect()
                if (loc.isNullOrEmpty()) throw IOException("redirecionamento inválido")
                cur = URL(URL(cur), loc).toString()
                continue
            }
            return Conn(c, cur)
        }
        throw IOException("redirecionamentos demais")
    }

    /** Pede só o primeiro byte para descobrir o tamanho total, se o servidor aceita Range e o endereço final. */
    private fun probe(url: String): Probe {
        val cn = open(url, "bytes=0-0")
        try {
            val code = cn.c.responseCode
            if (code == 206) {
                val cr = cn.c.getHeaderField("Content-Range") ?: ""
                val tot = cr.substringAfter('/', "").trim().toLongOrNull() ?: -1L
                return Probe(cn.url, tot, tot > 0)
            }
            if (code == 200) {
                val len = cn.c.getHeaderField("Content-Length")?.trim()?.toLongOrNull() ?: -1L
                return Probe(cn.url, len, false)
            }
            throw HttpErr(code)
        } finally {
            cn.c.disconnect()
        }
    }

    private fun single(j: Job, p: Probe) {
        val cn = open(p.url, null)
        try {
            val code = cn.c.responseCode
            if (code != 200) throw HttpErr(code)
            if (p.total <= 0L) {
                val l = cn.c.getHeaderField("Content-Length")?.trim()?.toLongOrNull() ?: 0L
                if (l > 0L) j.total = l
            }
            cn.c.inputStream.use { inp ->
                RandomAccessFile(j.file, "rw").use { out ->
                    out.setLength(0)
                    val buf = ByteArray(128 * 1024)
                    while (true) {
                        val n = inp.read(buf)
                        if (n < 0) break
                        if (j.cancelled) throw Cancelled()
                        out.write(buf, 0, n)
                        j.done.addAndGet(n.toLong())
                    }
                }
            }
            if (j.total > 0L && j.done.get() < j.total) throw IOException("download incompleto")
        } finally {
            cn.c.disconnect()
        }
    }

    private fun parallel(j: Job, p: Probe) {
        RandomAccessFile(j.file, "rw").use { it.setLength(p.total) }
        val nBlocks = ((p.total + BLOCK - 1) / BLOCK).toInt()
        val next = AtomicInteger(0)
        val completed = AtomicInteger(0)
        val retry = ConcurrentLinkedQueue<Int>()
        // rodada 0: 6 conexões; se o servidor recusar algumas, as rodadas seguintes usam menos
        for (round in 0 until 4) {
            val n = if (round == 0) CONN else if (round == 1) 2 else 1
            val ts = ArrayList<Thread>()
            for (w in 0 until n) {
                val t = Thread {
                    try { worker(j, p, nBlocks, next, completed, retry) } catch (_: Exception) {}
                }
                t.isDaemon = true
                t.start()
                ts.add(t)
            }
            for (t in ts) t.join()
            if (j.cancelled) throw Cancelled()
            if (completed.get() >= nBlocks) return
            Thread.sleep(800)
        }
        throw IOException("download incompleto")
    }

    private fun worker(
        j: Job, p: Probe, nBlocks: Int,
        next: AtomicInteger, completed: AtomicInteger, retry: ConcurrentLinkedQueue<Int>
    ) {
        val out = RandomAccessFile(j.file, "rw")
        var fails = 0
        try {
            while (!j.cancelled) {
                var blk: Int
                val r = retry.poll()
                if (r != null) {
                    blk = r
                } else {
                    val n = next.getAndIncrement()
                    if (n >= nBlocks) break
                    blk = n
                }
                val start = blk.toLong() * BLOCK
                val end = minOf(start + BLOCK, p.total) - 1
                try {
                    fetch(j, p.url, start, end, out)
                    completed.incrementAndGet()
                    fails = 0
                } catch (e: Exception) {
                    retry.add(blk)
                    if (e is Cancelled || j.cancelled) break
                    if (e is HttpErr) {
                        j.reason = e.code
                        break          // o servidor recusou: esta conexão sai e as outras terminam o trabalho
                    }
                    fails++
                    if (fails >= 4) break
                    Thread.sleep(600)
                }
            }
        } finally {
            try { out.close() } catch (_: Exception) {}
        }
    }

    private fun fetch(j: Job, url: String, start: Long, end: Long, out: RandomAccessFile) {
        val cn = open(url, "bytes=$start-$end")
        val len = end - start + 1
        var got = 0L
        var ok = false
        try {
            val code = cn.c.responseCode
            if (code != 206) throw HttpErr(code)
            val inp = cn.c.inputStream
            out.seek(start)
            val buf = ByteArray(128 * 1024)
            while (got < len) {
                val want = minOf(buf.size.toLong(), len - got).toInt()
                val n = inp.read(buf, 0, want)
                if (n < 0) break
                if (j.cancelled) throw Cancelled()
                out.write(buf, 0, n)
                got += n.toLong()
                j.done.addAndGet(n.toLong())
            }
            if (got != len) throw IOException("bloco incompleto")
            ok = true
            inp.close()   // devolve a conexão ao pool (keep-alive) para o próximo bloco
        } finally {
            if (!ok) {
                j.done.addAndGet(-got)
                cn.c.disconnect()
            }
        }
    }
}
