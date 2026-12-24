package dev.ysntrkc.focusflow.ui.i18n

import androidx.compose.runtime.staticCompositionLocalOf

enum class AppLocale { TR, EN }

/**
 * The interface text (design §6.7): Turkish is the source and the default, and a string missing in
 * one language does not compile. Plain Kotlin rather than Android resources, so the language can
 * change inside the app and the notification and widget code can use the same table. Wording
 * follows `web/src/i18n/areas`.
 */
interface Strings {
    val appName: String get() = "FocusFlow"

    // Common
    val close: String
    val cancel: String
    val save: String
    val retry: String
    val loading: String
    val back: String

    // Navigation
    val navToday: String
    val navFocus: String
    val navHistory: String
    val navSettings: String

    // Sign-in
    val signIn: String
    val signingIn: String
    val email: String
    val password: String
    val showPassword: String
    val hidePassword: String
    val signInFailed: String
    val signInOffline: String
    val inviteHint: String
    fun retryAfterSeconds(seconds: Int): String
    val retryLater: String
    val waitingForNetwork: String
    val waitingForNetworkHint: String

    // Quick capture
    val captureTitle: String
    val capturePlaceholder: String
    val captureAdd: String
    val captureAdded: String
    val captureQueued: String
    fun capturesWaiting(count: Int): String

    // Notices
    val offline: String
    val needsNetwork: String
    val conflict: String
    val requestFailed: String
    val syncFailed: String
    val offlineSeparate: String
    val offlineFailed: String

    // Timer
    val phaseFocus: String
    val phaseFlow: String
    val shortBreak: String
    val longBreak: String
    fun paused(phase: String): String
    val startFocus: String
    val pause: String
    val resume: String
    val plusFive: String
    fun distracted(count: Int): String
    val finish: String
    val skipBreak: String
    val startShortBreak: String
    val startLongBreak: String
    val breakOffer: String
    val task: String
    val freeFocus: String
    val noTask: String
    val pickTask: String
    val searchTasks: String
    val noTasksFound: String
    val focusLength: String
    val intent: String
    val intentPlaceholder: String
    val resumeNote: String
    val openLink: String
    val openTimer: String
    val discardTitle: String
    val discardBody: String
    val discardConfirm: String
    fun flowNudge(minutes: Int): String
    val timerConflict: String
    val segmentLimit: String

    // Today
    fun taskCount(count: Int): String
    val now: String
    fun checklist(done: Int, total: Int): String
    val startFiveMinutes: String
    val focusPage: String
    val removeFromToday: String
    val moveUp: String
    val moveDown: String
    fun taskOptions(title: String): String
    fun markDone(title: String): String
    val restOfToday: String
    val allDone: String
    val pickTasksTitle: String
    val pickTasksHint: String
    val pickTasks: String
    val addToToday: String
    val nothingToPick: String
    val inbox: String
    val followUpTime: String
    fun followUpDate(date: String): String
    val followedUp: String
    val moveToTodo: String
    val askTomorrow: String
    val askInThreeDays: String
    val askInAWeek: String
    val thisWeek: String

    // End of a session and History
    val finishedTitle: String
    val editSessionTitle: String
    val skip: String
    val saving: String
    val howWasFocus: String
    val distractionsLabel: String
    val fewerDistractions: String
    val moreDistractions: String
    val resumePlaceholder: String
    val returnLink: String
    fun flowCutoff(time: String): String
    fun deviceQuiet(time: String): String
    val trim: String
    fun starterDone(minutes: Int): String
    val sessionConflict: String
    fun currentNote(note: String): String
    val emptyNote: String
    val loadCurrent: String
    val keepDraft: String
    fun historyEmpty(days: Long): String
    val historyEmptyHint: String
    fun total(duration: String): String
    val endedEarly: String
    fun rating(value: Int): String
    fun distractionCount(count: Int): String
    val overlapping: String
    val keepSession: String
    val delete: String
    val deletedTask: String
    val deleteSessionTitle: String
    val deleteSessionBody: String

    // Dates and durations
    fun minutesShort(minutes: Long): String
    fun hoursShort(hours: String): String
    val decimalSeparator: Char
    val months: List<String>
    val weekdays: List<String>
    fun dateWithWeekday(date: String, weekday: String): String

    // Notifications
    val timerChannel: String
    val endChannel: String
    val syncing: String
    val focusDone: String
    fun focusDoneBody(task: String?): String
    val flowCapped: String
    val breakDone: String
    val breakDoneBody: String
    val startBreak: String
    val nudgeTitle: String
    val notificationsOff: String
    val openNotificationSettings: String
    val otherDevicesTitle: String
    val otherDevicesHint: String
    val on: String
    val off: String

    // Widget, tile and shortcuts
    val quickAdd: String
    fun until(time: String): String

    // Background guide
    val backgroundTitle: String
    val backgroundBody: String
    val batteryStep: String
    val batteryStepDone: String
    val batteryHint: String
    val autostartStep: String
    val autostartHint: String
    val understood: String

    // Update
    fun updateReady(version: String): String
    val download: String
    val updateHint: String

    // Settings
    val account: String
    val signOut: String
    val signingOut: String
    val signOutTitle: String
    val signOutBody: String
    val signOutUnsentBody: String
    val appearance: String
    val themeSystem: String
    val themeLight: String
    val themeDark: String
    val language: String
    val moreOnWeb: String
    fun version(name: String): String
}

fun stringsFor(locale: AppLocale): Strings = when (locale) {
    AppLocale.TR -> TurkishStrings
    AppLocale.EN -> EnglishStrings
}

val LocalStrings = staticCompositionLocalOf<Strings> { TurkishStrings }
