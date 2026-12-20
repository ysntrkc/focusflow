package dev.ysntrkc.focusflow.settings;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.then;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import dev.ysntrkc.focusflow.common.UuidV7;
import dev.ysntrkc.focusflow.exception.FieldViolationException;

@ExtendWith(MockitoExtension.class)
class SettingsServiceTest {
  @Mock private SettingsRepository settings;

  @Test
  void should_refuseAnUnknownTimeZone_when_replacingSettings() {
    // Given
    var replacement = new UpdateSettingsRequest(25, 5, 15, 4, 10, "Europe/Unknown");
    var service = new SettingsService(settings, Clock.fixed(Instant.EPOCH, ZoneOffset.UTC));

    // When / Then
    assertThatThrownBy(() -> service.replace(UuidV7.generate(), replacement))
        .isInstanceOf(FieldViolationException.class);
    then(settings).shouldHaveNoInteractions();
  }
}
