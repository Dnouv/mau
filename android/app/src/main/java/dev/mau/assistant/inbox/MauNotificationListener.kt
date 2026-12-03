package dev.mau.assistant.inbox

import android.app.Notification
import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import dev.mau.assistant.MauApp
import java.util.concurrent.ConcurrentHashMap

/**
 * Watches notifications ONLY from apps the user picked (messaging apps by default). Never-touch apps (banking/UPI)
 * are ignored entirely; anything that looks like an OTP / security code is stored as "sensitive" and never sent to an
 * AI model. Keeps each notification's Reply action in memory so Mau can answer through the app - with the user's OK.
 */
class MauNotificationListener : NotificationListenerService() {

    override fun onListenerConnected() { instance = this }
    override fun onListenerDisconnected() { if (instance === this) instance = null }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val app = MauApp.get(this)
        val prefs = app.prefs
        if (!prefs.inboxEnabled || prefs.paused) return
        val pkg = sbn.packageName
        if (pkg == packageName || pkg !in prefs.watchedSet() || pkg in prefs.blockedSet()) return
        val n = sbn.notification
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0 || n.flags and Notification.FLAG_ONGOING_EVENT != 0) return

        val (sender, text) = extract(n) ?: return
        val self = n.extras.getCharSequence(Notification.EXTRA_SELF_DISPLAY_NAME)?.toString()
        if (Regex("^(you|me|myself)( @.*)?$", RegexOption.IGNORE_CASE).matches(sender.trim()) ||
            (self != null && sender.substringBefore(" @").equals(self, true))) return      // the user's own sent message
        if (text.isBlank() || app.db.isDuplicateInbox(pkg, sender, text)) return
        val label = runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)
        val reply = n.actions?.firstOrNull { a -> a.remoteInputs?.isNotEmpty() == true &&
            (a.semanticAction == Notification.Action.SEMANTIC_ACTION_REPLY || a.title?.toString()?.contains("reply", true) == true) }
        val sensitive = SENSITIVE.containsMatchIn(text) || SENSITIVE.containsMatchIn(sender)
        val id = app.db.addInbox(sbn.key, pkg, label, sender, text, sbn.postTime, reply != null, sensitive)
        if (reply != null) replyActions[id] = reply
        if (!sensitive) Triage.onNew(applicationContext, id)
    }

    /** Sender + latest message text; prefers MessagingStyle (WhatsApp/Telegram/Messages) over the summary line. */
    private fun extract(n: Notification): Pair<String, String>? {
        val e = n.extras
        val title = e.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()
            ?: e.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: ""
        val msgs = if (Build.VERSION.SDK_INT >= 33) e.getParcelableArray(Notification.EXTRA_MESSAGES, android.os.Parcelable::class.java)
            else @Suppress("DEPRECATION") e.getParcelableArray(Notification.EXTRA_MESSAGES)
        val last = msgs?.lastOrNull() as? android.os.Bundle
        if (last != null) {
            val who = last.getCharSequence("sender")?.toString()
            val txt = last.getCharSequence("text")?.toString() ?: return null
            val isGroup = e.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION)
            return (if (isGroup && who != null) "$who @ $title" else who ?: title) to txt
        }
        val text = (e.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: e.getCharSequence(Notification.EXTRA_TEXT))?.toString() ?: return null
        return title to text
    }

    companion object {
        @Volatile var instance: MauNotificationListener? = null
        /** Reply actions of recent notifications, by inbox id (not persisted: they die with the notification). */
        val replyActions = ConcurrentHashMap<Long, Notification.Action>()
        // Must match: "Use 482913 to log in", "482913 is your Instagram code", "認証コード：482913", "ログイン用の確認番号は 4821 です".
        // Must not: "see you at 1930", "call me at 9876", "19時30分に駅で".
        // 4-8 digits; lookarounds instead of \b, which doesn't separate digits from Japanese text.
        private const val DIGITS = "(?<![0-9０-９])[0-9０-９]{4,8}(?![0-9０-９])"
        private const val AUTH = "log ?in|sign ?in|verify|verification|password|passcode|authenticate|confirm your|code|otp|" +
            "認証|確認コード|確認番号|暗証番号|パスワード|ワンタイム|ログイン|コード"
        val SENSITIVE = Regex("\\b(otp|one[- ]time (password|code)|verification code|security code|passcode|login code|pin)\\b|" +
            "$DIGITS.*($AUTH)|($AUTH).*$DIGITS|\\bis your\\b.{0,40}\\bcode\\b|認証コード|確認コード|ワンタイムパスワード|暗証番号",
            RegexOption.IGNORE_CASE)
    }
}
