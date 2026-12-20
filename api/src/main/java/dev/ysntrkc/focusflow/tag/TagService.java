package dev.ysntrkc.focusflow.tag;

import java.time.Clock;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import dev.ysntrkc.focusflow.common.CreateConflict;
import dev.ysntrkc.focusflow.common.VersionMatch;
import dev.ysntrkc.focusflow.exception.ConflictException;
import dev.ysntrkc.focusflow.exception.ResourceNotFoundException;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class TagService {
  private final TagRepository tags;
  private final Clock clock;

  @Transactional(readOnly = true)
  public List<TagResponse> list(UUID userId) {
    return tags.findByUserIdAndDeletedAtIsNullOrderByCreatedAtAscIdAsc(userId).stream()
        .map(TagResponse::from)
        .toList();
  }

  @Transactional
  public TagResponse create(UUID userId, CreateTagRequest request) {
    var tag = new Tag();
    tag.setId(request.id());
    tag.setUserId(userId);
    tag.setName(request.name());
    tag.setColor(request.color());
    return TagResponse.from(
        CreateConflict.onDuplicateId(() -> requireUniqueName(() -> tags.saveAndFlush(tag))));
  }

  @Transactional
  public TagResponse update(UUID userId, UUID id, String version, UpdateTagRequest request) {
    Tag tag = require(userId, id);
    VersionMatch.require(version, tag.getVersion());
    if (request.name() != null) {
      tag.setName(request.name());
    }
    if (request.color() != null) {
      tag.setColor(request.color());
    }
    tag.advanceVersion();
    return requireUniqueName(
        () -> {
          tags.flush();
          return TagResponse.from(tag);
        });
  }

  @Transactional
  public void delete(UUID userId, UUID id, String version) {
    Tag tag = require(userId, id);
    VersionMatch.require(version, tag.getVersion());
    var at = clock.instant();
    // Match task updates' lock order. Hold task locks before changing their links or versions.
    tags.lockLinkedTasks(userId, id);
    tags.advanceLinkedTasks(userId, id, at);
    tags.removeLinks(id);
    tag.delete(at);
  }

  private Tag require(UUID userId, UUID id) {
    return tags.findByUserIdAndIdAndDeletedAtIsNull(userId, id)
        .orElseThrow(() -> new ResourceNotFoundException("No such tag"));
  }

  private static <T> T requireUniqueName(Supplier<T> operation) {
    try {
      return operation.get();
    } catch (DataIntegrityViolationException e) {
      if (e.getCause() instanceof ConstraintViolationException violation
          && "idx_tags_active_user_name".equals(violation.getConstraintName())) {
        throw new ConflictException("The tag name is already in use");
      }
      throw e;
    }
  }
}
