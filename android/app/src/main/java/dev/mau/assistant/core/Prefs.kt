package dev.mau.assistant.core

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** App settings. The API key is encrypted with an Android Keystore key that never leaves the device. */
class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("mau", Context.MODE_PRIVATE)

    var model: String
        get() = sp.getString("model", "gpt-6-luna")!!
        set(v) = sp.edit().putString("model", v).apply()
    var reasoningEffort: String
        get() = sp.getString("effort", "")!!
        set(v) = sp.edit().putString("effort", v).apply()
    var perRunUsd: Float
        get() = sp.getFloat("per_run_usd", 0.15f)
        set(v) = sp.edit().putFloat("per_run_usd", v).apply()
    var dailyUsd: Float
        get() = sp.getFloat("daily_usd", 0.50f)
        set(v) = sp.edit().putFloat("daily_usd", v).apply()
    var maxSteps: Int
        get() = sp.getInt("max_steps", 30)
        set(v) = sp.edit().putInt("max_steps", v).apply()
    var vision: Boolean
        get() = sp.getBoolean("vision", true)
        set(v) = sp.edit().putBoolean("vision", v).apply()
    var voiceReplies: Boolean
        get() = sp.getBoolean("voice_replies", true)
        set(v) = sp.edit().putBoolean("voice_replies", v).apply()
    /** Kill switch: nothing starts (manual, scheduled, or background) while paused. */
    var paused: Boolean
        get() = sp.getBoolean("paused", false)
        set(v) = sp.edit().putBoolean("paused", v).apply()
    /** Packages the agent must never operate (payments/banking by default). Comma-separated. */
    var blockedPackages: String
        get() = sp.getString("blocked_pkgs", DEFAULT_BLOCKED)!!
        set(v) = sp.edit().putString("blocked_pkgs", v).apply()
    var ownerName: String
        get() = sp.getString("owner_name", "")!!
        set(v) = sp.edit().putString("owner_name", v).apply()
    /** What the assistant calls itself everywhere in the UI, cards, notifications and signatures. */
    var assistantName: String
        get() = sp.getString("assistant_name", "Mau")!!.ifBlank { "Mau" }
        set(v) { val n = v.trim().take(24).ifBlank { "Mau" }; sp.edit().putString("assistant_name", n).apply(); dev.mau.assistant.core.Brand.name = n }
    /** Offer a stronger model before tasks that look challenging (games, research, comparisons...). */
    var askModelForHard: Boolean
        get() = sp.getBoolean("ask_model_hard", true)
        set(v) = sp.edit().putBoolean("ask_model_hard", v).apply()
    /** Inbox: watch notifications from these apps (user-chosen; messaging apps by default). */
    var watchedApps: String
        get() = sp.getString("watched_apps", DEFAULT_WATCHED)!!
        set(v) = sp.edit().putString("watched_apps", v).apply()
    var inboxEnabled: Boolean
        get() = sp.getBoolean("inbox_enabled", true)
        set(v) = sp.edit().putBoolean("inbox_enabled", v).apply()
    /** Ring (play the ringtone, not just notify) for messages rated urgent. Off by default: a notification/card is enough.
     *  (New key: the old "ring_urgent" defaulted to on.) */
    var ringUrgent: Boolean
        get() = sp.getBoolean("ring_urgent_v2", false)
        set(v) = sp.edit().putBoolean("ring_urgent_v2", v).apply()
    /** Send messages without asking when the user asked Mau to message someone / reply back. Payments etc. still ask. */
    var autoSendMessages: Boolean
        get() = sp.getBoolean("auto_send_msgs", true)
        set(v) = sp.edit().putBoolean("auto_send_msgs", v).apply()
    /** Autopilot: reply to incoming messages without asking. off | contacts | everyone (never groups / codes / promos). */
    var autopilot: String
        get() = sp.getString("autopilot", "off")!!      // opt-in: replying for the user is their call
        set(v) = sp.edit().putString("autopilot", v).apply()
    /** Tag auto-replies so people know an assistant wrote them. */
    var signAutoReplies: Boolean
        get() = sp.getBoolean("sign_auto", true)
        set(v) = sp.edit().putBoolean("sign_auto", v).apply()
    var autopilotDailyCap: Int
        get() = sp.getInt("autopilot_cap", 30)
        set(v) = sp.edit().putInt("autopilot_cap", v).apply()
    fun watchedSet(): Set<String> = watchedApps.split(",").map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    var onboarded: Boolean
        get() = sp.getBoolean("onboarded", false)
        set(v) = sp.edit().putBoolean("onboarded", v).apply()

    fun blockedSet(): Set<String> = blockedPackages.split(",").map { it.trim() }.filter { it.isNotEmpty() }.toSet()

    // ---- secrets ---------------------------------------------------------
    var openAiKey: String
        get() = sp.getString("openai_key_enc", null)?.let { decrypt(it) } ?: ""
        set(v) = sp.edit().putString("openai_key_enc", if (v.isBlank()) null else encrypt(v.trim())).apply()

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        )
        return gen.generateKey()
    }

    private fun encrypt(plain: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val out = c.iv + c.doFinal(plain.toByteArray())
        return Base64.encodeToString(out, Base64.NO_WRAP)
    }

    private fun decrypt(enc: String): String? = runCatching {
        val raw = Base64.decode(enc, Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, raw.copyOfRange(0, 12)))
        String(c.doFinal(raw.copyOfRange(12, raw.size)))
    }.getOrNull()

    companion object {
        private const val ALIAS = "mau_secrets_v1"
        const val DEFAULT_WATCHED =
            "com.whatsapp,com.whatsapp.w4b,jp.naver.line.android,org.telegram.messenger,com.google.android.apps.messaging,com.google.android.gm," +
                "com.Slack,com.microsoft.teams,com.discord,com.instagram.android,com.linkedin.android"
        const val DEFAULT_BLOCKED =
            "com.google.android.apps.nbu.paisa.user,com.phonepe.app,net.one97.paytm,in.org.npci.upiapp," +
                "com.sbi.lotusintouch,com.csam.icici.bank.imobile,com.snapwork.hdfc,com.axis.mobile,com.kotak811mobilebankingapp," +
                // authenticators, password managers, wallets
                "com.google.android.apps.authenticator2,com.azure.authenticator,com.authy.authy,com.x8bit.bitwarden," +
                "com.agilebits.onepassword,com.lastpass.lpandroid,com.google.android.apps.walletnfcrel,com.dreamplug.androidapp," +
                "com.mobikwik_new,com.freecharge.android,jp.ne.paypay.android.app,jp.co.rakuten.pay,jp.auone.wallet"
    }
}
