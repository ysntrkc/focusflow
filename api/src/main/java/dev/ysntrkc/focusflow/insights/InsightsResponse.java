package dev.ysntrkc.focusflow.insights;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;

public record InsightsResponse(
    List<HeatmapCell> heatmap,
    List<WeekBucket> weeks,
    List<ProjectSeries> byProject,
    @Schema(implementation = EstimateAccuracy.class, nullable = true)
        EstimateAccuracy estimateAccuracy) {

  public record HeatmapCell(
      int weekday,
      int hour,
      long focusedSeconds,
      @Schema(
              implementation = Double.class,
              types = {"number", "null"})
          Double avgRating) {}

  public record WeekBucket(LocalDate weekStart, long focusedSeconds, int goalSeconds) {}

  public record ProjectSeries(
      @Schema(
              implementation = UUID.class,
              types = {"string", "null"})
          UUID projectId,
      String name,
      List<Long> weeks) {}

  public record EstimateAccuracy(int tasks, double ratio) {}
}
