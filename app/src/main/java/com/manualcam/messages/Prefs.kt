package com.manualcam.messages

import android.content.Context

class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("messages", Context.MODE_PRIVATE)
    var accent: Int
        get() = sp.getInt("accent", Metro.DEFAULT_ACCENT)
        set(v) { sp.edit().putInt("accent", v).apply() }
    /** Conversations pinned to the top, and those moved to archived: thread ids. */
    var pinned: Set<Long>
        get() = ids("pinned")
        set(v) = putIds("pinned", v)
    var archived: Set<Long>
        get() = ids("archived")
        set(v) = putIds("archived", v)
    /** Show the message text on the lock screen (off: "new message" only). */
    var lockText: Boolean
        get() = sp.getBoolean("lockText", true)
        set(v) { sp.edit().putBoolean("lockText", v).apply() }
    var deliveryReports: Boolean
        get() = sp.getBoolean("delivery", true)
        set(v) { sp.edit().putBoolean("delivery", v).apply() }
    /** The SIM chosen in a conversation, by thread id (dual SIM). */
    fun simFor(thread: Long): Int = sp.getInt("sim$thread", -1)
    fun setSim(thread: Long, sub: Int) { sp.edit().putInt("sim$thread", sub).apply() }
    var askedRole: Boolean
        get() = sp.getBoolean("askedRole", false)
        set(v) { sp.edit().putBoolean("askedRole", v).apply() }

    private fun ids(k: String): Set<Long> = sp.getStringSet(k, emptySet())!!.mapNotNull { it.toLongOrNull() }.toSet()
    private fun putIds(k: String, v: Set<Long>) { sp.edit().putStringSet(k, v.map { it.toString() }.toSet()).apply() }
}
