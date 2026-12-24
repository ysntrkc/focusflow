package dev.ysntrkc.focusflow.push;

import java.time.Clock;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import jakarta.annotation.PreDestroy;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

import dev.ysntrkc.focusflow.push.FcmClient.Outcome;
import dev.ysntrkc.focusflow.security.CurrentUser;
import dev.ysntrkc.focusflow.timer.TimerChanged;
import lombok.RequiredArgsConstructor;

/**
 * Tells the user's phones about timer changes made elsewhere. Best effort: a phone also reads the
 * timer whenever it wakes by itself, so a lost message only makes it late.
 */
@Component
@RequiredArgsConstructor
class PushSender {
  private static final Logger LOG = LoggerFactory.getLogger(PushSender.class);
  private final FcmClient fcm;
  private final PushRegistrations registrations;
  private final Clock clock;
  private final ExecutorService workers =
      Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("push-", 0).factory());

  @TransactionalEventListener
  public void afterCommit(TimerChanged event) {
    if (fcm.clientConfig().isEmpty()) {
      return;
    }
    var message = PushMessage.of(event, clock.instant());
    // The device that made the change has it from its response. An end goes to all of them: the
    // request that happened to observe it says nothing about who knows.
    UUID origin = event.ended() == null ? requestingDevice() : null;
    workers.execute(() -> send(event.userId(), origin, message));
  }

  private void send(UUID userId, UUID origin, PushMessage message) {
    try {
      for (var target : registrations.targets(userId)) {
        if (!target.familyId().equals(origin)
            && fcm.send(target.installationId(), message) == Outcome.GONE) {
          registrations.forget(target.installationId());
        }
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    } catch (RuntimeException e) {
      LOG.warn("Could not send the phone messages of {}", userId, e);
    }
  }

  private static UUID requestingDevice() {
    var authentication = SecurityContextHolder.getContext().getAuthentication();
    return authentication != null && authentication.getPrincipal() instanceof CurrentUser user
        ? user.familyId()
        : null;
  }

  @PreDestroy
  void stop() {
    workers.shutdownNow();
  }
}
