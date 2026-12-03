package dev.mau.assistant.call

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.ContactsContract

data class Contact(val name: String, val number: String)

object Contacts {
    /** "Sam 🙂 (bro)" / "Sam @ Family" -> "Sam" (for contact lookups). */
    fun nameFrom(sender: String): String =
        sender.substringBefore(" @").replace(Regex("\\(.*?\\)"), " ").replace(Regex("[^\\p{L}\\p{N} .'-]"), " ")
            .replace(Regex("\\s+"), " ").trim()

    /** Fuzzy search for the agent ("call mom"): substring match, exact names first. Blank query = no match. */
    fun find(ctx: Context, query: String): List<Contact> {
        if (query.isBlank()) return emptyList()
        if (ctx.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return emptyList()
        val out = LinkedHashMap<String, Contact>()
        ctx.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER),
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?", arrayOf("%$query%"), null,
        )?.use { c ->
            while (c.moveToNext()) {
                val n = c.getString(0) ?: continue; val num = c.getString(1)?.replace(Regex("[^+0-9]"), "") ?: continue
                out.putIfAbsent("$n|$num", Contact(n, num))
            }
        }
        val exact = out.values.filter { it.name.equals(query, true) }
        return exact.ifEmpty { out.values.toList() }
    }

    /**
     * The saved contact a notification sender really is: the whole (normalised) name must match, never a substring,
     * so "Al" or an emoji-only display name can't pass as "Alice". Used for the Autopilot "contacts only" gate.
     */
    fun forSender(ctx: Context, sender: String): Contact? {
        val n = nameFrom(sender)
        if (n.length < 2) return null
        return find(ctx, n).firstOrNull { nameFrom(it.name).equals(n, ignoreCase = true) }
    }
}
