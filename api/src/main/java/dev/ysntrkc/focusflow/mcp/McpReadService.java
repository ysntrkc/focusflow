package dev.ysntrkc.focusflow.mcp;

import static dev.ysntrkc.focusflow.mcp.McpText.withoutLinks;
import static java.util.concurrent.TimeUnit.MILLISECONDS;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.springframework.stereotype.Service;

import dev.ysntrkc.focusflow.exception.ResourceNotFoundException;
import dev.ysntrkc.focusflow.mcp.McpArguments.InvalidArgument;
import dev.ysntrkc.focusflow.milestone.ForecastBasis;
import dev.ysntrkc.focusflow.milestone.ForecastStatus;
import dev.ysntrkc.focusflow.milestone.MilestoneForecast.MilestoneWords;
import dev.ysntrkc.focusflow.milestone.MilestoneResponse;
import dev.ysntrkc.focusflow.milestone.MilestoneService;
import dev.ysntrkc.focusflow.milestone.MilestoneState;
import dev.ysntrkc.focusflow.milestone.PaceSource;
import dev.ysntrkc.focusflow.plan.DayPlanService;
import dev.ysntrkc.focusflow.project.ProjectService;
import dev.ysntrkc.focusflow.run.RunResponse;
import dev.ysntrkc.focusflow.run.RunService;
import dev.ysntrkc.focusflow.run.RunStatus;
import dev.ysntrkc.focusflow.session.FocusedTime;
import dev.ysntrkc.focusflow.session.SegmentResponse;
import dev.ysntrkc.focusflow.session.SessionOutcome;
import dev.ysntrkc.focusflow.session.SessionService;
import dev.ysntrkc.focusflow.session.SessionService.AssistantSession;
import dev.ysntrkc.focusflow.session.SessionSource;
import dev.ysntrkc.focusflow.settings.WeekSettingsReader;
import dev.ysntrkc.focusflow.tag.TagService;
import dev.ysntrkc.focusflow.task.TaskResponse;
import dev.ysntrkc.focusflow.task.TaskService;
import dev.ysntrkc.focusflow.task.TaskStatus;
import dev.ysntrkc.focusflow.task.WeekTasks;
import dev.ysntrkc.focusflow.timer.TimerPhase;
import dev.ysntrkc.focusflow.timer.TimerService;
import dev.ysntrkc.focusflow.timer.TimerStatus;
import dev.ysntrkc.focusflow.week.WeekResponse;
import dev.ysntrkc.focusflow.week.WeekService;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
class McpReadService {
  private final Clock clock;
  private final WeekSettingsReader settings;
  private final TimerService timer;
  private final DayPlanService plans;
  private final TaskService tasks;
  private final WeekTasks weekTasks;
  private final WeekService weeks;
  private final SessionService sessions;
  private final FocusedTime focusedTime;
  private final ProjectService projects;
  private final TagService tags;
  private final MilestoneService milestones;
  private final RunService runs;

  Object call(UUID user, McpTool tool, McpArguments args) {
    var preferences = settings.get(user);
    ZoneId zone = preferences.zone();
    LocalDate today = LocalDate.now(clock.withZone(zone));
    return switch (tool) {
      case TODAY -> today(user, zone, today, preferences.goalSeconds());
      case WEEK -> week(user, zone, today, args);
      case SESSIONS -> sessions(user, zone, args);
      case TASKS -> tasks(user, zone, today, args);
      case TASK -> task(user, zone, args.id("taskId", true));
      case PROJECTS -> listProjects(user);
      case MILESTONES -> listMilestones(user, zone, args);
      case RUNS -> listRuns(user, zone, args);
      case PREVIEW_NEW_TASK, PREVIEW_TASK_EDIT, SAVE_TASK_CHANGE ->
          throw new IllegalArgumentException("Not a read tool");
    };
  }

  private Today today(UUID user, ZoneId zone, LocalDate today, int goalSeconds) {
    var snapshot = timer.readForStream(user);
    LocalDate monday = monday(today);
    var thresholds =
        monday
            .datesUntil(today.plusDays(2))
            .map(date -> date.atStartOfDay(zone).toInstant())
            .toList();
    var time = focusedTime.byDayAndTask(user, monday, thresholds);
    Map<UUID, Long> taskToday = new HashMap<>();
    Map<LocalDate, Long> byDay = new HashMap<>();
    for (var row : time) {
      byDay.merge(row.date(), row.milliseconds(), Long::sum);
      if (row.date().equals(today)) {
        taskToday.merge(row.taskId(), row.milliseconds(), Long::sum);
      }
    }
    long weekSeconds = byDay.values().stream().mapToLong(MILLISECONDS::toSeconds).sum();
    var plan = plans.get(user, today).taskIds();
    var ids =
        Stream.concat(plan.stream(), Stream.ofNullable(snapshot.taskId())).distinct().toList();
    var summaries =
        tasks.readForAssistant(user, ids).stream()
            .map(TaskService.AssistantTask::task)
            .collect(Collectors.toMap(TaskResponse::id, Function.identity()));
    var planned =
        plan.stream()
            .map(summaries::get)
            .filter(Objects::nonNull)
            .filter(task -> task.status() != TaskStatus.WAITING)
            .map(
                task ->
                    new PlannedTask(
                        task.id(),
                        withoutLinks(task.title()),
                        task.projectId(),
                        withoutLinks(task.nextStep()),
                        withoutLinks(task.resumeNote()),
                        MILLISECONDS.toSeconds(taskToday.getOrDefault(task.id(), 0L))))
            .toList();
    var followUps =
        weekTasks.waiting(user).stream()
            .filter(task -> task.followUpOn() != null && !task.followUpOn().isAfter(today))
            .sorted(java.util.Comparator.comparing(WeekTasks.WaitingTask::followUpOn))
            .map(
                task ->
                    new FollowUp(
                        task.id(),
                        withoutLinks(task.title()),
                        withoutLinks(task.waitingOn()),
                        task.followUpOn()))
            .toList();
    var active = snapshot.taskId() == null ? null : summaries.get(snapshot.taskId());
    var timerView =
        new TimerView(
            snapshot.phase(),
            snapshot.status(),
            active == null ? null : new TaskName(active.id(), withoutLinks(active.title())),
            offset(snapshot.endsAt(), zone),
            snapshot.pausedRemainingSeconds());
    return new Today(
        today,
        zone.getId(),
        timerView,
        planned,
        followUps,
        MILLISECONDS.toSeconds(byDay.getOrDefault(today, 0L)),
        new WeekProgress(monday, weekSeconds, goalSeconds));
  }

  private Week week(UUID user, ZoneId zone, LocalDate today, McpArguments args) {
    LocalDate start = args.date("weekStart", false);
    if (start == null) {
      start = monday(today);
    }
    if (start.getDayOfWeek() != DayOfWeek.MONDAY) {
      throw new InvalidArgument("Supply a Monday for weekStart");
    }
    var week =
        weeks.forAssistant(user, start, args.id("projectId", false), args.id("tagId", false));
    return new Week(
        week.weekStart(),
        week.focusedSeconds(),
        week.goalSeconds(),
        week.days(),
        week.byProject().stream()
            .map(
                project ->
                    new WeekResponse.ProjectTime(
                        project.projectId(), withoutLinks(project.name()), project.seconds()))
            .toList(),
        week.byTag().stream()
            .map(
                tag ->
                    new WeekResponse.TagTime(tag.tagId(), withoutLinks(tag.name()), tag.seconds()))
            .toList(),
        week.tasksDone().stream()
            .map(
                row ->
                    new Done(
                        row.task().id(),
                        withoutLinks(row.task().title()),
                        offset(row.task().completedAt(), zone),
                        row.task().estimateMinutes(),
                        row.task().focusedSeconds(),
                        row.projectId(),
                        row.tagIds()))
            .toList(),
        week.waitingOn().stream()
            .map(
                row ->
                    new Waiting(
                        row.task().id(),
                        withoutLinks(row.task().title()),
                        withoutLinks(row.task().waitingOn()),
                        row.task().followUpOn(),
                        row.projectId(),
                        row.tagIds()))
            .toList(),
        week.resumeNotes().stream()
            .map(
                note ->
                    new WeekService.AssistantNote(
                        note.taskId(),
                        withoutLinks(note.title()),
                        withoutLinks(note.resumeNote()),
                        note.projectId(),
                        note.tagIds()))
            .toList());
  }

  private SessionPage sessions(UUID user, ZoneId zone, McpArguments args) {
    LocalDate first = args.date("from", true);
    LocalDate last = args.date("to", true);
    long daysBetween = ChronoUnit.DAYS.between(first, last);
    if (daysBetween < 0 || daysBetween >= 31) {
      throw new InvalidArgument(
          "Use an inclusive date range of at most 31 days, with from on or before to");
    }
    Instant from = first.atStartOfDay(zone).toInstant();
    Instant to = last.plusDays(1).atStartOfDay(zone).toInstant();
    UUID task = args.id("taskId", false);
    if (task != null && weekTasks.details(user, List.of(task)).isEmpty()) {
      throw new ResourceNotFoundException("No such task");
    }
    UUID project = args.id("projectId", false);
    var paging = args.page(user, McpTool.SESSIONS, from, to, task, project);
    var found =
        sessions.pageForAssistant(
            user, from, to, task, project, paging.time(), paging.id(), paging.limit() + 1);
    boolean hasMore = found.size() > paging.limit();
    var page = hasMore ? found.subList(0, paging.limit()) : found;
    var projectsByTask =
        weekTasks.details(
            user,
            page.stream()
                .flatMap(row -> row.segments().stream())
                .map(SegmentResponse::taskId)
                .filter(Objects::nonNull)
                .distinct()
                .toList());
    var rows = page.stream().map(session -> sessionView(session, zone, projectsByTask)).toList();
    String next = hasMore ? paging.cursor(page.getLast().startedAt(), page.getLast().id()) : null;
    return new SessionPage(rows, focusedTime.assistantTotal(user, from, to, task, project), next);
  }

  private TaskPage tasks(UUID user, ZoneId zone, LocalDate today, McpArguments args) {
    String status = args.text("status");
    List<TaskStatus> statuses =
        status == null
            ? List.of(TaskStatus.TODO, TaskStatus.WAITING)
            : switch (status) {
              case "INBOX" -> List.of(TaskStatus.INBOX);
              case "TODO" -> List.of(TaskStatus.TODO);
              case "DOING" -> List.of(TaskStatus.DOING);
              case "WAITING" -> List.of(TaskStatus.WAITING);
              case "DONE" -> List.of(TaskStatus.DONE);
              default ->
                  throw new InvalidArgument("Use INBOX, TODO, DOING, WAITING or DONE for status");
            };
    UUID project = args.id("projectId", false);
    UUID tag = args.id("tagId", false);
    String query = Objects.requireNonNullElse(args.text("query"), "");
    if (query.length() > 200 || query.indexOf(0) >= 0) {
      throw new InvalidArgument("Use at most 200 characters of title text for query");
    }
    var paging = args.page(user, McpTool.TASKS, statuses, project, tag, query);
    var found =
        tasks.pageForAssistant(
            user, statuses, project, tag, query, paging.time(), paging.id(), paging.limit() + 1);
    boolean hasMore = found.size() > paging.limit();
    var page = hasMore ? found.subList(0, paging.limit()) : found;
    Set<UUID> planned = Set.copyOf(plans.get(user, today).taskIds());
    var rows =
        page.stream()
            .map(
                row -> {
                  var task = row.task();
                  return new TaskRow(
                      task.id(),
                      withoutLinks(task.title()),
                      task.status(),
                      task.projectId(),
                      task.milestoneId(),
                      task.tagIds(),
                      task.dueOn(),
                      task.estimateMinutes(),
                      task.followUpOn(),
                      withoutLinks(task.waitingOn()),
                      planned.contains(task.id()),
                      offset(task.completedAt(), zone),
                      offset(row.lastFocusedAt(), zone),
                      task.focusedSeconds(),
                      task.checklist().stream().filter(item -> item.done()).count(),
                      task.checklist().size(),
                      withoutLinks(task.nextStep()));
                })
            .toList();
    String next =
        hasMore
            ? paging.cursor(page.getLast().task().createdAt(), page.getLast().task().id())
            : null;
    return new TaskPage(rows, next);
  }

  private TaskWithSessions task(UUID user, ZoneId zone, UUID id) {
    var row =
        tasks.readForAssistant(user, List.of(id)).stream()
            .findFirst()
            .orElseThrow(() -> new ResourceNotFoundException("No such task"));
    var task = row.task();
    var full =
        new FullTask(
            task.id(),
            withoutLinks(task.title()),
            task.status(),
            task.projectId(),
            task.milestoneId(),
            task.tagIds(),
            withoutLinks(task.notes()),
            withoutLinks(task.nextStep()),
            task.dueOn(),
            task.focusMinutes(),
            task.estimateMinutes(),
            withoutLinks(task.resumeNote()),
            withoutLinks(task.waitingOn()),
            task.followUpOn(),
            task.checklist().stream()
                .map(item -> new Item(item.id(), withoutLinks(item.text()), item.done()))
                .toList(),
            task.focusedSeconds(),
            offset(task.completedAt(), zone),
            offset(row.lastFocusedAt(), zone),
            offset(task.createdAt(), zone),
            offset(task.updatedAt(), zone),
            task.version());
    var recent =
        sessions.pageForAssistant(user, null, null, id, null, null, null, 10).stream()
            .map(
                session ->
                    new TaskSession(
                        session.id(),
                        offset(session.startedAt(), zone),
                        offset(session.endedAt(), zone),
                        session.phase(),
                        session.source(),
                        session.overlaps(),
                        session.overlaps() || session.phase() != TimerPhase.FOCUS
                            ? 0
                            : SegmentResponse.totalDuration(
                                    session.segments().stream()
                                        .filter(segment -> id.equals(segment.taskId()))
                                        .toList())
                                .toSeconds()))
            .toList();
    return new TaskWithSessions(full, recent);
  }

  private Catalog listProjects(UUID user) {
    return new Catalog(
        projects.list(user).stream()
            .map(
                row -> new Project(row.id(), withoutLinks(row.name()), row.color(), row.archived()))
            .toList(),
        tags.list(user).stream()
            .map(row -> new Tag(row.id(), withoutLinks(row.name()), row.color()))
            .toList());
  }

  private MilestoneList listMilestones(UUID user, ZoneId zone, McpArguments args) {
    UUID projectId = args.id("projectId", false);
    String rawState = args.text("state");
    MilestoneState state;
    if (rawState == null || "open".equals(rawState)) {
      state = MilestoneState.OPEN;
    } else if ("all".equals(rawState)) {
      state = MilestoneState.ALL;
    } else {
      throw new InvalidArgument("Use open or all for state");
    }
    var rows =
        milestones.list(user, projectId, state).stream()
            .map(row -> milestoneItem(row, zone))
            .toList();
    return new MilestoneList(rows);
  }

  private RunPage listRuns(UUID user, ZoneId zone, McpArguments args) {
    LocalDate first = args.date("from", true);
    LocalDate last = args.date("to", true);
    long daysBetween = ChronoUnit.DAYS.between(first, last);
    if (daysBetween < 0 || daysBetween >= 31) {
      throw new InvalidArgument(
          "Use an inclusive date range of at most 31 days, with from on or before to");
    }
    Instant from = first.atStartOfDay(zone).toInstant();
    Instant to = last.plusDays(1).atStartOfDay(zone).toInstant();
    UUID projectId = args.id("projectId", false);
    String rawStatus = args.text("status");
    RunStatus status = null;
    if (rawStatus != null) {
      try {
        status = RunStatus.valueOf(rawStatus);
      } catch (IllegalArgumentException e) {
        throw new InvalidArgument("Use RUNNING, SUCCEEDED, FAILED or LOST for status");
      }
    }
    var paging = args.page(user, McpTool.RUNS, from, to, projectId, status);
    var found =
        runs.pageForAssistant(
            user, from, to, projectId, status, paging.time(), paging.id(), paging.limit() + 1);
    boolean hasMore = found.size() > paging.limit();
    var page = hasMore ? found.subList(0, paging.limit()) : found;
    var rows = page.stream().map(run -> runItem(run, zone)).toList();
    String next = hasMore ? paging.cursor(page.getLast().startedAt(), page.getLast().id()) : null;
    return new RunPage(rows, next);
  }

  private static RunItem runItem(RunResponse row, ZoneId zone) {
    return new RunItem(
        row.id(),
        withoutLinks(row.name()),
        row.status(),
        offset(row.startedAt(), zone),
        offset(row.finishedAt(), zone),
        row.projectId(),
        row.taskId(),
        RunService.numericMetrics(row.metrics()));
  }

  private static MilestoneItem milestoneItem(MilestoneResponse row, ZoneId zone) {
    var f = row.forecast();
    return new MilestoneItem(
        row.id(),
        row.projectId(),
        withoutLinks(row.title()),
        row.dueOn(),
        row.estimateHours(),
        row.targetWords(),
        offset(row.doneAt(), zone),
        f.status(),
        f.basis(),
        f.partial(),
        f.focusedSeconds(),
        f.remainingSeconds(),
        f.demandSeconds(),
        f.capacitySeconds(),
        f.gapSeconds(),
        f.paceSeconds(),
        f.paceSource(),
        f.daysLeft(),
        f.linkedTasks(),
        f.openTasks(),
        f.unestimatedOpenTasks(),
        f.overEstimateOpenTasks(),
        f.words());
  }

  private static SessionRow sessionView(
      AssistantSession row, ZoneId zone, Map<UUID, WeekTasks.Details> details) {
    var segments =
        row.segments().stream()
            .map(
                segment -> {
                  var task = segment.taskId() == null ? null : details.get(segment.taskId());
                  return new Segment(
                      offset(segment.startedAt(), zone),
                      offset(segment.endedAt(), zone),
                      task == null ? null : segment.taskId(),
                      task == null ? null : task.projectId(),
                      row.phase() == TimerPhase.FOCUS
                          ? Duration.between(segment.startedAt(), segment.endedAt()).toSeconds()
                          : 0);
                })
            .toList();
    return new SessionRow(
        row.id(),
        offset(row.startedAt(), zone),
        offset(row.endedAt(), zone),
        row.phase(),
        row.outcome(),
        withoutLinks(row.note()),
        row.source(),
        row.overlaps(),
        offset(row.attendedUntil(), zone),
        segments);
  }

  private static LocalDate monday(LocalDate date) {
    return date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
  }

  private static OffsetDateTime offset(Instant instant, ZoneId zone) {
    return instant == null ? null : instant.atZone(zone).toOffsetDateTime();
  }

  record Today(
      LocalDate date,
      String timeZone,
      TimerView timer,
      List<PlannedTask> plannedTasks,
      List<FollowUp> followUpsDue,
      long focusedTodaySeconds,
      WeekProgress week) {}

  record TimerView(
      TimerPhase phase,
      TimerStatus status,
      TaskName task,
      OffsetDateTime endsAt,
      Long remainingSeconds) {}

  record TaskName(UUID id, String title) {}

  record WeekProgress(LocalDate weekStart, long focusedSeconds, int goalSeconds) {}

  record PlannedTask(
      UUID id,
      String title,
      UUID projectId,
      String nextStep,
      String resumeNote,
      long focusedTodaySeconds) {}

  record FollowUp(UUID id, String title, String waitingOn, LocalDate followUpOn) {}

  record Week(
      LocalDate weekStart,
      long focusedSeconds,
      int goalSeconds,
      List<WeekResponse.Day> days,
      List<WeekResponse.ProjectTime> byProject,
      List<WeekResponse.TagTime> byTag,
      List<Done> tasksDone,
      List<Waiting> waitingOn,
      List<WeekService.AssistantNote> resumeNotes) {}

  record Done(
      UUID id,
      String title,
      OffsetDateTime completedAt,
      Integer estimateMinutes,
      long focusedSeconds,
      UUID projectId,
      List<UUID> tagIds) {}

  record Waiting(
      UUID id,
      String title,
      String waitingOn,
      LocalDate followUpOn,
      UUID projectId,
      List<UUID> tagIds) {}

  record SessionPage(List<SessionRow> sessions, long totalFocusedSeconds, String nextCursor) {}

  record SessionRow(
      UUID id,
      OffsetDateTime startedAt,
      OffsetDateTime endedAt,
      TimerPhase phase,
      SessionOutcome outcome,
      String note,
      SessionSource source,
      boolean overlaps,
      OffsetDateTime attendedUntil,
      List<Segment> segments) {}

  record Segment(
      OffsetDateTime startedAt,
      OffsetDateTime endedAt,
      UUID taskId,
      UUID projectId,
      long focusedSeconds) {}

  record TaskPage(List<TaskRow> tasks, String nextCursor) {}

  record TaskRow(
      UUID id,
      String title,
      TaskStatus status,
      UUID projectId,
      UUID milestoneId,
      List<UUID> tagIds,
      LocalDate dueOn,
      Integer estimateMinutes,
      LocalDate followUpOn,
      String waitingOn,
      boolean plannedForToday,
      OffsetDateTime completedAt,
      OffsetDateTime lastFocusedAt,
      long focusedSeconds,
      long checklistDone,
      int checklistTotal,
      String nextStep) {}

  record FullTask(
      UUID id,
      String title,
      TaskStatus status,
      UUID projectId,
      UUID milestoneId,
      List<UUID> tagIds,
      String notes,
      String nextStep,
      LocalDate dueOn,
      Integer focusMinutes,
      Integer estimateMinutes,
      String resumeNote,
      String waitingOn,
      LocalDate followUpOn,
      List<Item> checklist,
      long focusedSeconds,
      OffsetDateTime completedAt,
      OffsetDateTime lastFocusedAt,
      OffsetDateTime createdAt,
      OffsetDateTime updatedAt,
      long version) {}

  record Item(UUID id, String text, boolean done) {}

  record TaskWithSessions(FullTask task, List<TaskSession> sessions) {}

  record TaskSession(
      UUID id,
      OffsetDateTime startedAt,
      OffsetDateTime endedAt,
      TimerPhase phase,
      SessionSource source,
      boolean overlaps,
      long focusedSeconds) {}

  record Catalog(List<Project> projects, List<Tag> tags) {}

  record Project(UUID id, String name, String color, boolean archived) {}

  record Tag(UUID id, String name, String color) {}

  record MilestoneList(List<MilestoneItem> milestones) {}

  record MilestoneItem(
      UUID id,
      UUID projectId,
      String title,
      LocalDate dueOn,
      Integer estimateHours,
      Integer targetWords,
      OffsetDateTime doneAt,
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
      int overEstimateOpenTasks,
      MilestoneWords words) {}

  record RunPage(List<RunItem> runs, String nextCursor) {}

  record RunItem(
      UUID id,
      String name,
      RunStatus status,
      OffsetDateTime startedAt,
      OffsetDateTime finishedAt,
      UUID projectId,
      UUID taskId,
      Map<String, Number> metrics) {}
}
