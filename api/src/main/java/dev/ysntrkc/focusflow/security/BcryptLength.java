package dev.ysntrkc.focusflow.security;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.nio.charset.StandardCharsets;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;

@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.FIELD, ElementType.METHOD, ElementType.PARAMETER, ElementType.TYPE_USE})
@Constraint(validatedBy = BcryptLength.Validator.class)
public @interface BcryptLength {
  String message() default "must be at most 72 UTF-8 bytes";

  Class<?>[] groups() default {};

  Class<? extends Payload>[] payload() default {};

  final class Validator implements ConstraintValidator<BcryptLength, String> {
    @Override
    public boolean isValid(String value, ConstraintValidatorContext context) {
      return value == null || fits(value);
    }

    public static boolean fits(String value) {
      return value.length() <= 72 && value.getBytes(StandardCharsets.UTF_8).length <= 72;
    }
  }
}
