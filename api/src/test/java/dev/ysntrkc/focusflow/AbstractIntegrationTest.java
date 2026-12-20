package dev.ysntrkc.focusflow;

import java.util.Base64;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;

import io.jsonwebtoken.Jwts;

@SpringBootTest
// No result printing: the printer reads response headers while an event-stream writer thread may
// still be adding them, and MockHttpServletResponse is not thread-safe (flaky NPE in
// TimerJourneyIT).
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@ActiveProfiles("test")
public abstract class AbstractIntegrationTest {
  private static final String SECRET =
      Base64.getEncoder().encodeToString(Jwts.SIG.HS512.key().build().getEncoded());

  @DynamicPropertySource
  static void configure(DynamicPropertyRegistry properties) {
    properties.add("app.jwt.secret", () -> SECRET);
    properties.add("app.public-url", () -> "https://focusflow.example");
    properties.add("app.auth.bootstrap-invite-code", () -> "integration-bootstrap");
    properties.add("app.auth.client-attempts", () -> "20");
    properties.add("app.auth.account-attempts", () -> "100");
  }

  @ServiceConnection
  static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18-alpine");
}
