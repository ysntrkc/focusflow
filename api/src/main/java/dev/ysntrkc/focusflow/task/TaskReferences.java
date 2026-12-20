package dev.ysntrkc.focusflow.task;

import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import dev.ysntrkc.focusflow.common.PatchValue;
import dev.ysntrkc.focusflow.exception.ResourceNotFoundException;
import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class TaskReferences {
  private final TaskRepository tasks;

  @Transactional(
      propagation = Propagation.MANDATORY,
      noRollbackFor = ResourceNotFoundException.class)
  public void requireActiveForShare(UUID userId, UUID id) {
    if (tasks.lockActiveIds(userId, Set.of(id)).isEmpty()) {
      throw new ResourceNotFoundException("No such task");
    }
  }

  @Transactional(propagation = Propagation.MANDATORY)
  public boolean lockAllActiveForShare(UUID userId, Set<UUID> ids) {
    return ids.isEmpty() || tasks.lockActiveIds(userId, ids).size() == ids.size();
  }

  @Transactional(propagation = Propagation.MANDATORY)
  public Set<UUID> lockActiveForShare(UUID userId, Set<UUID> ids) {
    return ids.isEmpty() ? Set.of() : Set.copyOf(tasks.lockActiveIds(userId, ids));
  }

  @Transactional(propagation = Propagation.MANDATORY)
  public void copySessionNotes(
      UUID userId, UUID taskId, PatchValue<String> resumeNote, PatchValue<String> returnLink) {
    tasks
        .findByUserIdAndIdAndDeletedAtIsNull(userId, taskId)
        .ifPresent(
            task -> {
              PatchValue.apply(resumeNote, task::setResumeNote);
              PatchValue.apply(returnLink, task::setReturnLink);
              task.advanceVersion();
            });
  }
}
