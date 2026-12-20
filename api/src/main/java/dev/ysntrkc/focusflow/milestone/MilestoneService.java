package dev.ysntrkc.focusflow.milestone;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import dev.ysntrkc.focusflow.common.CreateConflict;
import dev.ysntrkc.focusflow.common.PatchValue;
import dev.ysntrkc.focusflow.common.VersionMatch;
import dev.ysntrkc.focusflow.exception.ResourceNotFoundException;
import dev.ysntrkc.focusflow.milestone.ForecastCalculator.LinkedTaskInput;
import dev.ysntrkc.focusflow.milestone.ForecastCalculator.MilestoneInput;
import dev.ysntrkc.focusflow.milestone.ForecastCalculator.ProjectPaceInput;
import dev.ysntrkc.focusflow.project.ProjectReferences;
import dev.ysntrkc.focusflow.session.FocusedTime;
import dev.ysntrkc.focusflow.settings.WeekSettingsReader;
import dev.ysntrkc.focusflow.task.TaskStatus;
import dev.ysntrkc.focusflow.wordcount.WordCountService;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class MilestoneService {
  private final MilestoneRepository milestones;
  private final ProjectReferences projects;
  private final WeekSettingsReader settings;
  private final FocusedTime focusedTime;
  private final ForecastCalculator calculator;
  private final WordCountService wordCounts;
  private final Clock clock;

  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
  public List<MilestoneResponse> list(UUID userId, UUID projectId, MilestoneState state) {
    if (projectId != null && !projects.existsActive(userId, projectId)) {
      throw new ResourceNotFoundException("No such project");
    }
    List<Milestone> rows = loadMilestones(userId, projectId, state);
    return attachForecasts(userId, rows);
  }

  @Transactional
  public MilestoneResponse create(UUID userId, CreateMilestoneRequest request) {
    projects.requireActive(userId, request.projectId());
    var milestone = new Milestone();
    milestone.setId(request.id());
    milestone.setUserId(userId);
    milestone.setProjectId(request.projectId());
    milestone.setTitle(request.title());
    milestone.setDueOn(request.dueOn());
    milestone.setEstimateHours(request.estimateHours());
    milestone.setTargetWords(request.targetWords());
    Milestone saved = CreateConflict.onDuplicateId(() -> milestones.saveAndFlush(milestone));
    return singleWithForecast(userId, saved);
  }

  @Transactional
  public MilestoneResponse update(
      UUID userId, UUID id, String version, UpdateMilestoneRequest request) {
    Milestone milestone = require(userId, id);
    VersionMatch.require(version, milestone.getVersion());
    request.validatePatchValues();
    if (request.title() != null) {
      milestone.setTitle(request.title());
    }
    if (request.dueOn() != null) {
      milestone.setDueOn(request.dueOn());
    }
    PatchValue.apply(request.estimateHours(), milestone::setEstimateHours);
    PatchValue.apply(request.targetWords(), milestone::setTargetWords);
    if (request.done() != null) {
      milestone.markDone(request.done(), clock.instant());
    }
    milestone.advanceVersion();
    milestones.flush();
    return singleWithForecast(userId, milestone);
  }

  @Transactional
  public void delete(UUID userId, UUID id, String version) {
    Milestone milestone = require(userId, id);
    VersionMatch.require(version, milestone.getVersion());
    Instant at = clock.instant();
    // Match task updates' lock order: hold milestone FOR UPDATE, then lock linked tasks.
    milestones.lockLinkedTasks(userId, id);
    milestones.clearTaskLinksAndAdvanceLiveVersions(userId, id, at);
    milestone.delete(at);
  }

  private MilestoneResponse singleWithForecast(UUID userId, Milestone target) {
    List<Milestone> projectMilestones =
        milestones.findByUserIdAndProjectIdAndDeletedAtIsNullOrderByDueOnAscIdAsc(
            userId, target.getProjectId());
    return attachForecasts(userId, projectMilestones).stream()
        .filter(item -> item.id().equals(target.getId()))
        .findFirst()
        .orElseThrow();
  }

  private List<Milestone> loadMilestones(UUID userId, UUID projectId, MilestoneState state) {
    if (projectId == null) {
      return state == MilestoneState.ALL
          ? milestones.findAllForUnarchivedProjects(userId)
          : milestones.findOpenForUnarchivedProjects(userId);
    }
    return state == MilestoneState.ALL
        ? milestones.findByUserIdAndProjectIdAndDeletedAtIsNullOrderByDueOnAscIdAsc(
            userId, projectId)
        : milestones.findByUserIdAndProjectIdAndDeletedAtIsNullAndDoneAtIsNullOrderByDueOnAscIdAsc(
            userId, projectId);
  }

  private List<MilestoneResponse> attachForecasts(UUID userId, List<Milestone> rows) {
    if (rows.isEmpty()) {
      return List.of();
    }
    var prefs = settings.get(userId);
    ZoneId zone = prefs.zone();
    LocalDate today = LocalDate.now(clock.withZone(zone));
    LocalDate currentMonday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
    List<Instant> midnights =
        Stream.iterate(currentMonday.minusWeeks(4), date -> date.plusWeeks(1))
            .limit(5)
            .map(date -> date.atStartOfDay(zone).toInstant())
            .toList();
    List<UUID> milestoneIds = rows.stream().map(Milestone::getId).toList();
    var pace =
        focusedTime.projectPace(userId, midnights).stream()
            .map(p -> new ProjectPaceInput(p.projectId(), p.firstFocusedAt(), p.fourWeekSeconds()))
            .toList();
    var milestoneFocused = focusedTime.byMilestone(userId, milestoneIds);
    var linkedTasks =
        focusedTime.linkedTasksByMilestone(userId, milestoneIds).stream()
            .map(
                t ->
                    new LinkedTaskInput(
                        t.milestoneId(),
                        t.taskId(),
                        TaskStatus.valueOf(t.status()),
                        t.estimateMinutes(),
                        t.focusedSeconds()))
            .toList();
    var inputs =
        rows.stream()
            .map(
                m ->
                    new MilestoneInput(
                        m.getId(),
                        m.getProjectId(),
                        m.getDueOn(),
                        m.getEstimateHours(),
                        m.getDoneAt()))
            .toList();
    var forecasts =
        calculator.calculate(
            today, midnights, prefs.goalSeconds(), pace, inputs, milestoneFocused, linkedTasks);
    var projectIds = rows.stream().map(Milestone::getProjectId).distinct().toList();
    var latestWords = wordCounts.latestByProject(userId, projectIds);
    return rows.stream()
        .map(
            m -> {
              var forecast = forecasts.get(m.getId());
              Integer latest = latestWords.get(m.getProjectId());
              if (m.getTargetWords() != null && latest != null) {
                forecast =
                    forecast.withWords(
                        new MilestoneForecast.MilestoneWords(latest, m.getTargetWords()));
              }
              return MilestoneResponse.from(m, forecast);
            })
        .toList();
  }

  private Milestone require(UUID userId, UUID id) {
    return milestones
        .findByUserIdAndIdAndDeletedAtIsNull(userId, id)
        .orElseThrow(() -> new ResourceNotFoundException("No such milestone"));
  }
}
