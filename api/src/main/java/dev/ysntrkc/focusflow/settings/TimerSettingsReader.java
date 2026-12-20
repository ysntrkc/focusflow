package dev.ysntrkc.focusflow.settings;

import java.util.UUID;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class TimerSettingsReader {
  private static final int DEFAULT_LONG_BREAK_EVERY = 4;
  private final SettingsRepository settings;

  public int longBreakEvery(UUID userId) {
    return settings.findLongBreakEvery(userId).orElse(DEFAULT_LONG_BREAK_EVERY);
  }
}
