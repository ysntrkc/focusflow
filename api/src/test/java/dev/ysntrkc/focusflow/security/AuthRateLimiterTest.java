package dev.ysntrkc.focusflow.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;

import java.time.Clock;
import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import dev.ysntrkc.focusflow.exception.RateLimitedException;

@ExtendWith(MockitoExtension.class)
class AuthRateLimiterTest {
  private static final Instant START = Instant.parse("2026-12-01T12:00:00Z");
  @Mock private Clock clock;

  @Test
  void should_refuseOnlyThatClientUntilTheWindowEnds_when_theIpBudgetIsSpent() {
    // Given
    given(clock.instant())
        .willReturn(
            START, START, START.plusMillis(500), START.plusSeconds(1), START.plusSeconds(900));
    var limiter = new AuthRateLimiter(clock, 2, 4, 3);
    limiter.checkClient("192.0.2.1");
    limiter.checkClient("192.0.2.1");

    // When / Then
    assertThatExceptionOfType(RateLimitedException.class)
        .isThrownBy(() -> limiter.checkClient("192.0.2.1"))
        .satisfies(error -> assertThat(error.retryAfterSeconds()).isEqualTo(900));
    assertThatCode(() -> limiter.checkClient("192.0.2.2")).doesNotThrowAnyException();
    assertThatCode(() -> limiter.checkClient("192.0.2.1")).doesNotThrowAnyException();
  }

  @Test
  void should_keepRefreshingAndSigningIn_when_theOtherBudgetIsSpent() {
    // Given
    given(clock.instant()).willReturn(START);
    var limiter = new AuthRateLimiter(clock, 1, 4, 3);
    limiter.checkClient("192.0.2.1");
    assertThatThrownBy(() -> limiter.checkClient("192.0.2.1"))
        .isInstanceOf(RateLimitedException.class);

    // When / Then
    for (int i = 0; i < 3; i++) {
      assertThatCode(() -> limiter.checkRefresh("192.0.2.1")).doesNotThrowAnyException();
    }
    assertThatThrownBy(() -> limiter.checkRefresh("192.0.2.1"))
        .isInstanceOf(RateLimitedException.class);
  }

  @Test
  void should_shareTheAccountBudget_when_emailCaseDiffers() {
    // Given
    given(clock.instant()).willReturn(START);
    var limiter = new AuthRateLimiter(clock, 2, 1, 3);
    limiter.checkAccount("Ada@Example.com");

    // When / Then
    assertThatThrownBy(() -> limiter.checkAccount("ada@example.com"))
        .isInstanceOf(RateLimitedException.class);
    assertThatCode(() -> limiter.checkAccount("other@example.com")).doesNotThrowAnyException();
  }
}
