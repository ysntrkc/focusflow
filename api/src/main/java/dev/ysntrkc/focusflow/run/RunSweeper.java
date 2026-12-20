package dev.ysntrkc.focusflow.run;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
class RunSweeper {
  private static final Logger LOG = LoggerFactory.getLogger(RunSweeper.class);
  private final RunService runs;

  @Scheduled(fixedDelayString = "5m")
  public void sweep() {
    try {
      runs.sweepLostRuns();
    } catch (RuntimeException e) {
      LOG.error("Could not sweep stale experiment runs", e);
    }
  }
}
