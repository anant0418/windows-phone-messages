package com.manualcam.messages

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.provider.Telephony
import android.text.format.DateUtils
import android.util.LruCache
import android.widget.ImageView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

fun digitsOf(s: String) = s.filter { it.isDigit() }

/** Same number if the last 10 digits match (+91 98870 42017 = 098870 42017). Names (AX-HDFCBK) must match exactly. */
fun sameAddress(a: String, b: String): Boolean {
    val x = digitsOf(a); val y = digitsOf(b)
    if (x.length < 5 || y.length < 5) return a.equals(b, ignoreCase = true)
    return x.takeLast(10) == y.takeLast(10)
}

/** A business or service sender (letters, or a short code): you can't reply. */
fun isBusiness(address: String) = address.any { it.isLetter() } || digitsOf(address).length in 1..6

/** Who's on the other end: their address, and the contact if they're saved. */
data class Who(val address: String, val name: String?, val photo: Uri?, val contactId: Long, val lookup: String?) {
    val label: String get() = name ?: address
    val initial: String get() = name?.firstOrNull { it.isLetter() }?.uppercase() ?: if (address.any { it.isLetter() }) address.first { it.isLetter() }.uppercase() else "#"
}

object People {
    private val cache = ConcurrentHashMap<String, Who>()

    fun allowed(ctx: Context) = ctx.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    fun clear() = cache.clear()

    /** Off the main thread: the contact for an address, cached. */
    fun of(ctx: Context, address: String): Who {
        cache[address]?.let { return it }
        var w = Who(address, null, null, -1, null)
        if (allowed(ctx) && address.isNotBlank()) try {
            ctx.contentResolver.query(
                Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(address)),
                arrayOf(ContactsContract.PhoneLookup._ID, ContactsContract.PhoneLookup.DISPLAY_NAME,
                    ContactsContract.PhoneLookup.PHOTO_THUMBNAIL_URI, ContactsContract.PhoneLookup.LOOKUP_KEY),
                null, null, null
            )?.use { c ->
                if (c.moveToFirst()) w = Who(address, c.getString(1), c.getString(2)?.let { Uri.parse(it) }, c.getLong(0), c.getString(3))
            }
        } catch (_: Exception) {}
        cache[address] = w
        return w
    }

    /** Everyone with a number, for the "to" box: name, number, photo. */
    fun all(ctx: Context): List<Who> {
        if (!allowed(ctx)) return emptyList()
        val out = ArrayList<Who>()
        try {
            ctx.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(ContactsContract.CommonDataKinds.Phone.CONTACT_ID, ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY,
                    ContactsContract.CommonDataKinds.Phone.NUMBER, ContactsContract.CommonDataKinds.Phone.PHOTO_THUMBNAIL_URI,
                    ContactsContract.CommonDataKinds.Phone.LOOKUP_KEY),
                null, null, ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY + " COLLATE LOCALIZED ASC"
            )?.use { c ->
                while (c.moveToNext()) {
                    val num = c.getString(2) ?: continue
                    if (out.any { it.contactId == c.getLong(0) && sameAddress(it.address, num) }) continue
                    out.add(Who(num, c.getString(1), c.getString(3)?.let { Uri.parse(it) }, c.getLong(0), c.getString(4)))
                }
            }
        } catch (_: Exception) {}
        return out
    }
}

object Tints {
    private val LIST = intArrayOf(0xFF2B3F7A.toInt(), 0xFF6D4C8A.toInt(), 0xFF2C5D63.toInt(), 0xFF8A4B3C.toInt(),
        0xFF4A5D2A.toInt(), 0xFF3C4A6D.toInt(), 0xFF6D3C5A.toInt(), 0xFF2A5D4A.toInt(), 0xFF5A4A2A.toInt())
    fun of(w: Who): Int = when {
        w.contactId >= 0 -> LIST[(w.contactId % LIST.size).toInt()]
        else -> 0xFF333333.toInt()
    }
}

/** One conversation in the list. */
data class Convo(
    val id: Long,
    val who: List<Who>,
    val snippet: String,
    val date: Long,
    val unread: Int,
    val pinned: Boolean,
    val archived: Boolean
) {
    val title: String get() = who.joinToString(", ") { it.name ?: it.address }.ifEmpty { "unknown" }
    val group: Boolean get() = who.size > 1
    val canReply: Boolean get() = who.size == 1 && !isBusiness(who[0].address)
}

/** One message: SMS, or an MMS with its text and pictures. */
data class Msg(
    val id: Long,
    val mms: Boolean,
    val mine: Boolean,
    val body: String,
    val date: Long,
    val type: Int,          // Telephony.Sms.MESSAGE_TYPE_*
    val status: Int,        // Telephony.Sms.STATUS_*
    val pictures: List<Uri>,
    val sub: Int
) {
    val failed: Boolean get() = type == Telephony.Sms.MESSAGE_TYPE_FAILED || status == Telephony.Sms.STATUS_FAILED
    val sending: Boolean get() = type == Telephony.Sms.MESSAGE_TYPE_OUTBOX || type == Telephony.Sms.MESSAGE_TYPE_QUEUED
    val uri: Uri get() = ContentUris.withAppendedId(if (mms) Telephony.Mms.CONTENT_URI else Telephony.Sms.CONTENT_URI, id)
}

object Store {
    private val CONVOS: Uri = Uri.parse("content://mms-sms/conversations?simple=true")
    private val ADDRESSES: Uri = Uri.parse("content://mms-sms/canonical-addresses")

    fun allowed(ctx: Context) = ctx.checkSelfPermission(Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED

    fun convos(ctx: Context): List<Convo> {
        if (!allowed(ctx)) return emptyList()
        val prefs = Prefs(ctx)
        val pinned = prefs.pinned; val archived = prefs.archived
        val addr = HashMap<Long, String>()
        try {
            ctx.contentResolver.query(ADDRESSES, arrayOf("_id", "address"), null, null, null)?.use { c ->
                while (c.moveToNext()) addr[c.getLong(0)] = c.getString(1) ?: ""
            }
        } catch (_: Exception) {}
        val unread = unreadCounts(ctx)
        val out = ArrayList<Convo>()
        try {
            ctx.contentResolver.query(CONVOS, arrayOf("_id", "date", "recipient_ids", "snippet", "message_count"), null, null, "date DESC")?.use { c ->
                while (c.moveToNext()) {
                    if (c.getInt(4) == 0) continue
                    val id = c.getLong(0)
                    val who = (c.getString(2) ?: "").split(' ').mapNotNull { it.toLongOrNull()?.let { r -> addr[r] } }
                        .filter { it.isNotBlank() }.map { People.of(ctx, it) }
                    out.add(Convo(id, who, c.getString(3)?.takeIf { it.isNotBlank() } ?: "multimedia message",
                        c.getLong(1), unread[id] ?: 0, id in pinned, id in archived))
                }
            }
        } catch (_: Exception) {}
        return out.sortedWith(compareByDescending<Convo> { it.pinned }.thenByDescending { it.date })
    }

    private fun unreadCounts(ctx: Context): Map<Long, Int> {
        val m = HashMap<Long, Int>()
        fun count(uri: Uri, where: String) = try {
            ctx.contentResolver.query(uri, arrayOf("thread_id"), where, null, null)?.use { c ->
                while (c.moveToNext()) { val t = c.getLong(0); m[t] = (m[t] ?: 0) + 1 }
            }
        } catch (_: Exception) { null }
        count(Telephony.Sms.Inbox.CONTENT_URI, "read = 0")
        count(Telephony.Mms.Inbox.CONTENT_URI, "read = 0")
        return m
    }

    /** Thread ids whose messages contain [q], for search. */
    fun search(ctx: Context, q: String): Set<Long> {
        if (!allowed(ctx) || q.length < 2) return emptySet()
        val out = HashSet<Long>()
        try {
            ctx.contentResolver.query(Telephony.Sms.CONTENT_URI, arrayOf("thread_id"), "body LIKE ?", arrayOf("%$q%"), null)?.use { c ->
                while (c.moveToNext()) out.add(c.getLong(0))
            }
        } catch (_: Exception) {}
        return out
    }

    /** The last [limit] messages of a conversation, oldest first. */
    fun messages(ctx: Context, thread: Long, limit: Int = 400): List<Msg> {
        if (!allowed(ctx) || thread <= 0) return emptyList()
        val out = ArrayList<Msg>()
        try {
            ctx.contentResolver.query(Telephony.Sms.CONTENT_URI,
                arrayOf("_id", "body", "date", "type", "status", "sub_id"),
                "thread_id = ?", arrayOf(thread.toString()), "date DESC LIMIT $limit")?.use { c ->
                while (c.moveToNext()) {
                    val type = c.getInt(3)
                    if (type == Telephony.Sms.MESSAGE_TYPE_DRAFT) continue
                    out.add(Msg(c.getLong(0), false, type != Telephony.Sms.MESSAGE_TYPE_INBOX, c.getString(1) ?: "",
                        c.getLong(2), type, c.getInt(4), emptyList(), c.getInt(5)))
                }
            }
        } catch (_: Exception) {}
        try {
            ctx.contentResolver.query(Telephony.Mms.CONTENT_URI, arrayOf("_id", "date", "msg_box", "sub_id"),
                "thread_id = ?", arrayOf(thread.toString()), "date DESC LIMIT 100")?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    val box = c.getInt(2)
                    val texts = ArrayList<String>(); val pics = ArrayList<Uri>()
                    ctx.contentResolver.query(Uri.parse("content://mms/part"), arrayOf("_id", "ct", "text"),
                        "mid = ?", arrayOf(id.toString()), null)?.use { p ->
                        while (p.moveToNext()) {
                            val ct = p.getString(1) ?: ""
                            when {
                                ct.startsWith("image/") -> pics.add(Uri.parse("content://mms/part/" + p.getLong(0)))
                                ct == "text/plain" -> p.getString(2)?.let { texts.add(it) }
                            }
                        }
                    }
                    val type = when (box) {
                        Telephony.Mms.MESSAGE_BOX_INBOX -> Telephony.Sms.MESSAGE_TYPE_INBOX
                        Telephony.Mms.MESSAGE_BOX_OUTBOX -> Telephony.Sms.MESSAGE_TYPE_OUTBOX
                        else -> Telephony.Sms.MESSAGE_TYPE_SENT
                    }
                    out.add(Msg(id, true, box != Telephony.Mms.MESSAGE_BOX_INBOX, texts.joinToString("\n"),
                        c.getLong(1) * 1000, type, Telephony.Sms.STATUS_NONE, pics, c.getInt(3)))
                }
            }
        } catch (_: Exception) {}
        return out.sortedBy { it.date }
    }

    /** The other side of a thread. */
    fun addressesOf(ctx: Context, thread: Long): List<String> =
        convos(ctx).firstOrNull { it.id == thread }?.who?.map { it.address } ?: emptyList()

    fun threadFor(ctx: Context, address: String): Long = try {
        Telephony.Threads.getOrCreateThreadId(ctx, address)
    } catch (_: Exception) { 0L }

    fun markRead(ctx: Context, thread: Long) {
        val v = ContentValues().apply { put("read", 1); put("seen", 1) }
        try { ctx.contentResolver.update(Telephony.Sms.Inbox.CONTENT_URI, v, "thread_id = ? AND (read = 0 OR seen = 0)", arrayOf(thread.toString())) } catch (_: Exception) {}
        try { ctx.contentResolver.update(Telephony.Mms.Inbox.CONTENT_URI, v, "thread_id = ? AND (read = 0 OR seen = 0)", arrayOf(thread.toString())) } catch (_: Exception) {}
    }

    fun markUnread(ctx: Context, thread: Long) {
        try {
            ctx.contentResolver.query(Telephony.Sms.Inbox.CONTENT_URI, arrayOf("_id"), "thread_id = ?", arrayOf(thread.toString()), "date DESC LIMIT 1")?.use { c ->
                if (c.moveToFirst()) ctx.contentResolver.update(ContentUris.withAppendedId(Telephony.Sms.CONTENT_URI, c.getLong(0)),
                    ContentValues().apply { put("read", 0) }, null, null)
            }
        } catch (_: Exception) {}
    }

    fun deleteThread(ctx: Context, thread: Long) {
        try { ctx.contentResolver.delete(ContentUris.withAppendedId(Telephony.Threads.CONTENT_URI, thread), null, null) } catch (_: Exception) {}
    }

    fun delete(ctx: Context, m: Msg) { try { ctx.contentResolver.delete(m.uri, null, null) } catch (_: Exception) {} }

    // ---------------------------------------------------------------- times

    fun dayOf(date: Long): String {
        val now = System.currentTimeMillis()
        return when {
            DateUtils.isToday(date) -> "TODAY"
            DateUtils.isToday(date + DateUtils.DAY_IN_MILLIS) -> "YESTERDAY"
            now - date < 6 * DateUtils.DAY_IN_MILLIS -> SimpleDateFormat("EEEE", Locale.getDefault()).format(Date(date)).uppercase()
            else -> SimpleDateFormat("d MMMM yyyy", Locale.getDefault()).format(Date(date)).uppercase()
        }
    }

    fun timeOf(date: Long): String = SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(date)).lowercase()

    /** In the list: the time today, else the day or the date. */
    fun shortOf(date: Long): String {
        val now = System.currentTimeMillis()
        val f = when {
            DateUtils.isToday(date) -> "h:mm a"
            now - date < 6 * DateUtils.DAY_IN_MILLIS -> "EEE"
            else -> "d MMM"
        }
        return SimpleDateFormat(f, Locale.getDefault()).format(Date(date)).lowercase()
    }
}

/** Contact photos and MMS pictures, loaded off the main thread and kept in memory. */
object Photos {
    private val pool = Executors.newFixedThreadPool(2)
    private val main = Handler(Looper.getMainLooper())
    private val cache = object : LruCache<String, Bitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    fun into(ctx: Context, uri: Uri?, iv: ImageView, maxPx: Int = 0) {
        iv.tag = uri
        iv.setImageDrawable(null)
        if (uri == null) return
        val key = uri.toString() + "@" + maxPx
        cache.get(key)?.let { iv.setImageBitmap(it); return }
        val app = ctx.applicationContext
        pool.execute {
            val bmp = try {
                var sample = 1
                if (maxPx > 0) {
                    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    app.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
                    while (maxOf(o.outWidth, o.outHeight) / (sample * 2) >= maxPx) sample *= 2
                }
                app.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }
            } catch (_: Exception) { null } ?: return@execute
            cache.put(key, bmp)
            main.post { if (iv.tag == uri) iv.setImageBitmap(bmp) }
        }
    }
}
