package dev.ysntrkc.focusflow.settings;

import java.time.ZoneId;
import java.util.UUID;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class WeekSettingsReader {
  // Match the database defaults for users who have yet to save settings.
  private static final WeekSettings DEFAULTS =
      new WeekSettings(ZoneId.of("Europe/Istanbul"), 10 * 3600);
  private final SettingsRepository settings;

  public WeekSettings get(UUID userId) {
    return settings
        .findById(userId)
        .map(row -> new WeekSettings(ZoneId.of(row.getTimeZone()), row.getWeeklyGoalHours() * 3600))
        .orElse(DEFAULTS);
  }

  public record WeekSettings(ZoneId zone, int goalSeconds) {}
}
