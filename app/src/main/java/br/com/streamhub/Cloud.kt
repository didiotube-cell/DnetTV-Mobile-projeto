package br.com.streamhub

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * ============================================================================================
 *  CONTA NA NUVEM (Firebase Authentication + Cloud Firestore) — e-mail e senha
 * ============================================================================================
 *
 *  >>> ÚNICO LUGAR QUE VOCÊ PRECISA EDITAR: os dois valores abaixo (FIREBASE_API_KEY e FIREBASE_PROJECT_ID) <<<
 *
 *  Onde achar: console.firebase.google.com → seu projeto → ⚙ Configurações do projeto → Geral.
 *    • FIREBASE_API_KEY    = "Chave de API da Web" (Web API Key)  — algo como  AIzaSy...
 *    • FIREBASE_PROJECT_ID = "ID do projeto"                      — algo como  dnet-tv-12345
 *
 *  Passos no console (uma vez só):
 *    1. Build → Authentication → Começar → aba "Sign-in method" → ativar "E-mail/senha".
 *    2. Build → Firestore Database → Criar banco de dados (modo produção) → escolher a região.
 *    3. Firestore → aba "Regras" → colar as regras abaixo e Publicar (cada usuário só lê/escreve o próprio documento):
 *
 *        rules_version = '2';
 *        service cloud.firestore {
 *          match /databases/{database}/documents {
 *            match /users/{uid} {
 *              allow read, write: if request.auth != null && request.auth.uid == uid;
 *            }
 *          }
 *        }
 *
 *  Como funciona aqui: o app fala com o Firebase pelas APIs REST oficiais (sem biblioteca extra e sem
 *  google-services.json). Tudo do usuário fica num único documento  users/{uid}  :
 *     data      = texto JSON com perfis (+ avatar/foto), configuração das listas (Xtream/M3U), Minha lista,
 *                 Continuar assistindo (progresso/histórico), avaliações e assistidos
 *     updatedAt = hora da última gravação (ms)
 *     email     = e-mail da conta
 *  O app continua usando o armazenamento local (rápido, funciona offline): a nuvem só é sincronizada
 *  ao entrar na conta, ao abrir o app/voltar para ele e alguns segundos depois de qualquer mudança.
 *
 *  Atenção: a configuração das listas inclui usuário/senha do servidor IPTV. Ela fica só no documento do
 *  próprio usuário (protegido pelas regras acima), mas é bom saber disso.
 */
object Cloud {
    // ----------------------------------------------------------------------------------------
    //  >>>>>>>>>>>>>>>>>>>>>>>>>   COLE AQUI AS CHAVES DO SEU FIREBASE   <<<<<<<<<<<<<<<<<<<<<<<<<
    // ----------------------------------------------------------------------------------------
    const val FIREBASE_API_KEY = "AIzaSyBCD_czSyn_Ga-xFzk2eZOHZQJZilqDZ-I"
    const val FIREBASE_PROJECT_ID = "dnet-tv--acesso"
    // ----------------------------------------------------------------------------------------

    /** Segundos depois da última mudança local até enviar para a nuvem (junta várias mudanças num envio só). */
    private const val PUSH_DELAY_MS = 6000L
    /** Ao voltar para o app, só consulta a nuvem de novo se já passou este tempo. */
    private const val PULL_EVERY_MS = 60_000L

    /** false enquanto as chaves acima não foram preenchidas: o app funciona normal, só sem conta. */
    val configured: Boolean
        get() = FIREBASE_API_KEY.isNotBlank() && FIREBASE_PROJECT_ID.isNotBlank() &&
            !FIREBASE_API_KEY.startsWith("COLE") && !FIREBASE_PROJECT_ID.startsWith("COLE")

    private const val AUTH = "https://identitytoolkit.googleapis.com/v1/accounts"
    private const val TOKEN = "https://securetoken.googleapis.com/v1/token"

    private fun docUrl(uid: String) =
        "https://firestore.googleapis.com/v1/projects/$FIREBASE_PROJECT_ID/databases/(default)/documents/users/$uid"

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences("cloud", Context.MODE_PRIVATE)

    // ---------- sessão (fica salva: o usuário continua conectado ao fechar e abrir o app) ----------
    fun loggedIn(c: Context): Boolean = prefs(c).getString("uid", "").orEmpty().isNotEmpty()
    fun email(c: Context): String = prefs(c).getString("email", "").orEmpty()
    fun lastSync(c: Context): Long = prefs(c).getLong("last_sync_at", 0L)

    private fun saveSession(c: Context, o: JSONObject, email: String? = null) {
        val exp = System.currentTimeMillis() + (o.optString("expiresIn", o.optString("expires_in", "3600")).toLongOrNull() ?: 3600L) * 1000L
        val e = prefs(c).edit()
            .putString("uid", o.optString("localId", o.optString("user_id")))
            .putString("refresh", o.optString("refreshToken", o.optString("refresh_token")))
            .putString("idToken", o.optString("idToken", o.optString("id_token")))
            .putLong("exp", exp)
        if (email != null) e.putString("email", email)
        e.apply()
    }

    /** Sai da conta neste aparelho. Os dados locais ficam (a nuvem não é apagada). */
    fun signOut(c: Context) {
        Net.ui.removeCallbacks(pushRunnable)
        prefs(c).edit().clear().apply()
    }

    // ---------- HTTP ----------
    private class Resp(val code: Int, val body: String)

    private fun http(method: String, url: String, body: String?, bearer: String? = null, form: Boolean = false): Resp {
        val con = URL(url).openConnection() as HttpURLConnection
        try {
            con.connectTimeout = 10000
            con.readTimeout = 20000
            con.useCaches = false
            // HttpURLConnection do Android não tem PATCH: o Google aceita POST + este cabeçalho
            if (method == "PATCH") { con.requestMethod = "POST"; con.setRequestProperty("X-HTTP-Method-Override", "PATCH") }
            else con.requestMethod = method
            con.setRequestProperty("Content-Type", if (form) "application/x-www-form-urlencoded" else "application/json; charset=utf-8")
            if (bearer != null) con.setRequestProperty("Authorization", "Bearer $bearer")
            if (body != null) {
                con.doOutput = true
                con.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = con.responseCode
            val st = if (code in 200..299) con.inputStream else con.errorStream
            val text = st?.bufferedReader()?.use { it.readText() } ?: ""
            return Resp(code, text)
        } finally {
            con.disconnect()
        }
    }

    /** Traduz o erro do Firebase para português. */
    private fun friendly(r: Resp): String {
        val msg = try { JSONObject(r.body).optJSONObject("error")?.optString("message").orEmpty() } catch (e: Exception) { "" }
        return when {
            msg.startsWith("EMAIL_EXISTS") -> "Este e-mail já tem conta. Use Entrar."
            msg.startsWith("EMAIL_NOT_FOUND") -> "Não existe conta com este e-mail."
            msg.startsWith("INVALID_PASSWORD") || msg.startsWith("INVALID_LOGIN_CREDENTIALS") -> "E-mail ou senha incorretos."
            msg.startsWith("USER_DISABLED") -> "Esta conta foi desativada."
            msg.startsWith("WEAK_PASSWORD") -> "Senha fraca: use pelo menos 6 caracteres."
            msg.startsWith("INVALID_EMAIL") -> "E-mail inválido."
            msg.startsWith("MISSING_PASSWORD") -> "Digite a senha."
            msg.startsWith("TOO_MANY_ATTEMPTS") -> "Muitas tentativas. Espere um pouco e tente de novo."
            msg.startsWith("OPERATION_NOT_ALLOWED") -> "Ative \"E-mail/senha\" em Authentication no console do Firebase."
            msg.startsWith("API_KEY") || r.code == 400 && msg.contains("API key") -> "Chave de API do Firebase inválida (veja Cloud.kt)."
            r.code == 403 || r.code == 401 -> "Sem permissão no Firestore. Confira as regras de segurança."
            r.code == 404 -> "Banco Firestore não encontrado. Crie o Firestore no console."
            else -> "Erro do servidor (${r.code}). Tente de novo."
        }
    }

    private fun netMsg(e: Exception) = "Sem conexão com a internet. Tente de novo."

    // ---------- entrar / criar conta / senha ----------
    /** [done] roda na interface: null = deu certo, senão a mensagem de erro em português. */
    fun signIn(c: Context, email: String, pass: String, done: (String?) -> Unit) = auth(c, "signInWithPassword", email, pass, done)

    fun signUp(c: Context, email: String, pass: String, done: (String?) -> Unit) = auth(c, "signUp", email, pass, done)

    private fun auth(c: Context, op: String, email: String, pass: String, done: (String?) -> Unit) {
        val app = c.applicationContext
        if (!configured) { done("Firebase ainda não configurado (veja Cloud.kt)."); return }
        Net.bg.execute {
            val err = try {
                val body = JSONObject().put("email", email).put("password", pass).put("returnSecureToken", true).toString()
                val r = http("POST", "$AUTH:$op?key=$FIREBASE_API_KEY", body)
                if (r.code in 200..299) {
                    val newUid = JSONObject(r.body).optString("localId")
                    // outra conta entrando neste aparelho: o "ainda não sincronizado" começa do zero
                    if (prefs(app).getString("uid", "") != newUid) prefs(app).edit().remove("last_remote").remove("dirty").apply()
                    saveSession(app, JSONObject(r.body), email)
                    null
                } else friendly(r)
            } catch (e: Exception) { netMsg(e) }
            Net.ui.post { done(err) }
        }
    }

    /** "Esqueci minha senha": o Firebase manda o e-mail de redefinição. */
    fun resetPassword(c: Context, email: String, done: (String?) -> Unit) {
        if (!configured) { done("Firebase ainda não configurado (veja Cloud.kt)."); return }
        Net.bg.execute {
            val err = try {
                val body = JSONObject().put("requestType", "PASSWORD_RESET").put("email", email).toString()
                val r = http("POST", "$AUTH:sendOobCode?key=$FIREBASE_API_KEY", body)
                if (r.code in 200..299) null else friendly(r)
            } catch (e: Exception) { netMsg(e) }
            Net.ui.post { done(err) }
        }
    }

    /** Token válido (renova sozinho com o refresh token). Só em thread de fundo. null = sem sessão/sem rede. */
    @Synchronized
    private fun token(c: Context): String? {
        val p = prefs(c)
        val rt = p.getString("refresh", "").orEmpty()
        if (rt.isEmpty()) return null
        val tok = p.getString("idToken", "").orEmpty()
        if (tok.isNotEmpty() && System.currentTimeMillis() < p.getLong("exp", 0L) - 60_000L) return tok
        return try {
            val r = http("POST", "$TOKEN?key=$FIREBASE_API_KEY", "grant_type=refresh_token&refresh_token=" + URLEncoder.encode(rt, "UTF-8"), form = true)
            if (r.code in 200..299) {
                saveSession(c, JSONObject(r.body))
                p.getString("idToken", null)
            } else {
                // sessão realmente inválida (conta apagada/desativada, token revogado): sai da conta
                if (r.body.contains("TOKEN_EXPIRED") || r.body.contains("USER_NOT_FOUND") || r.body.contains("USER_DISABLED") || r.body.contains("INVALID_REFRESH_TOKEN")) signOut(c)
                null
            }
        } catch (e: Exception) { null }
    }

    // ---------- sincronização ----------
    private val lock = Any()
    private var appCtx: Context? = null
    private var lastPullAt = 0L
    @Volatile private var pushPending = false

    /** Resultado de uma sincronização: [error] != null = não deu certo (mensagem em português). */
    class SyncResult(val changed: Boolean, val error: String?, val profiles: Int = 0)

    private val pushRunnable = Runnable {
        pushPending = false
        val c = appCtx ?: return@Runnable
        Net.bg.execute { try { sync(c) } catch (e: Exception) { } }
    }

    /** Chamado pelo [Store] a cada mudança de dados do usuário: marca como "pendente" e envia daqui a pouco. */
    fun changed(c: Context) {
        val app = c.applicationContext
        if (!loggedIn(app) || !configured) return
        appCtx = app
        prefs(app).edit().putBoolean("dirty", true).apply()
        // não reinicia a contagem a cada mudança (o progresso do filme muda toda hora): envia no máximo a cada PUSH_DELAY_MS
        if (pushPending) return
        pushPending = true
        Net.ui.postDelayed(pushRunnable, PUSH_DELAY_MS)
    }

    /** Ao sair da tela/app: se há algo pendente, envia já (antes do sistema encerrar o app). */
    fun flush(c: Context) {
        val app = c.applicationContext
        if (!loggedIn(app) || !configured) return
        if (!prefs(app).getBoolean("dirty", false)) return
        Net.ui.removeCallbacks(pushRunnable)
        pushPending = false
        Net.bg.execute { try { sync(app) } catch (e: Exception) { } }
    }

    /** Ao abrir/voltar para o app: confere a nuvem (no máximo 1x por minuto). [done](mudouLocal) roda na interface. */
    fun syncIfStale(c: Context, done: (Boolean) -> Unit = {}) {
        val app = c.applicationContext
        if (!loggedIn(app) || !configured) return
        val now = System.currentTimeMillis()
        if (now - lastPullAt < PULL_EVERY_MS && !prefs(app).getBoolean("dirty", false)) return
        lastPullAt = now
        syncAsync(app, done)
    }

    fun syncAsync(c: Context, done: (Boolean) -> Unit = {}) = syncAsyncResult(c) { done(it.changed) }

    /** Igual ao [syncAsync], mas devolve também o erro (se houver) e quantos perfis a conta tem. */
    fun syncAsyncResult(c: Context, done: (SyncResult) -> Unit) {
        val app = c.applicationContext
        Net.bg.execute {
            val r = try { syncNow(app) } catch (e: Exception) { SyncResult(false, netMsg(e)) }
            Net.ui.post { done(r) }
        }
    }

    /** Sincroniza agora, na thread atual (use só em fundo). Devolve true se os dados LOCAIS mudaram (a tela deve recarregar). */
    fun sync(c: Context): Boolean = syncNow(c).changed

    private fun countLists(o: JSONObject?): Int = o?.optJSONArray("lists")?.length() ?: 0

    fun syncNow(c: Context): SyncResult {
        synchronized(lock) {
            if (!loggedIn(c) || !configured) return SyncResult(false, "Você não está conectado a uma conta.")
            val tok = token(c) ?: return SyncResult(false,
                if (!loggedIn(c)) "Sua sessão expirou. Entre na conta de novo." else "Sem conexão com a internet. Tente de novo.")
            val uid = prefs(c).getString("uid", "").orEmpty()
            val p = prefs(c)
            val r = try { http("GET", docUrl(uid), null, tok) } catch (e: Exception) { return SyncResult(false, netMsg(e)) }
            var changedLocal = false
            val dirty = p.getBoolean("dirty", false)
            val lastRemote = p.getLong("last_remote", 0L)
            if (r.code == 404) {
                // conta nova (nada na nuvem ainda): sobe tudo o que existe neste aparelho
                val st = Store.exportState(c)
                val err = try { push(c, uid, tok, st) } catch (e: Exception) { netMsg(e) }
                return SyncResult(false, err, countLists(st))
            }
            if (r.code !in 200..299) return SyncResult(false, friendly(r))
            val doc = JSONObject(r.body).optJSONObject("fields")
            val remoteAt = doc?.optJSONObject("updatedAt")?.optString("integerValue")?.toLongOrNull() ?: 0L
            val remoteData = try { JSONObject(doc?.optJSONObject("data")?.optString("stringValue") ?: "{}") } catch (e: Exception) { JSONObject() }
            var err: String? = null
            var profiles = countLists(remoteData)
            when {
                // nada pendente aqui e a nuvem tem algo mais novo: a nuvem vira a verdade
                !dirty && lastRemote > 0L && remoteAt > lastRemote -> {
                    Store.importState(c, remoteData)
                    p.edit().putLong("last_remote", remoteAt).putLong("last_sync_at", System.currentTimeMillis()).apply()
                    changedLocal = true
                }
                // pendente aqui e a nuvem não mudou desde a última vez: só envia
                dirty && lastRemote > 0L && remoteAt <= lastRemote -> {
                    val st = Store.exportState(c)
                    profiles = countLists(st)
                    err = try { push(c, uid, tok, st) } catch (e: Exception) { netMsg(e) }
                }
                // pendente aqui e a nuvem também mudou (ou 1º login neste aparelho): junta os dois e envia
                dirty || lastRemote == 0L -> {
                    val local = Store.exportState(c)
                    val merged = merge(local, remoteData)
                    Store.importState(c, merged)
                    profiles = countLists(merged)
                    err = try { push(c, uid, tok, merged) } catch (e: Exception) { netMsg(e) }
                    changedLocal = true
                }
                else -> p.edit().putLong("last_sync_at", System.currentTimeMillis()).apply()
            }
            return SyncResult(changedLocal, err, profiles)
        }
    }

    /** Envia o estado para a nuvem. Devolve null se deu certo, senão a mensagem de erro. */
    private fun push(c: Context, uid: String, tok: String, state: JSONObject): String? {
        val now = System.currentTimeMillis()
        val body = JSONObject().put("fields", JSONObject()
            .put("data", JSONObject().put("stringValue", state.toString()))
            .put("updatedAt", JSONObject().put("integerValue", now.toString()))
            .put("email", JSONObject().put("stringValue", email(c)))).toString()
        val r = http("PATCH", docUrl(uid) + "?updateMask.fieldPaths=data&updateMask.fieldPaths=updatedAt&updateMask.fieldPaths=email", body, tok)   // só estes campos: o celular guarda os dele em "mobile"
        if (r.code in 200..299) {
            prefs(c).edit().putBoolean("dirty", false).putLong("last_remote", now).putLong("last_sync_at", now).apply()
            return null
        }
        return friendly(r)
    }

    /** Junta nuvem + local sem perder nada: perfis por id, favoritos/assistidos somados, histórico pelo mais recente. */
    private fun merge(local: JSONObject, remote: JSONObject): JSONObject {
        val out = JSONObject()
        val lists = LinkedHashMap<String, JSONObject>()
        for (src in listOf(remote, local)) {
            val a = src.optJSONArray("lists") ?: continue
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: continue
                val id = o.optString("id")
                if (id.isNotEmpty() && !lists.containsKey(id)) lists[id] = o   // a nuvem vem primeiro: ela ganha no mesmo perfil
            }
        }
        val la = JSONArray()
        for (o in lists.values) la.put(o)
        out.put("lists", la)

        fun union(key: String): JSONArray {
            val s = LinkedHashSet<String>()
            for (src in listOf(remote, local)) {
                val a = src.optJSONArray(key) ?: continue
                for (i in 0 until a.length()) s.add(a.optString(i))
            }
            val r = JSONArray()
            for (x in s) r.put(x)
            return r
        }
        out.put("favs", union("favs"))
        out.put("watched", union("watched"))

        val ratings = JSONObject()
        for (src in listOf(local, remote)) {
            val o = src.optJSONObject("ratings") ?: continue
            val ks = o.keys()
            while (ks.hasNext()) { val k = ks.next(); ratings.put(k, o.opt(k)) }
        }
        out.put("ratings", ratings)

        val hist = JSONObject()
        for (src in listOf(remote, local)) {
            val o = src.optJSONObject("hist") ?: continue
            val ks = o.keys()
            while (ks.hasNext()) {
                val k = ks.next()
                val e = o.optJSONObject(k) ?: continue
                val old = hist.optJSONObject(k)
                if (old == null || e.optLong("time") > old.optLong("time")) hist.put(k, e)
            }
        }
        // uma só entrada por série (a mais recente) e no máximo 60
        val bySeries = HashMap<String, String>()
        val drop = ArrayList<String>()
        val hk = hist.keys()
        while (hk.hasNext()) {
            val k = hk.next()
            val s = hist.optJSONObject(k)?.optString("s").orEmpty()
            if (s.isEmpty()) continue
            val prev = bySeries[s]
            if (prev == null) bySeries[s] = k
            else if (hist.getJSONObject(k).optLong("time") > hist.getJSONObject(prev).optLong("time")) { drop.add(prev); bySeries[s] = k }
            else drop.add(k)
        }
        for (k in drop) hist.remove(k)
        if (hist.length() > 60) {
            val ks = ArrayList<String>()
            val it = hist.keys()
            while (it.hasNext()) ks.add(it.next())
            ks.sortBy { hist.getJSONObject(it).optLong("time") }
            for (i in 0 until ks.size - 60) hist.remove(ks[i])
        }
        out.put("hist", hist)

        // séries concluídas (por perfil): soma os dois lados
        val sd = JSONObject()
        for (src in listOf(remote, local)) {
            val o = src.optJSONObject("series_done") ?: continue
            val ks = o.keys()
            while (ks.hasNext()) {
                val k = ks.next()
                val set = LinkedHashSet<String>()
                for (x in listOf(sd.optJSONArray(k), o.optJSONArray(k))) if (x != null) for (i in 0 until x.length()) set.add(x.optString(i))
                val arr = JSONArray()
                for (v in set) arr.put(v)
                sd.put(k, arr)
            }
        }
        out.put("series_done", sd)

        // controle dos pais: o que já estiver ligado na nuvem vale
        val rp = remote.has("parental")
        out.put("parental", if (rp) remote.optBoolean("parental") else local.optBoolean("parental"))
        out.put("pin", if (remote.optString("pin").isNotEmpty()) remote.optString("pin") else local.optString("pin"))

        val act = local.optString("active")
        out.put("active", if (lists.containsKey(act)) act else remote.optString("active"))
        return out
    }
}