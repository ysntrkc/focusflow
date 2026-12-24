package dev.ysntrkc.focusflow.week;

import static java.util.concurrent.TimeUnit.MILLISECONDS;
import static org.springframework.util.StringUtils.hasText;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Stream;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import dev.ysntrkc.focusflow.common.Language;
import dev.ysntrkc.focusflow.exception.BusinessRuleException;
import dev.ysntrkc.focusflow.project.ProjectReferences;
import dev.ysntrkc.focusflow.session.FocusedTime;
import dev.ysntrkc.focusflow.session.FocusedTime.DailyTaskTime;
import dev.ysntrkc.focusflow.settings.WeekSettingsReader;
import dev.ysntrkc.focusflow.tag.TagReferences;
import dev.ysntrkc.focusflow.task.WeekTasks;
import dev.ysntrkc.focusflow.task.WeekTasks.Details;
import dev.ysntrkc.focusflow.task.WeekTasks.DoneTask;
import dev.ysntrkc.focusflow.task.WeekTasks.ResumeNote;
import dev.ysntrkc.focusflow.task.WeekTasks.WaitingTask;
import dev.ysntrkc.focusflow.week.WeekResponse.Day;
import dev.ysntrkc.focusflow.week.WeekResponse.ProjectTime;
import dev.ysntrkc.focusflow.week.WeekResponse.ProjectWords;
import dev.ysntrkc.focusflow.week.WeekResponse.TagTime;
import dev.ysntrkc.focusflow.wordcount.WordCountService;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class WeekService {
  private final WeekSettingsReader settings;
  private final FocusedTime focusedTime;
  private final WeekTasks tasks;
  private final ProjectReferences projects;
  private final TagReferences tags;
  private final WordCountService wordCounts;

  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
  public WeekResponse get(UUID userId, LocalDate weekStart, Language language) {
    var week = calculate(userId, weekStart, new Filter(null, null), false, language);
    return new WeekResponse(
        weekStart,
        week.seconds(),
        week.goal(),
        week.days(),
        week.projects(),
        week.tags(),
        week.done(),
        week.waiting(),
        week.notes(),
        week.wordCounts(),
        new WeekMarkdown(language)
            .render(
                weekStart,
                week.seconds(),
                week.goal(),
                week.projects(),
                week.tags(),
                week.done(),
                week.waiting(),
                week.notes(),
                week.wordCounts()));
  }

  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
  public AssistantWeek forAssistant(UUID userId, LocalDate weekStart, UUID projectId, UUID tagId) {
    // Assistants have no interface language; the rest of the tool text is English.
    var week = calculate(userId, weekStart, new Filter(projectId, tagId), true, Language.EN);
    return new AssistantWeek(
        weekStart,
        week.seconds(),
        week.goal(),
        week.days(),
        week.projects(),
        week.tags(),
        week.done().stream()
            .map(task -> withAttribution(task, week.details().get(task.id())))
            .toList(),
        week.waiting().stream()
            .map(task -> withAttribution(task, week.details().get(task.id())))
            .toList(),
        week.notes().stream()
            .filter(note -> hasText(note.resumeNote()))
            .map(
                note -> {
                  Details details = week.details().get(note.taskId());
                  return new AssistantNote(
                      note.taskId(),
                      note.title(),
                      note.resumeNote(),
                      details.projectId(),
                      details.tagIds().stream().sorted().toList());
                })
            .toList());
  }

  private WeekData calculate(
      UUID userId,
      LocalDate weekStart,
      Filter filter,
      boolean includeTaskAttribution,
      Language language) {
    if (weekStart.getDayOfWeek() != DayOfWeek.MONDAY) {
      throw new BusinessRuleException("Week start must be a Monday");
    }
    var preferences = settings.get(userId);
    var weekEnd = weekStart.plusWeeks(1);
    var midnights =
        weekStart
            .datesUntil(weekEnd.plusDays(1))
            .map(day -> day.atStartOfDay(preferences.zone()).toInstant())
            .toList();
    var time = focusedTime.byDayAndTask(userId, weekStart, midnights);
    var done = tasks.done(userId, midnights.getFirst(), midnights.getLast());
    var waiting = tasks.waiting(userId);
    var timeIds =
        time.stream().map(DailyTaskTime::taskId).filter(Objects::nonNull).distinct().toList();
    var detailIds =
        includeTaskAttribution
            ? Stream.concat(
                    timeIds.stream(),
                    Stream.concat(
                        done.stream().map(DoneTask::id), waiting.stream().map(WaitingTask::id)))
                .distinct()
                .toList()
            : timeIds;
    var details = tasks.details(userId, detailIds);
    var totals =
        new Totals(
            time.stream().filter(group -> filter.matches(details.get(group.taskId()))).toList(),
            details,
            filter.tagId());
    var days =
        weekStart
            .datesUntil(weekEnd)
            .map(day -> new Day(day, MILLISECONDS.toSeconds(totals.days.getOrDefault(day, 0L))))
            .toList();
    var notes =
        resumeNotes(
            timeIds.stream().map(details::get).filter(Objects::nonNull).filter(filter::matches));
    var periodWords =
        filter.tagId() != null
            ? List.<ProjectWords>of()
            : byProjectWords(
                userId, midnights.getFirst(), midnights.getLast(), filter.projectId(), language);
    return new WeekData(
        days.stream().mapToLong(Day::focusedSeconds).sum(),
        preferences.goalSeconds(),
        days,
        byProject(userId, totals.projects, language),
        byTag(userId, totals.tags),
        done.stream().filter(task -> filter.matches(details.get(task.id()))).toList(),
        waiting.stream().filter(task -> filter.matches(details.get(task.id()))).toList(),
        notes,
        periodWords,
        details);
  }

  private List<ProjectWords> byProjectWords(
      UUID userId,
      java.time.Instant from,
      java.time.Instant to,
      UUID projectFilter,
      Language language) {
    var raw =
        wordCounts.forPeriod(userId, from, to).stream()
            .filter(item -> projectFilter == null || projectFilter.equals(item.projectId()))
            .toList();
    if (raw.isEmpty()) {
      return List.of();
    }
    var names =
        projects.names(
            userId, raw.stream().map(WordCountService.PeriodProjectWords::projectId).toList());
    return raw.stream()
        .map(
            item ->
                new ProjectWords(
                    item.projectId(),
                    names.getOrDefault(item.projectId(), language.noProject()),
                    item.latestWords(),
                    item.delta(),
                    item.fromFirst()))
        .sorted(Comparator.comparing(ProjectWords::name).thenComparing(ProjectWords::projectId))
        .toList();
  }

  private record Filter(UUID projectId, UUID tagId) {
    boolean matches(Details task) {
      return (projectId == null || task != null && projectId.equals(task.projectId()))
          && (tagId == null || task != null && task.tagIds().contains(tagId));
    }
  }

  private record WeekData(
      long seconds,
      int goal,
      List<Day> days,
      List<ProjectTime> projects,
      List<TagTime> tags,
      List<DoneTask> done,
      List<WaitingTask> waiting,
      List<ResumeNote> notes,
      List<ProjectWords> wordCounts,
      Map<UUID, Details> details) {}

  private static <T> WeekTask<T> withAttribution(T task, Details details) {
    return new WeekTask<>(task, details.projectId(), details.tagIds().stream().sorted().toList());
  }

  public record WeekTask<T>(T task, UUID projectId, List<UUID> tagIds) {}

  public record AssistantNote(
      UUID taskId, String title, String resumeNote, UUID projectId, List<UUID> tagIds) {}

  public record AssistantWeek(
      LocalDate weekStart,
      long focusedSeconds,
      int goalSeconds,
      List<Day> days,
      List<ProjectTime> byProject,
      List<TagTime> byTag,
      List<WeekTask<DoneTask>> tasksDone,
      List<WeekTask<WaitingTask>> waitingOn,
      List<AssistantNote> resumeNotes) {}

  private List<ProjectTime> byProject(UUID userId, Map<UUID, Long> totals, Language language) {
    var names = projects.names(userId, totals.keySet().stream().filter(Objects::nonNull).toList());
    return totals.entrySet().stream()
        .map(
            entry ->
                new ProjectTime(
                    entry.getKey(),
                    names.getOrDefault(entry.getKey(), language.noProject()),
                    MILLISECONDS.toSeconds(entry.getValue())))
        .sorted(
            Comparator.comparingLong(ProjectTime::seconds)
                .reversed()
                .thenComparing(ProjectTime::name)
                .thenComparing(
                    ProjectTime::projectId, Comparator.nullsLast(Comparator.naturalOrder())))
        .toList();
  }

  private List<TagTime> byTag(UUID userId, Map<UUID, Long> totals) {
    return tags.names(userId, totals.keySet()).entrySet().stream()
        .map(
            entry ->
                new TagTime(
                    entry.getKey(),
                    entry.getValue(),
                    MILLISECONDS.toSeconds(totals.get(entry.getKey()))))
        .sorted(
            Comparator.comparingLong(TagTime::seconds)
                .reversed()
                .thenComparing(TagTime::name)
                .thenComparing(TagTime::tagId))
        .toList();
  }

  private static List<ResumeNote> resumeNotes(Stream<Details> details) {
    return details
        .filter(Details::active)
        .filter(task -> hasText(task.note().resumeNote()) || hasText(task.note().returnLink()))
        .sorted(
            Comparator.comparing(Details::updatedAt)
                .reversed()
                .thenComparing(task -> task.note().taskId()))
        .map(Details::note)
        .toList();
  }

  private static class Totals {
    private final Map<LocalDate, Long> days = new HashMap<>();
    private final Map<UUID, Long> projects = new HashMap<>();
    private final Map<UUID, Long> tags = new HashMap<>();

    Totals(List<DailyTaskTime> time, Map<UUID, Details> details, UUID tagFilter) {
      for (var group : time) {
        var task = group.taskId() == null ? null : details.get(group.taskId());
        days.merge(group.date(), group.milliseconds(), Long::sum);
        projects.merge(task == null ? null : task.projectId(), group.milliseconds(), Long::sum);
        if (task != null) {
          for (UUID tag : task.tagIds()) {
            if (tagFilter == null || tagFilter.equals(tag)) {
              tags.merge(tag, group.milliseconds(), Long::sum);
            }
          }
        }
      }
    }
  }
}
