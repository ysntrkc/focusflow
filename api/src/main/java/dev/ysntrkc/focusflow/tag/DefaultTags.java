package dev.ysntrkc.focusflow.tag;

import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import dev.ysntrkc.focusflow.common.UuidV7;
import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class DefaultTags {
  // Keep this palette in step with the V8 backfill.
  private static final List<DefaultTag> DEFAULTS =
      List.of(
          new DefaultTag("Yazım", "#3D3A8C"),
          new DefaultTag("Deney", "#C2486F"),
          new DefaultTag("Okuma", "#8C5A2E"),
          new DefaultTag("Kod", "#9C98F0"),
          new DefaultTag("İdari", "#5B5E72"));

  private final TagRepository tags;

  @Transactional(propagation = Propagation.MANDATORY)
  public void createFor(UUID userId) {
    for (DefaultTag preset : DEFAULTS) {
      var tag = new Tag();
      tag.setId(UuidV7.generate());
      tag.setUserId(userId);
      tag.setName(preset.name());
      tag.setColor(preset.color());
      tags.save(tag);
    }
  }

  private record DefaultTag(String name, String color) {}
}
