package dev.ysntrkc.focusflow.tag;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class TagReferences {
  private final TagRepository tags;

  @Transactional(propagation = Propagation.MANDATORY)
  public boolean lockAllActiveForShare(UUID userId, List<UUID> tagIds) {
    if (tagIds.isEmpty()) {
      return true;
    }
    var ids = new HashSet<>(tagIds);
    return ids.size() == tagIds.size() && tags.lockActiveIds(userId, ids).size() == ids.size();
  }

  public Map<UUID, String> names(UUID userId, Collection<UUID> ids) {
    return tags.findByUserIdAndIdInAndDeletedAtIsNull(userId, ids).stream()
        .collect(Collectors.toMap(Tag::getId, Tag::getName));
  }
}
