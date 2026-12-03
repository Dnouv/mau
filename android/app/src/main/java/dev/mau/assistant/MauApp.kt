package dev.mau.assistant

import android.app.Application
import android.content.Context
import dev.mau.assistant.control.Notifications
import dev.mau.assistant.core.Db
import dev.mau.assistant.core.Prefs
import java.io.File

class MauApp : Application() {
    lateinit var prefs: Prefs
    lateinit var db: Db

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        dev.mau.assistant.core.Brand.name = prefs.assistantName
        db = Db(this)
        Notifications.createChannels(this)
        importDevKey()
        if (BuildConfig.DEMO) dev.mau.assistant.demo.DemoSeeder.seedOnce(this, db, prefs)
    }

    /**
     * Dev convenience (debug builds): `adb shell run-as dev.mau.assistant` can drop the API key into
     * files/import_openai_key; it is moved into Keystore-encrypted storage and the file is deleted.
     */
    private fun importDevKey() {
        if (!BuildConfig.DEBUG) return
        val f = File(filesDir, "import_openai_key")
        if (f.exists()) {
            f.readText().trim().takeIf { it.startsWith("sk-") }?.let { prefs.openAiKey = it }
            f.delete()
        }
    }

    companion object {
        fun get(ctx: Context) = ctx.applicationContext as MauApp
    }
}
