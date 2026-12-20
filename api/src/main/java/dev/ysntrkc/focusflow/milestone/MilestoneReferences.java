package dev.ysntrkc.focusflow.milestone;

import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class MilestoneReferences {
  private final MilestoneRepository milestones;

  @Transactional(propagation = Propagation.MANDATORY)
  public Optional<UUID> lockActiveProjectForShare(UUID userId, UUID milestoneId) {
    return milestones.lockActiveProjectId(userId, milestoneId);
  }
}
