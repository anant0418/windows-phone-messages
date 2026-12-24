package com.manualcam.messages

import android.Manifest
import android.app.Activity
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.app.Service
import android.app.role.RoleManager
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.PixelFormat
import android.media.RingtoneManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import android.provider.Telephony
import android.telephony.SmsManager
import android.telephony.SubscriptionInfo
import android.telephony.SubscriptionManager
import android.text.TextUtils
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Toast

object Role {
    fun isDefault(ctx: Context) = ctx.getSystemService(RoleManager::class.java)?.isRoleHeld(RoleManager.ROLE_SMS) == true

    fun ask(a: Activity, req: Int) {
        val rm = a.getSystemService(RoleManager::class.java) ?: return
        if (!rm.isRoleAvailable(RoleManager.ROLE_SMS) || rm.isRoleHeld(RoleManager.ROLE_SMS)) return
        @Suppress("DEPRECATION")
        a.startActivityForResult(rm.createRequestRoleIntent(RoleManager.ROLE_SMS), req)
    }
}

/** Sending: written to the Sent box first (as "sending"), then marked sent, delivered or failed. */
object Sender {
    const val ACTION_SENT = "com.manualcam.messages.SENT"
    const val ACTION_DELIVERED = "com.manualcam.messages.DELIVERED"
    private var seq = 0

    fun sims(ctx: Context): List<SubscriptionInfo> =
        if (ctx.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) emptyList()
        else try { ctx.getSystemService(SubscriptionManager::class.java)?.activeSubscriptionInfoList ?: emptyList() } catch (_: Exception) { emptyList() }

    fun send(ctx: Context, address: String, body: String, sub: Int = -1): Boolean {
        if (body.isBlank() || address.isBlank()) return false
        if (ctx.checkSelfPermission(Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(ctx, "Allow SMS to send", Toast.LENGTH_SHORT).show(); return false
        }
        val subId = if (sub >= 0) sub else SubscriptionManager.getDefaultSmsSubscriptionId()
        val thread = Store.threadFor(ctx, address)
        val row = ContentValues().apply {
            put("address", address); put("body", body); put("date", System.currentTimeMillis())
            put("read", 1); put("seen", 1); put("type", Telephony.Sms.MESSAGE_TYPE_OUTBOX)
            put("status", Telephony.Sms.STATUS_NONE)
            if (thread > 0) put("thread_id", thread)
            if (subId >= 0) put("sub_id", subId)
        }
        val uri = try { ctx.contentResolver.insert(Telephony.Sms.CONTENT_URI, row) } catch (_: Exception) { null }
        return try {
            val base = ctx.getSystemService(SmsManager::class.java)
            val sms = if (subId >= 0 && subId != SubscriptionManager.INVALID_SUBSCRIPTION_ID) base.createForSubscriptionId(subId) else base
            val parts = sms.divideMessage(body)
            val sent = ArrayList<PendingIntent>(); val delivered = ArrayList<PendingIntent>()
            val reports = Prefs(ctx).deliveryReports
            for (i in parts.indices) {
                val last = i == parts.size - 1
                sent.add(PendingIntent.getBroadcast(ctx, ++seq, Intent(ctx, StatusReceiver::class.java).setAction(ACTION_SENT)
                    .setData(uri).putExtra("last", last), PendingIntent.FLAG_IMMUTABLE))
                if (reports && last) delivered.add(PendingIntent.getBroadcast(ctx, ++seq,
                    Intent(ctx, StatusReceiver::class.java).setAction(ACTION_DELIVERED).setData(uri), PendingIntent.FLAG_IMMUTABLE))
            }
            if (parts.size == 1) sms.sendTextMessage(address, null, body, sent[0], delivered.firstOrNull())
            else sms.sendMultipartTextMessage(address, null, parts, sent, if (delivered.isEmpty()) null else ArrayList(parts.map { delivered[0] }))
            true
        } catch (e: Exception) {
            uri?.let { u -> try { ctx.contentResolver.update(u, ContentValues().apply { put("type", Telephony.Sms.MESSAGE_TYPE_FAILED) }, null, null) } catch (_: Exception) {} }
            Toast.makeText(ctx, "Couldn't send: ${e.message ?: "error"}", Toast.LENGTH_LONG).show()
            false
        }
    }
}

/** Sent, failed, delivered: updates the message in the provider. */
class StatusReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val uri = intent.data ?: return
        val v = ContentValues()
        when (intent.action) {
            Sender.ACTION_SENT -> {
                if (resultCode == Activity.RESULT_OK) { if (!intent.getBooleanExtra("last", true)) return; v.put("type", Telephony.Sms.MESSAGE_TYPE_SENT) }
                else { v.put("type", Telephony.Sms.MESSAGE_TYPE_FAILED); v.put("error_code", resultCode) }
            }
            Sender.ACTION_DELIVERED -> v.put("status", Telephony.Sms.STATUS_COMPLETE)
            else -> return
        }
        try { ctx.contentResolver.update(uri, v, null, null) } catch (_: Exception) {}
    }
}

/** Every SMS that comes in, once we're the default messages app: saved to the inbox, then shown. */
class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_DELIVER_ACTION) return
        val parts = try { Telephony.Sms.Intents.getMessagesFromIntent(intent) } catch (_: Exception) { null } ?: return
        if (parts.isEmpty()) return
        val pending = goAsync()
        Thread {
            try {
                val first = parts[0]
                val address = first.displayOriginatingAddress ?: first.originatingAddress ?: ""
                val body = parts.joinToString("") { it.displayMessageBody ?: it.messageBody ?: "" }
                val sub = intent.getIntExtra("subscription", intent.getIntExtra(SubscriptionManager.EXTRA_SUBSCRIPTION_INDEX, -1))
                val v = ContentValues().apply {
                    put("address", address); put("body", body)
                    put("date", System.currentTimeMillis()); put("date_sent", first.timestampMillis)
                    put("read", 0); put("seen", 0); put("type", Telephony.Sms.MESSAGE_TYPE_INBOX)
                    if (sub >= 0) put("sub_id", sub)
                    first.serviceCenterAddress?.let { put("service_center", it) }
                }
                val uri = ctx.contentResolver.insert(Telephony.Sms.Inbox.CONTENT_URI, v)
                val thread = uri?.let { u ->
                    ctx.contentResolver.query(u, arrayOf("thread_id"), null, null, null)?.use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }
                } ?: Store.threadFor(ctx, address)
                Handler(Looper.getMainLooper()).post { Alerts.incoming(ctx.applicationContext, thread, address, body) }
            } catch (_: Exception) {
            } finally { pending.finish() }
        }.start()
    }
}

/**
 * Picture messages (MMS). Needed to be the default messages app; this version doesn't download
 * them yet, so it says one arrived and leaves it to the carrier's own download.
 */
class MmsReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        Alerts.channels(ctx)
        val n = Notification.Builder(ctx, Alerts.LOUD)
            .setSmallIcon(R.drawable.ic_stat_message).setColor(Metro.accent)
            .setContentTitle("picture message")
            .setContentText("Picture messages can't be opened in this version yet")
            .setAutoCancel(true)
            .build()
        ctx.getSystemService(NotificationManager::class.java).notify(1, n)
    }
}

/** "Reply with a message" from an incoming call, and other apps' quick replies. */
class RespondService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val text = intent?.getStringExtra(Intent.EXTRA_TEXT)
        val to = intent?.data?.schemeSpecificPart?.split(',', ';')?.map { it.trim() }?.filter { it.isNotEmpty() } ?: emptyList()
        if (!text.isNullOrBlank()) for (a in to) Sender.send(this, a, text)
        stopSelf(startId)
        return START_NOT_STICKY
    }
}

/** Reply and mark as read, from the notification. */
class AlertActions : BroadcastReceiver() {
    companion object {
        const val REPLY = "com.manualcam.messages.REPLY"
        const val READ = "com.manualcam.messages.READ"
        const val KEY = "reply"
    }

    override fun onReceive(ctx: Context, intent: Intent) {
        val thread = intent.getLongExtra("thread", 0)
        val address = intent.getStringExtra("address") ?: ""
        when (intent.action) {
            REPLY -> {
                val text = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(KEY)?.toString()?.trim()
                if (!text.isNullOrEmpty()) {
                    Sender.send(ctx, address, text)
                    Store.markRead(ctx, thread)
                }
                Alerts.cancel(ctx, thread)
            }
            READ -> { Store.markRead(ctx, thread); Alerts.cancel(ctx, thread) }
        }
    }
}

/** How a new message shows: the banner over the app you're using, or the notification (lock screen too). */
object Alerts {
    const val LOUD = "messages"
    private const val QUIET = "messages_quiet"
    /** The conversation open on screen right now: its messages don't notify. */
    @Volatile var openThread = 0L
    @Volatile var appVisible = false

    fun channels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(LOUD, "Messages", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "New messages"
        })
        nm.createNotificationChannel(NotificationChannel(QUIET, "Messages under the banner", NotificationManager.IMPORTANCE_LOW).apply {
            description = "Keeps a message in the shade after the banner"
            setSound(null, null)
        })
    }

    fun incoming(ctx: Context, thread: Long, address: String, body: String) {
        Metro.load(ctx)
        channels(ctx)
        if (thread == openThread && thread > 0) {
            Store.markRead(ctx, thread)
            ping(ctx, quiet = true)
            return
        }
        val inUse = ctx.getSystemService(PowerManager::class.java).isInteractive &&
            !ctx.getSystemService(KeyguardManager::class.java).isKeyguardLocked
        val banner = inUse && Banner.show(ctx, thread, address, body)
        if (banner) ping(ctx, quiet = false)
        post(ctx, thread, address, loud = !banner)
    }

    /** One notification per conversation, with every unread message in it. */
    fun post(ctx: Context, thread: Long, address: String, loud: Boolean) {
        val who = People.of(ctx, address)
        val unread = Store.messages(ctx, thread, 30).filter { !it.mine }.takeLast(6)
        val me = android.app.Person.Builder().setName("you").build()
        val them = android.app.Person.Builder().setName(who.label).setKey(address).build()
        val style = Notification.MessagingStyle(me)
        for (m in unread) style.addMessage(m.body.ifEmpty { "picture" }, m.date, them)
        if (unread.isEmpty()) style.addMessage("new message", System.currentTimeMillis(), them)

        val open = PendingIntent.getActivity(ctx, thread.toInt(),
            Intent(ctx, ConversationActivity::class.java).putExtra("thread", thread).putExtra("address", address)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        fun act(action: String): PendingIntent = PendingIntent.getBroadcast(ctx, (action + thread).hashCode(),
            Intent(ctx, AlertActions::class.java).setAction(action).putExtra("thread", thread).putExtra("address", address),
            if (action == AlertActions.REPLY) PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            else PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

        val b = Notification.Builder(ctx, if (loud) LOUD else QUIET)
            .setSmallIcon(R.drawable.ic_stat_message)
            .setColor(Metro.accent)
            .setCategory(Notification.CATEGORY_MESSAGE)
            .setStyle(style)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setNumber(unread.size)
            .setVisibility(if (Prefs(ctx).lockText) Notification.VISIBILITY_PUBLIC else Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(Notification.Builder(ctx, LOUD).setSmallIcon(R.drawable.ic_stat_message).setColor(Metro.accent)
                .setContentTitle("new message").build())
        if (!isBusiness(address)) b.addAction(Notification.Action.Builder(null, "reply", act(AlertActions.REPLY))
            .addRemoteInput(RemoteInput.Builder(AlertActions.KEY).setLabel("reply").build())
            .setSemanticAction(Notification.Action.SEMANTIC_ACTION_REPLY).setAllowGeneratedReplies(true).build())
        b.addAction(Notification.Action.Builder(null, "mark as read", act(AlertActions.READ))
            .setSemanticAction(Notification.Action.SEMANTIC_ACTION_MARK_AS_READ).setShowsUserInterface(false).build())
        if (ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)
            ctx.getSystemService(NotificationManager::class.java).notify(thread.toInt(), b.build())
    }

    fun cancel(ctx: Context, thread: Long) = ctx.getSystemService(NotificationManager::class.java).cancel(thread.toInt())

    /** The sound and buzz, when the banner shows instead of a loud notification. */
    private fun ping(ctx: Context, quiet: Boolean) {
        try {
            if (!quiet) RingtoneManager.getRingtone(ctx, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION))?.play()
            ctx.getSystemService(Vibrator::class.java)?.vibrate(VibrationEffect.createOneShot(if (quiet) 30 else 120, VibrationEffect.DEFAULT_AMPLITUDE))
        } catch (_: Exception) {}
    }
}

/**
 * The Windows Phone message banner over the app you're using: reply and mark as read, for five
 * seconds. A second message from the same person joins it. Swipe up to put it away.
 */
object Banner {
    private val main = Handler(Looper.getMainLooper())
    private var view: View? = null
    private var params: WindowManager.LayoutParams? = null
    private var thread = 0L
    private var count = 0
    private var replying = false
    private val away = Runnable { if (!replying) hide() }

    fun show(app: Context, th: Long, address: String, body: String): Boolean {
        if (!Settings.canDrawOverlays(app)) return false
        val ctx = ContextThemeWrapper(app, R.style.Theme_Messages)
        count = if (view != null && th == thread) count + 1 else 1
        hide()
        thread = th; replying = false
        val wm = app.getSystemService(WindowManager::class.java)
        val who = People.of(app, address)

        val card = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Metro.BAR); elevation = ctx.dp(12).toFloat() }
        val top = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(ctx.dp(14), ctx.dp(12), ctx.dp(14), ctx.dp(8))
            isClickable = true
            contentDescription = "New message from ${who.label}: $body. Open"
            setOnClickListener { open(app, th, address) }
        }
        top.addView(Avatar(ctx, 44).apply { show(who) }, lp(ctx.dp(44), ctx.dp(44)).apply { marginEnd = ctx.dp(12) })
        val words = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        words.addView(ctx.captionLabel("message", GREY))
        words.addView(ctx.label(who.label.lowercase() + if (count > 1) " ($count)" else "", 18f, light = true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        words.addView(ctx.label(body, 15f, color = 0xD9FFFFFF.toInt()).apply { maxLines = 3; ellipsize = TextUtils.TruncateAt.END })
        top.addView(words, lp(0, WRAP).apply { weight = 1f })
        card.addView(top)

        val actions = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; setPadding(ctx.dp(70), ctx.dp(4), ctx.dp(14), ctx.dp(14)) }
        val replyRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; visibility = View.GONE
            setPadding(ctx.dp(14), ctx.dp(4), ctx.dp(14), ctx.dp(14))
        }
        val field = EditText(ctx).apply {
            hint = "reply"; setHintTextColor(GREY); setTextColor(0xFFFFFFFF.toInt()); textSize = 16f
            background = Metro.outline(ctx, 0x99FFFFFF.toInt()); setPadding(ctx.dp(10), 0, ctx.dp(10), 0)
            imeOptions = EditorInfo.IME_ACTION_SEND; setSingleLine()
        }
        fun sendNow() {
            val t = field.text.toString().trim()
            if (t.isEmpty()) return
            Sender.send(app, address, t)
            Store.markRead(app, th); Alerts.cancel(app, th)
            Toast.makeText(app, "Sent", Toast.LENGTH_SHORT).show()
            hide()
        }
        field.setOnEditorActionListener { _, _, _ -> sendNow(); true }
        replyRow.addView(field, lp(0, ctx.dp(40)).apply { weight = 1f; marginEnd = ctx.dp(8) })
        replyRow.addView(FrameLayout(ctx).apply {
            setBackgroundColor(Metro.accent); isClickable = true; contentDescription = "Send"
            addView(ctx.icon(R.drawable.ic_send), FrameLayout.LayoutParams(ctx.dp(20), ctx.dp(20), Gravity.CENTER))
            setOnClickListener { sendNow() }
        }, lp(ctx.dp(40), ctx.dp(40)))

        if (!isBusiness(address)) actions.addView(ctx.flatButton("reply", null) {
            replying = true; main.removeCallbacks(away)
            actions.visibility = View.GONE; replyRow.visibility = View.VISIBLE
            params?.let { p ->
                p.flags = p.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
                try { view?.let { wm.updateViewLayout(it, p) } } catch (_: Exception) {}
            }
            field.requestFocus()
            field.postDelayed({ app.getSystemService(InputMethodManager::class.java)?.showSoftInput(field, 0) }, 120)
        }, lp(WRAP, ctx.dp(40)).apply { marginEnd = ctx.dp(8) })
        actions.addView(ctx.flatButton("mark as read", null) {
            Store.markRead(app, th); Alerts.cancel(app, th); hide()
        }, lp(WRAP, ctx.dp(40)))
        card.addView(actions); card.addView(replyRow)

        val frame = object : FrameLayout(ctx) {
            private var y0 = 0f
            private var dragging = false
            override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { y0 = e.rawY; dragging = false; main.removeCallbacks(away) }
                    MotionEvent.ACTION_MOVE -> if (e.rawY - y0 < -ctx.dp(10)) dragging = true
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (!replying) main.postDelayed(away, 5000)
                }
                return dragging
            }
            override fun onTouchEvent(e: MotionEvent): Boolean {
                when (e.actionMasked) {
                    MotionEvent.ACTION_MOVE -> card.translationY = minOf(0f, e.rawY - y0)
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        dragging = false
                        if (card.translationY < -ctx.dp(40)) card.animate().translationY(-card.height - ctx.dp(20f)).setDuration(160).withEndAction { hide() }.start()
                        else { card.animate().translationY(0f).setDuration(200).setInterpolator(Motion.EASE).start(); if (!replying) main.postDelayed(away, 5000) }
                    }
                }
                return true
            }
        }
        frame.setPadding(ctx.dp(8), ctx.dp(8), ctx.dp(8), ctx.dp(8))
        frame.addView(card)

        val statusBar = app.resources.getIdentifier("status_bar_height", "dimen", "android")
            .let { if (it > 0) app.resources.getDimensionPixelSize(it) else 0 }
        val p = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP; y = statusBar
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        return try {
            wm.addView(frame, p)
            view = frame; params = p
            if (Motion.enabled()) {
                card.translationY = -ctx.dp(180).toFloat()
                card.animate().translationY(0f).setDuration(300).setInterpolator(Motion.EASE).start()
            }
            main.postDelayed(away, 5000)
            true
        } catch (_: Exception) { view = null; false }
    }

    private fun open(app: Context, th: Long, address: String) {
        hide()
        try {
            app.startActivity(Intent(app, ConversationActivity::class.java).putExtra("thread", th).putExtra("address", address)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
        } catch (_: Exception) {}
    }

    fun hide() {
        main.removeCallbacks(away)
        val v = view ?: return
        view = null; params = null; replying = false
        try { v.context.getSystemService(WindowManager::class.java)?.removeViewImmediate(v) } catch (_: Exception) {}
    }

}

private fun Context.dp(v: Float) = v * resources.displayMetrics.density
