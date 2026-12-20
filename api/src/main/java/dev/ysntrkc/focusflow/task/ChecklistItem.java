package dev.ysntrkc.focusflow.task;

import java.util.HashSet;
import java.util.List;
import java.util.UUID;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import dev.ysntrkc.focusflow.exception.FieldViolationException;
import tools.jackson.core.JsonParser;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.annotation.JsonDeserialize;
import tools.jackson.databind.deser.std.StdDeserializer;

public record ChecklistItem(
    @NotNull UUID id,
    @NotBlank @Size(max = 200) String text,
    @NotNull @JsonDeserialize(using = ChecklistItem.DoneDeserializer.class) Boolean done) {
  static List<ChecklistItem> validated(List<ChecklistItem> items) {
    var ids = new HashSet<UUID>();
    if (items.stream().anyMatch(item -> !ids.add(item.id()))) {
      throw new FieldViolationException("checklist", "must contain distinct item ids");
    }
    return List.copyOf(items);
  }

  static class DoneDeserializer extends StdDeserializer<Boolean> {
    DoneDeserializer() {
      super(Boolean.class);
    }

    @Override
    public Boolean deserialize(JsonParser parser, DeserializationContext context) {
      return switch (parser.currentToken()) {
        case VALUE_TRUE -> true;
        case VALUE_FALSE -> false;
        default -> context.reportInputMismatch(Boolean.class, "Checklist done must be a boolean");
      };
    }
  }
}
