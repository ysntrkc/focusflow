package dev.ysntrkc.focusflow.common;

import java.util.function.Consumer;

import tools.jackson.core.JsonParser;
import tools.jackson.databind.BeanProperty;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.JavaType;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.annotation.JsonDeserialize;
import tools.jackson.databind.deser.std.StdDeserializer;

/** A nullable PATCH field. A missing property is represented by a null wrapper. */
@JsonDeserialize(using = PatchValue.Deserializer.class)
public record PatchValue<T>(T value) {

  public static <T> void apply(PatchValue<T> patch, Consumer<T> setter) {
    if (patch != null) {
      setter.accept(patch.value());
    }
  }

  static class Deserializer extends StdDeserializer<PatchValue<?>> {
    private final JavaType contentType;

    Deserializer() {
      this(null);
    }

    private Deserializer(JavaType contentType) {
      super(PatchValue.class);
      this.contentType = contentType;
    }

    @Override
    public ValueDeserializer<?> createContextual(
        DeserializationContext context, BeanProperty property) {
      return new Deserializer(property.getType().containedTypeOrUnknown(0));
    }

    @Override
    public PatchValue<?> deserialize(JsonParser parser, DeserializationContext context) {
      return new PatchValue<>(context.readValue(parser, contentType));
    }

    @Override
    public PatchValue<?> getNullValue(DeserializationContext context) {
      return new PatchValue<>(null);
    }

    @Override
    public PatchValue<?> getAbsentValue(DeserializationContext context) {
      return null;
    }
  }
}
