package com.atlas.sovereign.core

import java.util.Locale

enum class PhoneTool(val title: String) {
    CAMERA("Camera"), CALCULATOR("Calculator"), CLOCK("Clock"), CALENDAR("Calendar"),
    SETTINGS("Settings"), WIFI("Wi-Fi settings"), MESSAGES("Messages")
}
enum class Playback { PAUSE, RESUME, NEXT, PREVIOUS }
sealed interface Command {
    data class Media(val control: Playback) : Command
    data object Wake : Command
    data object Help : Command
    data object Time : Command
    data object Battery : Command
    data object NextStep : Command
    data object Stop : Command
    data object Cancel : Command
    data object Dismiss : Command
    data class Read(val messagesOnly: Boolean, val position: Int? = null) : Command
    data class Open(val tool: PhoneTool) : Command
    data class Reply(val body: String) : Command
    data class Ask(val question: String) : Command
    data class Contact(val via: Channel, val name: String, val body: String = "") : Command
    data class App(val name: String): Command
    data class Volume(val up: Boolean): Command
    data class Timer(val seconds: Int): Command
    data class Studio(val page: Int): Command
    data class Language(val urdu: Boolean): Command
    data object Greeting: Command
    data object Brief: Command
    data object Unknown : Command
}

/** Only the local microphone and explicit button events enter this parser. */
object VoiceCommands {
    const val WAKE_GRAMMAR = """["hey jarvis","hi travis","hey travis","hey james","hey john","hey service","[unk]"]"""
    private val spaces = Regex("""\s+""")
    private val tools = mapOf(
        "calculator" to PhoneTool.CALCULATOR, "camera" to PhoneTool.CAMERA, "calendar" to PhoneTool.CALENDAR,
        "settings" to PhoneTool.SETTINGS, "clock" to PhoneTool.CLOCK, "messages" to PhoneTool.MESSAGES,
        "wi fi" to PhoneTool.WIFI, "wifi" to PhoneTool.WIFI, "wi fi settings" to PhoneTool.WIFI,
        "wifi settings" to PhoneTool.WIFI
    )
    private val number = mapOf("one" to 1, "two" to 2, "three" to 3, "1" to 1, "2" to 2, "3" to 3)
    private fun normalize(s: String) = s.trim().lowercase(Locale.ROOT).replace(spaces, " ")
    fun isWake(text: String): Boolean = normalize(text) == "hey jarvis"
    fun parse(raw: String): Command {
        val value = normalize(raw)
        if (value.length > 500 || "[unk]" in value) return Command.Unknown
        if (isWake(value)) return Command.Wake
        val text = value.removePrefix("hey jarvis ").removePrefix("jarvis ").removePrefix("please ")
        val ordinal = text.substringAfterLast(" ")
        val index = number[ordinal]
        return when (text) {
            "pause music", "pause media", "pause playback" -> Command.Media(Playback.PAUSE)
            "resume music", "resume media", "resume playback", "play music" -> Command.Media(Playback.RESUME)
            "next track", "skip track", "next song" -> Command.Media(Playback.NEXT)
            "previous track", "previous song" -> Command.Media(Playback.PREVIOUS)
            "time", "what time is it", "what's the time", "what is the time", "tell me the time" -> Command.Time
            "battery", "battery level", "battery status", "check battery", "how much battery is left" -> Command.Battery
            "next step", "my next step", "what is next", "what's next", "read my plan" -> Command.NextStep
            "stop listening", "turn off standby", "stop standby" -> Command.Stop
            "cancel", "never mind" -> Command.Cancel
            "help", "what can you do" -> Command.Help
            "read messages", "read my messages", "any messages", "check messages", "check my messages", "messages" -> Command.Read(true)
            "read notifications", "read my notifications", "notifications", "check notifications", "any notifications" -> Command.Read(false)
            "read latest message", "read my latest message", "read the last message", "read my last message" -> Command.Read(true, 1)
            "read latest notification", "read my latest notification" -> Command.Read(false, 1)
            "dismiss", "dismiss it", "dismiss notification", "dismiss that" -> Command.Dismiss
            else -> when {
                index != null && text.substringBeforeLast(" ") in setOf("read message", "message", "read notification", "notification") ->
                    Command.Read("message" in text, index)
                text.startsWith("reply ") && text.length > 6 -> Command.Reply(text.removePrefix("reply ").take(450))
                text.startsWith("open ") -> tools[text.removePrefix("open ")]?.let { Command.Open(it) } ?: Command.Unknown
                text.startsWith("ask ") -> Command.Ask(text.removePrefix("ask "))
                else -> Command.Unknown
            }
        }
    }
}

object NoticePolicy {
    val apps = linkedMapOf(
        "com.whatsapp" to "WhatsApp", "com.google.android.apps.messaging" to "Google Messages",
        "com.samsung.android.messaging" to "Samsung Messages", "org.thoughtcrime.securesms" to "Signal",
        "org.telegram.messenger" to "Telegram", "com.facebook.orca" to "Messenger",
        "com.instagram.android" to "Instagram", "com.google.android.gm" to "Gmail",
        "com.google.android.calendar" to "Google Calendar", "com.samsung.android.calendar" to "Samsung Calendar"
    )
    private val sensitive = Regex("""(?i)(?:\b(?:otp|pin|passcode|password|verification|verify|authenticator|authentication|2fa|login|security code|sign[ -]?in|reset code|one[ -]?time|bank|transaction|account recovery)\b|(?:\p{Nd}[\s-]?){4,}|کوڈ|پاس ورڈ)""")
    fun hidden(text: String) = sensitive.containsMatchIn(text)
    fun redactControls(input: CharSequence?): String = input?.toString().orEmpty()
        .replace(Regex("""[\p{Cc}\p{Cf}]+"""), " ").trim()
}
