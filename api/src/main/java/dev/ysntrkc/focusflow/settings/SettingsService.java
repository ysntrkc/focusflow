package dev.ysntrkc.focusflow.settings;

import java.time.Clock;
import java.time.ZoneId;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import dev.ysntrkc.focusflow.exception.FieldViolationException;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
class SettingsService {
  private final SettingsRepository settings;
  private final Clock clock;

  @Transactional
  public SettingsResponse get(UUID userId) {
    return SettingsResponse.from(
        settings
            .findById(userId)
            .orElseGet(
                () -> {
                  settings.initialize(userId, clock.instant());
                  return settings.findById(userId).orElseThrow();
                }));
  }

  @Transactional
  public SettingsResponse replace(UUID userId, UpdateSettingsRequest request) {
    if (!ZoneId.getAvailableZoneIds().contains(request.timeZone())) {
      throw new FieldViolationException("timeZone", "must be an IANA time zone");
    }
    var now = clock.instant();
    settings.initialize(userId, now);
    UserSettings row = settings.lock(userId).orElseThrow();
    row.replace(request, now);
    return SettingsResponse.from(row);
  }
}
