package dev.ysntrkc.focusflow.common;

import java.sql.SQLException;
import java.util.function.Supplier;

import org.springframework.dao.DataIntegrityViolationException;

import dev.ysntrkc.focusflow.exception.ConflictException;

public final class CreateConflict {
  private CreateConflict() {}

  public static <T> T onDuplicateId(Supplier<T> insert) {
    try {
      return insert.get();
    } catch (DataIntegrityViolationException e) {
      if (e.getMostSpecificCause() instanceof SQLException sql
          && "23505".equals(sql.getSQLState())) {
        throw new ConflictException("The id is already in use");
      }
      throw e;
    }
  }
}
