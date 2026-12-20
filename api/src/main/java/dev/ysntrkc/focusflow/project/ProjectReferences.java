package dev.ysntrkc.focusflow.project;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import dev.ysntrkc.focusflow.exception.BusinessRuleException;
import dev.ysntrkc.focusflow.exception.ResourceNotFoundException;
import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class ProjectReferences {
  private final ProjectRepository projects;

  // Hold the same lock as deletion until the task assignment commits.
  @Transactional(propagation = Propagation.MANDATORY)
  public void requireActive(UUID userId, UUID id) {
    lock(userId, id);
  }

  public boolean existsActive(UUID userId, UUID id) {
    return projects.existsByUserIdAndIdAndDeletedAtIsNull(userId, id);
  }

  @Transactional(propagation = Propagation.MANDATORY)
  public UUID resolveActiveByName(UUID userId, String name) {
    if (name == null || name.isBlank()) {
      throw new BusinessRuleException("Project name must not be blank");
    }
    var matches = projects.findActiveIdsByNameForShare(userId, name);
    if (matches.isEmpty()) {
      throw new BusinessRuleException("No active project matches that name");
    }
    if (matches.size() > 1) {
      throw new BusinessRuleException("Project name matches multiple active projects");
    }
    return matches.getFirst();
  }

  public Map<UUID, String> names(UUID userId, Collection<UUID> ids) {
    return projects.findByUserIdAndIdIn(userId, ids).stream()
        .collect(Collectors.toMap(Project::getId, Project::getName));
  }

  Project lock(UUID userId, UUID id) {
    return projects
        .findByUserIdAndIdAndDeletedAtIsNull(userId, id)
        .orElseThrow(() -> new ResourceNotFoundException("No such project"));
  }
}
