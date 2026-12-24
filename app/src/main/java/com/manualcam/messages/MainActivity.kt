package com.manualcam.messages

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors

/**
 * The messages list: a Windows Phone pivot of all, unread and archived, a search box, and the
 * new message button. Long-press a conversation to pin, mark, archive or delete it.
 */
class MainActivity : Activity() {
    companion object {
        private const val REQ_PERMS = 1
        private const val REQ_ROLE = 9
        private val TABS = listOf("all", "unread", "archived")
    }

    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private val tilt = Motion.Tilt()
    private lateinit var prefs: Prefs
    private lateinit var root: FrameLayout
    private lateinit var tabViews: List<TextView>
    private lateinit var roleBar: TextView
    private lateinit var search: EditText
    private lateinit var pager: SwipeFrame
    private lateinit var list: ListView
    private lateinit var empty: TextView
    private val overlays = ArrayList<View>()

    private var tab = 0
    private var query = ""
    private var all: List<Convo> = emptyList()
    private var bodyHits: Set<Long> = emptySet()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        Metro.load(this)
        Alerts.channels(this)
        window.statusBarColor = Color.TRANSPARENT
        build()
        CrashReport.showIfAny(this)
        askPermissions()
        handle(intent)
        Motion.turnstileIn(this)
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); handle(intent) }

    override fun onResume() {
        super.onResume()
        Alerts.appVisible = true
        roleBar.visibility = if (Role.isDefault(this)) View.GONE else View.VISIBLE
        reload()
        contentResolver.registerContentObserver(Uri.parse("content://mms-sms/"), true, observer)
    }

    override fun onPause() {
        super.onPause()
        Alerts.appVisible = false
        contentResolver.unregisterContentObserver(observer)
    }

    override fun onDestroy() { io.shutdownNow(); super.onDestroy() }

    private val observer = object : ContentObserver(main) {
        override fun onChange(selfChange: Boolean) { main.removeCallbacks(reloadSoon); main.postDelayed(reloadSoon, 300) }
    }
    private val reloadSoon = Runnable { reload() }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        tilt.onTouch(window.decorView, ev)
        return super.dispatchTouchEvent(ev)
    }

    /** Shared text from another app: pick who to send it to. */
    private fun handle(i: Intent?) {
        if (i?.action == Intent.ACTION_SEND && i.type?.startsWith("text/") == true) {
            val t = i.getStringExtra(Intent.EXTRA_TEXT) ?: return
            main.post { openNew(t) }
        }
    }

    private fun askPermissions() {
        val want = listOf(Manifest.permission.READ_SMS, Manifest.permission.SEND_SMS, Manifest.permission.RECEIVE_SMS,
            Manifest.permission.READ_CONTACTS, Manifest.permission.READ_PHONE_STATE, Manifest.permission.POST_NOTIFICATIONS)
            .filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (want.isNotEmpty()) requestPermissions(want.toTypedArray(), REQ_PERMS)
        if (!prefs.askedRole) { prefs.askedRole = true; if (!Role.isDefault(this)) main.postDelayed({ Role.ask(this, REQ_ROLE) }, 600) }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        People.clear(); reload()
    }

    @Deprecated("Result of the default-messages-app request")
    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_ROLE) { roleBar.visibility = if (Role.isDefault(this)) View.GONE else View.VISIBLE; reload() }
    }

    @Deprecated("Back closes the top sheet, then clears search, then goes to all")
    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        when {
            overlays.isNotEmpty() -> closeTop()
            query.isNotEmpty() -> search.setText("")
            tab != 0 -> setTab(0)
            else -> super.onBackPressed()
        }
    }

    // ---------------------------------------------------------------- data

    private fun reload() {
        if (io.isShutdown) return
        val q = query
        io.execute {
            val c = Store.convos(this)
            val hits = Store.search(this, q)
            main.post { if (!isDestroyed) { all = c; bodyHits = hits; render() } }
        }
    }

    private fun render() {
        val q = query.trim().lowercase()
        val shown = all.filter { c ->
            (if (tab == 2) c.archived else !c.archived) && (tab != 1 || c.unread > 0) &&
                (q.isEmpty() || c.title.lowercase().contains(q) || c.snippet.lowercase().contains(q) || c.id in bodyHits ||
                    (digitsOf(q).length >= 3 && c.who.any { digitsOf(it.address).contains(digitsOf(q)) }))
        }
        adapter.items = shown
        adapter.notifyDataSetChanged()
        val unreadThreads = all.count { !it.archived && it.unread > 0 }
        tabViews[1].contentDescription = "unread" + if (unreadThreads > 0) ", $unreadThreads conversations" else ""
        empty.visibility = if (shown.isEmpty()) View.VISIBLE else View.GONE
        empty.text = when {
            !Store.allowed(this) -> "Allow SMS to see your messages. Tap to allow."
            q.isNotEmpty() -> "Nothing matches \"$query\"."
            tab == 1 -> "You're all caught up."
            tab == 2 -> "Archived conversations show here. Hold a conversation to archive it."
            else -> "No messages yet. Tap the new message button."
        }
    }

    // ---------------------------------------------------------------- layout

    private fun build() {
        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        root.padForSystemBars()
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(col, FrameLayout.LayoutParams(MATCH, MATCH))

        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(16), dp(10), dp(4), 0) }
        top.addView(captionLabel("messaging"), lp(0, WRAP).apply { weight = 1f })
        top.addView(icon(R.drawable.ic_more).apply { contentDescription = "Settings"; isClickable = true; setOnClickListener { openSettings() } }, lp(dp(44), dp(36)))
        col.addView(top)

        val tabs = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(16), dp(2), dp(16), 0) }
        tabViews = TABS.mapIndexed { i, n ->
            label(n, 27f, light = true).apply {
                setPadding(0, dp(4), dp(16), dp(6)); isClickable = true; contentDescription = n; maxLines = 1
                setOnClickListener { setTab(i) }
            }.also { tabs.addView(it) }
        }
        col.addView(tabs)

        roleBar = label("make this your messages app ›", 15f).apply {
            setBackgroundColor(Metro.accent); setPadding(dp(16), dp(10), dp(16), dp(10)); isClickable = true
            setOnClickListener { Role.ask(this@MainActivity, REQ_ROLE) }
            visibility = View.GONE
        }
        col.addView(roleBar, lp(MATCH, WRAP).apply { setMargins(dp(16), dp(6), dp(16), 0) })

        search = EditText(this).apply {
            hint = "search messages"; setHintTextColor(GREY); setTextColor(Color.WHITE); textSize = 17f
            background = Metro.outline(this@MainActivity, 0x99FFFFFF.toInt()); setPadding(dp(10), 0, dp(10), 0)
            setSingleLine(); contentDescription = "Search messages"
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    query = s?.toString() ?: ""
                    render()
                    main.removeCallbacks(reloadSoon); main.postDelayed(reloadSoon, 250)   // message text search
                }
            })
        }
        col.addView(search, lp(MATCH, dp(42)).apply { setMargins(dp(16), dp(8), dp(16), dp(6)) })

        pager = SwipeFrame(this).apply {
            canPrev = { tab > 0 }; canNext = { tab < 2 }; onSwipe = { d -> setTab(tab + d) }
        }
        col.addView(pager, lp(MATCH, 0).apply { weight = 1f })
        val page = FrameLayout(this)
        list = ListView(this).apply {
            divider = null; selector = ColorDrawable(0); clipToPadding = false; setPadding(0, 0, 0, dp(100))
            isVerticalScrollBarEnabled = false
            adapter = this@MainActivity.adapter
            setOnItemClickListener { _, _, pos, _ -> openConvo(this@MainActivity.adapter.items[pos]) }
            setOnItemLongClickListener { _, _, pos, _ -> convoMenu(this@MainActivity.adapter.items[pos]); true }
        }
        page.addView(list, FrameLayout.LayoutParams(MATCH, MATCH))
        empty = label("", 17f, light = true, color = GREY).apply {
            setPadding(dp(16), dp(16), dp(32), dp(16)); visibility = View.GONE
            setOnClickListener { if (!Store.allowed(this@MainActivity)) askPermissions() }
        }
        page.addView(empty, FrameLayout.LayoutParams(MATCH, WRAP))
        pager.addView(page, FrameLayout.LayoutParams(MATCH, MATCH))

        val fab = FrameLayout(this).apply {
            setBackgroundColor(Metro.accent); contentDescription = "New message"; isClickable = true; isFocusable = true
            addView(icon(R.drawable.ic_new), FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER))
            setOnClickListener { openNew("") }
        }
        root.addView(fab, FrameLayout.LayoutParams(dp(56), dp(56), Gravity.BOTTOM or Gravity.END).apply { marginEnd = dp(18); bottomMargin = dp(24) })

        setContentView(root)
        setTab(0, animate = false)
    }

    private fun setTab(t: Int, animate: Boolean = true) {
        if (t !in 0..2) return
        val dir = if (t >= tab) 1 else -1
        val changed = t != tab
        tab = t
        tabViews.forEachIndexed { i, v -> v.alpha = if (i == t) 1f else 0.4f; v.stateDescription = if (i == t) "selected" else null }
        render()
        val page = pager.getChildAt(0) ?: return
        if (!changed) { page.animate().translationX(0f).alpha(1f).setDuration(200).start(); return }
        if (animate && Motion.enabled()) {
            page.translationX = dir * dp(60).toFloat(); page.alpha = 0f
            page.animate().withLayer().translationX(0f).alpha(1f).setDuration(300).setInterpolator(Motion.EASE).start()
            list.post { Motion.feather(list) }
        } else { page.translationX = 0f; page.alpha = 1f }
    }

    private val adapter = object : BaseAdapter() {
        var items: List<Convo> = emptyList()
        override fun getCount() = items.size
        override fun getItem(position: Int): Any = items[position]
        override fun getItemId(position: Int) = items[position].id
        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View = row(items[position])
    }

    private fun row(c: Convo): View {
        val r = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(10))
            contentDescription = c.title + (if (c.unread > 0) ", ${c.unread} unread" else "") + ", " + c.snippet +
                (if (c.pinned) ", pinned" else "") + ". Hold for options"
        }
        r.addView(Avatar(this, 48).apply { show(c.who.firstOrNull() ?: Who("", null, null, -1, null)) }, lp(dp(48), dp(48)).apply { marginEnd = dp(14) })
        val words = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val line1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM }
        line1.addView(label(c.title.lowercase(), 20f, light = true, color = if (c.unread > 0) Metro.accent else Color.WHITE).apply {
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        }, lp(0, WRAP).apply { weight = 1f; marginEnd = dp(8) })
        line1.addView(label(Store.shortOf(c.date), 12f, color = 0x8CFFFFFF.toInt()))
        words.addView(line1)
        val line2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(3), 0, 0) }
        line2.addView(label(c.snippet.replace('\n', ' '), 14f, color = if (c.unread > 0) Color.WHITE else GREY).apply {
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        }, lp(0, WRAP).apply { weight = 1f })
        if (c.pinned) line2.addView(icon(R.drawable.ic_pin, 14).apply { alpha = 0.6f; scaleX = 0.6f; scaleY = 0.6f }, lp(dp(20), dp(20)))
        if (c.unread > 0) line2.addView(label(if (c.unread > 99) "99+" else c.unread.toString(), 12f).apply {
            typeface = Metro.semibold; gravity = Gravity.CENTER; setBackgroundColor(Metro.accent)
            minWidth = dp(20); setPadding(dp(5), 0, dp(5), 0)
        }, lp(WRAP, dp(20)).apply { marginStart = dp(8) })
        words.addView(line2)
        r.addView(words, lp(0, WRAP).apply { weight = 1f })
        return r
    }

    private fun openConvo(c: Convo) {
        Motion.turnstileOut(this) {
            startActivity(Intent(this, ConversationActivity::class.java).putExtra("thread", c.id)
                .putExtra("address", c.who.firstOrNull()?.address ?: ""))
            overridePendingTransition(0, 0)
        }
    }

    override fun onRestart() { super.onRestart(); Motion.turnstileIn(this, back = true) }

    private fun convoMenu(c: Convo) {
        sheetMenu(c.title, listOf(
            (if (c.pinned) "unpin" else "pin to top") to {
                prefs.pinned = if (c.pinned) prefs.pinned - c.id else prefs.pinned + c.id; reload()
            },
            (if (c.unread > 0) "mark as read" else "mark as unread") to {
                io.execute { if (c.unread > 0) { Store.markRead(this, c.id); Alerts.cancel(this, c.id) } else Store.markUnread(this, c.id); main.post { reload() } }
            },
            (if (c.archived) "move to all" else "archive") to {
                prefs.archived = if (c.archived) prefs.archived - c.id else prefs.archived + c.id
                say(if (c.archived) "Moved back to all" else "Archived"); reload()
            },
            "delete conversation" to {
                val d = AlertDialog.Builder(this).setTitle("delete conversation?")
                    .setMessage("All messages with ${c.title} will be deleted from this phone.")
                    .setPositiveButton("delete") { _, _ -> io.execute { Store.deleteThread(this, c.id); main.post { say("Conversation deleted"); reload() } } }
                    .setNegativeButton("cancel", null).show()
                d.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(MISSED_RED)
                d.getButton(AlertDialog.BUTTON_NEGATIVE)?.setTextColor(Metro.accent)
                Unit
            }
        ))
    }

    // ---------------------------------------------------------------- new message

    private fun openNew(draft: String) {
        val page = pageOverlay("messaging", "new message")
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(16), 0, dp(16), dp(8)) }
        row.addView(label("to", 17f, light = true, color = 0xB3FFFFFF.toInt()), lp(WRAP, WRAP).apply { marginEnd = dp(10) })
        val to = EditText(this).apply {
            hint = "name or number"; setHintTextColor(GREY); setTextColor(Color.WHITE); textSize = 17f
            background = Metro.outline(this@MainActivity, 0x99FFFFFF.toInt()); setPadding(dp(10), 0, dp(10), 0)
            setSingleLine(); contentDescription = "To: name or number"
        }
        row.addView(to, lp(0, dp(42)).apply { weight = 1f })
        page.addView(row)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        page.addView(ScrollView(this).apply { addView(box) }, lp(MATCH, 0).apply { weight = 1f })

        var people: List<Who> = emptyList()
        fun go(address: String) {
            closeTop()
            startActivity(Intent(this, ConversationActivity::class.java).putExtra("address", address).putExtra("draft", draft))
        }
        fun fill() {
            box.removeAllViews()
            val q = to.text.toString().trim()
            val d = q.filter { it.isDigit() || it == '+' }
            if (digitsOf(d).length >= 3) box.addView(textRow("send to $q", 20f, Metro.accent) { go(d) })
            val ql = q.lowercase()
            people.filter { ql.isEmpty() || (it.name ?: "").lowercase().contains(ql) || (digitsOf(q).length >= 2 && digitsOf(it.address).contains(digitsOf(q))) }
                .take(80).forEach { w ->
                    val r = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                        setPadding(dp(16), dp(8), dp(16), dp(8)); isClickable = true
                        contentDescription = "${w.label}, ${w.address}"
                        setOnClickListener { go(w.address) }
                    }
                    r.addView(Avatar(this, 48).apply { show(w) }, lp(dp(48), dp(48)).apply { marginEnd = dp(14) })
                    val t = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                    t.addView(label(w.label, 20f, light = true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                    t.addView(label(w.address, 13f, color = GREY))
                    r.addView(t)
                    box.addView(r)
                }
        }
        to.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) = fill()
        })
        to.setOnEditorActionListener { _, _, _ -> val d = to.text.toString().filter { it.isDigit() || it == '+' }; if (digitsOf(d).length >= 3) go(d); true }
        open(page)
        io.execute { val p = People.all(this); main.post { people = p; fill(); Motion.feather(box) } }
        to.requestFocus()
        to.postDelayed({ getSystemService(InputMethodManager::class.java)?.showSoftInput(to, 0) }, 200)
    }

    // ---------------------------------------------------------------- settings

    private fun openSettings() {
        val page = pageOverlay("messaging", "settings")
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(4), 0, dp(24)) }
        fun item(title: String, sub: String, tap: (TextView) -> Unit) {
            val r = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(10), dp(16), dp(10)); isClickable = true }
            r.addView(label(title, 21f, light = true))
            val s = label(sub, 14f, color = Metro.accent).apply { setPadding(0, dp(2), 0, 0) }
            r.addView(s)
            r.contentDescription = "$title, $sub"
            r.setOnClickListener { tap(s) }
            col.addView(r)
        }
        item("default messages app", if (Role.isDefault(this)) "this app sends and gets your SMS" else "tap to make this your messages app") { Role.ask(this, REQ_ROLE) }
        item("message banner over apps", if (Settings.canDrawOverlays(this)) "on: messages drop in over the app you're using" else "off: tap to allow, or messages show as a notification") {
            try { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))) } catch (_: Exception) {}
        }
        item("lock screen", if (prefs.lockText) "shows who and the message" else "shows \"new message\" only") { s ->
            prefs.lockText = !prefs.lockText
            s.text = if (prefs.lockText) "shows who and the message" else "shows \"new message\" only"
        }
        item("delivery reports", if (prefs.deliveryReports) "on: see when a message is delivered" else "off") { s ->
            prefs.deliveryReports = !prefs.deliveryReports
            s.text = if (prefs.deliveryReports) "on: see when a message is delivered" else "off"
        }
        item("accent colour", Metro.accentName()) { pickAccent { c -> prefs.accent = c; Metro.load(this); recreate() } }
        item("notifications", "sound, vibration, pop on screen") {
            try { startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)) } catch (_: Exception) {}
        }
        val version = try { packageManager.getPackageInfo(packageName, 0).versionName } catch (_: Exception) { "" }
        col.addView(label("version $version", 13f, color = GREY).apply { setPadding(dp(16), dp(18), dp(16), 0) })
        page.addView(ScrollView(this).apply { addView(col) }, lp(MATCH, 0).apply { weight = 1f })
        open(page)
    }

    // ---------------------------------------------------------------- overlays

    private fun pageOverlay(cap: String, header: String) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.BLACK); isClickable = true
        addView(captionLabel(cap).apply { setPadding(dp(16), dp(10), dp(16), 0) })
        addView(label(header, 40f, light = true).apply { letterSpacing = -0.02f; setPadding(dp(14), dp(2), dp(16), dp(10)) })
    }

    private fun sheetMenu(title: String, items: List<Pair<String, () -> Unit>>) {
        val shade = FrameLayout(this).apply { setBackgroundColor(0x99000000.toInt()); isClickable = true; setOnClickListener { closeTop() } }
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Metro.BAR); setPadding(0, dp(14), 0, dp(14)); isClickable = true }
        panel.addView(captionLabel(title).apply { setPadding(dp(18), 0, dp(18), dp(6)); maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        items.forEachIndexed { i, (t, a) ->
            panel.addView(textRow(t, color = if (i == items.size - 1 && t.startsWith("delete")) MISSED_RED else Color.WHITE) { closeTop(); a() })
        }
        shade.addView(panel, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM))
        open(shade, rise = false)
        Motion.rise(panel)
    }

    private fun open(v: View, rise: Boolean = true) {
        hideKeyboard()
        root.addView(v, FrameLayout.LayoutParams(MATCH, MATCH))
        overlays.add(v)
        if (rise) Motion.rise(v)
    }

    private fun closeTop() {
        val v = overlays.removeLastOrNull() ?: return
        hideKeyboard()
        if (Motion.enabled()) v.animate().alpha(0f).translationY(dp(24).toFloat()).setDuration(150).withEndAction { root.removeView(v) }.start()
        else root.removeView(v)
    }

    private fun hideKeyboard() {
        val t = currentFocus ?: return
        getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(t.windowToken, 0)
        t.clearFocus()
    }

    private fun say(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()
}
