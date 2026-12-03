package dev.mau.assistant.control

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.RemoteInput

/** Notification buttons: STOP, Approve/Decline, inline reply. Not exported; only our PendingIntents reach it. */
class ActionReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val id = intent.getLongExtra("prompt_id", 0)
        val inboxId = intent.getLongExtra("inbox_id", -1)
        val db = dev.mau.assistant.MauApp.get(ctx).db
        when (intent.action) {
            INBOX_SEND -> db.inboxItem(inboxId)?.let { item ->
                val ok = dev.mau.assistant.inbox.Replies.send(ctx, inboxId, item.suggestedReply)
                Notifications.cancelImportant(ctx, inboxId)
                if (!ok) Notifications.result(ctx, "Couldn't send", "The ${item.app} notification is gone - open ${item.app} to reply.", (9500 + inboxId).toInt())
                return
            }
            INBOX_REPLY -> {
                val text = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(Notifications.KEY_REPLY)?.toString()
                if (!text.isNullOrBlank()) dev.mau.assistant.inbox.Replies.send(ctx, inboxId, text)
                Notifications.cancelImportant(ctx, inboxId); return
            }
            INBOX_DISMISS -> { db.setInboxStatus(inboxId, "dismissed"); Notifications.cancelImportant(ctx, inboxId); return }
            STOP -> AgentBus.stopAll("Stopped from notification")
            APPROVE -> AgentBus.answer(id, "yes")
            DECLINE -> AgentBus.answer(id, null)
            REPLY -> AgentBus.answer(id, RemoteInput.getResultsFromIntent(intent)?.getCharSequence(Notifications.KEY_REPLY)?.toString())
        }
        if (intent.action != STOP) Notifications.clearPrompt(ctx)
    }

    companion object {
        const val STOP = "dev.mau.assistant.STOP"
        const val APPROVE = "dev.mau.assistant.APPROVE"
        const val DECLINE = "dev.mau.assistant.DECLINE"
        const val REPLY = "dev.mau.assistant.REPLY"
        const val INBOX_SEND = "dev.mau.assistant.INBOX_SEND"
        const val INBOX_REPLY = "dev.mau.assistant.INBOX_REPLY"
        const val INBOX_DISMISS = "dev.mau.assistant.INBOX_DISMISS"
    }
}
