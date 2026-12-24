package com.manualcam.messages

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.telephony.SmsMessage
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors

/** The little corner of a Windows Phone message bubble. */
class Tail(ctx: Context, private val mine: Boolean, color: Int) : View(ctx) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
    private val path = Path()
    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        path.reset()
        if (mine) { path.moveTo(0f, 0f); path.lineTo(w, 0f); path.lineTo(0f, h) }        // hangs under the bubble, on the right
        else { path.moveTo(0f, h); path.lineTo(w, h); path.lineTo(w, 0f) }               // sits on top of the bubble, on the left
        path.close()
        c.drawPath(path, paint)
    }
}

/**
 * One conversation: Windows Phone bubbles (yours in the accent colour, theirs grey), day headings,
 * sending / sent / delivered / failed, and the reply box with a SIM switch on dual-SIM phones.
 */
class ConversationActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private lateinit var prefs: Prefs
    private lateinit var root: FrameLayout
    private lateinit var caption: TextView
    private lateinit var title: TextView
    private lateinit var sub: TextView
    private lateinit var list: ListView
    private lateinit var input: EditText
    private lateinit var send: View
    private lateinit var count: TextView
    private lateinit var simChip: TextView
    private lateinit var composer: View
    private lateinit var noReply: TextView
    private val overlays = ArrayList<View>()

    private var thread = 0L
    private var addresses: List<String> = emptyList()
    private var who: List<Who> = emptyList()
    private var msgs: List<Msg> = emptyList()
    private var sim = -1

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        Metro.load(this)
        window.statusBarColor = Color.TRANSPARENT
        build()
        handle(intent)
        Motion.turnstileIn(this)
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); handle(intent) }

    /** From the list, a notification, the banner, or another app (sms:, smsto: links). */
    private fun handle(i: Intent) {
        thread = i.getLongExtra("thread", 0)
        val fromLink = i.data?.takeIf { it.scheme in setOf("sms", "smsto", "mms", "mmsto") }?.schemeSpecificPart
            ?.substringBefore('?')?.split(',', ';')?.map { Uri.decode(it).trim() }?.filter { it.isNotEmpty() }
        addresses = fromLink ?: listOfNotNull(i.getStringExtra("address")?.takeIf { it.isNotBlank() })
        val draft = i.getStringExtra("draft") ?: i.getStringExtra("sms_body") ?: i.getStringExtra(Intent.EXTRA_TEXT)
        if (!draft.isNullOrEmpty()) { input.setText(draft); input.setSelection(draft.length) }
        load(first = true)
    }

    override fun onResume() {
        super.onResume()
        Alerts.openThread = thread
        Alerts.appVisible = true
        Banner.hide()
        contentResolver.registerContentObserver(Uri.parse("content://mms-sms/"), true, observer)
        load()
    }

    override fun onPause() {
        super.onPause()
        Alerts.openThread = 0
        Alerts.appVisible = false
        contentResolver.unregisterContentObserver(observer)
    }

    override fun onDestroy() { io.shutdownNow(); super.onDestroy() }

    private val observer = object : ContentObserver(main) {
        override fun onChange(selfChange: Boolean) { main.removeCallbacks(again); main.postDelayed(again, 150) }
    }
    private val again = Runnable { load() }

    @Deprecated("Back closes a menu first")
    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (overlays.isNotEmpty()) closeTop()
        else Motion.turnstileOut(this, back = true) { finish(); overridePendingTransition(0, 0) }
    }

    private fun load(first: Boolean = false) {
        if (io.isShutdown) return
        io.execute {
            var t = thread
            var a = addresses
            if (t <= 0 && a.size == 1) t = Store.threadFor(this, a[0])
            if (a.isEmpty() && t > 0) a = Store.addressesOf(this, t)
            val w = a.map { People.of(this, it) }
            val m = Store.messages(this, t)
            if (t > 0) { Store.markRead(this, t); Alerts.cancel(this, t) }
            val sims = Sender.sims(this)
            main.post {
                if (isDestroyed) return@post
                thread = t; addresses = a; who = w; msgs = m
                Alerts.openThread = t
                if (sim < 0) sim = prefs.simFor(t).takeIf { s -> sims.any { it.subscriptionId == s } } ?: -1
                renderHeader(sims.size)
                adapter.notifyDataSetChanged()
                if (first) list.setSelection(adapter.count - 1)
            }
        }
    }

    // ---------------------------------------------------------------- layout

    private fun build() {
        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        root.padForSystemBars()
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(col, FrameLayout.LayoutParams(MATCH, MATCH))

        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(18), dp(12), dp(12), dp(8)) }
        val words = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        caption = captionLabel("").apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        title = label("", 30f, light = true).apply { letterSpacing = -0.02f; maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        sub = label("", 13f, color = GREY)
        words.addView(caption); words.addView(title); words.addView(sub)
        head.addView(words, lp(0, WRAP).apply { weight = 1f })
        head.addView(roundButton(R.drawable.ic_phone, "Call") { callThem() })
        col.addView(head)

        list = ListView(this).apply {
            divider = null; selector = ColorDrawable(0)
            isStackFromBottom = true
            transcriptMode = AbsListView.TRANSCRIPT_MODE_NORMAL
            setPadding(dp(14), 0, dp(14), dp(10)); clipToPadding = false
            isVerticalScrollBarEnabled = false
            adapter = this@ConversationActivity.adapter
        }
        col.addView(list, lp(MATCH, 0).apply { weight = 1f })

        noReply = label("", 15f, light = true, color = GREY).apply {
            setPadding(dp(18), dp(14), dp(18), dp(16)); visibility = View.GONE
            setBackgroundColor(Metro.BAR)
        }
        col.addView(noReply, lp(MATCH, WRAP))

        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        count = label("", 11f, color = GREY).apply { gravity = Gravity.END; setPadding(dp(12), dp(4), dp(68), 0); visibility = View.GONE }
        box.addView(count)
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM; setPadding(dp(12), dp(8), dp(12), dp(12)) }
        simChip = label("", 12f).apply {
            gravity = Gravity.CENTER; typeface = Metro.semibold
            background = Metro.outline(this@ConversationActivity, 0x99FFFFFF.toInt())
            isClickable = true; visibility = View.GONE
            setOnClickListener { nextSim() }
        }
        row.addView(simChip, lp(dp(44), dp(44)).apply { marginEnd = dp(8) })
        input = EditText(this).apply {
            hint = "type a message"; setHintTextColor(GREY); setTextColor(Color.WHITE); textSize = 17f
            background = Metro.outline(this@ConversationActivity, 0x99FFFFFF.toInt())
            setPadding(dp(10), dp(9), dp(10), dp(9)); minHeight = dp(44); maxLines = 5
            imeOptions = EditorInfo.IME_FLAG_NO_ENTER_ACTION
            contentDescription = "Type a message"
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) = renderCount()
            })
        }
        row.addView(input, lp(0, WRAP).apply { weight = 1f; marginEnd = dp(8) })
        send = FrameLayout(this).apply {
            setBackgroundColor(Metro.accent); contentDescription = "Send"; isClickable = true; alpha = 0.4f
            addView(icon(R.drawable.ic_send), FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
            setOnClickListener { sendNow() }
        }
        row.addView(send, lp(dp(44), dp(44)))
        box.addView(row)
        box.addView(View(this).apply { setBackgroundColor(0xFF222222.toInt()) }, 0, lp(MATCH, dp(1)))
        composer = box
        col.addView(box, lp(MATCH, WRAP))

        setContentView(root)
    }

    private fun renderHeader(simCount: Int) {
        val w = who.firstOrNull()
        val a = addresses.firstOrNull() ?: ""
        title.text = (if (who.size > 1) who.joinToString(", ") { it.label } else w?.label ?: a).lowercase()
        caption.text = when {
            who.size > 1 -> "GROUP · ${who.size} PEOPLE"
            isBusiness(a) -> "BUSINESS · CAN'T REPLY"
            w?.name != null -> "MOBILE · $a"
            else -> "NOT IN CONTACTS"
        }.uppercase()
        val canReply = who.size <= 1 && !isBusiness(a) && a.isNotEmpty()
        composer.visibility = if (canReply) View.VISIBLE else View.GONE
        noReply.visibility = if (canReply) View.GONE else View.VISIBLE
        noReply.text = if (who.size > 1) "Group messages need MMS, which this version can't send yet." else "This sender doesn't take replies."
        simChip.visibility = if (simCount > 1 && canReply) View.VISIBLE else View.GONE
        val sims = Sender.sims(this)
        val idx = sims.indexOfFirst { it.subscriptionId == sim }
        simChip.text = if (idx >= 0) "SIM${idx + 1}" else "SIM"
        val simName = if (idx >= 0) (sims[idx].displayName?.toString() ?: "SIM ${idx + 1}") else "the default SIM"
        simChip.contentDescription = "Send with $simName. Tap to switch"
        sub.text = if (idx >= 0) "SMS · " + simName.lowercase() else "SMS"
    }

    private fun nextSim() {
        val sims = Sender.sims(this)
        if (sims.size < 2) return
        val idx = sims.indexOfFirst { it.subscriptionId == sim }
        sim = sims[(idx + 1) % sims.size].subscriptionId
        prefs.setSim(thread, sim)
        renderHeader(sims.size)
    }

    private fun renderCount() {
        val t = input.text.toString()
        send.alpha = if (t.isBlank()) 0.4f else 1f
        if (t.length < 100) { count.visibility = View.GONE; return }
        val c = SmsMessage.calculateLength(t, false)   // [messages, code units used, left in this one, encoding]
        count.text = "${c[2]} left · ${c[0]} message" + if (c[0] > 1) "s" else ""
        count.visibility = View.VISIBLE
    }

    // ---------------------------------------------------------------- the bubbles

    private sealed class Item {
        data class Day(val text: String) : Item()
        data class Bubble(val m: Msg, val last: Boolean) : Item()
    }

    private val items: List<Item>
        get() {
            val out = ArrayList<Item>(); var day = ""
            val lastMine = msgs.indexOfLast { it.mine }
            msgs.forEachIndexed { i, m ->
                val d = Store.dayOf(m.date)
                if (d != day) { out.add(Item.Day(d)); day = d }
                out.add(Item.Bubble(m, i == lastMine))
            }
            return out
        }

    private val adapter = object : BaseAdapter() {
        private var cache: List<Item> = emptyList()
        override fun notifyDataSetChanged() { cache = items; super.notifyDataSetChanged() }
        override fun getCount() = cache.size
        override fun getItem(position: Int): Any = cache[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getViewTypeCount() = 2
        override fun getItemViewType(position: Int) = if (cache[position] is Item.Day) 0 else 1
        override fun isEnabled(position: Int) = false
        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View = when (val it = cache[position]) {
            is Item.Day -> captionLabel(it.text, 0x8CFFFFFF.toInt()).apply { gravity = Gravity.CENTER; setPadding(0, dp(16), 0, dp(4)) }
            is Item.Bubble -> bubble(it.m, it.last)
        }
    }

    private fun bubble(m: Msg, last: Boolean): View {
        val color = if (m.mine) Metro.accent else THEM
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = if (m.mine) Gravity.END else Gravity.START
            setPadding(0, if (m.mine) dp(6) else dp(4), 0, if (m.mine) dp(2) else dp(4))
        }
        val tail = Tail(this, m.mine, color)
        val tailLp = lp(dp(12), dp(12)).apply { if (m.mine) marginEnd = dp(14) else marginStart = dp(14) }
        val b = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(color)
            setPadding(dp(12), dp(9), dp(12), dp(8))
            isClickable = true; isLongClickable = true
        }
        for (p in m.pictures) b.addView(ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP; contentDescription = "Picture"
            Photos.into(this@ConversationActivity, p, this, maxPx = dp(240))
            setOnClickListener { try { startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(p, "image/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) } catch (_: Exception) {} }
        }, lp(dp(220), dp(165)).apply { bottomMargin = dp(6) })
        if (m.body.isNotEmpty()) b.addView(label(m.body, 16f).apply { setLineSpacing(0f, 1.15f) })
        val status = when {
            !m.mine -> null
            m.failed -> "not sent · tap to try again"
            m.sending -> "sending…"
            !last -> null
            m.status == android.provider.Telephony.Sms.STATUS_COMPLETE -> "delivered"
            else -> "sent"
        }
        b.addView(label(Store.timeOf(m.date) + (status?.let { " · $it" } ?: ""), 11f, color = if (m.failed) 0xFFFFD0C8.toInt() else 0x8CFFFFFF.toInt()).apply { setPadding(0, dp(3), 0, 0) })
        b.contentDescription = (if (m.mine) "You" else who.firstOrNull()?.label ?: "Them") + ", " + Store.timeOf(m.date) + ": " +
            (if (m.pictures.isNotEmpty()) "picture. " else "") + m.body + (status?.let { ", $it" } ?: "") + ". Hold for options"
        b.setOnClickListener { if (m.failed) retry(m) }
        b.setOnLongClickListener { msgMenu(m); true }
        val maxW = (resources.displayMetrics.widthPixels * 0.78f).toInt()
        b.layoutParams = lp(WRAP, WRAP)
        b.minimumWidth = dp(60)
        val holder = object : FrameLayout(this) {
            override fun onMeasure(w: Int, h: Int) = super.onMeasure(View.MeasureSpec.makeMeasureSpec(minOf(View.MeasureSpec.getSize(w), maxW), View.MeasureSpec.AT_MOST), h)
        }
        holder.addView(b)
        if (m.mine) { wrap.addView(holder, lp(WRAP, WRAP)); wrap.addView(tail, tailLp) }
        else { wrap.addView(tail, tailLp); wrap.addView(holder, lp(WRAP, WRAP)) }
        return wrap
    }

    // ---------------------------------------------------------------- actions

    private fun sendNow() {
        val t = input.text.toString().trim()
        val a = addresses.firstOrNull() ?: return
        if (t.isEmpty()) return
        if (!Role.isDefault(this)) { Toast.makeText(this, "Make this your messages app to send", Toast.LENGTH_LONG).show(); Role.ask(this, 9); return }
        input.setText("")
        io.execute {
            val ok = Sender.send(this, a, t, sim)
            if (thread <= 0) thread = Store.threadFor(this, a)
            main.post { if (!ok) input.setText(t); load() }
        }
    }

    private fun retry(m: Msg) {
        val a = addresses.firstOrNull() ?: return
        io.execute { Store.delete(this, m); Sender.send(this, a, m.body, sim); main.post { load() } }
    }

    private fun callThem() {
        val a = addresses.firstOrNull() ?: return
        try { startActivity(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", a, null))) } catch (_: Exception) {}
    }

    private fun msgMenu(m: Msg) {
        val items = ArrayList<Pair<String, () -> Unit>>()
        if (m.failed) items.add("send again" to { retry(m) })
        if (m.body.isNotEmpty()) items.add("copy" to {
            getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("message", m.body))
            Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show()
        })
        if (m.body.isNotEmpty()) items.add("forward" to {
            startActivity(Intent(this, MainActivity::class.java).setAction(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, m.body))
        })
        items.add("delete" to { io.execute { Store.delete(this, m); main.post { load() } } })
        val shade = FrameLayout(this).apply { setBackgroundColor(0x99000000.toInt()); isClickable = true; setOnClickListener { closeTop() } }
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Metro.BAR); setPadding(0, dp(14), 0, dp(14)); isClickable = true }
        panel.addView(captionLabel((if (m.mine) "you" else who.firstOrNull()?.label ?: "") + " · " + Store.timeOf(m.date)).apply { setPadding(dp(18), 0, dp(18), dp(6)) })
        for ((t, act) in items) panel.addView(textRow(t, color = if (t == "delete") MISSED_RED else Color.WHITE) { closeTop(); act() })
        shade.addView(panel, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM))
        root.addView(shade, FrameLayout.LayoutParams(MATCH, MATCH))
        overlays.add(shade)
        Motion.rise(panel)
    }

    private fun closeTop() {
        val v = overlays.removeLastOrNull() ?: return
        root.removeView(v)
    }

}
