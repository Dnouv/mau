package dev.mau.assistant.core

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONObject

data class Memory(val id: Long, val text: String, val tags: String, val created: Long, val source: String)
data class Run(
    val id: Long, val task: String, val origin: String, val status: String, val summary: String,
    val costUsd: Double, val started: Long, val ended: Long?, val report: String?,
)
data class Step(val runId: Long, val n: Int, val tool: String, val input: String, val result: String, val error: Boolean, val t: Long)
data class Schedule(
    val id: Long, val title: String, val task: String, val kind: String,   // once | daily | interval
    val timeOfDay: String?, val atMillis: Long?, val everyMinutes: Int?, val enabled: Boolean,
    val lastRun: Long?, val created: Long,
)
/** A notification Mau saw (only from apps the user chose to watch). */
data class InboxItem(
    val id: Long, val key: String, val pkg: String, val app: String, val sender: String, val text: String, val time: Long,
    val canReply: Boolean, val importance: String, val reason: String, val suggestedReply: String, val status: String,
    val sensitive: Boolean,
)

/** "When X happens, do Y" rule evaluated on every new watched notification. */
data class Trigger(
    val id: Long, val name: String, val app: String, val from: String, val contains: String,
    val action: String,          // notify | ring | draft_reply | auto_reply | run_task
    val task: String, val enabled: Boolean, val created: Long,
    val once: Boolean = false,     // delete after it fires (e.g. "when Sam replies, answer")
    val expires: Long = 0,         // 0 = never
)

data class McpServer(
    val id: Long, val name: String, val url: String, val token: String, val enabled: Boolean,
    val trusted: Boolean,   // trusted = read-only tools may run without per-call approval
)

/** Plain SQLite (no annotation processors) holding everything Mau remembers. Lives only on the device. */
class Db(ctx: Context) : SQLiteOpenHelper(ctx, "mau.db", null, 2) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE memories(id INTEGER PRIMARY KEY AUTOINCREMENT, text TEXT NOT NULL, tags TEXT NOT NULL DEFAULT '', created INTEGER NOT NULL, source TEXT NOT NULL DEFAULT 'agent')")
        db.execSQL("CREATE TABLE runs(id INTEGER PRIMARY KEY AUTOINCREMENT, task TEXT NOT NULL, origin TEXT NOT NULL, status TEXT NOT NULL, summary TEXT NOT NULL DEFAULT '', cost REAL NOT NULL DEFAULT 0, started INTEGER NOT NULL, ended INTEGER, report TEXT)")
        db.execSQL("CREATE TABLE steps(run_id INTEGER NOT NULL, n INTEGER NOT NULL, tool TEXT NOT NULL, input TEXT NOT NULL, result TEXT NOT NULL, error INTEGER NOT NULL, t INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE schedules(id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL, task TEXT NOT NULL, kind TEXT NOT NULL, time_of_day TEXT, at_millis INTEGER, every_minutes INTEGER, enabled INTEGER NOT NULL DEFAULT 1, last_run INTEGER, created INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE mcp_servers(id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, url TEXT NOT NULL, token TEXT NOT NULL DEFAULT '', enabled INTEGER NOT NULL DEFAULT 1, trusted INTEGER NOT NULL DEFAULT 0)")
        db.execSQL("CREATE INDEX steps_run ON steps(run_id)")
        createV2(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) {
        if (old < 2) createV2(db)        // keeps every existing memory, run and schedule
    }

    private fun createV2(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS inbox(id INTEGER PRIMARY KEY AUTOINCREMENT, nkey TEXT NOT NULL, pkg TEXT NOT NULL, app TEXT NOT NULL, sender TEXT NOT NULL, text TEXT NOT NULL, time INTEGER NOT NULL, can_reply INTEGER NOT NULL DEFAULT 0, importance TEXT NOT NULL DEFAULT '', reason TEXT NOT NULL DEFAULT '', suggested TEXT NOT NULL DEFAULT '', status TEXT NOT NULL DEFAULT 'new', sensitive INTEGER NOT NULL DEFAULT 0)")
        db.execSQL("CREATE INDEX IF NOT EXISTS inbox_time ON inbox(time)")
        db.execSQL("CREATE TABLE IF NOT EXISTS triggers(id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, app TEXT NOT NULL DEFAULT '', sender TEXT NOT NULL DEFAULT '', contains TEXT NOT NULL DEFAULT '', action TEXT NOT NULL, task TEXT NOT NULL DEFAULT '', enabled INTEGER NOT NULL DEFAULT 1, created INTEGER NOT NULL, once INTEGER NOT NULL DEFAULT 0, expires INTEGER NOT NULL DEFAULT 0)")
    }

    // ---- inbox -------------------------------------------------------------------
    fun addInbox(key: String, pkg: String, app: String, sender: String, text: String, time: Long, canReply: Boolean, sensitive: Boolean): Long =
        writableDatabase.insert("inbox", null, ContentValues().apply {
            put("nkey", key); put("pkg", pkg); put("app", app); put("sender", sender); put("text", text.take(2000)); put("time", time)
            put("can_reply", if (canReply) 1 else 0); put("sensitive", if (sensitive) 1 else 0)
            if (sensitive) { put("importance", "low"); put("reason", "security code / sensitive - never sent to AI"); put("status", "seen") }
        })

    fun isDuplicateInbox(pkg: String, sender: String, text: String, withinMs: Long = 120_000): Boolean =
        readableDatabase.rawQuery("SELECT 1 FROM inbox WHERE pkg=? AND sender=? AND text=? AND time>? LIMIT 1",
            arrayOf(pkg, sender, text.take(2000), "${System.currentTimeMillis() - withinMs}")).use { it.moveToFirst() }

    fun setTriage(id: Long, importance: String, reason: String, suggested: String) =
        writableDatabase.update("inbox", ContentValues().apply { put("importance", importance); put("reason", reason); put("suggested", suggested) }, "id=?", arrayOf("$id"))

    fun setInboxStatus(id: Long, status: String) =
        writableDatabase.update("inbox", ContentValues().apply { put("status", status) }, "id=?", arrayOf("$id"))

    fun inbox(sinceMs: Long = 0, limit: Int = 200): List<InboxItem> = readableDatabase.rawQuery(
        "SELECT id,nkey,pkg,app,sender,text,time,can_reply,importance,reason,suggested,status,sensitive FROM inbox WHERE time>=? ORDER BY time DESC LIMIT $limit",
        arrayOf("$sinceMs"),
    ).use { c ->
        buildList {
            while (c.moveToNext()) add(InboxItem(c.getLong(0), c.getString(1), c.getString(2), c.getString(3), c.getString(4), c.getString(5),
                c.getLong(6), c.getInt(7) == 1, c.getString(8), c.getString(9), c.getString(10), c.getString(11), c.getInt(12) == 1))
        }
    }

    fun autoRepliesSince(t: Long, sender: String? = null): Int = readableDatabase.rawQuery(
        "SELECT COUNT(*) FROM inbox WHERE status='auto-replied' AND time>=?" + (if (sender != null) " AND sender=?" else ""),
        if (sender != null) arrayOf("$t", sender) else arrayOf("$t"),
    ).use { if (it.moveToFirst()) it.getInt(0) else 0 }

    fun inboxItem(id: Long) = inbox(0, 1000).firstOrNull { it.id == id }
    fun untriaged(limit: Int = 20) = inbox(System.currentTimeMillis() - 6 * 3600_000L, 300).filter { it.importance.isBlank() && !it.sensitive }.take(limit)

    // ---- triggers ------------------------------------------------------------------
    fun addTrigger(name: String, app: String, from: String, contains: String, action: String, task: String, once: Boolean = false, expires: Long = 0): Long =
        writableDatabase.insert("triggers", null, ContentValues().apply {
            put("name", name); put("app", app); put("sender", from); put("contains", contains); put("action", action); put("task", task)
            put("created", System.currentTimeMillis()); put("once", if (once) 1 else 0); put("expires", expires)
        })

    fun triggers(): List<Trigger> = readableDatabase.rawQuery("SELECT id,name,app,sender,contains,action,task,enabled,created,once,expires FROM triggers ORDER BY created DESC", null).use { c ->
        buildList { while (c.moveToNext()) add(Trigger(c.getLong(0), c.getString(1), c.getString(2), c.getString(3), c.getString(4), c.getString(5), c.getString(6), c.getInt(7) == 1, c.getLong(8), c.getInt(9) == 1, c.getLong(10))) }
    }

    fun setTriggerEnabled(id: Long, on: Boolean) =
        writableDatabase.update("triggers", ContentValues().apply { put("enabled", if (on) 1 else 0) }, "id=?", arrayOf("$id"))
    fun deleteTrigger(id: Long) = writableDatabase.delete("triggers", "id=?", arrayOf("$id")) > 0

    // ---- memories ----------------------------------------------------------
    fun addMemory(text: String, tags: String = "", source: String = "agent"): Long =
        writableDatabase.insert("memories", null, ContentValues().apply {
            put("text", text.trim()); put("tags", tags); put("created", System.currentTimeMillis()); put("source", source)
        })

    fun deleteMemory(id: Long) = writableDatabase.delete("memories", "id=?", arrayOf("$id")) > 0
    fun updateMemory(id: Long, text: String) =
        writableDatabase.update("memories", ContentValues().apply { put("text", text) }, "id=?", arrayOf("$id"))

    fun memories(limit: Int = 500): List<Memory> =
        readableDatabase.rawQuery("SELECT id,text,tags,created,source FROM memories ORDER BY created DESC LIMIT $limit", null).use { c ->
            buildList { while (c.moveToNext()) add(Memory(c.getLong(0), c.getString(1), c.getString(2), c.getLong(3), c.getString(4))) }
        }

    /** Simple keyword relevance + recency. Good enough on-device; swap for embeddings later. */
    fun searchMemories(query: String, limit: Int = 8): List<Memory> {
        val words = query.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length > 2 }.toSet()
        val all = memories()
        if (words.isEmpty()) return all.take(limit)
        return all.map { m -> m to words.count { w -> m.text.lowercase().contains(w) || m.tags.lowercase().contains(w) } }
            .filter { it.second > 0 }.sortedWith(compareByDescending<Pair<Memory, Int>> { it.second }.thenByDescending { it.first.created })
            .take(limit).map { it.first }
    }

    // ---- runs --------------------------------------------------------------
    fun startRun(task: String, origin: String): Long = writableDatabase.insert("runs", null, ContentValues().apply {
        put("task", task); put("origin", origin); put("status", "running"); put("started", System.currentTimeMillis())
    })

    fun finishRun(id: Long, status: String, summary: String, cost: Double, report: JSONObject?) {
        writableDatabase.update("runs", ContentValues().apply {
            put("status", status); put("summary", summary); put("cost", cost); put("ended", System.currentTimeMillis())
            put("report", report?.toString())
        }, "id=?", arrayOf("$id"))
    }

    fun addStep(s: Step) = writableDatabase.insert("steps", null, ContentValues().apply {
        put("run_id", s.runId); put("n", s.n); put("tool", s.tool); put("input", s.input.take(2000))
        put("result", s.result.take(2000)); put("error", if (s.error) 1 else 0); put("t", s.t)
    })

    fun runs(limit: Int = 100): List<Run> = readableDatabase.rawQuery(
        "SELECT id,task,origin,status,summary,cost,started,ended,report FROM runs ORDER BY started DESC LIMIT $limit", null
    ).use { c -> buildList { while (c.moveToNext()) add(readRun(c)) } }

    fun searchRuns(query: String, limit: Int = 5): List<Run> {
        val words = query.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length > 2 }
        return runs(300).filter { r -> words.any { w -> (r.task + " " + r.summary).lowercase().contains(w) } }.take(limit)
    }

    fun steps(runId: Long): List<Step> = readableDatabase.rawQuery(
        "SELECT run_id,n,tool,input,result,error,t FROM steps WHERE run_id=? ORDER BY n", arrayOf("$runId")
    ).use { c -> buildList { while (c.moveToNext()) add(Step(c.getLong(0), c.getInt(1), c.getString(2), c.getString(3), c.getString(4), c.getInt(5) == 1, c.getLong(6))) } }

    fun spentSince(t: Long): Double = readableDatabase.rawQuery("SELECT COALESCE(SUM(cost),0) FROM runs WHERE started>=?", arrayOf("$t"))
        .use { c -> if (c.moveToFirst()) c.getDouble(0) else 0.0 }

    private fun readRun(c: android.database.Cursor) = Run(
        c.getLong(0), c.getString(1), c.getString(2), c.getString(3), c.getString(4), c.getDouble(5), c.getLong(6),
        if (c.isNull(7)) null else c.getLong(7), if (c.isNull(8)) null else c.getString(8),
    )

    // ---- schedules -----------------------------------------------------------
    fun addSchedule(title: String, task: String, kind: String, timeOfDay: String?, atMillis: Long?, everyMinutes: Int?): Long =
        writableDatabase.insert("schedules", null, ContentValues().apply {
            put("title", title); put("task", task); put("kind", kind); put("time_of_day", timeOfDay)
            put("at_millis", atMillis); put("every_minutes", everyMinutes); put("created", System.currentTimeMillis())
        })

    fun schedules(): List<Schedule> = readableDatabase.rawQuery(
        "SELECT id,title,task,kind,time_of_day,at_millis,every_minutes,enabled,last_run,created FROM schedules ORDER BY created DESC", null
    ).use { c ->
        buildList {
            while (c.moveToNext()) add(
                Schedule(
                    c.getLong(0), c.getString(1), c.getString(2), c.getString(3), c.getString(4),
                    if (c.isNull(5)) null else c.getLong(5), if (c.isNull(6)) null else c.getInt(6), c.getInt(7) == 1,
                    if (c.isNull(8)) null else c.getLong(8), c.getLong(9),
                )
            )
        }
    }

    fun schedule(id: Long) = schedules().firstOrNull { it.id == id }
    fun setScheduleEnabled(id: Long, on: Boolean) =
        writableDatabase.update("schedules", ContentValues().apply { put("enabled", if (on) 1 else 0) }, "id=?", arrayOf("$id"))
    fun markScheduleRan(id: Long) =
        writableDatabase.update("schedules", ContentValues().apply { put("last_run", System.currentTimeMillis()) }, "id=?", arrayOf("$id"))
    fun deleteSchedule(id: Long) = writableDatabase.delete("schedules", "id=?", arrayOf("$id")) > 0

    // ---- MCP servers -----------------------------------------------------------
    fun addMcp(name: String, url: String, token: String, trusted: Boolean): Long =
        writableDatabase.insert("mcp_servers", null, ContentValues().apply {
            put("name", name); put("url", url); put("token", token); put("trusted", if (trusted) 1 else 0)
        })

    fun mcpServers(): List<McpServer> = readableDatabase.rawQuery("SELECT id,name,url,token,enabled,trusted FROM mcp_servers", null).use { c ->
        buildList { while (c.moveToNext()) add(McpServer(c.getLong(0), c.getString(1), c.getString(2), c.getString(3), c.getInt(4) == 1, c.getInt(5) == 1)) }
    }

    fun setMcpEnabled(id: Long, on: Boolean) =
        writableDatabase.update("mcp_servers", ContentValues().apply { put("enabled", if (on) 1 else 0) }, "id=?", arrayOf("$id"))
    fun setMcpTrusted(id: Long, on: Boolean) =
        writableDatabase.update("mcp_servers", ContentValues().apply { put("trusted", if (on) 1 else 0) }, "id=?", arrayOf("$id"))
    fun deleteMcp(id: Long) = writableDatabase.delete("mcp_servers", "id=?", arrayOf("$id")) > 0
}
