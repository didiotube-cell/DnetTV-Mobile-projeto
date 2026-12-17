package br.com.streamhub

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.provider.Settings
import org.json.JSONObject
import java.security.MessageDigest
import java.util.Calendar
import java.util.TimeZone
import java.util.UUID

/**
 * Contato mostrado na tela de ativação (ex.: "WhatsApp: (77) 90000-0000").
 * Deixe vazio para mostrar apenas a orientação geral.
 */
const val LIC_CONTATO = "+55 77 98122-6525"

/**
 * Ativação por ID do aparelho, conferida online no Gist (clientes.json).
 *
 * - O ID (DNET-XXXXXXXX) é gerado uma vez e fica salvo nas preferências.
 * - A cada abertura do app a licença é conferida na internet (sem cache).
 * - Sem internet, a última licença válida vale por até 24h, desde que a data local ainda não a tenha vencido.
 */
object License {
    enum class Status { OK, NOT_FOUND, EXPIRED, BLOCKED, OFFLINE }

    class Entry(
        val ativo: Boolean, val validade: String, val cliente: String,
        val servidor: String, val usuario: String, val senha: String, val url: String
    ) {
        /** O Gist trouxe algum dado de lista para este ID? */
        fun hasSource(): Boolean = servidor.isNotEmpty() || url.isNotEmpty() || usuario.isNotEmpty() || senha.isNotEmpty()
    }

    /** viaCache = true quando a internet falhou e valeu a licença salva (tolerância de 24h). */
    class Result(val status: Status, val entry: Entry? = null, val viaCache: Boolean = false)

    private const val OFFLINE_GRACE_MS = 24L * 60 * 60 * 1000
    private const val CLOCK_SLACK_MS = 5L * 60 * 1000
    private val TZ: TimeZone = TimeZone.getTimeZone("America/Sao_Paulo")

    private fun prefs(c: Context) = c.getSharedPreferences("dnet_license", Context.MODE_PRIVATE)

    // ---------- ID do aparelho ----------
    /** ID fixo do aparelho. Sai do identificador do Android (igual depois de reinstalar) e fica salvo nas preferências. */
    fun deviceId(c: Context): String {
        val p = prefs(c)
        val saved = p.getString("device_id", null)
        if (saved != null && Regex("DNET-[0-9A-F]{8}").matches(saved)) return saved
        val aid = try { Settings.Secure.getString(c.contentResolver, Settings.Secure.ANDROID_ID) } catch (e: Exception) { null }
        val seed = if (aid.isNullOrBlank() || aid == "9774d56d682e549c") UUID.randomUUID().toString()
        else "dnet|" + aid + "|" + c.packageName
        val h = MessageDigest.getInstance("SHA-256").digest(seed.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder("DNET-")
        for (i in 0 until 4) sb.append(String.format("%02X", h[i].toInt() and 0xFF))
        val id = sb.toString()
        p.edit().putString("device_id", id).apply()
        return id
    }

    // ---------- datas ----------
    private fun dayNumber(ms: Long): Int {
        val cal = Calendar.getInstance(TZ)
        cal.timeInMillis = ms
        return cal.get(Calendar.YEAR) * 10000 + (cal.get(Calendar.MONTH) + 1) * 100 + cal.get(Calendar.DAY_OF_MONTH)
    }

    /** AAAA-MM-DD vira AAAAMMDD; -1 se não for uma data válida. */
    private fun parseDay(s: String): Int {
        val m = Regex("^\\s*(\\d{4})-(\\d{1,2})-(\\d{1,2})").find(s) ?: return -1
        val y = m.groupValues[1].toInt()
        val mo = m.groupValues[2].toInt()
        val d = m.groupValues[3].toInt()
        if (mo !in 1..12 || d !in 1..31) return -1
        return y * 10000 + mo * 100 + d
    }

    /** Vale até o fim do dia da validade; sem data válida conta como vencido. */
    private fun isExpired(validade: String, nowMs: Long): Boolean {
        val v = parseDay(validade)
        return v < 0 || dayNumber(nowMs) > v
    }

    /** Dias que faltam até a validade (0 = vence hoje); -1 se a data não for válida. */
    fun daysLeft(validade: String): Int {
        val v = parseDay(validade)
        if (v < 0) return -1
        val end = Calendar.getInstance(TZ)
        end.clear()
        end.set(v / 10000, (v / 100) % 100 - 1, v % 100)
        val today = dayNumber(System.currentTimeMillis())
        val now = Calendar.getInstance(TZ)
        now.clear()
        now.set(today / 10000, (today / 100) % 100 - 1, today % 100)
        return Math.round((end.timeInMillis - now.timeInMillis) / 86400000.0).toInt()
    }

    /** Texto do canto da tela de perfis: "Acesso até 31/12/2027" (ou vitalício, se a data for de 2090 em diante). */
    fun accessText(validade: String): String {
        val v = parseDay(validade)
        if (v < 0) return ""
        if (v / 10000 >= 2090) return "Acesso vitalício"
        val d = daysLeft(validade)
        return "Acesso até " + formatDate(validade) + (if (d in 0..7) (if (d == 0) "  ·  vence hoje" else "  ·  vence em " + d + "d") else "")
    }

    /** AAAA-MM-DD para dd/MM/aaaa (para mostrar na tela). */
    fun formatDate(validade: String): String {
        val v = parseDay(validade)
        if (v < 0) return validade
        return String.format("%02d/%02d/%04d", v % 100, (v / 100) % 100, v / 10000)
    }

    // ---------- leitura do clientes.json (tolerante a maiúsculas/minúsculas e espaços) ----------
    private fun norm(s: String): String = s.filter { !it.isWhitespace() && it != '-' && it != '_' }.uppercase()

    private fun field(o: JSONObject, name: String): Any? {
        val ks = o.keys()
        while (ks.hasNext()) {
            val k = ks.next()
            if (k.trim().equals(name, true)) return o.opt(k)
        }
        return null
    }

    private fun str(o: JSONObject, name: String): String {
        val v = field(o, name)
        if (v == null || v == JSONObject.NULL) return ""
        return v.toString().trim()
    }

    private fun flag(v: Any?): Boolean = when (v) {
        is Boolean -> v
        is Number -> v.toInt() != 0
        is String -> v.trim().lowercase() in setOf("true", "sim", "s", "yes", "y", "1", "ativo")
        else -> false
    }

    private fun toEntry(o: JSONObject) = Entry(
        flag(field(o, "ativo")), str(o, "validade"), str(o, "cliente"),
        str(o, "servidor"), str(o, "usuario"), str(o, "senha"), str(o, "url")
    )

    private fun lookup(root: JSONObject, target: String): JSONObject? {
        val ks = root.keys()
        while (ks.hasNext()) {
            val k = ks.next()
            if (norm(k) == target) {
                val o = root.optJSONObject(k)
                if (o != null) return o
            }
        }
        return null
    }

    private fun findEntry(root: JSONObject, id: String): Entry? {
        val target = norm(id)
        lookup(root, target)?.let { return toEntry(it) }
        // aceita o conjunto dentro de uma chave "clientes" (ou "aparelhos")
        for (w in listOf("clientes", "aparelhos", "devices")) {
            val inner = field(root, w) as? JSONObject ?: continue
            lookup(inner, target)?.let { return toEntry(it) }
        }
        return null
    }

    // ---------- licença salva ----------
    private fun save(c: Context, e: Entry) {
        val o = JSONObject().put("ativo", e.ativo).put("validade", e.validade).put("cliente", e.cliente)
            .put("servidor", e.servidor).put("usuario", e.usuario).put("senha", e.senha).put("url", e.url)
        prefs(c).edit().putString("entry", o.toString()).putLong("last_ok", System.currentTimeMillis()).apply()
    }

    private fun clear(c: Context) {
        prefs(c).edit().remove("entry").remove("last_ok").apply()
    }

    private fun saved(c: Context): Entry? {
        val raw = prefs(c).getString("entry", null) ?: return null
        return try { toEntry(JSONObject(raw)) } catch (e: Exception) { null }
    }

    /** Dados da última licença válida (para preencher servidor/usuário/senha/link ao criar ou editar perfil). */
    fun entry(c: Context): Entry? = saved(c)

    // ---------- conferência ----------
    /** Confere o ID no Gist. Bloqueia (rede); chame fora da thread da tela. */
    fun check(c: Context): Result {
        val id = deviceId(c)
        var found: Entry? = null
        var read = false
        var now = System.currentTimeMillis()
        try {
            val r = Net.fetchClientes()
            if (r.serverTime > 0) now = r.serverTime   // usa a hora do servidor quando ela vem
            val root = JSONObject(r.body.trim().trimStart('\uFEFF'))
            found = findEntry(root, id)
            read = true
        } catch (e: Exception) {
            // sem rede, resposta inválida ou Gist fora do ar: cai na licença salva (tolerância de 24h)
        }
        if (!read) return offline(c)

        val e = found
        if (e == null) { clear(c); return Result(Status.NOT_FOUND) }
        if (!e.ativo) { clear(c); return Result(Status.BLOCKED, e) }
        if (isExpired(e.validade, now)) { clear(c); return Result(Status.EXPIRED, e) }
        save(c, e)
        return Result(Status.OK, e)
    }

    /**
     * Abertura rápida: se a última conferência OK foi há pouco (até [FAST_START_MS]) e a licença salva ainda vale,
     * o app já abre sem esperar a rede. A conferência no Gist roda logo em seguida (LicenseGuard) e bloqueia na hora se algo mudou.
     * Coloque FAST_START_MS = 0 para voltar a esperar a conferência antes de abrir.
     */
    fun recentOk(c: Context): Boolean {
        if (FAST_START_MS <= 0L) return false
        val e = saved(c) ?: return false
        val last = prefs(c).getLong("last_ok", 0L)
        val now = System.currentTimeMillis()
        return last > 0L && e.ativo && !isExpired(e.validade, now) && now >= last - CLOCK_SLACK_MS && now - last <= FAST_START_MS
    }

    private const val FAST_START_MS = 12L * 60 * 60 * 1000

    /** Sem resposta do Gist: vale a licença salva por até 24h, se a data local ainda não a venceu. */
    private fun offline(c: Context): Result {
        val e = saved(c)
        val last = prefs(c).getLong("last_ok", 0L)
        val now = System.currentTimeMillis()
        if (e != null && last > 0L) {
            if (!e.ativo) return Result(Status.BLOCKED, e)
            if (isExpired(e.validade, now)) { clear(c); return Result(Status.EXPIRED, e) }
            if (now >= last - CLOCK_SLACK_MS && now - last <= OFFLINE_GRACE_MS) return Result(Status.OK, e, true)
        }
        return Result(Status.OFFLINE)
    }
}

/**
 * Monitor de licença em tempo real: enquanto uma tela do app está ativa, confere o Gist a cada 60 segundos
 * (e na hora em que a tela volta). Se o ID vencer, for bloqueado ou removido, derruba o uso imediatamente.
 */
object LicenseGuard {
    private const val INTERVAL_MS = 60_000L

    /** Último motivo de bloqueio (fica até uma conferência voltar OK). */
    @Volatile var blocked: License.Result? = null

    private var cur: Activity? = null
    private var onBlocked: ((License.Result) -> Unit)? = null
    private var checking = false

    private val tick = object : Runnable {
        override fun run() {
            if (cur == null) return
            checkNow()
            Net.ui.postDelayed(this, INTERVAL_MS)
        }
    }

    /** Liga o monitor para esta tela (chame no onResume). [onBlocked] roda na thread principal. */
    fun start(act: Activity, immediate: Boolean = true, onBlocked: (License.Result) -> Unit) {
        cur = act
        this.onBlocked = onBlocked
        Net.ui.removeCallbacks(tick)
        val b = blocked
        if (b != null) { onBlocked(b); return }
        if (immediate) checkNow()
        Net.ui.postDelayed(tick, INTERVAL_MS)
    }

    /** Desliga o monitor desta tela (onPause/onStop). Se outra tela já assumiu, não mexe. */
    fun stop(act: Activity) {
        if (cur !== act) return
        cur = null
        onBlocked = null
        Net.ui.removeCallbacks(tick)
    }

    /** Confere agora (fora da thread da tela) e avisa a tela atual se a licença deixou de valer. */
    fun checkNow() {
        val act = cur ?: return
        if (checking) return
        checking = true
        val app = act.applicationContext
        Net.lic.execute {
            val r = try { License.check(app) } catch (e: Exception) { License.Result(License.Status.OFFLINE) }
            Net.ui.post {
                checking = false
                if (r.status == License.Status.OK) {
                    blocked = null
                } else {
                    blocked = r
                    val a = cur
                    if (a != null && !a.isFinishing) onBlocked?.invoke(r)
                }
            }
        }
    }

    /** Fecha as telas internas (player, canais, detalhes...) e volta para a MainActivity, que mostra o bloqueio. */
    fun kick(act: Activity) {
        try {
            act.startActivity(Intent(act, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        } catch (e: Exception) { }
        act.finish()
    }
}
