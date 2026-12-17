package br.com.streamhub

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

object Store {
    private fun p(c: Context) = c.getSharedPreferences("streamhub", Context.MODE_PRIVATE)

    // ---------- listas ----------
    fun lists(c: Context): MutableList<ListInfo> {
        val out = ArrayList<ListInfo>()
        try {
            val a = JSONArray(p(c).getString("lists", "[]"))
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                out.add(ListInfo(o.getString("id"), o.getString("name"), o.getString("type"),
                    o.optString("server"), o.optString("user"), o.optString("pass"), o.optString("url"), o.optInt("avatar"), o.optString("photo"), o.optString("pin")))
            }
        } catch (e: Exception) { }
        return out
    }

    fun saveLists(c: Context, l: List<ListInfo>) {
        val a = JSONArray()
        for (x in l) {
            a.put(JSONObject().put("id", x.id).put("name", x.name).put("type", x.type)
                .put("server", x.server).put("user", x.user).put("pass", x.pass).put("url", x.url).put("avatar", x.avatar).put("photo", x.photo).put("pin", x.pin))
        }
        p(c).edit().putString("lists", a.toString()).apply()
        Cloud.changed(c)
    }

    fun active(c: Context): String = p(c).getString("active", "") ?: ""
    fun setActive(c: Context, id: String) { p(c).edit().putString("active", id).apply() }   // só local: o perfil ativo é por aparelho

    // ---------- último canal ao vivo (por perfil, só neste aparelho) ----------
    fun lastLive(c: Context, profile: String): Pair<String, String> =
        Pair(p(c).getString("last_live_$profile", "") ?: "", p(c).getString("last_live_grp_$profile", "") ?: "")

    fun setLastLive(c: Context, profile: String, key: String, group: String) {
        if (profile.isEmpty() || key.isEmpty()) return
        p(c).edit().putString("last_live_$profile", key).putString("last_live_grp_$profile", group).apply()
    }

    // ---------- favoritos ----------
    fun favs(c: Context): Set<String> = HashSet<String>(p(c).getStringSet("favs", emptySet()) ?: emptySet())

    fun isFav(c: Context, key: String) = key in favs(c)

    fun toggleFav(c: Context, key: String): Boolean {
        val s = HashSet<String>(favs(c))
        val on = if (key in s) { s.remove(key); false } else { s.add(key); true }
        p(c).edit().putStringSet("favs", s).apply()
        Cloud.changed(c)
        return on
    }

    // ---------- histórico ----------
    private fun histObj(c: Context): JSONObject =
        try { JSONObject(p(c).getString("hist", "{}") ?: "{}") } catch (e: Exception) { JSONObject() }

    fun history(c: Context): List<Hist> {
        val out = ArrayList<Hist>()
        val o = histObj(c)
        val ks = o.keys()
        while (ks.hasNext()) {
            val k = ks.next()
            val h = o.optJSONObject(k) ?: continue
            out.add(Hist(k, h.optString("t"), h.optString("p"), h.optString("u"),
                h.optInt("k"), h.optLong("pos"), h.optLong("d"), h.optLong("time"), h.optString("s")))
        }
        out.sortByDescending { it.time }
        return out
    }

    fun getPos(c: Context, key: String): Long = histObj(c).optJSONObject(key)?.optLong("pos") ?: 0L

    fun getDur(c: Context, key: String): Long = histObj(c).optJSONObject(key)?.optLong("d") ?: 0L

    // ---------- aviso "Atualizar lista" (a cada 24 horas) ----------
    private const val HINT_EVERY_MS = 24L * 60 * 60 * 1000

    fun refreshHintDue(c: Context): Boolean {
        val last = p(c).getLong("refresh_hint_at", 0L)
        val now = System.currentTimeMillis()
        return last <= 0L || last > now || now - last >= HINT_EVERY_MS
    }

    fun markRefreshHint(c: Context) { p(c).edit().putLong("refresh_hint_at", System.currentTimeMillis()).apply() }

    fun putHist(c: Context, h: Hist) {
        val o = histObj(c)
        if (h.series.isNotEmpty()) {
            // uma só entrada por série: some o episódio antigo
            val ks = ArrayList<String>()
            val it = o.keys()
            while (it.hasNext()) { val k = it.next(); if (k != h.key && o.optJSONObject(k)?.optString("s") == h.series) ks.add(k) }
            for (k in ks) o.remove(k)
        }
        o.put(h.key, JSONObject().put("t", h.title).put("p", h.poster).put("u", h.url)
            .put("k", h.kind).put("pos", h.pos).put("d", h.dur).put("time", h.time).put("s", h.series))
        if (o.length() > 60) {
            val times = ArrayList<Pair<String, Long>>()
            val ks = o.keys()
            while (ks.hasNext()) {
                val k = ks.next()
                times.add(Pair(k, o.optJSONObject(k)?.optLong("time") ?: 0L))
            }
            times.sortBy { it.second }
            for (i in 0 until (times.size - 60)) o.remove(times[i].first)
        }
        p(c).edit().putString("hist", o.toString()).apply()
        Cloud.changed(c)
    }

    fun removeHist(c: Context, key: String) {
        val o = histObj(c)
        o.remove(key)
        p(c).edit().putString("hist", o.toString()).apply()
        Cloud.changed(c)
    }

    /** Tira um filme/série do "Continuar assistindo" (só o registro e o progresso dele, no perfil ativo). */
    fun removeContinue(c: Context, h: Hist) {
        val o = histObj(c)
        val rm = ArrayList<String>()
        val it = o.keys()
        while (it.hasNext()) {
            val k = it.next()
            val e = o.optJSONObject(k)
            val same = k == h.key ||
                (h.series.isNotEmpty() && e?.optString("s") == h.series) ||
                (h.series.isEmpty() && h.kind == K_SERIES && h.title.contains(" – ") &&
                    e?.optString("t")?.substringBefore(" – ") == h.title.substringBefore(" – ") &&
                    k.substringBefore("|") == h.key.substringBefore("|"))
            if (same) rm.add(k)
        }
        for (k in rm) o.remove(k)
        p(c).edit().putString("hist", o.toString()).apply()
        Cloud.changed(c)
    }

    fun clearHist(c: Context) { p(c).edit().putString("hist", "{}").apply(); Cloud.changed(c) }

    // ---------- fundo da tela do filme ----------
    /** 0 = só banner, 1 = trailer sem som, 2 = trailer com som */
    fun trailerMode(c: Context): Int = p(c).getInt("trailer_mode", 2)
    fun setTrailerMode(c: Context, m: Int) { p(c).edit().putInt("trailer_mode", m).apply() }

    // ---------- série concluída (por perfil) ----------
    fun seriesDone(c: Context, profile: String, key: String): Boolean =
        p(c).getStringSet("series_done_$profile", null)?.contains(key) == true

    /** Todas as séries concluídas deste perfil. */
    fun seriesDoneKeys(c: Context, profile: String): Set<String> =
        HashSet<String>(p(c).getStringSet("series_done_$profile", emptySet()) ?: emptySet())

    fun setSeriesDone(c: Context, profile: String, key: String, on: Boolean) {
        val s = HashSet<String>(p(c).getStringSet("series_done_$profile", emptySet()) ?: emptySet())
        if (on) s.add(key) else s.remove(key)
        p(c).edit().putStringSet("series_done_$profile", s).apply()
        Cloud.changed(c)
    }

    // ---------- modo sono (por perfil) ----------
    fun sleepOn(c: Context, profile: String): Boolean = p(c).getBoolean("sleep_on_$profile", false)
    fun sleepMin(c: Context, profile: String): Int = p(c).getInt("sleep_min_$profile", 60)
    fun setSleep(c: Context, profile: String, on: Boolean, minutes: Int) {
        p(c).edit().putBoolean("sleep_on_$profile", on).putInt("sleep_min_$profile", minutes).apply()
    }

    /** Anti-travas do player (canais, filmes e séries): buffer maior, qualidade limitada e reforço automático. Já vem ligado. */
    fun antiFreeze(c: Context): Boolean = p(c).getBoolean("anti_freeze", true)
    /** Nível aprendido neste aparelho: 0 = padrão, 1 = reforçado (até 720p), 2 = máximo (até 480p). */
    fun antiLevel(c: Context): Int = p(c).getInt("anti_level", 0).coerceIn(0, 2)
    fun setAntiLevel(c: Context, v: Int) { p(c).edit().putInt("anti_level", v.coerceIn(0, 2)).apply() }
    fun setAntiFreeze(c: Context, on: Boolean) { p(c).edit().putBoolean("anti_freeze", on).apply() }

    // ---------- avaliação (👎 👍 ❤) ----------
    fun rating(c: Context, key: String): Int = try { JSONObject(p(c).getString("ratings", "{}") ?: "{}").optInt(key, 0) } catch (e: Exception) { 0 }

    fun setRating(c: Context, key: String, v: Int) {
        val o = try { JSONObject(p(c).getString("ratings", "{}") ?: "{}") } catch (e: Exception) { JSONObject() }
        if (v == 0) o.remove(key) else o.put(key, v)
        p(c).edit().putString("ratings", o.toString()).apply()
        Cloud.changed(c)
    }

    // ---------- assistidos ----------
    fun isWatched(c: Context, key: String): Boolean = key in (p(c).getStringSet("watched", emptySet()) ?: emptySet())

    fun setWatched(c: Context, key: String, on: Boolean) {
        val s = HashSet<String>(p(c).getStringSet("watched", emptySet()) ?: emptySet())
        if (on) s.add(key) else s.remove(key)
        p(c).edit().putStringSet("watched", s).apply()
        Cloud.changed(c)
    }

    // ---------- controle dos pais ----------
    fun parentalOn(c: Context) = p(c).getBoolean("parental", false)
    fun setParental(c: Context, on: Boolean) { p(c).edit().putBoolean("parental", on).apply(); Cloud.changed(c) }
    fun pin(c: Context): String = p(c).getString("pin", "") ?: ""
    fun setPin(c: Context, pin: String) { p(c).edit().putString("pin", pin).apply(); Cloud.changed(c) }

    // ---------- nuvem (Cloud.kt): tudo que é do usuário, num JSON só ----------
    /** Perfis (com avatar/foto e configuração Xtream/M3U), Minha lista, Continuar assistindo, avaliações e assistidos. */
    fun exportState(c: Context): JSONObject {
        val o = JSONObject()
        o.put("lists", try { JSONArray(p(c).getString("lists", "[]")) } catch (e: Exception) { JSONArray() })
        val f = JSONArray()
        for (k in favs(c)) f.put(k)
        o.put("favs", f)
        o.put("hist", histObj(c))
        o.put("ratings", try { JSONObject(p(c).getString("ratings", "{}") ?: "{}") } catch (e: Exception) { JSONObject() })
        val w = JSONArray()
        for (k in (p(c).getStringSet("watched", emptySet()) ?: emptySet())) w.put(k)
        o.put("watched", w)
        o.put("active", active(c))
        val sd = JSONObject()
        for ((k, v) in p(c).all) {
            if (k.startsWith("series_done_") && v is Set<*>) {
                val a = JSONArray()
                for (x in v) a.put(x.toString())
                sd.put(k.removePrefix("series_done_"), a)
            }
        }
        o.put("series_done", sd)
        o.put("parental", parentalOn(c))
        o.put("pin", pin(c))
        return o
    }

    /** Grava o que veio da nuvem (não marca "pendente": não é uma mudança do usuário). */
    fun importState(c: Context, o: JSONObject) {
        val e = p(c).edit()
        o.optJSONArray("lists")?.let { e.putString("lists", it.toString()) }
        o.optJSONArray("favs")?.let { a -> e.putStringSet("favs", HashSet<String>().apply { for (i in 0 until a.length()) add(a.optString(i)) }) }
        o.optJSONObject("hist")?.let { e.putString("hist", it.toString()) }
        o.optJSONObject("ratings")?.let { e.putString("ratings", it.toString()) }
        o.optJSONArray("watched")?.let { a -> e.putStringSet("watched", HashSet<String>().apply { for (i in 0 until a.length()) add(a.optString(i)) }) }
        o.optJSONObject("series_done")?.let { sd ->
            val ks = sd.keys()
            while (ks.hasNext()) {
                val k = ks.next()
                val a = sd.optJSONArray(k) ?: continue
                e.putStringSet("series_done_$k", HashSet<String>().apply { for (i in 0 until a.length()) add(a.optString(i)) })
            }
        }
        if (o.has("parental")) e.putBoolean("parental", o.optBoolean("parental"))
        if (o.has("pin")) e.putString("pin", o.optString("pin"))
        val act = o.optString("active")
        val ids = HashSet<String>()
        o.optJSONArray("lists")?.let { a -> for (i in 0 until a.length()) ids.add(a.optJSONObject(i)?.optString("id").orEmpty()) }
        if (act.isNotEmpty() && act in ids && active(c) !in ids) e.putString("active", act)
        e.apply()
    }
}
