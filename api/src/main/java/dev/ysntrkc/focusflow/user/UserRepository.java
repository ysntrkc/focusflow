package dev.ysntrkc.focusflow.user;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UserRepository extends JpaRepository<User, UUID> {
  // Cast the parameter so PostgreSQL uses citext equality for both sides.
  @Query(value = "SELECT * FROM users WHERE email = CAST(:email AS citext)", nativeQuery = true)
  Optional<User> findByEmail(@Param("email") String email);

  // The scalar read observes the database even if the entity is already loaded.
  @Query("SELECT u.passwordHash FROM User u WHERE u.id = :id")
  Optional<String> findPasswordHashById(@Param("id") UUID id);

  boolean existsBy();

  @Query(value = "SELECT pg_advisory_xact_lock(8575310)", nativeQuery = true)
  void lockBootstrap();
}
