package dev.ysntrkc.focusflow.project;

import java.time.Clock;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import dev.ysntrkc.focusflow.common.CreateConflict;
import dev.ysntrkc.focusflow.common.VersionMatch;
import dev.ysntrkc.focusflow.exception.BusinessRuleException;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class ProjectService {
  private final ProjectRepository projects;
  private final ProjectReferences references;
  private final Clock clock;

  @Transactional(readOnly = true)
  public List<ProjectResponse> list(UUID userId) {
    return projects.findByUserIdAndDeletedAtIsNullOrderByCreatedAtAscIdAsc(userId).stream()
        .map(ProjectResponse::from)
        .toList();
  }

  @Transactional
  public ProjectResponse create(UUID userId, CreateProjectRequest request) {
    var project = new Project();
    project.setId(request.id());
    project.setUserId(userId);
    project.setName(request.name());
    project.setColor(request.color());
    return ProjectResponse.from(CreateConflict.onDuplicateId(() -> projects.saveAndFlush(project)));
  }

  @Transactional
  public ProjectResponse update(
      UUID userId, UUID id, String version, UpdateProjectRequest request) {
    Project project = references.lock(userId, id);
    VersionMatch.require(version, project.getVersion());
    if (request.name() != null) {
      project.setName(request.name());
    }
    if (request.color() != null) {
      project.setColor(request.color());
    }
    if (request.archived() != null) {
      project.setArchived(request.archived());
    }
    project.advanceVersion();
    projects.flush();
    return ProjectResponse.from(project);
  }

  @Transactional
  public void delete(UUID userId, UUID id, String version) {
    Project project = references.lock(userId, id);
    VersionMatch.require(version, project.getVersion());
    if (projects.hasTasks(userId, id)) {
      throw new BusinessRuleException("Archive a project while tasks still reference it");
    }
    if (projects.hasMilestones(userId, id)) {
      throw new BusinessRuleException(
          "Archive a project or delete its milestones before deleting it");
    }
    project.delete(clock.instant());
  }
}
