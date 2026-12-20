package dev.ysntrkc.focusflow.milestone;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import dev.ysntrkc.focusflow.common.UuidV7;
import dev.ysntrkc.focusflow.milestone.ForecastCalculator.LinkedTaskInput;
import dev.ysntrkc.focusflow.milestone.ForecastCalculator.MilestoneInput;
import dev.ysntrkc.focusflow.milestone.ForecastCalculator.ProjectPaceInput;
import dev.ysntrkc.focusflow.task.TaskStatus;

class ForecastCalculatorTest {
  private static final ZoneId ISTANBUL = ZoneId.of("Europe/Istanbul");
  private static final LocalDate TODAY = LocalDate.parse("2026-12-16"); // Wednesday
  private static final List<Instant> MIDNIGHTS = weekMidnights(TODAY, ISTANBUL);
  private static final int GOAL_10H = 10 * 3600;
  private static final ForecastCalculator CALCULATOR = new ForecastCalculator();

  @ParameterizedTest(name = "{0}")
  @MethodSource("statusPrecedenceCases")
  void should_classifyStatusInPrecedenceOrder_when_evaluatingForecastRules(
      String name,
      MilestoneInput milestone,
      long milestoneFocusedSeconds,
      List<LinkedTaskInput> linkedTasks,
      List<ProjectPaceInput> paceInputs,
      ForecastStatus expectedStatus,
      ForecastBasis expectedBasis,
      boolean expectedPartial) {
    var results =
        CALCULATOR.calculate(
            TODAY,
            MIDNIGHTS,
            GOAL_10H,
            paceInputs,
            List.of(milestone),
            Map.of(milestone.id(), milestoneFocusedSeconds),
            linkedTasks);

    MilestoneForecast forecast = results.get(milestone.id());
    assertThat(forecast).isNotNull();
    assertThat(forecast.status()).isEqualTo(expectedStatus);
    assertThat(forecast.basis()).isEqualTo(expectedBasis);
    assertThat(forecast.partial()).isEqualTo(expectedPartial);
  }

  static Stream<Arguments> statusPrecedenceCases() {
    UUID project = UuidV7.generate();
    UUID m = UuidV7.generate();
    // Steady pace: 28 h over 4 weeks = 7 h / week = 1 h / day (3600 s/day).
    var steadyPace =
        List.of(new ProjectPaceInput(project, MIDNIGHTS.getFirst().minusSeconds(60), 28L * 3600));

    return Stream.of(
        // 1. DONE wins even if overdue and open tasks remain
        Arguments.of(
            "DONE overrides overdue and open tasks",
            new MilestoneInput(
                m, project, TODAY.minusDays(3), 10, Instant.parse("2026-12-15T10:00:00Z")),
            3600L,
            List.of(new LinkedTaskInput(m, UuidV7.generate(), TaskStatus.TODO, 60, 0)),
            steadyPace,
            ForecastStatus.DONE,
            null,
            false),
        // 2a. COMPLETE when no open task and milestone estimate is used up (even if overdue)
        Arguments.of(
            "COMPLETE when milestone estimate used up and no open tasks",
            new MilestoneInput(m, project, TODAY.minusDays(2), 5, null),
            5L * 3600,
            List.of(new LinkedTaskInput(m, UuidV7.generate(), TaskStatus.DONE, null, 5L * 3600)),
            steadyPace,
            ForecastStatus.COMPLETE,
            ForecastBasis.MILESTONE,
            false),
        // 2b. COMPLETE when no milestone estimate, no open tasks, and at least one DONE task
        Arguments.of(
            "COMPLETE when no milestone estimate and only DONE tasks",
            new MilestoneInput(m, project, TODAY.plusDays(5), null, null),
            3600L,
            List.of(new LinkedTaskInput(m, UuidV7.generate(), TaskStatus.DONE, null, 3600L)),
            steadyPace,
            ForecastStatus.COMPLETE,
            null,
            false),
        // 3. NO_ESTIMATE when no milestone estimate, no open estimated tasks, and no DONE tasks
        Arguments.of(
            "NO_ESTIMATE when unestimated milestone has unestimated open task",
            new MilestoneInput(m, project, TODAY.minusDays(5), null, null),
            1800L,
            List.of(new LinkedTaskInput(m, UuidV7.generate(), TaskStatus.TODO, null, 1800L)),
            steadyPace,
            ForecastStatus.NO_ESTIMATE,
            null,
            false),
        // 4. OVERDUE when daysLeft < 0 and remaining > 0
        Arguments.of(
            "OVERDUE when past due and remaining work above zero",
            new MilestoneInput(m, project, TODAY.minusDays(1), 5, null),
            2L * 3600,
            List.of(new LinkedTaskInput(m, UuidV7.generate(), TaskStatus.DOING, null, 2L * 3600)),
            steadyPace,
            ForecastStatus.OVERDUE,
            ForecastBasis.MILESTONE,
            false),
        // 5. OVER_ESTIMATE when remaining is 0 while open linked tasks remain (even if past due)
        Arguments.of(
            "OVER_ESTIMATE beats OVERDUE when remaining is zero with open task",
            new MilestoneInput(m, project, TODAY.minusDays(1), 2, null),
            3L * 3600,
            List.of(new LinkedTaskInput(m, UuidV7.generate(), TaskStatus.TODO, null, 3L * 3600)),
            steadyPace,
            ForecastStatus.OVER_ESTIMATE,
            ForecastBasis.MILESTONE,
            false),
        // 5b. OVER_ESTIMATE on TASKS basis when open estimated task reached its estimate
        Arguments.of(
            "OVER_ESTIMATE on TASKS basis when open task exhausted estimate",
            new MilestoneInput(m, project, TODAY.plusDays(6), null, null),
            7200L,
            List.of(new LinkedTaskInput(m, UuidV7.generate(), TaskStatus.DOING, 120, 7200L)),
            steadyPace,
            ForecastStatus.OVER_ESTIMATE,
            ForecastBasis.TASKS,
            true),
        // 6. BEHIND when gap < 0 (daysLeft = 6 -> 7 days capacity = 7 h, demand = 8 h -> gap = -1
        // h)
        Arguments.of(
            "BEHIND when capacity is below demand",
            new MilestoneInput(m, project, TODAY.plusDays(6), 10, null),
            2L * 3600,
            List.of(new LinkedTaskInput(m, UuidV7.generate(), TaskStatus.TODO, null, 2L * 3600)),
            steadyPace,
            ForecastStatus.BEHIND,
            ForecastBasis.MILESTONE,
            false),
        // 7. AHEAD when gap > 20% of demand and not partial (capacity 7 h, demand 5 h -> gap 2 h >
        // 1 h)
        Arguments.of(
            "AHEAD when gap exceeds 20 percent of demand and not partial",
            new MilestoneInput(m, project, TODAY.plusDays(6), 5, null),
            0L,
            List.of(new LinkedTaskInput(m, UuidV7.generate(), TaskStatus.TODO, null, 0L)),
            steadyPace,
            ForecastStatus.AHEAD,
            ForecastBasis.MILESTONE,
            false),
        // 7b. partial caps AHEAD to ON_TRACK
        Arguments.of(
            "ON_TRACK when gap exceeds 20 percent but TASKS basis is partial",
            new MilestoneInput(m, project, TODAY.plusDays(6), null, null),
            0L,
            List.of(
                new LinkedTaskInput(m, UuidV7.generate(), TaskStatus.TODO, 120, 0L),
                new LinkedTaskInput(m, UuidV7.generate(), TaskStatus.TODO, null, 0L)),
            steadyPace,
            ForecastStatus.ON_TRACK,
            ForecastBasis.TASKS,
            true),
        // 8. ON_TRACK when gap is exactly 20% of demand (capacity 6 h, demand 5 h -> gap 1 h ==
        // 20%)
        Arguments.of(
            "ON_TRACK when gap is exactly 20 percent of demand",
            new MilestoneInput(m, project, TODAY.plusDays(5), 5, null),
            0L,
            List.of(new LinkedTaskInput(m, UuidV7.generate(), TaskStatus.TODO, null, 0L)),
            steadyPace,
            ForecastStatus.ON_TRACK,
            ForecastBasis.MILESTONE,
            false));
  }

  @Test
  void should_computeHistoryAndGoalPace_when_projectsHaveDifferentAgesAndActivity() {
    UUID steady = UuidV7.generate();
    UUID young = UuidV7.generate();
    UUID idle = UuidV7.generate();
    UUID brandNew = UuidV7.generate();
    UUID startedThisWeek = UuidV7.generate();

    UUID mSteady = UuidV7.generate();
    UUID mYoung = UuidV7.generate();
    UUID mIdle = UuidV7.generate();
    UUID mNew = UuidV7.generate();
    UUID mThisWeek = UuidV7.generate();

    // Nine weeks ago -> 4 active complete weeks; 2 weeks ago -> 2 active complete weeks;
    // idle started 9 weeks ago with 0 in last 4 weeks; startedThisWeek started after currentMonday.
    var paceInputs =
        List.of(
            new ProjectPaceInput(
                steady, MIDNIGHTS.getFirst().minusSeconds(5 * 7 * 86400L), 20L * 3600),
            new ProjectPaceInput(young, MIDNIGHTS.get(2).plusSeconds(3600), 6L * 3600),
            new ProjectPaceInput(idle, MIDNIGHTS.getFirst().minusSeconds(5 * 7 * 86400L), 0L),
            new ProjectPaceInput(startedThisWeek, MIDNIGHTS.getLast().plusSeconds(3600), 0L));
    // Two projects (steady, young) have focus > 0 in the last 4 weeks -> GOAL = 12h / (2 + 1) = 4h.
    var milestones =
        List.of(
            new MilestoneInput(mSteady, steady, TODAY.plusDays(6), 10, null),
            new MilestoneInput(mYoung, young, TODAY.plusDays(6), 10, null),
            new MilestoneInput(mIdle, idle, TODAY.plusDays(6), 10, null),
            new MilestoneInput(mNew, brandNew, TODAY.plusDays(6), 10, null),
            new MilestoneInput(mThisWeek, startedThisWeek, TODAY.plusDays(6), 10, null));

    var results =
        CALCULATOR.calculate(
            TODAY, MIDNIGHTS, 12 * 3600, paceInputs, milestones, Map.of(), List.of());

    assertThat(results.get(mSteady).paceSource()).isEqualTo(PaceSource.HISTORY);
    assertThat(results.get(mSteady).paceSeconds()).isEqualTo(5L * 3600);

    assertThat(results.get(mYoung).paceSource()).isEqualTo(PaceSource.HISTORY);
    assertThat(results.get(mYoung).paceSeconds()).isEqualTo(3L * 3600);

    assertThat(results.get(mIdle).paceSource()).isEqualTo(PaceSource.HISTORY);
    assertThat(results.get(mIdle).paceSeconds()).isZero();
    assertThat(results.get(mIdle).status()).isEqualTo(ForecastStatus.BEHIND);

    assertThat(results.get(mNew).paceSource()).isEqualTo(PaceSource.GOAL);
    assertThat(results.get(mNew).paceSeconds()).isEqualTo(4L * 3600);

    assertThat(results.get(mThisWeek).paceSource()).isEqualTo(PaceSource.GOAL);
    assertThat(results.get(mThisWeek).paceSeconds()).isEqualTo(4L * 3600);
  }

  @Test
  void
      should_accumulateDemandAcrossSameDateAndLaterDatesAndCarryPartial_when_projectHasMultipleMilestones() {
    UUID project = UuidV7.generate();
    UUID otherProject = UuidV7.generate();
    UUID firstA = UuidV7.generate();
    UUID firstB = UuidV7.generate();
    UUID second = UuidV7.generate();
    UUID unestimated = UuidV7.generate();
    UUID afterUnestimated = UuidV7.generate();
    UUID done = UuidV7.generate();
    UUID other = UuidV7.generate();

    // Pace = 14h/week = 2h/day
    var pace =
        List.of(
            new ProjectPaceInput(project, MIDNIGHTS.getFirst().minusSeconds(60), 56L * 3600),
            new ProjectPaceInput(otherProject, MIDNIGHTS.getFirst().minusSeconds(60), 56L * 3600));
    var milestones =
        List.of(
            // Done milestone must not add to demand
            new MilestoneInput(
                done, project, TODAY.plusDays(1), 50, Instant.parse("2026-12-15T10:00:00Z")),
            // Two milestones on the same date (daysLeft=6 -> capacity 14h): 4h + 6h = 10h demand
            // for BOTH
            new MilestoneInput(firstA, project, TODAY.plusDays(6), 4, null),
            new MilestoneInput(firstB, project, TODAY.plusDays(6), 6, null),
            // Later date (daysLeft=9 -> capacity 20h): demand = 4h + 6h + 8h = 18h (gap = 2h, 11%
            // -> ON_TRACK)
            new MilestoneInput(second, project, TODAY.plusDays(9), 8, null),
            // Unestimated milestone on day 10 -> adds 0, makes later milestones partial
            new MilestoneInput(unestimated, project, TODAY.plusDays(10), null, null),
            // Day 20 (daysLeft=20 -> capacity 42h, demand 18h + 2h = 20h -> gap 22h > 20%, but
            // partial -> ON_TRACK!)
            new MilestoneInput(afterUnestimated, project, TODAY.plusDays(20), 2, null),
            // Separate project must not share demand
            new MilestoneInput(other, otherProject, TODAY.plusDays(6), 4, null));

    var results =
        CALCULATOR.calculate(TODAY, MIDNIGHTS, GOAL_10H, pace, milestones, Map.of(), List.of());

    assertThat(results.get(done).demandSeconds()).isNull();
    assertThat(results.get(done).remainingSeconds()).isNull();
    assertThat(results.get(done).capacitySeconds()).isNull();
    assertThat(results.get(done).gapSeconds()).isNull();
    assertThat(results.get(done).daysLeft()).isEqualTo(1L);

    // Same date: both see combined 10h demand, capacity 14h, gap 4h > 20% of 10h -> AHEAD
    assertThat(results.get(firstA).demandSeconds()).isEqualTo(10L * 3600);
    assertThat(results.get(firstB).demandSeconds()).isEqualTo(10L * 3600);
    assertThat(results.get(firstA).status()).isEqualTo(ForecastStatus.AHEAD);
    assertThat(results.get(firstB).status()).isEqualTo(ForecastStatus.AHEAD);

    // Later date: cumulative 18h demand, 20h capacity, gap 2h -> ON_TRACK
    assertThat(results.get(second).demandSeconds()).isEqualTo(18L * 3600);
    assertThat(results.get(second).capacitySeconds()).isEqualTo(20L * 3600);
    assertThat(results.get(second).gapSeconds()).isEqualTo(2L * 3600);
    assertThat(results.get(second).partial()).isFalse();
    assertThat(results.get(second).status()).isEqualTo(ForecastStatus.ON_TRACK);

    // Unestimated: NO_ESTIMATE, numeric forecast fields null, focusedSeconds and daysLeft present
    assertThat(results.get(unestimated).status()).isEqualTo(ForecastStatus.NO_ESTIMATE);
    assertThat(results.get(unestimated).remainingSeconds()).isNull();
    assertThat(results.get(unestimated).demandSeconds()).isNull();
    assertThat(results.get(unestimated).capacitySeconds()).isNull();
    assertThat(results.get(unestimated).gapSeconds()).isNull();
    assertThat(results.get(unestimated).daysLeft()).isEqualTo(10L);

    // After unestimated: partial carried -> cannot be AHEAD
    assertThat(results.get(afterUnestimated).demandSeconds()).isEqualTo(20L * 3600);
    assertThat(results.get(afterUnestimated).partial()).isTrue();
    assertThat(results.get(afterUnestimated).status()).isEqualTo(ForecastStatus.ON_TRACK);

    // Other project: isolated demand 4h
    assertThat(results.get(other).demandSeconds()).isEqualTo(4L * 3600);
    assertThat(results.get(other).partial()).isFalse();
  }

  @Test
  void should_notMarkLaterMilestonePartial_when_earlierMilestoneIsCompleteWithoutBasis() {
    UUID project = UuidV7.generate();
    UUID completeNoBasis = UuidV7.generate();
    UUID later = UuidV7.generate();
    UUID sameDate = UuidV7.generate();
    // Pace = 14h/week = 2h/day; capacity for daysLeft=6 is 14h, demand 4h -> AHEAD unless partial.
    var pace =
        List.of(new ProjectPaceInput(project, MIDNIGHTS.getFirst().minusSeconds(60), 56L * 3600));
    var milestones =
        List.of(
            new MilestoneInput(completeNoBasis, project, TODAY.plusDays(6), null, null),
            new MilestoneInput(sameDate, project, TODAY.plusDays(6), 4, null),
            new MilestoneInput(later, project, TODAY.plusDays(13), 4, null));
    var tasks =
        List.of(
            new LinkedTaskInput(completeNoBasis, UuidV7.generate(), TaskStatus.DONE, null, 3600L));

    var results =
        CALCULATOR.calculate(TODAY, MIDNIGHTS, GOAL_10H, pace, milestones, Map.of(), tasks);

    assertThat(results.get(completeNoBasis).status()).isEqualTo(ForecastStatus.COMPLETE);
    assertThat(results.get(completeNoBasis).basis()).isNull();
    assertThat(results.get(sameDate).partial()).isFalse();
    assertThat(results.get(sameDate).status()).isEqualTo(ForecastStatus.AHEAD);
    assertThat(results.get(later).partial()).isFalse();
    assertThat(results.get(later).status()).isEqualTo(ForecastStatus.AHEAD);
  }

  @Test
  void should_markEstimatedMilestonePartial_when_aSameDateMilestoneHasNoBasis() {
    UUID project = UuidV7.generate();
    UUID estimated = UuidV7.generate();
    UUID unestimated = UuidV7.generate();
    // Pace = 14h/week = 2h/day; capacity for daysLeft=6 is 14h, demand 4h -> AHEAD unless partial.
    var pace =
        List.of(new ProjectPaceInput(project, MIDNIGHTS.getFirst().minusSeconds(60), 56L * 3600));
    var milestones =
        List.of(
            new MilestoneInput(estimated, project, TODAY.plusDays(6), 4, null),
            new MilestoneInput(unestimated, project, TODAY.plusDays(6), null, null));

    var results =
        CALCULATOR.calculate(TODAY, MIDNIGHTS, GOAL_10H, pace, milestones, Map.of(), List.of());

    assertThat(results.get(estimated).demandSeconds()).isEqualTo(4L * 3600);
    assertThat(results.get(estimated).partial()).isTrue();
    assertThat(results.get(estimated).status()).isEqualTo(ForecastStatus.ON_TRACK);
    assertThat(results.get(unestimated).status()).isEqualTo(ForecastStatus.NO_ESTIMATE);
  }

  @Test
  void should_computeDaysLeftAndCapacityAcrossDueTodayAndTimeZones_when_evaluatingBoundaries() {
    UUID project = UuidV7.generate();
    UUID dueToday = UuidV7.generate();
    UUID overdue = UuidV7.generate();
    // 2026-12-15T22:30:00Z is 2026-12-16 in Europe/Istanbul (+03:00), but still 2026-12-15 in UTC.
    Instant instant = Instant.parse("2026-12-15T22:30:00Z");
    LocalDate istanbulToday = LocalDate.ofInstant(instant, ISTANBUL);
    LocalDate utcToday = LocalDate.ofInstant(instant, ZoneId.of("Etc/UTC"));
    // Pace = 7h/week -> 1h/day
    var paceIstanbul =
        List.of(
            new ProjectPaceInput(
                project,
                weekMidnights(istanbulToday, ISTANBUL).getFirst().minusSeconds(60),
                28L * 3600));
    var milestones =
        List.of(
            new MilestoneInput(dueToday, project, LocalDate.parse("2026-12-16"), 1, null),
            new MilestoneInput(overdue, project, LocalDate.parse("2026-12-15"), 1, null));

    var istanbulResult =
        CALCULATOR.calculate(
            istanbulToday,
            weekMidnights(istanbulToday, ISTANBUL),
            GOAL_10H,
            paceIstanbul,
            milestones,
            Map.of(),
            List.of());
    var utcResult =
        CALCULATOR.calculate(
            utcToday,
            weekMidnights(utcToday, ZoneId.of("Etc/UTC")),
            GOAL_10H,
            paceIstanbul,
            milestones,
            Map.of(),
            List.of());

    // In Istanbul (Dec 16): Dec 15 is overdue (daysLeft=-1, capacity=0), Dec 16 is due today
    // (daysLeft=0, capacity=1h)
    assertThat(istanbulResult.get(overdue).daysLeft()).isEqualTo(-1L);
    assertThat(istanbulResult.get(overdue).capacitySeconds()).isZero();
    assertThat(istanbulResult.get(overdue).status()).isEqualTo(ForecastStatus.OVERDUE);
    assertThat(istanbulResult.get(dueToday).daysLeft()).isZero();
    assertThat(istanbulResult.get(dueToday).capacitySeconds()).isEqualTo(3600L);

    // In UTC (Dec 15): Dec 15 is due today (daysLeft=0, capacity=1h, demand=1h -> ON_TRACK)
    assertThat(utcResult.get(overdue).daysLeft()).isZero();
    assertThat(utcResult.get(overdue).capacitySeconds()).isEqualTo(3600L);
    assertThat(utcResult.get(overdue).status()).isEqualTo(ForecastStatus.ON_TRACK);
  }

  @Test
  void should_countTaskStatesAndOverEstimateTasks_when_usingTasksBasis() {
    UUID project = UuidV7.generate();
    UUID m = UuidV7.generate();
    var pace =
        List.of(new ProjectPaceInput(project, MIDNIGHTS.getFirst().minusSeconds(60), 28L * 3600));
    var tasks =
        List.of(
            new LinkedTaskInput(m, UuidV7.generate(), TaskStatus.TODO, 120, 3600L), // 1h remaining
            new LinkedTaskInput(
                m, UuidV7.generate(), TaskStatus.DOING, 60, 4000L), // over estimate -> 0 remaining
            new LinkedTaskInput(
                m, UuidV7.generate(), TaskStatus.WAITING, null, 0L), // unestimated open
            new LinkedTaskInput(m, UuidV7.generate(), TaskStatus.DONE, 60, 5000L), // closed
            new LinkedTaskInput(m, UuidV7.generate(), TaskStatus.DROPPED, 60, 1000L)); // closed

    var forecast =
        CALCULATOR
            .calculate(
                TODAY,
                MIDNIGHTS,
                GOAL_10H,
                pace,
                List.of(new MilestoneInput(m, project, TODAY.plusDays(6), null, null)),
                Map.of(m, 13600L),
                tasks)
            .get(m);

    assertThat(forecast.basis()).isEqualTo(ForecastBasis.TASKS);
    assertThat(forecast.focusedSeconds()).isEqualTo(13600L);
    assertThat(forecast.remainingSeconds()).isEqualTo(3600L);
    assertThat(forecast.linkedTasks()).isEqualTo(5);
    assertThat(forecast.openTasks()).isEqualTo(3);
    assertThat(forecast.unestimatedOpenTasks()).isEqualTo(1);
    assertThat(forecast.overEstimateOpenTasks()).isEqualTo(1);
    assertThat(forecast.partial()).isTrue();
  }

  private static List<Instant> weekMidnights(LocalDate today, ZoneId zone) {
    LocalDate currentMonday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
    return Stream.iterate(currentMonday.minusWeeks(4), d -> d.plusWeeks(1))
        .limit(5)
        .map(d -> d.atStartOfDay(zone).toInstant())
        .toList();
  }
}
