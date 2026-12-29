package com.kosherride.filter.sync

import org.json.JSONArray
import org.json.JSONObject

/**
 * מיזוג של שלוש גרסאות: base = הדיווח האחרון שהאתר קיבל, mine = המצב במכשיר עכשיו, theirs = המדיניות מהאתר.
 * רק מה שהמנהל באמת שינה באתר (theirs שונה מ-base) נכנס; שינוי שנעשה בינתיים במכשיר נשאר.
 * זהה ל-server/src/merge.js.
 */
object PolicyMerge {
    fun same(a: Any?, b: Any?): Boolean = when {
        a is JSONObject && b is JSONObject ->
            a.length() == b.length() && a.keys().asSequence().all { b.has(it) && same(a.get(it), b.get(it)) }
        a is JSONArray && b is JSONArray ->
            a.length() == b.length() && (0 until a.length()).all { same(a.get(it), b.get(it)) }
        a is Number && b is Number -> a.toDouble() == b.toDouble()
        else -> a == b
    }

    private fun plain(x: Any?): List<Any>? =
        (x as? JSONArray)?.let { a -> (0 until a.length()).map { a.get(it) }.takeIf { l -> l.none { it is JSONObject || it is JSONArray } } }

    fun merge(base: JSONObject, mine: JSONObject, theirs: JSONObject): JSONObject {
        val out = JSONObject()
        for (k in (mine.keys().asSequence() + theirs.keys().asSequence()).toSet()) {
            val inB = base.has(k); val inM = mine.has(k); val inT = theirs.has(k)
            if (!inT) { if (!inB) out.put(k, mine.get(k)); continue }
            val t = theirs.get(k)
            val b = if (inB) base.get(k) else null
            if (!inM) { if (!inB || !same(b, t)) out.put(k, t); continue }
            val m = mine.get(k)
            if (inB && same(b, t)) { out.put(k, m); continue }
            val pb = plain(b); val pm = plain(m); val pt = plain(t)
            out.put(k, when {
                t is JSONObject && m is JSONObject -> merge(b as? JSONObject ?: JSONObject(), m, t)
                pb != null && pm != null && pt != null ->
                    JSONArray(LinkedHashSet(pm.filter { it !in pb || it in pt } + pt.filter { it !in pb }))
                else -> t
            })
        }
        return out
    }
}
