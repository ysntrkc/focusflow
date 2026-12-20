package dev.ysntrkc.focusflow.task;

import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import dev.ysntrkc.focusflow.common.CreateConflict;
import dev.ysntrkc.focusflow.common.PatchValue;
import dev.ysntrkc.focusflow.common.VersionMatch;
import dev.ysntrkc.focusflow.exception.BusinessRuleException;
import dev.ysntrkc.focusflow.exception.ResourceNotFoundException;
import dev.ysntrkc.focusflow.milestone.MilestoneReferences;
import dev.ysntrkc.focusflow.project.ProjectReferences;
import dev.ysntrkc.focusflow.session.FocusedTime;
import dev.ysntrkc.focusflow.tag.TagReferences;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class TaskService {
  private static final List<TaskStatus> ACTIVE =
      List.of(TaskStatus.INBOX, TaskStatus.TODO, TaskStatus.DOING, TaskStatus.WAITING);
  private final TaskRepository tasks;
  private final ProjectReferences projects;
  private final MilestoneReferences milestones;
  private final TagReferences tags;
  private final FocusedTime focusedTime;
  private final Clock clock;

  @Transactional(readOnly = true)
  public List<TaskResponse> list(UUID userId, List<TaskStatus> statuses, Instant since) {
    Collection<TaskStatus> filter = statuses == null || statuses.isEmpty() ? ACTIVE : statuses;
    List<Task> rows =
        since == null
            ? tasks.findByUserIdAndStatusInAndDeletedAtIsNullOrderByCreatedAtAscIdAsc(
                userId, filter)
            : tasks
                .findByUserIdAndStatusInAndCompletedAtGreaterThanEqualAndDeletedAtIsNullOrderByCreatedAtAscIdAsc(
                    userId, filter, since);
    Map<UUID, Long> focused = focusedTime.byTask(userId, rows.stream().map(Task::getId).toList());
    return rows.stream()
        .map(task -> TaskResponse.from(task, focused.getOrDefault(task.getId(), 0L)))
        .toList();
  }

  @Transactional(readOnly = true)
  public List<AssistantTask> pageForAssistant(
      UUID user,
      List<TaskStatus> statuses,
      UUID project,
      UUID tag,
      String title,
      Instant after,
      UUID afterId,
      int count) {
    var ids =
        tasks.assistantIds(
            user, statuses, project, tag, title, after, afterId, PageRequest.of(0, count));
    return readForAssistant(user, ids);
  }

  @Transactional(readOnly = true)
  public List<AssistantTask> readForAssistant(UUID user, List<UUID> ids) {
    if (ids.isEmpty()) {
      return List.of();
    }
    var rows =
        tasks.findByUserIdAndIdInAndDeletedAtIsNull(user, ids).stream()
            .collect(
                java.util.stream.Collectors.toMap(
                    Task::getId, java.util.function.Function.identity()));
    var totals = focusedTime.statsByTask(user, ids);
    return ids.stream()
        .map(rows::get)
        .filter(Objects::nonNull)
        .map(
            task -> {
              var stats = totals.get(task.getId());
              return new AssistantTask(
                  TaskResponse.from(task, stats == null ? 0 : stats.seconds()),
                  stats == null ? null : stats.lastFocusedAt());
            })
        .toList();
  }

  public record AssistantTask(TaskResponse task, Instant lastFocusedAt) {}

  @Transactional
  public TaskResponse create(UUID userId, CreateTaskRequest request) {
    boolean validTags = lockTags(userId, request.tagIds());
    Optional<UUID> milestoneProject = lockMilestone(userId, request.milestoneId());
    requireValidTags(validTags);
    var task = new Task();
    task.setId(request.id());
    task.setUserId(userId);
    assignProject(task, request.projectId());
    assignMilestone(task, request.milestoneId(), milestoneProject);
    task.setTitle(request.title());
    task.setNotes(request.notes());
    task.changeStatus(
        Objects.requireNonNullElse(request.status(), TaskStatus.INBOX), clock.instant());
    task.setNextStep(request.nextStep());
    task.setLink(request.link());
    task.setDueOn(request.dueOn());
    task.setFocusMinutes(request.focusMinutes());
    task.setEstimateMinutes(request.estimateMinutes());
    task.setResumeNote(request.resumeNote());
    task.setReturnLink(request.returnLink());
    task.setWaitingOn(request.waitingOn());
    task.setFollowUpOn(request.followUpOn());
    replaceLists(task, request.checklist(), request.tagIds());
    return TaskResponse.from(CreateConflict.onDuplicateId(() -> tasks.saveAndFlush(task)), 0);
  }

  @Transactional
  public TaskResponse update(UUID userId, UUID id, String version, UpdateTaskRequest request) {
    // Tag and milestone deletion lock the parent before any dependent task.
    boolean validTags = lockTags(userId, request.tagIds());
    UUID requestedMilestone = request.milestoneId() == null ? null : request.milestoneId().value();
    Optional<UUID> milestoneProject = lockMilestone(userId, requestedMilestone);
    Task task = require(userId, id);
    VersionMatch.require(version, task.getVersion());
    request.validatePatchValues();
    requireValidTags(validTags);
    apply(task, request, milestoneProject);
    task.advanceVersion();
    tasks.flush();
    return TaskResponse.from(task, focusedTime.byTask(userId, List.of(id)).getOrDefault(id, 0L));
  }

  @Transactional
  public void delete(UUID userId, UUID id, String version) {
    Task task = require(userId, id);
    VersionMatch.require(version, task.getVersion());
    task.delete(clock.instant());
  }

  private void apply(Task task, UpdateTaskRequest request, Optional<UUID> milestoneProject) {
    if (request.title() != null) {
      task.setTitle(request.title());
    }
    if (request.status() != null) {
      task.changeStatus(request.status(), clock.instant());
    }
    PatchValue.apply(request.notes(), task::setNotes);
    // Apply project first so milestone validation checks the resulting project.
    if (request.projectId() != null) {
      UUID previousProject = task.getProjectId();
      UUID nextProject = request.projectId().value();
      assignProject(task, nextProject);
      if (!Objects.equals(previousProject, nextProject) && request.milestoneId() == null) {
        task.setMilestoneId(null);
      }
    }
    PatchValue.apply(
        request.milestoneId(), milestoneId -> assignMilestone(task, milestoneId, milestoneProject));
    PatchValue.apply(request.nextStep(), task::setNextStep);
    PatchValue.apply(request.link(), task::setLink);
    PatchValue.apply(request.dueOn(), task::setDueOn);
    PatchValue.apply(request.focusMinutes(), task::setFocusMinutes);
    PatchValue.apply(request.estimateMinutes(), task::setEstimateMinutes);
    PatchValue.apply(request.resumeNote(), task::setResumeNote);
    PatchValue.apply(request.returnLink(), task::setReturnLink);
    PatchValue.apply(request.waitingOn(), task::setWaitingOn);
    PatchValue.apply(request.followUpOn(), task::setFollowUpOn);
    replaceLists(task, request.checklist(), request.tagIds());
  }

  private Optional<UUID> lockMilestone(UUID userId, UUID milestoneId) {
    if (milestoneId == null) {
      return Optional.empty();
    }
    return milestones.lockActiveProjectForShare(userId, milestoneId);
  }

  private void assignMilestone(Task task, UUID milestoneId, Optional<UUID> milestoneProject) {
    if (milestoneId == null) {
      task.setMilestoneId(null);
      return;
    }
    UUID projectId = task.getProjectId();
    if (projectId == null
        || milestoneProject.isEmpty()
        || !projectId.equals(milestoneProject.get())) {
      throw new BusinessRuleException("A milestone must belong to the task's project");
    }
    task.setMilestoneId(milestoneId);
  }

  private void replaceLists(Task task, List<ChecklistItem> checklist, List<UUID> tagIds) {
    if (checklist != null) {
      task.setChecklist(ChecklistItem.validated(checklist));
    }
    if (tagIds != null) {
      task.replaceTags(tagIds);
    }
  }

  private boolean lockTags(UUID userId, List<UUID> ids) {
    return ids == null || ids.isEmpty() || tags.lockAllActiveForShare(userId, ids);
  }

  private void requireValidTags(boolean valid) {
    if (!valid) {
      throw new BusinessRuleException("A task must contain distinct active tags belonging to you");
    }
  }

  private void assignProject(Task task, UUID projectId) {
    if (projectId != null) {
      projects.requireActive(task.getUserId(), projectId);
    }
    task.setProjectId(projectId);
  }

  private Task require(UUID userId, UUID id) {
    return tasks
        .findByUserIdAndIdAndDeletedAtIsNull(userId, id)
        .orElseThrow(() -> new ResourceNotFoundException("No such task"));
  }
}
