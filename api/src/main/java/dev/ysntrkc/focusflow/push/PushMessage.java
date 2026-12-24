package dev.ysntrkc.focusflow.push;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

import dev.ysntrkc.focusflow.timer.TimerChanged;
import dev.ysntrkc.focusflow.timer.TimerStatus;

/**
 * One wake-up call to a phone. It names no task and no text: the phone reads those from this
 * server, so nothing the user wrote passes through Google.
 */
record PushMessage(Map<String, String> data, String collapseKey, Duration ttl) {
  private static final Duration END_TTL = Duration.ofMinutes(10);
  private static final Duration CHANGE_TTL = Duration.ofHours(1);

  static PushMessage of(TimerChanged change, Instant now) {
    var snapshot = change.snapshot();
    var data = new LinkedHashMap<String, String>();
    data.put("userId", change.userId().toString());
    data.put("version", Long.toString(snapshot.version()));
    data.put("active", Boolean.toString(snapshot.status() != TimerStatus.IDLE));
    var ended = change.ended();
    if (ended != null) {
      data.put("endedSessionId", ended.sessionId().toString());
      data.put("endedPhase", ended.phase().name());
      data.put("endedMode", ended.mode().name());
      if (ended.taskId() != null) {
        data.put("endedTaskId", ended.taskId().toString());
      }
      // Its own key: a later change must not swallow an end that was not delivered yet.
      return new PushMessage(data, "ended", END_TTL);
    }
    if (snapshot.status() == TimerStatus.RUNNING) {
      var left = Duration.between(now, snapshot.endsAt());
      return new PushMessage(data, "timer", left.toSeconds() < 1 ? Duration.ofSeconds(1) : left);
    }
    return new PushMessage(data, "timer", CHANGE_TTL);
  }
}
