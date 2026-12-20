package dev.ysntrkc.focusflow.project;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import dev.ysntrkc.focusflow.common.UuidV7;
import dev.ysntrkc.focusflow.exception.BusinessRuleException;
import dev.ysntrkc.focusflow.exception.ConflictException;

@ExtendWith(MockitoExtension.class)
class ProjectServiceTest {
  @Mock private ProjectRepository projects;
  @Mock private ProjectReferences references;

  @Test
  void should_checkVersionBeforeCheckingReferences_when_deletingAStaleProject() {
    // Given
    var user = UuidV7.generate();
    var id = UuidV7.generate();
    var project = new Project();
    project.setVersion(2);
    given(references.lock(user, id)).willReturn(project);

    // When / Then
    assertThatThrownBy(() -> service().delete(user, id, "1")).isInstanceOf(ConflictException.class);
    then(projects).shouldHaveNoInteractions();
  }

  @Test
  void should_requireArchiving_when_liveTasksStillUseTheProject() {
    // Given
    var user = UuidV7.generate();
    var id = UuidV7.generate();
    given(references.lock(user, id)).willReturn(new Project());
    given(projects.hasTasks(user, id)).willReturn(true);

    // When / Then
    assertThatThrownBy(() -> service().delete(user, id, "0"))
        .isInstanceOf(BusinessRuleException.class);
  }

  @Test
  void should_requireArchivingOrDeletingMilestones_when_liveMilestonesStillUseTheProject() {
    // Given
    var user = UuidV7.generate();
    var id = UuidV7.generate();
    given(references.lock(user, id)).willReturn(new Project());
    given(projects.hasTasks(user, id)).willReturn(false);
    given(projects.hasMilestones(user, id)).willReturn(true);

    // When / Then
    assertThatThrownBy(() -> service().delete(user, id, "0"))
        .isInstanceOf(BusinessRuleException.class);
  }

  private ProjectService service() {
    return new ProjectService(projects, references, Clock.fixed(Instant.EPOCH, ZoneOffset.UTC));
  }
}
