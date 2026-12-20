package dev.ysntrkc.focusflow.timer;

import java.time.Clock;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
class TimerSweeper {
  private static final Logger LOG = LoggerFactory.getLogger(TimerSweeper.class);
  private final TimerRepository timers;
  private final TimerService service;
  private final Clock clock;

  @Scheduled(fixedDelayString = "15s")
  public void sweep() {
    for (var userId : timers.findDue(clock.instant())) {
      try {
        service.sweep(userId);
      } catch (RuntimeException e) {
        LOG.error("Could not sweep an expired timer for {}", userId, e);
      }
    }
  }
}
