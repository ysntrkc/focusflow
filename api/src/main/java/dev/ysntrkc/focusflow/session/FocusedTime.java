package dev.ysntrkc.focusflow.session;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class FocusedTime {
  private final FocusedTimeRepository sessions;

  public Map<UUID, Long> byTask(UUID userId, List<UUID> ids) {
    if (ids.isEmpty()) {
      return Map.of();
    }
    return sessions.byTask(userId, ids.toArray(UUID[]::new)).stream()
        .collect(
            Collectors.toMap(
                FocusedTimeRepository.TaskTime::getTaskId,
                group -> group.getSeconds().longValue()));
  }

  public Map<UUID, TaskStats> statsByTask(UUID userId, List<UUID> ids) {
    if (ids.isEmpty()) {
      return Map.of();
    }
    return sessions.byTask(userId, ids.toArray(UUID[]::new)).stream()
        .collect(
            Collectors.toMap(
                FocusedTimeRepository.TaskTime::getTaskId,
                group -> new TaskStats(group.getSeconds().longValue(), group.getLastFocusedAt())));
  }

  public long assistantTotal(UUID userId, Instant from, Instant to, UUID taskId, UUID projectId) {
    return sessions.assistantTotal(userId, from, to, taskId, projectId).longValue();
  }

  public record TaskStats(long seconds, Instant lastFocusedAt) {}

  public List<DailyTaskTime> byDayAndTask(
      UUID userId, LocalDate weekStart, List<Instant> midnights) {
    return sessions
        .byDayAndTask(
            userId, midnights.toArray(Instant[]::new), midnights.getFirst(), midnights.getLast())
        .stream()
        // PostgreSQL numbers the midnight thresholds from one.
        .map(
            group ->
                new DailyTaskTime(
                    weekStart.plusDays(group.getDay() - 1),
                    group.getTaskId(),
                    group.getMilliseconds()))
        .toList();
  }

  public List<ProjectPaceStats> projectPace(UUID userId, List<Instant> midnights) {
    return sessions.projectPace(userId, midnights.toArray(Instant[]::new)).stream()
        .map(
            row ->
                new ProjectPaceStats(
                    row.getProjectId(),
                    row.getFirstFocusedAt(),
                    java.util.concurrent.TimeUnit.MILLISECONDS.toSeconds(
                        row.getFourWeekMilliseconds())))
        .toList();
  }

  public Map<UUID, Long> byMilestone(UUID userId, List<UUID> milestoneIds) {
    if (milestoneIds.isEmpty()) {
      return Map.of();
    }
    return sessions.byMilestone(userId, milestoneIds.toArray(UUID[]::new)).stream()
        .collect(
            Collectors.toMap(
                FocusedTimeRepository.MilestoneTime::getMilestoneId,
                row ->
                    java.util.concurrent.TimeUnit.MILLISECONDS.toSeconds(row.getMilliseconds())));
  }

  public List<LinkedTaskTime> linkedTasksByMilestone(UUID userId, List<UUID> milestoneIds) {
    if (milestoneIds.isEmpty()) {
      return List.of();
    }
    return sessions.linkedTasksByMilestone(userId, milestoneIds.toArray(UUID[]::new)).stream()
        .map(
            row ->
                new LinkedTaskTime(
                    row.getMilestoneId(),
                    row.getTaskId(),
                    row.getStatus(),
                    row.getEstimateMinutes(),
                    java.util.concurrent.TimeUnit.MILLISECONDS.toSeconds(row.getMilliseconds())))
        .toList();
  }

  public record DailyTaskTime(LocalDate date, UUID taskId, long milliseconds) {}

  public record ProjectPaceStats(UUID projectId, Instant firstFocusedAt, long fourWeekSeconds) {}

  public record LinkedTaskTime(
      UUID milestoneId, UUID taskId, String status, Integer estimateMinutes, long focusedSeconds) {}
}
