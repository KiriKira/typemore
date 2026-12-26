package dev.typemore.ime.code

import android.accessibilityservice.AccessibilityService
import android.app.Notification
import android.content.Intent
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.view.accessibility.AccessibilityEvent
import dev.typemore.ime.Prefs

/** Up to Android 14. */
class NotificationReader : NotificationListenerService() {
    override fun onCreate() { super.onCreate(); Prefs.init(this) }
    override fun onListenerConnected() { live = this; if (!Prefs.codes) stop() }
    override fun onListenerDisconnected() { live = null }
    override fun onDestroy() { live = null; super.onDestroy() }
    override fun onNotificationPosted(n: StatusBarNotification) { if (!n.isOngoing) Codes.read(applicationContext, n.packageName, n.notification) }
    /** The permission stays, but nothing comes in any more until it is turned on again. */
    fun stop() { runCatching { requestUnbind() } }
    companion object { @Volatile var live: NotificationReader? = null; private set }
}

/** From Android 15 on. It asks for new notifications and nothing else, and cannot see the screen: res/xml/codes.xml. */
class AccessReader : AccessibilityService() {
    override fun onCreate() { super.onCreate(); Prefs.init(this) }
    override fun onServiceConnected() { live = this }
    override fun onUnbind(i: Intent?): Boolean { live = null; return super.onUnbind(i) }
    override fun onDestroy() { live = null; super.onDestroy() }
    override fun onAccessibilityEvent(e: AccessibilityEvent) { if (e.eventType != AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED) return
        // Toasts come this way too, without a notification. On the lock screen it is the version without its content.
        val n = e.parcelableData as? Notification ?: return; Codes.read(applicationContext, e.packageName?.toString() ?: return, n) }
    override fun onInterrupt() {}
    companion object { @Volatile var live: AccessReader? = null; private set }
}
