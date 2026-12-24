package dev.ysntrkc.focusflow.insights;

import static java.util.concurrent.TimeUnit.MILLISECONDS;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import dev.ysntrkc.focusflow.common.Language;
import dev.ysntrkc.focusflow.exception.FieldViolationException;
import dev.ysntrkc.focusflow.insights.InsightsResponse.EstimateAccuracy;
import dev.ysntrkc.focusflow.insights.InsightsResponse.HeatmapCell;
import dev.ysntrkc.focusflow.insights.InsightsResponse.ProjectSeries;
import dev.ysntrkc.focusflow.insights.InsightsResponse.WeekBucket;
import dev.ysntrkc.focusflow.settings.WeekSettingsReader;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class InsightsService {
  static final int MIN_WEEKS = 4;
  static final int MAX_WEEKS = 52;
  private static final Duration HEATMAP_SCAN_BUFFER = Duration.ofDays(7);

  private final WeekSettingsReader settings;
  private final InsightsRepository repository;
  private final Clock clock;

  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
  public InsightsResponse get(UUID userId, int weeks, Language language) {
    if (weeks < MIN_WEEKS || weeks > MAX_WEEKS) {
      throw new FieldViolationException("weeks", "must be between 4 and 52");
    }
    var preferences = settings.get(userId);
    var zone = preferences.zone();
    LocalDate today = LocalDate.now(clock.withZone(zone));
    LocalDate currentWeekStart = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
    LocalDate firstWeekStart = currentWeekStart.minusWeeks(weeks - 1L);

    var weekDates = new ArrayList<LocalDate>(weeks);
    var weekStarts = new ArrayList<Instant>(weeks + 1);
    for (int i = 0; i <= weeks; i++) {
      LocalDate monday = firstWeekStart.plusWeeks(i);
      if (i < weeks) {
        weekDates.add(monday);
      }
      weekStarts.add(monday.atStartOfDay(zone).toInstant());
    }
    Instant from = weekStarts.getFirst();
    Instant to = weekStarts.getLast();

    List<HeatmapCell> heatmap =
        repository.heatmap(userId, from.minus(HEATMAP_SCAN_BUFFER), from, to, zone.getId()).stream()
            .map(
                row ->
                    new HeatmapCell(
                        row.weekday(), row.hour(), row.focusedSeconds(), row.avgRating()))
            .toList();

    long[] weekMillis = new long[weeks];
    for (var row : repository.weeks(userId, weekStarts, from, to)) {
      if (row.weekIdx() >= 1 && row.weekIdx() <= weeks) {
        weekMillis[row.weekIdx() - 1] += row.milliseconds();
      }
    }
    var weekBuckets = new ArrayList<WeekBucket>(weeks);
    for (int i = 0; i < weeks; i++) {
      weekBuckets.add(
          new WeekBucket(
              weekDates.get(i), MILLISECONDS.toSeconds(weekMillis[i]), preferences.goalSeconds()));
    }

    List<ProjectSeries> byProject = buildProjects(userId, weekStarts, from, to, weeks, language);

    var accuracyRow = repository.estimateAccuracy(userId, from, to);
    EstimateAccuracy estimateAccuracy =
        accuracyRow.tasks() > 0 && accuracyRow.estimateSeconds() > 0
            ? new EstimateAccuracy(
                accuracyRow.tasks(),
                (double) accuracyRow.focusedSeconds() / accuracyRow.estimateSeconds())
            : null;

    return new InsightsResponse(heatmap, weekBuckets, byProject, estimateAccuracy);
  }

  private List<ProjectSeries> buildProjects(
      UUID userId,
      List<Instant> weekStarts,
      Instant from,
      Instant to,
      int weeks,
      Language language) {
    Map<UUID, ProjectAccumulator> accumulators = new HashMap<>();
    for (var row : repository.byProject(userId, weekStarts, from, to)) {
      if (row.weekIdx() < 1 || row.weekIdx() > weeks) {
        continue;
      }
      ProjectAccumulator acc =
          accumulators.computeIfAbsent(
              row.projectId(),
              id ->
                  new ProjectAccumulator(
                      id,
                      row.projectName() == null ? language.noProject() : row.projectName(),
                      weeks));
      acc.millis[row.weekIdx() - 1] += row.milliseconds();
    }
    return accumulators.values().stream()
        .map(ProjectAccumulator::toSeries)
        .filter(series -> series.totalSeconds() > 0)
        .sorted(
            Comparator.comparingLong(ProjectSeriesWithTotal::totalSeconds)
                .reversed()
                .thenComparing(item -> item.series().name())
                .thenComparing(
                    item -> item.series().projectId(),
                    Comparator.nullsLast(Comparator.naturalOrder())))
        .map(ProjectSeriesWithTotal::series)
        .toList();
  }

  private record ProjectSeriesWithTotal(ProjectSeries series, long totalSeconds) {}

  private static final class ProjectAccumulator {
    private final UUID projectId;
    private final String name;
    private final long[] millis;

    private ProjectAccumulator(UUID projectId, String name, int weeks) {
      this.projectId = projectId;
      this.name = name;
      this.millis = new long[weeks];
    }

    private ProjectSeriesWithTotal toSeries() {
      List<Long> seconds = Arrays.stream(millis).map(MILLISECONDS::toSeconds).boxed().toList();
      long total = seconds.stream().mapToLong(Long::longValue).sum();
      return new ProjectSeriesWithTotal(new ProjectSeries(projectId, name, seconds), total);
    }
  }
}
