package dev.ysntrkc.focusflow.security;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;

public final class FixedWindowCounter {
  private final LinkedHashMap<String, Window> windows = new LinkedHashMap<>();
  private final int maxAttempts;
  private final Duration duration;
  private final int maxKeys;
  private final Clock clock;

  public FixedWindowCounter(int maxAttempts, Duration duration, int maxKeys, Clock clock) {
    this.maxAttempts = maxAttempts;
    this.duration = duration;
    this.maxKeys = maxKeys;
    this.clock = clock;
  }

  /** Returns zero for admission, or the remaining wait in whole seconds, rounded up. */
  public synchronized long count(String key) {
    Instant now = clock.instant();
    while (!windows.isEmpty() && !windows.firstEntry().getValue().endsAt.isAfter(now)) {
      windows.pollFirstEntry();
    }

    Window current = windows.get(key);
    if (current == null) {
      if (windows.size() == maxKeys) {
        return retryAfter(now, windows.firstEntry().getValue().endsAt);
      }
      current = new Window(now.plus(duration));
      windows.put(key, current);
    }

    if (current.count >= maxAttempts) {
      return retryAfter(now, current.endsAt);
    }
    current.count++;
    return 0;
  }

  /** Like {@link #count} for a key that has used its budget, but never counts an attempt. */
  public synchronized long waiting(String key) {
    Instant now = clock.instant();
    Window current = windows.get(key);
    return current != null && current.endsAt.isAfter(now) && current.count >= maxAttempts
        ? retryAfter(now, current.endsAt)
        : 0;
  }

  private static long retryAfter(Instant now, Instant expiry) {
    return Math.max(1, Duration.between(now, expiry).plusNanos(999_999_999).toSeconds());
  }

  private static final class Window {
    private final Instant endsAt;
    private int count;

    private Window(Instant endsAt) {
      this.endsAt = endsAt;
    }
  }
}
