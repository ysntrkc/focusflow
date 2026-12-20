package dev.ysntrkc.focusflow.tag;

import java.util.UUID;

public record TagResponse(UUID id, String name, String color, long version) {

  static TagResponse from(Tag tag) {
    return new TagResponse(tag.getId(), tag.getName(), tag.getColor(), tag.getVersion());
  }
}
