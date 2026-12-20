package dev.ysntrkc.focusflow.common;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.UUID;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;

@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.TYPE_USE})
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = ClientId.Validator.class)
public @interface ClientId {
  String message() default "must be a UUIDv7";

  Class<?>[] groups() default {};

  Class<? extends Payload>[] payload() default {};

  class Validator implements ConstraintValidator<ClientId, UUID> {
    @Override
    public boolean isValid(UUID value, ConstraintValidatorContext context) {
      return value == null || (value.version() == 7 && value.variant() == 2);
    }
  }
}
