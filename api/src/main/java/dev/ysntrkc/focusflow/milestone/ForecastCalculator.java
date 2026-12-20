package dev.ysntrkc.focusflow.milestone;

import java.math.BigInteger;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import dev.ysntrkc.focusflow.task.TaskStatus;

@Component
class ForecastCalculator {
  private static final Set<TaskStatus> OPEN_STATUSES =
      EnumSet.of(TaskStatus.INBOX, TaskStatus.TODO, TaskStatus.DOING, TaskStatus.WAITING);
  private static final BigInteger FIVE = BigInteger.valueOf(5L);
  private static final BigInteger SEVEN = BigInteger.valueOf(7L);

  Map<UUID, MilestoneForecast> calculate(
      LocalDate today,
      List<Instant> weekMidnights,
      int weeklyGoalSeconds,
      List<ProjectPaceInput> projectPace,
      List<MilestoneInput> milestones,
      Map<UUID, Long> milestoneFocusedSeconds,
      List<LinkedTaskInput> linkedTasks) {
    if (milestones.isEmpty()) {
      return Map.of();
    }
    if (weekMidnights.size() != 5) {
      throw new IllegalArgumentException("Expected five Monday midnights");
    }
    Instant currentWeekStart = weekMidnights.getLast();
    long activeProjectsInFourWeeks =
        projectPace.stream().filter(project -> project.fourWeekSeconds() > 0).count();
    long goalPaceSeconds = weeklyGoalSeconds / (activeProjectsInFourWeeks + 1L);
    Map<UUID, ProjectPaceInput> paceByProject =
        projectPace.stream()
            .collect(Collectors.toMap(ProjectPaceInput::projectId, Function.identity()));
    Map<UUID, List<LinkedTaskInput>> tasksByMilestone =
        linkedTasks.stream().collect(Collectors.groupingBy(LinkedTaskInput::milestoneId));

    Map<UUID, MilestoneForecast> result = new LinkedHashMap<>();
    Map<UUID, TreeMap<LocalDate, List<OpenEvaluation>>> openByProject = new HashMap<>();

    for (MilestoneInput milestone : milestones) {
      long focused = milestoneFocusedSeconds.getOrDefault(milestone.id(), 0L);
      TaskStats stats = summarizeTasks(tasksByMilestone.getOrDefault(milestone.id(), List.of()));
      long daysLeft = ChronoUnit.DAYS.between(today, milestone.dueOn());
      Pace pace =
          paceFor(
              milestone.projectId(),
              paceByProject,
              weekMidnights,
              currentWeekStart,
              goalPaceSeconds);

      if (milestone.doneAt() != null) {
        result.put(
            milestone.id(),
            new MilestoneForecast(
                ForecastStatus.DONE,
                null,
                false,
                focused,
                null,
                null,
                null,
                null,
                pace.seconds(),
                pace.source(),
                daysLeft,
                stats.linkedTasks(),
                stats.openTasks(),
                stats.unestimatedOpenTasks(),
                stats.overEstimateOpenTasks()));
        continue;
      }

      ForecastBasis basis;
      Long remaining;
      if (milestone.estimateHours() != null) {
        basis = ForecastBasis.MILESTONE;
        remaining = Math.max(0L, milestone.estimateHours() * 3600L - focused);
      } else if (stats.estimatedOpenTasks() > 0) {
        basis = ForecastBasis.TASKS;
        remaining = stats.tasksRemainingSeconds();
      } else {
        basis = null;
        remaining = null;
      }

      boolean ownPartial =
          basis == ForecastBasis.TASKS
              && (stats.unestimatedOpenTasks() > 0 || stats.overEstimateOpenTasks() > 0);
      boolean complete =
          stats.openTasks() == 0
              && ((milestone.estimateHours() != null && remaining == 0L)
                  || (milestone.estimateHours() == null && stats.doneTasks() > 0));

      openByProject
          .computeIfAbsent(milestone.projectId(), ignored -> new TreeMap<>())
          .computeIfAbsent(milestone.dueOn(), ignored -> new ArrayList<>())
          .add(
              new OpenEvaluation(
                  milestone,
                  focused,
                  stats,
                  daysLeft,
                  pace,
                  basis,
                  remaining,
                  ownPartial,
                  complete));
    }

    for (TreeMap<LocalDate, List<OpenEvaluation>> byDate : openByProject.values()) {
      long cumulativeDemand = 0L;
      boolean earlierMissingOrPartial = false;
      for (List<OpenEvaluation> bucket : byDate.values()) {
        int bucketMissingOrPartial = 0;
        for (OpenEvaluation item : bucket) {
          if (item.remaining() != null) {
            cumulativeDemand += item.remaining();
          }
          if ((!item.complete() && item.basis() == null) || item.ownPartial()) {
            bucketMissingOrPartial++;
          }
        }
        for (OpenEvaluation item : bucket) {
          boolean selfMissingOrPartial =
              (!item.complete() && item.basis() == null) || item.ownPartial();
          boolean otherOnOrBeforeMissingOrPartial =
              earlierMissingOrPartial
                  || (bucketMissingOrPartial - (selfMissingOrPartial ? 1 : 0)) > 0;
          boolean partial =
              item.basis() != null && (item.ownPartial() || otherOnOrBeforeMissingOrPartial);

          if (item.basis() == null) {
            ForecastStatus status =
                item.complete() ? ForecastStatus.COMPLETE : ForecastStatus.NO_ESTIMATE;
            result.put(
                item.milestone().id(),
                new MilestoneForecast(
                    status,
                    null,
                    false,
                    item.focused(),
                    null,
                    null,
                    null,
                    null,
                    item.pace().seconds(),
                    item.pace().source(),
                    item.daysLeft(),
                    item.stats().linkedTasks(),
                    item.stats().openTasks(),
                    item.stats().unestimatedOpenTasks(),
                    item.stats().overEstimateOpenTasks()));
          } else {
            long capacity = capacitySeconds(item.pace().seconds(), item.daysLeft());
            long gap = capacity - cumulativeDemand;
            ForecastStatus status =
                classifyOpen(
                    item.complete(),
                    item.daysLeft(),
                    item.remaining(),
                    item.stats().openTasks(),
                    cumulativeDemand,
                    gap,
                    partial);
            result.put(
                item.milestone().id(),
                new MilestoneForecast(
                    status,
                    item.basis(),
                    partial,
                    item.focused(),
                    item.remaining(),
                    cumulativeDemand,
                    capacity,
                    gap,
                    item.pace().seconds(),
                    item.pace().source(),
                    item.daysLeft(),
                    item.stats().linkedTasks(),
                    item.stats().openTasks(),
                    item.stats().unestimatedOpenTasks(),
                    item.stats().overEstimateOpenTasks()));
          }
        }
        if (bucketMissingOrPartial > 0) {
          earlierMissingOrPartial = true;
        }
      }
    }

    return result;
  }

  private static Pace paceFor(
      UUID projectId,
      Map<UUID, ProjectPaceInput> paceByProject,
      List<Instant> weekMidnights,
      Instant currentWeekStart,
      long goalPaceSeconds) {
    ProjectPaceInput input = paceByProject.get(projectId);
    if (input != null
        && input.firstFocusedAt() != null
        && input.firstFocusedAt().isBefore(currentWeekStart)) {
      int activeWeeks = 0;
      for (int i = 1; i < weekMidnights.size(); i++) {
        if (weekMidnights.get(i).isAfter(input.firstFocusedAt())) {
          activeWeeks++;
        }
      }
      return new Pace(input.fourWeekSeconds() / activeWeeks, PaceSource.HISTORY);
    }
    return new Pace(goalPaceSeconds, PaceSource.GOAL);
  }

  private static long capacitySeconds(long paceSeconds, long daysLeft) {
    long remainingDays = Math.max(0L, daysLeft + 1L);
    return BigInteger.valueOf(paceSeconds)
        .multiply(BigInteger.valueOf(remainingDays))
        .divide(SEVEN)
        .longValue();
  }

  private static ForecastStatus classifyOpen(
      boolean complete,
      long daysLeft,
      long remainingSeconds,
      int openTasks,
      long demandSeconds,
      long gapSeconds,
      boolean partial) {
    if (complete) {
      return ForecastStatus.COMPLETE;
    }
    if (daysLeft < 0 && remainingSeconds > 0) {
      return ForecastStatus.OVERDUE;
    }
    if (remainingSeconds == 0 && openTasks > 0) {
      return ForecastStatus.OVER_ESTIMATE;
    }
    if (gapSeconds < 0) {
      return ForecastStatus.BEHIND;
    }
    if (!partial
        && gapSeconds > 0
        && BigInteger.valueOf(gapSeconds)
                .multiply(FIVE)
                .compareTo(BigInteger.valueOf(demandSeconds))
            > 0) {
      return ForecastStatus.AHEAD;
    }
    return ForecastStatus.ON_TRACK;
  }

  private static TaskStats summarizeTasks(List<LinkedTaskInput> tasks) {
    int linked = tasks.size();
    int open = 0;
    int done = 0;
    int estimatedOpen = 0;
    int unestimatedOpen = 0;
    int overEstimateOpen = 0;
    long tasksRemaining = 0L;
    for (LinkedTaskInput task : tasks) {
      if (task.status() == TaskStatus.DONE) {
        done++;
      } else if (OPEN_STATUSES.contains(task.status())) {
        open++;
        if (task.estimateMinutes() == null) {
          unestimatedOpen++;
        } else {
          estimatedOpen++;
          long estimateSeconds = task.estimateMinutes() * 60L;
          if (task.focusedSeconds() >= estimateSeconds) {
            overEstimateOpen++;
          } else {
            tasksRemaining += estimateSeconds - task.focusedSeconds();
          }
        }
      }
    }
    return new TaskStats(
        linked, open, done, estimatedOpen, unestimatedOpen, overEstimateOpen, tasksRemaining);
  }

  private record Pace(long seconds, PaceSource source) {}

  private record TaskStats(
      int linkedTasks,
      int openTasks,
      int doneTasks,
      int estimatedOpenTasks,
      int unestimatedOpenTasks,
      int overEstimateOpenTasks,
      long tasksRemainingSeconds) {}

  private record OpenEvaluation(
      MilestoneInput milestone,
      long focused,
      TaskStats stats,
      long daysLeft,
      Pace pace,
      ForecastBasis basis,
      Long remaining,
      boolean ownPartial,
      boolean complete) {}

  record ProjectPaceInput(UUID projectId, Instant firstFocusedAt, long fourWeekSeconds) {}

  record MilestoneInput(
      UUID id, UUID projectId, LocalDate dueOn, Integer estimateHours, Instant doneAt) {}

  record LinkedTaskInput(
      UUID milestoneId,
      UUID taskId,
      TaskStatus status,
      Integer estimateMinutes,
      long focusedSeconds) {}
}
