package dev.mau.assistant.control

import dev.mau.assistant.core.Brand

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import dev.mau.assistant.R
import dev.mau.assistant.ui.MainActivity

object Notifications {
    const val CH_RUN = "run"
    const val CH_PROMPT = "prompt"
    const val CH_RESULT = "result"
    const val CH_IMPORTANT = "important"
    const val ID_RUN = 1
    const val ID_PROMPT = 2
    const val ID_MIC = 3
    const val KEY_REPLY = "reply"

    fun createChannels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_RUN, "Running tasks", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(CH_PROMPT, "Questions & approvals", NotificationManager.IMPORTANCE_HIGH))
        nm.createNotificationChannel(NotificationChannel(CH_RESULT, "Results", NotificationManager.IMPORTANCE_DEFAULT))
        nm.createNotificationChannel(NotificationChannel(CH_IMPORTANT, "Important messages", NotificationManager.IMPORTANCE_HIGH))
    }

    private fun openApp(ctx: Context) = PendingIntent.getActivity(
        ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun action(ctx: Context, action: String, req: Int, promptId: Long = 0, mutable: Boolean = false) = PendingIntent.getBroadcast(
        ctx, req, Intent(ctx, ActionReceiver::class.java).setAction(action).putExtra("prompt_id", promptId),
        (if (mutable) PendingIntent.FLAG_MUTABLE else PendingIntent.FLAG_IMMUTABLE) or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    fun running(ctx: Context, task: String, status: String): Notification =
        NotificationCompat.Builder(ctx, CH_RUN)
            .setSmallIcon(R.drawable.ic_mau)
            .setContentTitle("${Brand.name}: ${task.take(60)}")
            .setContentText(status)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openApp(ctx))
            .addAction(0, "■ STOP", action(ctx, ActionReceiver.STOP, 10))
            .build()

    fun prompt(ctx: Context, p: Prompt) {
        val b = NotificationCompat.Builder(ctx, CH_PROMPT)
            .setSmallIcon(R.drawable.ic_mau)
            .setContentTitle(if (p.kind == "confirm") "${Brand.name} needs your approval" else "${Brand.name} has a question")
            .setContentText(p.text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(p.text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setContentIntent(openApp(ctx))
            .setAutoCancel(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion(ctx, CH_PROMPT, "${Brand.name} needs you"))
        if (p.kind == "confirm") {
            b.addAction(secure(NotificationCompat.Action.Builder(0, "Approve", action(ctx, ActionReceiver.APPROVE, 20, p.id))).build())
            b.addAction(0, "Decline", action(ctx, ActionReceiver.DECLINE, 21, p.id))
        } else {
            val ri = RemoteInput.Builder(KEY_REPLY).setLabel("Your answer").setChoices(p.options.take(3).toTypedArray()).build()
            b.addAction(NotificationCompat.Action.Builder(0, "Reply", action(ctx, ActionReceiver.REPLY, 22, p.id, mutable = true)).addRemoteInput(ri).let { secure(it) }.build())
            b.addAction(0, "Skip", action(ctx, ActionReceiver.DECLINE, 23, p.id))
        }
        ctx.getSystemService(NotificationManager::class.java).notify(ID_PROMPT, b.build())
    }

    /** Side-effecting actions need the device unlocked (API 31+). */
    private fun secure(b: NotificationCompat.Action.Builder) =
        if (Build.VERSION.SDK_INT >= 31) b.setAuthenticationRequired(true) else b

    private fun publicVersion(ctx: Context, ch: String, title: String) =
        NotificationCompat.Builder(ctx, ch).setSmallIcon(R.drawable.ic_mau).setContentTitle(title).build()

    private fun inboxAction(ctx: Context, action: String, id: Long, req: Int, mutable: Boolean = false) = PendingIntent.getBroadcast(
        ctx, req, Intent(ctx, ActionReceiver::class.java).setAction(action).putExtra("inbox_id", id),
        (if (mutable) PendingIntent.FLAG_MUTABLE else PendingIntent.FLAG_IMMUTABLE) or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** "Important: <sender>" with Send-suggested / Reply (type or dictate) / Dismiss. Nothing is sent without a tap. */
    fun important(ctx: Context, item: dev.mau.assistant.core.InboxItem, why: String, canReply: Boolean) {
        val nid = (20_000 + item.id % 100_000).toInt()
        val b = NotificationCompat.Builder(ctx, CH_IMPORTANT)
            .setSmallIcon(R.drawable.ic_mau)
            .setContentTitle("${if (item.importance == "urgent") "🔴" else "⚠"} ${item.sender} · ${item.app}")
            .setContentText(item.text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(item.text + (if (why.isNotBlank()) "\n\nMau: $why" else "") +
                (if (item.suggestedReply.isNotBlank()) "\nSuggested reply: \"${item.suggestedReply}\"" else "")))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setContentIntent(openApp(ctx))
            .setAutoCancel(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion(ctx, CH_IMPORTANT, "${Brand.name}: new message"))
        if (canReply) {
            if (item.suggestedReply.isNotBlank()) b.addAction(secure(NotificationCompat.Action.Builder(0, "Send: ${item.suggestedReply.take(28)}", inboxAction(ctx, ActionReceiver.INBOX_SEND, item.id, nid))).build())
            val ri = RemoteInput.Builder(KEY_REPLY).setLabel("Reply to ${item.sender}").build()   // keyboard mic = voice reply
            b.addAction(NotificationCompat.Action.Builder(0, "Reply", inboxAction(ctx, ActionReceiver.INBOX_REPLY, item.id, nid + 1, mutable = true)).addRemoteInput(ri).let { secure(it) }.build())
        }
        dev.mau.assistant.call.Contacts.forSender(ctx, item.sender)?.let { c ->
                val dial = PendingIntent.getActivity(ctx, nid + 3, Intent(Intent.ACTION_DIAL, android.net.Uri.fromParts("tel", c.number, null)),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                b.addAction(0, "📞 Call back", dial)
            }
        b.addAction(0, "Dismiss", inboxAction(ctx, ActionReceiver.INBOX_DISMISS, item.id, nid + 2))
        ctx.getSystemService(NotificationManager::class.java).notify(nid, b.build())
    }

    fun cancelImportant(ctx: Context, inboxId: Long) =
        ctx.getSystemService(NotificationManager::class.java).cancel((20_000 + inboxId % 100_000).toInt())

    fun clearPrompt(ctx: Context) = ctx.getSystemService(NotificationManager::class.java).cancel(ID_PROMPT)

    fun result(ctx: Context, title: String, text: String, id: Int) {
        val n = NotificationCompat.Builder(ctx, CH_RESULT)
            .setSmallIcon(R.drawable.ic_mau)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(openApp(ctx))
            .setAutoCancel(true)
            .build()
        ctx.getSystemService(NotificationManager::class.java).notify(1000 + id, n)
    }
}
