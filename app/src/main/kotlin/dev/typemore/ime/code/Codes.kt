package dev.typemore.ime.code

import android.app.Notification
import android.app.NotificationManager
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.provider.Settings
import android.provider.Telephony
import android.view.accessibility.AccessibilityManager
import dev.typemore.ime.Prefs
import dev.typemore.ime.clip.ClipStore
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

class Code(@JvmField val text: String, @JvmField val time: Long)

/**
 * The code that a text message or a mail has just brought, taken from its notification. Only in memory, and only for a few minutes.
 *
 * There are two ways to notifications, see Readers. Since Android 15 the system hides codes from the one made for this, a notification
 * listener, unless the app comes with the system or belongs to a watch. An accessibility service is still handed the notification as it is.
 */
object Codes {
    val byAccess get() = Build.VERSION.SDK_INT >= 35
    /** UI thread. */
    var onFound: (() -> Unit)? = null
    @Volatile private var latest: Code? = null
    fun now(): Code? { val c = latest ?: return null; if (Prefs.codes && ClipStore.now() - c.time in 0..ClipStore.FRESH) return c; latest = null; return null }
    /** Typed in, or waved away. */
    fun done(c: Code) { if (latest === c) latest = null }

    // ---- reading

    private val ui = Handler(Looper.getMainLooper())
    /** The keyboard draws on the main thread, where notifications arrive. This one goes away when there is nothing to read. */
    internal val worker = ThreadPoolExecutor(1, 1, 10, TimeUnit.SECONDS, LinkedBlockingQueue()) { r -> Thread({ Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND); r.run() }, "codes") }.apply { allowCoreThreadTimeOut(true) }
    fun read(c: Context, from: String, n: Notification) { if (Prefs.codes) worker.execute { runCatching { if (wanted(c, from, n)) texts(n).firstNotNullOfOrNull(CodeFinder::find)?.let(::found) } } }

    /** Mail apps post a notification again with every new mail, and one for all of them as well. A code is news only once. */
    private val seen = ArrayList<Code>()
    private fun found(text: String) { val t = ClipStore.now(); seen.removeAll { t - it.time !in 0..2 * ClipStore.FRESH }; if (seen.any { it.text == text }) return
        val c = Code(text, t); seen += c; latest = c; ui.post { onFound?.invoke() } }

    /** Of a conversation only what was said last; otherwise the longest version there is. Some mail apps have the subject for a title. */
    internal fun texts(n: Notification): List<CharSequence> {
        val e = n.extras ?: return emptyList(); @Suppress("DEPRECATION") val said = (e.getParcelableArray(Notification.EXTRA_MESSAGES)?.lastOrNull() as? Bundle)?.getCharSequence("text"); if (said != null) return listOf(said)
        val all = listOfNotNull(e.getCharSequence(Notification.EXTRA_BIG_TEXT), e.getCharSequence(Notification.EXTRA_TEXT)) + (e.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.filterNotNull() ?: emptyList())
        val title = e.getCharSequence(Notification.EXTRA_TITLE); return if (title == null || all.isEmpty()) all else all + "$title\n${all[0]}"
    }

    private var sources = emptySet<String>(); private var asked = 0L
    /** Text messages and mail only: nothing is read of what other apps have to say. */
    private fun wanted(c: Context, from: String, n: Notification): Boolean {
        val t = ClipStore.now(); if (asked == 0L || t - asked !in 0..10 * 60_000L) { asked = t; sources = apps(c) }
        return from in sources || n.category == Notification.CATEGORY_EMAIL
    }
    @Suppress("DEPRECATION") private fun apps(c: Context): Set<String> { val s = HashSet<String>(); runCatching { Telephony.Sms.getDefaultSmsPackage(c) }.getOrNull()?.let { s += it }
        runCatching { c.packageManager.queryIntentActivities(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:")), 0).mapTo(s) { it.activityInfo.packageName } }; s -= c.packageName; return s }
    internal fun forget() { latest = null; seen.clear(); asked = 0L }

    // ---- permission

    private fun listener(c: Context) = ComponentName(c, NotificationReader::class.java)
    fun allowed(c: Context) = if (byAccess) c.getSystemService(AccessibilityManager::class.java).getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK).any { it.resolveInfo?.serviceInfo?.packageName == c.packageName }
        else c.getSystemService(NotificationManager::class.java).isNotificationListenerAccessGranted(listener(c))
    /** Where the user can allow it. */
    fun ask(c: Context): Intent = if (byAccess) Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS) else if (Build.VERSION.SDK_INT >= 30) Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, listener(c).flattenToString()) else Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
    /** Turned off here, the system has nothing left to hand over either. */
    fun set(c: Context, on: Boolean) { Prefs.codes = on; if (on) { if (!byAccess && allowed(c)) runCatching { android.service.notification.NotificationListenerService.requestRebind(listener(c)) } } else { latest = null; NotificationReader.live?.stop(); AccessReader.live?.disableSelf() } }
}
