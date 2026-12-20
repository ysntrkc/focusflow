package dev.ysntrkc.focusflow.milestone;

import io.swagger.v3.oas.annotations.media.Schema;

public record MilestoneForecast(
    ForecastStatus status,
    @Schema(
            implementation = ForecastBasis.class,
            types = {"string", "null"})
        ForecastBasis basis,
    boolean partial,
    long focusedSeconds,
    @Schema(
            implementation = Long.class,
            types = {"integer", "null"})
        Long remainingSeconds,
    @Schema(
            implementation = Long.class,
            types = {"integer", "null"})
        Long demandSeconds,
    @Schema(
            implementation = Long.class,
            types = {"integer", "null"})
        Long capacitySeconds,
    @Schema(
            implementation = Long.class,
            types = {"integer", "null"})
        Long gapSeconds,
    long paceSeconds,
    PaceSource paceSource,
    long daysLeft,
    int linkedTasks,
    int openTasks,
    int unestimatedOpenTasks,
    int overEstimateOpenTasks,
    @Schema(implementation = MilestoneWords.class, nullable = true) MilestoneWords words) {

  public MilestoneForecast(
      ForecastStatus status,
      ForecastBasis basis,
      boolean partial,
      long focusedSeconds,
      Long remainingSeconds,
      Long demandSeconds,
      Long capacitySeconds,
      Long gapSeconds,
      long paceSeconds,
      PaceSource paceSource,
      long daysLeft,
      int linkedTasks,
      int openTasks,
      int unestimatedOpenTasks,
      int overEstimateOpenTasks) {
    this(
        status,
        basis,
        partial,
        focusedSeconds,
        remainingSeconds,
        demandSeconds,
        capacitySeconds,
        gapSeconds,
        paceSeconds,
        paceSource,
        daysLeft,
        linkedTasks,
        openTasks,
        unestimatedOpenTasks,
        overEstimateOpenTasks,
        null);
  }

  public MilestoneForecast withWords(MilestoneWords words) {
    return new MilestoneForecast(
        status,
        basis,
        partial,
        focusedSeconds,
        remainingSeconds,
        demandSeconds,
        capacitySeconds,
        gapSeconds,
        paceSeconds,
        paceSource,
        daysLeft,
        linkedTasks,
        openTasks,
        unestimatedOpenTasks,
        overEstimateOpenTasks,
        words);
  }

  public record MilestoneWords(int latest, int target) {}
}
