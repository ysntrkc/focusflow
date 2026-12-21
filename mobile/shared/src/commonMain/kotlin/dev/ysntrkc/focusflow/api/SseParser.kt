package dev.ysntrkc.focusflow.api

public data class SseEvent(val event: String, val data: String)

/** Server-sent events line parser (WHATWG), as web/src/timer/events.ts; feed it one line at a time. */
public class SseParser(private val onEvent: (SseEvent) -> Unit) {
    private var eventName = ""
    private val dataLines = mutableListOf<String>()

    public fun line(line: String) {
        if (line.isEmpty()) {
            dispatch()
            return
        }
        if (line.startsWith(":")) return
        val colon = line.indexOf(':')
        val field = if (colon == -1) line else line.substring(0, colon)
        var value = if (colon == -1) "" else line.substring(colon + 1)
        if (value.startsWith(" ")) value = value.substring(1)
        when (field) {
            "event" -> eventName = value
            "data" -> dataLines += value
        }
    }

    /** Ends the stream: a trailing event without a blank line is still delivered. */
    public fun finish() {
        dispatch()
    }

    private fun dispatch() {
        if (dataLines.isEmpty()) {
            eventName = ""
            return
        }
        val event = SseEvent(eventName.ifEmpty { "message" }, dataLines.joinToString("\n"))
        eventName = ""
        dataLines.clear()
        onEvent(event)
    }
}
