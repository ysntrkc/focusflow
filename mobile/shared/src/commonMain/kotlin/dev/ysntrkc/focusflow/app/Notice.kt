package dev.ysntrkc.focusflow.app

/** A short message for the user; the ui module turns it into text in the chosen language. */
public sealed interface Notice {
    /** The capture is stored on the phone and goes out when the network returns. */
    public data object CaptureQueued : Notice

    public data object CaptureAdded : Notice

    /** The phone's offline session overlapped another one and waits in History (§3.3 rule 9). */
    public data object OfflineStoredSeparately : Notice

    /** The timer changed on another device; the screen shows its current state. */
    public data object TimerConflict : Notice

    /** A session holds at most 100 segments. */
    public data object SegmentLimit : Notice

    /** Flow has lasted [minutes]; a break is offered, nothing stops. */
    public data class FlowNudge(val minutes: Int) : Notice

    /** This edit needs the network. */
    public data object NeedsNetwork : Notice

    /** The record changed on another device; the latest version was loaded. */
    public data object Conflict : Notice

    /** The server refused; [detail] is its own message, when it sent one. */
    public data class Failed(val detail: String?) : Notice
}
