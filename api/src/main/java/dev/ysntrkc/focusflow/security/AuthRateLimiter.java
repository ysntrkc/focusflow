package dev.ysntrkc.focusflow.security;

import java.time.Clock;
import java.time.Duration;
import java.util.Locale;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import dev.ysntrkc.focusflow.common.HexDigest;
import dev.ysntrkc.focusflow.exception.RateLimitedException;

@Component
public class AuthRateLimiter {
  private static final int MAX_TRACKED_KEYS = 10_000;
  private static final Duration WINDOW = Duration.ofMinutes(15);
  private final FixedWindowCounter clients;
  private final FixedWindowCounter accounts;
  private final FixedWindowCounter refreshes;

  AuthRateLimiter(
      Clock clock,
      @Value("${app.auth.client-attempts}") int clientAttempts,
      @Value("${app.auth.account-attempts}") int accountAttempts,
      @Value("${app.auth.refresh-attempts}") int refreshAttempts) {
    clients = new FixedWindowCounter(clientAttempts, WINDOW, MAX_TRACKED_KEYS, clock);
    accounts = new FixedWindowCounter(accountAttempts, WINDOW, MAX_TRACKED_KEYS, clock);
    refreshes = new FixedWindowCounter(refreshAttempts, WINDOW, MAX_TRACKED_KEYS, clock);
  }

  public void checkClient(String address) {
    check(clients.count(address));
  }

  // Every page load refreshes, so refreshes get their own, larger budget and never spend the
  // sign-in budget of the same address or account.
  public void checkRefresh(String address) {
    check(refreshes.count(address));
  }

  public void checkAccount(String email) {
    check(accounts.count(HexDigest.sha256Hex(email.toLowerCase(Locale.ROOT))));
  }

  private static void check(long waitSeconds) {
    if (waitSeconds > 0) {
      throw new RateLimitedException(waitSeconds);
    }
  }
}
