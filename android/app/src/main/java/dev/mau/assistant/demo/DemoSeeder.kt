package dev.mau.assistant.demo

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import dev.mau.assistant.control.AgentBus
import dev.mau.assistant.control.LiveRun
import dev.mau.assistant.control.Prompt
import dev.mau.assistant.core.Db
import dev.mau.assistant.core.Prefs

/** Store-screenshot data. Only ever called when BuildConfig.DEMO. All names/content are fictional. */
object DemoSeeder {
    private const val MIN = 60_000L

    fun seedOnce(ctx: Context, db: Db, prefs: Prefs) {
        val sp = ctx.getSharedPreferences("demo", Context.MODE_PRIVATE)
        if (sp.getBoolean("seeded", false)) return
        seed(db, prefs)
        sp.edit().putBoolean("seeded", true).apply()
    }

    /** Demo-only screenshot hooks: --es demo live | confirm | clear | reseed | onboarding */
    fun handleIntent(ctx: Context, i: Intent?) {
        val app = dev.mau.assistant.MauApp.get(ctx)
        when (i?.getStringExtra("demo")) {
            "live" -> {
                AgentBus.prompt.value = null
                AgentBus.live.value = LiveRun(
                    runId = 9001, task = "Compare ride prices to the airport", origin = "chat", status = "Comparing prices…",
                    lines = listOf("Opening Uber", "Entered destination: Airport Terminal 2", "UberX $24.80 · 12 min away", "Opening Lyft", "Entered destination: Airport Terminal 2"),
                    costUsd = 0.003,
                )
            }
            "confirm" -> {
                AgentBus.live.value = LiveRun(9001, "Book the cheapest ride to the airport", "chat", "Waiting for your OK",
                    listOf("Compared Uber and Lyft", "Uber is cheapest: UberX $24.80"), 0.004)
                AgentBus.prompt.value = Prompt(AgentBus.nextId(), "confirm", "Book an UberX to the airport for $24.80?", listOf("Yes", "No"))
            }
            "clear" -> { AgentBus.live.value = null; AgentBus.prompt.value = null }
            "reseed" -> { wipe(app.db); seed(app.db, app.prefs) }
            "onboarding" -> app.prefs.onboarded = false
            "onboarded" -> app.prefs.onboarded = true
        }
    }

    private fun wipe(db: Db) {
        val w = db.writableDatabase
        listOf("memories", "runs", "steps", "schedules", "inbox", "triggers").forEach { w.delete(it, null, null) }
    }

    private fun seed(db: Db, prefs: Prefs) {
        prefs.onboarded = true
        prefs.ownerName = "Alex"
        prefs.blockedPackages = ""
        prefs.autopilot = "contacts"
        val now = System.currentTimeMillis()
        val w = db.writableDatabase

        fun run(task: String, origin: String, summary: String, cost: Double, agoMin: Long, steps: List<Triple<String, String, String>>) {
            val start = now - agoMin * MIN
            val id = w.insert("runs", null, ContentValues().apply {
                put("task", task); put("origin", origin); put("status", "success"); put("summary", summary); put("cost", cost)
                put("started", start); put("ended", start + 42_000)
            })
            steps.forEachIndexed { n, (tool, input, result) ->
                w.insert("steps", null, ContentValues().apply {
                    put("run_id", id); put("n", n + 1); put("tool", tool); put("input", input); put("result", result)
                    put("error", 0); put("t", start + (n + 1) * 5_000L)
                })
            }
        }
        run("Remind me every weekday at 9 to check email", "chat", "Done. I'll remind you every weekday at 9:00 AM to check your email.", 0.002, 300,
            listOf(Triple("schedule_task", "weekdays 09:00", "Scheduled: Check email (weekdays 09:00)"), Triple("finish", "", "Reminder created")))
        run("What's important in my messages?", "voice", "2 need you today: Liam Walsh asks you to confirm Friday's 3 PM review, and Mom wants to know when you land. Everything else can wait.", 0.004, 215,
            listOf(Triple("check_notifications", "last 24h", "14 messages from 6 apps"), Triple("finish", "", "2 important")))
        run("Text Emma that I'm running 10 min late", "voice", "Sent to Emma Clarke on Messages: \"Hey, running about 10 minutes late - see you soon!\"", 0.003, 160,
            listOf(Triple("open_app", "Messages", "Opened Messages"), Triple("tap", "Emma Clarke", "Opened conversation"),
                Triple("type_text", "Running about 10 minutes late", "Typed message"), Triple("tap", "Send", "Message sent")))
        run("Reorder my usual groceries and show me the cart total", "chat", "Your usual 9 items are in the cart: total $63.40 with free delivery tomorrow 8-10 AM. I stopped before checkout.", 0.006, 95,
            listOf(Triple("open_app", "Grocery", "Opened app"), Triple("tap", "Buy again", "Opened past orders"), Triple("tap", "Add all", "9 items added"),
                Triple("report_cart", "", "Cart total $63.40 · free delivery")))
        run("Compare ride prices to the airport", "chat", "UberX $24.80 (4 min away) is $3.10 cheaper than Lyft $27.90. Want me to book it?", 0.005, 40,
            listOf(Triple("open_app", "Uber", "Opened Uber"), Triple("type_text", "Airport Terminal 2", "Destination set"), Triple("report_quotes", "Uber", "UberX $24.80 · Comfort $31.20"),
                Triple("open_app", "Lyft", "Opened Lyft"), Triple("report_quotes", "Lyft", "Lyft $27.90 · Lux $44.00"), Triple("finish", "", "Cheapest: UberX $24.80")))
        run("Set an alarm for 6:30 tomorrow", "voice", "Alarm set for 6:30 AM tomorrow.", 0.001, 12,
            listOf(Triple("set_alarm", "06:30", "Alarm set for 06:30"), Triple("finish", "", "Done")))

        fun mail(app: String, pkg: String, sender: String, text: String, agoMin: Long, imp: String, reason: String, reply: String, status: String = "notified", canReply: Boolean = true) {
            w.insert("inbox", null, ContentValues().apply {
                put("nkey", "demo-$sender-$agoMin"); put("pkg", pkg); put("app", app); put("sender", sender); put("text", text)
                put("time", now - agoMin * MIN); put("can_reply", if (canReply) 1 else 0); put("importance", imp); put("reason", reason)
                put("suggested", reply); put("status", status); put("sensitive", 0)
            })
        }
        mail("Messages", "com.google.android.apps.messaging", "Mom", "Honey what time does your flight land tomorrow? Dad wants to pick you up", 6, "urgent",
            "Family asking for a time-sensitive detail", "Lands at 4:15 PM! Tell Dad thank you, see you then.")
        mail("Slack", "com.Slack", "Liam Walsh", "Can you confirm the Friday 3 PM review is still on? I need to book the room.", 25, "high",
            "Colleague needs a confirmation today", "Yes, Friday 3 PM works for me. Please go ahead and book the room.")
        mail("WhatsApp", "com.whatsapp", "Sophie Martin", "Are we still on for dinner Saturday? I can book that Italian place at 7:30", 70, "high",
            "Friend waiting on your plans", "Yes, Saturday works! 7:30 sounds perfect.")
        mail("Messages", "com.google.android.apps.messaging", "Emma Clarke", "No worries, take your time! I'll grab us a table.", 150, "normal",
            "Reply to your earlier message, no action needed", "", "auto-replied")
        mail("Telegram", "org.telegram.messenger", "Daniel Park", "Sent you the photos from the trip, check the album when you have a sec", 200, "normal",
            "Casual update, no deadline", "Got them, thanks Daniel! They look great.")
        mail("Gmail", "com.google.android.gm", "Olivia Bennett", "Invoice #2043 is attached, due on the 28th. Let me know if anything looks off.", 260, "high",
            "Invoice with a due date next week", "Thanks Olivia, received. I'll process it before the 28th.")
        mail("WhatsApp", "com.whatsapp", "Sophie Martin", "Haha ok, I'll bring dessert then", 400, "normal", "Light chat", "", "auto-replied")

        w.insert("triggers", null, ContentValues().apply {
            put("name", "Ring me for Mom"); put("app", ""); put("sender", "Mom"); put("contains", ""); put("action", "ring")
            put("task", ""); put("created", now - 5 * 86_400_000L)
        })
        w.insert("triggers", null, ContentValues().apply {
            put("name", "Draft replies to work chat"); put("app", "Slack"); put("sender", ""); put("contains", "can you"); put("action", "draft_reply")
            put("task", "Short, friendly and professional"); put("created", now - 4 * 86_400_000L)
        })
        w.insert("triggers", null, ContentValues().apply {
            put("name", "Auto-reply when driving"); put("app", ""); put("sender", "Emma Clarke"); put("contains", "where are you"); put("action", "auto_reply")
            put("task", "Say I'm on my way and will arrive shortly"); put("created", now - 3 * 86_400_000L)
        })
        db.addSchedule("Weekday email check", "Remind me to check my email", "daily", "09:00", null, null)
        db.addSchedule("Evening digest", "Tell me what's important in my messages today", "daily", "21:00", null, null)
        w.update("schedules", ContentValues().apply { put("last_run", now - 14 * 3_600_000L) }, "title=?", arrayOf("Evening digest"))

        db.addMemory("Home: 22 Baker Street", "address", "user")
        db.addMemory("Prefers aisle seats on flights", "travel", "user")
        db.addMemory("Usual coffee: oat flat white", "food", "agent")
        db.addMemory("Emma Clarke is my sister", "people", "agent")
        db.addMemory("Likes Italian food, allergic to peanuts", "food", "user")
        db.addMemory("Gym on Tuesdays and Thursdays at 6 PM", "routine", "agent")
        // stagger memory timestamps so the list reads naturally
        w.rawQuery("SELECT id FROM memories ORDER BY id", null).use { c ->
            var d = 6L
            while (c.moveToNext()) { w.execSQL("UPDATE memories SET created=? WHERE id=?", arrayOf(now - d * 86_400_000L, c.getLong(0))); d-- }
        }
    }
}
