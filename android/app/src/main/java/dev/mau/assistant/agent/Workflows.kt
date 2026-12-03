package dev.mau.assistant.agent

import android.content.Context
import dev.mau.assistant.control.AgentBus
import dev.mau.assistant.control.UserChannel
import dev.mau.assistant.core.Db
import dev.mau.assistant.core.Prefs
import dev.mau.assistant.device.AgentA11yService
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject

/**
 * Multi-app comparisons (port of mau/workflows.py). One focused agent run per app; the comparison itself is
 * plain code: prices are checked against text that was really on screen, rides are grouped into classes,
 * grocery prefers the requested pack size, and cart restoration is judged by the executor's own add/remove
 * ledger - never by the model's word alone.
 */
class Workflows(private val ctx: Context, private val prefs: Prefs, private val db: Db, private val user: UserChannel) {

    data class AppRun(val app: String, val status: String, val reports: JSONArray, val seen: String, val adds: Int, val removes: Int, val cost: Double)

    suspend fun compare(kind: String, query: String, apps0: List<String>, cartCheck: Boolean): String {
        val apps = apps0.ifEmpty { if (kind == "rides") listOf("uber", "ola", "rapido") else listOf("zepto", "instamart", "amazon_now") }
        val runs = ArrayList<AppRun>()
        for (id in apps) {
            if (AgentBus.stopRequested) break
            val c = Connectors.get(id) ?: continue
            if (c.packages.none { ctx.packageManager.getLaunchIntentForPackage(it) != null }) {
                runs += AppRun(c.name, "not installed", JSONArray(), "", 0, 0, 0.0); continue
            }
            val task = if (kind == "rides")
                "Get ride prices in ${c.name} from my current location to: $query. Open ${c.name} directly.\n${c.workflows["ride_quote"] ?: ""}\nThen report_quotes(app='${c.name}') and finish."
            else "Price check in ${c.name} for: $query. Open ${c.name} directly.\n${c.workflows["grocery_quote"] ?: ""}" +
                (if (cartCheck) c.workflows["grocery_cart"] ?: "" else "- Do NOT add anything to the cart.\n") +
                "Then report_quotes(app='${c.name}') and finish." + (if (!c.verified) "\n(This app's guide is unverified; be extra careful.)" else "")
            AgentBus.log("■ ${c.name}")
            AgentA11yService.instance?.home(); delay(600)
            val ex = Executor(ctx, prefs, db, user, Policy(cartEdits = cartCheck), vision = prefs.vision)
            val r = AgentRunner(ctx, prefs, db, null).run(task, "compare:${c.id}", ex, topLevel = false,
                maxSteps = if (cartCheck) 35 else 20, maxUsd = prefs.perRunUsd.toDouble())
            runs += AppRun(c.name, r.status, r.reports, ex.seenText.joinToString(" \n ").replace(",", ""), ex.adds, ex.removes, r.costUsd)
            if (ex.adds > ex.removes) AgentBus.log("⚠⚠ ${c.name}: added ${ex.adds}, removed ${ex.removes} - CHECK THE ${c.name.uppercase()} CART")
            AgentA11yService.instance?.let { s -> repeat(3) { s.back(); delay(400) }; s.home() }
            delay(800)
        }
        val report = if (kind == "rides") rides(runs, query) else grocery(runs, query)
        val total = runs.sumOf { it.cost }
        return "$report\n(total ≈\$${"%.4f".format(total)})"
    }

    // ------------------------------------------------------------------ parsing
    private val num = Regex("\\d[\\d,]*(?:\\.\\d+)?")
    fun money(s: String?): Pair<Double, Double>? {
        val n = num.findAll(s ?: return null).map { it.value.replace(",", "").toDouble() }.take(2).toList()
        return if (n.isEmpty()) null else n.min() to n.max()
    }

    fun kilos(unit: String?): Double? {
        val u = unit?.lowercase()?.replace(" ", "") ?: return null
        val m = Regex("(?:(\\d+)x)?([\\d.]+)(kg|ltr|litre|ml|g|l)(?![a-z])").find(u) ?: return null
        val v = m.groupValues[2].toDouble() * (if (m.groupValues[3] in setOf("g", "ml")) 0.001 else 1.0)
        return v * (m.groupValues[1].toDoubleOrNull() ?: 1.0)
    }

    private fun seenOnScreen(price: String, seen: String): Boolean {
        val (lo, hi) = money(price) ?: return false
        fun found(v: Double): Boolean {
            val plain = if (v == Math.floor(v)) v.toLong().toString() else "%.2f".format(v).trimEnd('0').trimEnd('.')
            return listOf(plain, "%.2f".format(v)).any { Regex("(?<![\\d.])${Regex.escape(it)}(?!\\d)").containsMatchIn(seen) }
        }
        return found(lo) && found(hi)
    }

    private val classes = listOf(
        "XL / SUV" to listOf("xl", "uberxl", "suv"), "Premium" to listOf("premier", "premium", "prime plus", "black", "comfort"),
        "Sedan" to listOf("sedan"), "Auto" to listOf("auto"), "Bike / Scooty" to listOf("bike", "moto", "scooty"),
        "Any (range)" to listOf("book any"), "Economy car" to listOf("go", "mini", "economy", "cab", "priority"),
    )
    private val notARide = Regex("\\b(parcel|rental|rentals|hourly|intercity|outstation|delivery|send)\\b", RegexOption.IGNORE_CASE)
    private fun rideClass(name: String) = classes.firstOrNull { (_, ks) -> ks.any { Regex("\\b${Regex.escape(it)}\\b").containsMatchIn(name.lowercase()) } }?.first ?: "Other"

    private data class Q(val app: String, val name: String, val price: String, val lo: Double, val orig: String, val unit: String, val promo: String, val verified: Boolean)

    private fun quotes(r: AppRun): List<Q> = (0 until r.reports.length()).map { r.reports.getJSONObject(it) }
        .filter { it.optString("kind") == "quotes" }.flatMap { rep ->
            val items = rep.optJSONArray("items") ?: JSONArray()
            (0 until items.length()).mapNotNull { i ->
                val it = items.getJSONObject(i); val p = it.optString("price")
                money(p)?.let { m -> Q(r.app, it.optString("name"), p, m.first, it.optString("original_price"), it.optString("unit_size"), it.optString("promo"), seenOnScreen(p, r.seen)) }
            }
        }

    private fun flag(q: Q) = if (q.verified) "" else " ⚠unverified"

    private fun rides(runs: List<AppRun>, dest: String): String {
        val qs = runs.flatMap(::quotes).filterNot { notARide.containsMatchIn(it.name) }
        val byClass = qs.groupBy { rideClass(it.name) }
        val sb = StringBuilder("Ride prices to $dest:\n")
        byClass.entries.sortedBy { e -> e.value.minOf { it.lo } }.forEach { (cls, list) ->
            val best = list.minBy { it.lo }
            val was = if (best.orig.isNotBlank()) " (was ${best.orig})" else ""
            sb.append("• $cls: ${best.app} ${best.name} ${best.price}$was${flag(best)}")
            val others = list.filter { it !== best }.sortedBy { it.lo }.take(3)
            if (others.isNotEmpty()) sb.append("  | also ${others.joinToString("; ") { "${it.app} ${it.price}" }}")
            sb.append("\n")
        }
        qs.filter { rideClass(it.name) != "Any (range)" }.minByOrNull { it.lo }?.let { sb.append("Cheapest overall: ${it.app} ${it.name} at ${it.price}\n") }
        runs.filter { it.status != "success" }.forEach { sb.append("(${it.app}: ${it.status})\n") }
        return sb.toString().trim()
    }

    private fun grocery(runs: List<AppRun>, query: String): String {
        val wantKg = kilos(Regex("\\d+(?:\\.\\d+)?\\s*(?:kg|g|l|ml)\\b").find(query.lowercase())?.value)
        val sb = StringBuilder("Price check: $query\n")
        data class Row(val app: String, val best: Q, val exact: Boolean, val delta: Double?, val same: Boolean, val restored: Boolean?, val fees: String)
        val rows = runs.mapNotNull { r ->
            val qs = quotes(r).ifEmpty { sb.append("• ${r.app}: no listing (${r.status})\n"); return@mapNotNull null }
            val exact = qs.filter { wantKg != null && kilos(it.unit) == wantKg }
            val best = exact.minByOrNull { it.lo } ?: qs.minBy { q -> kilos(q.unit)?.let { q.lo / it } ?: q.lo }
            val carts = (0 until r.reports.length()).map { r.reports.getJSONObject(it) }.filter { it.optString("kind") == "cart" }.associateBy { it.optString("stage") }
            val before = carts["before"]; val with = carts["with_item"]; val after = carts["after"]
            val delta = money(with?.optString("to_pay"))?.first?.let { w -> money(before?.optString("to_pay"))?.first?.let { b -> w - b } }
            val withLines = with?.optJSONArray("lines")
            val same = withLines != null && (0 until withLines.length()).any { i ->
                val l = withLines.getJSONObject(i)
                l.optString("name").lowercase().contains(best.name.lowercase().take(18)) && (l.optString("price").isBlank() || money(l.optString("price"))?.first == best.lo)
            }
            fun norm(o: JSONObject?) = o?.optJSONArray("lines")?.let { a -> (0 until a.length()).map { a.getJSONObject(it).let { l -> l.optString("name").lowercase().take(30) to l.optInt("qty", 1) } }.sortedBy { it.first } }
            val restored = if (carts.isEmpty() && r.adds == 0) null else (norm(before) == norm(after) && r.adds == r.removes)
            Row(r.app, best, exact.isNotEmpty(), delta, same, restored, with?.optString("fees") ?: "")
        }
        rows.forEach { row ->
            val b = row.best
            val perKg = kilos(b.unit)?.let { ", ₹${"%.0f".format(b.lo / it)}/kg" } ?: ""
            sb.append("• ${row.app}: ${b.name} ${b.unit} ${b.price}${if (b.orig.isNotBlank()) " (MRP ${b.orig})" else ""}$perKg${flag(b)}\n")
            if (b.promo.isNotBlank()) sb.append("   offer: ${b.promo}\n")
            row.delta?.let { sb.append("   real payable: +₹${"%.0f".format(it)} incl. fees${if (!row.same) " [cart check used a different pack - not comparable]" else ""}\n") }
            row.restored?.let { sb.append("   cart restored: ${if (it) "yes" else "NO - check your ${row.app} cart!"}\n") }
        }
        val ranked = rows.sortedWith(compareBy({ !it.exact }, { it.best.lo }))
        if (ranked.isNotEmpty()) sb.append("Cheapest listing: ${ranked.first().app} (${ranked.joinToString(" < ") { it.app }})\n")
        rows.filter { it.same && it.delta != null }.takeIf { it.size >= 2 }?.minBy { it.delta!! }?.let { sb.append("Cheapest to actually order: ${it.app} (+₹${"%.0f".format(it.delta)})\n") }
        return sb.toString().trim()
    }
}
