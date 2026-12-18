package com.atlas.sovereign

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationManager
import android.app.RemoteInput
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.*
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.compose.runtime.*
import com.atlas.sovereign.core.NoticePolicy
import java.security.MessageDigest

internal fun Context.unlocked() = getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == false &&
    getSystemService(PowerManager::class.java)?.isInteractive == true

internal data class NoticeId(val key: String, val timestamp: Long, val fingerprint: String)
internal data class Notice(val id: NoticeId, val app: String, val title: String, val body: String,
    val isMessage: Boolean, val reply: Boolean, val dismiss: Boolean) {
    fun speech() = listOf(app, title, body).filter { it.isNotEmpty() }.joinToString(". ")
}

internal object DirectReply {
    fun action(n: Notification, pkg: String): Notification.Action? = n.actions.orEmpty().filter { action ->
        val pi = action.actionIntent
        val free = action.remoteInputs.orEmpty().filter { it.allowFreeFormInput }
        pi != null && !pi.isImmutable && !pi.isActivity && pi.creatorPackage == pkg && free.size == 1 &&
            (action.semanticAction == Notification.Action.SEMANTIC_ACTION_REPLY ||
                (action.semanticAction == Notification.Action.SEMANTIC_ACTION_NONE &&
                    action.title?.toString()?.trim()?.equals("Reply", true) == true))
    }.singleOrNull()

    fun intent(action: Notification.Action, body: String): Intent {
        val input = action.remoteInputs.single { it.allowFreeFormInput }
        val clean = body.trim()
        require(clean.length in 1..450 && !NoticePolicy.hidden(clean)) { "Open the original app to send this text." }
        val result = Bundle().apply { putCharSequence(input.resultKey, clean) }
        return Intent().apply { RemoteInput.addResultsToIntent(arrayOf(input), this, result) }
    }
}

class AssistantListener : NotificationListenerService() {
    companion object {
        internal var connected: AssistantListener? by mutableStateOf(null)
            private set
        fun permitted(c: Context): Boolean = c.getSystemService(NotificationManager::class.java)
            ?.isNotificationListenerAccessGranted(ComponentName(c, AssistantListener::class.java)) == true
        private fun prefs(c: Context) = c.getSharedPreferences("listening", Context.MODE_PRIVATE)
        fun selected(c: Context) = prefs(c).getStringSet("apps", emptySet()).orEmpty().intersect(NoticePolicy.apps.keys)
        fun select(c: Context, values: Set<String>) {
            prefs(c).edit().putStringSet("apps", values.intersect(NoticePolicy.apps.keys)).apply()
            Assistant.clearPrivate()
        }
        fun announce(c: Context) = prefs(c).getBoolean("announce", false)
        fun setAnnounce(c: Context, v: Boolean) = prefs(c).edit().putBoolean("announce", v).apply()
    }
    private var lastAnnouncement = -60_000L
    override fun onListenerConnected() { connected = this }
    override fun onListenerDisconnected() {
        if (connected === this) { connected = null; Assistant.clearPrivate() }
    }
    override fun onDestroy() { onListenerDisconnected(); super.onDestroy() }
    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName !in NoticePolicy.apps || sbn.packageName !in selected(this)) return
        Assistant.changed(sbn.key)
        if (!VoiceStandby.running || !announce(this) || !unlocked() || Assistant.speaking ||
            SystemClock.elapsedRealtime() - lastAnnouncement < 10000 || currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL) return
        val notice = inspect(sbn) ?: return
        if (notice.isMessage && VoiceStandby.state == VoiceState.WAITING) {
            lastAnnouncement = SystemClock.elapsedRealtime()
            Assistant.say(this, "New message in " + notice.app + ".")
        }
    }
    override fun onNotificationRemoved(sbn: StatusBarNotification) { Assistant.changed(sbn.key) }

    private fun inspect(sbn: StatusBarNotification) = NoticeReader.from(sbn, selected(this))
    internal fun current(): List<Notice> {
        if (!unlocked() || connected !== this || !permitted(this)) return emptyList()
        val allowed = selected(this)
        return runCatching { activeNotifications.orEmpty().filter { it.packageName in allowed }
            .sortedByDescending { it.postTime }.mapNotNull { runCatching { inspect(it) }.getOrNull() }.take(12) }
            .getOrDefault(emptyList())
    }
    internal fun perform(id: NoticeId, body: String?): String {
        check(connected === this && permitted(this) && unlocked()) { "Unlock this phone and check notification access." }
        val sbn = getActiveNotifications(arrayOf(id.key))?.singleOrNull()
        val notice = sbn?.let { inspect(it) }
        check(sbn != null && notice != null && notice.id == id) { "This notification changed. Read it again before acting." }
        if (body == null) {
            check(notice.dismiss && unlocked()) { "This notification can't be dismissed." }
            cancelNotification(id.key)
            return "Dismissal requested."
        }
        val action = DirectReply.action(sbn.notification, sbn.packageName)
        check(notice.reply && action != null && unlocked()) { "Reply in the original app." }
        action.actionIntent.send(this, 0, DirectReply.intent(action, body))
        return "Reply handed to " + notice.app + "."
    }
}

internal object NoticeReader {
    fun from(sbn: StatusBarNotification, allowed: Set<String>): Notice? {
        val pkg = sbn.packageName
        if (sbn.user != Process.myUserHandle() || pkg !in allowed) return null
        val app = NoticePolicy.apps[pkg] ?: return null
        val n = sbn.notification
        if (sbn.isOngoing || n.visibility == Notification.VISIBILITY_SECRET ||
            (n.flags and Notification.FLAG_GROUP_SUMMARY) != 0 || n.category in setOf(
                Notification.CATEGORY_CALL, Notification.CATEGORY_ALARM, Notification.CATEGORY_SERVICE,
                Notification.CATEGORY_PROGRESS, Notification.CATEGORY_TRANSPORT)) return null
        val extras = n.extras ?: return null
        val title = NoticePolicy.redactControls(extras.getCharSequence(Notification.EXTRA_TITLE))
        val short = NoticePolicy.redactControls(extras.getCharSequence(Notification.EXTRA_TEXT))
        val long = NoticePolicy.redactControls(extras.getCharSequence(Notification.EXTRA_BIG_TEXT))
        val body = short.ifBlank { long }
        if (body.isBlank() || NoticePolicy.hidden(listOf(title, short, long).joinToString(" "))) return null
        val identity = listOf(pkg,title,short,long).joinToString("\u0000")
        val digest = android.util.Base64.encodeToString(MessageDigest.getInstance("SHA-256")
            .digest(identity.toByteArray()), android.util.Base64.NO_WRAP)
        val message = n.category == Notification.CATEGORY_MESSAGE ||
            (n.category == null && pkg in setOf("com.whatsapp","com.google.android.apps.messaging","com.samsung.android.messaging","org.thoughtcrime.securesms","org.telegram.messenger","com.facebook.orca"))
        return Notice(NoticeId(sbn.key,sbn.postTime,digest), app, title.take(80), body.take(260), message,
            message && title.isNotBlank() && DirectReply.action(n,pkg) != null, sbn.isClearable)
    }
}
