package dev.ysntrkc.focusflow.config;

import java.time.Clock;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;

import jakarta.servlet.DispatcherType;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.AndRequestMatcher;
import org.springframework.security.web.util.matcher.DispatcherTypeRequestMatcher;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import dev.ysntrkc.focusflow.common.Language;
import dev.ysntrkc.focusflow.security.JwtAuthenticationFilter;
import dev.ysntrkc.focusflow.security.JwtService;
import io.jsonwebtoken.Jwts;

@Configuration(proxyBeanMethods = false)
@EnableWebSecurity
class SecurityConfig {

  @Bean
  @Order(3)
  SecurityFilterChain filterChain(
      HttpSecurity http,
      Environment environment,
      AuthenticationEntryPoint entryPoint,
      AccessDeniedHandler deniedHandler,
      JwtService jwt)
      throws Exception {
    return http.csrf(csrf -> csrf.disable())
        .cors(Customizer.withDefaults())
        .sessionManagement(
            session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .exceptionHandling(
            handling ->
                handling.authenticationEntryPoint(entryPoint).accessDeniedHandler(deniedHandler))
        .authorizeHttpRequests(
            auth -> {
              auth.dispatcherTypeMatchers(DispatcherType.ERROR).permitAll();
              auth.requestMatchers(
                      new AndRequestMatcher(
                          new DispatcherTypeRequestMatcher(DispatcherType.ASYNC),
                          PathPatternRequestMatcher.withDefaults()
                              .matcher(HttpMethod.GET, "/api/v1/events")))
                  .permitAll();
              auth.requestMatchers(
                      HttpMethod.GET,
                      "/api/v1/health",
                      "/api/v1/oauth/authorize",
                      "/.well-known/oauth-authorization-server",
                      "/.well-known/oauth-protected-resource",
                      "/.well-known/oauth-protected-resource/mcp")
                  .permitAll();
              auth.requestMatchers(
                      HttpMethod.POST,
                      "/api/v1/auth/register",
                      "/api/v1/auth/login",
                      "/api/v1/auth/refresh",
                      "/api/v1/oauth/token")
                  .permitAll();
              if (!environment.matchesProfiles("prod")
                  && environment.matchesProfiles("dev", "test")) {
                auth.requestMatchers(
                        "/v3/api-docs", "/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html")
                    .permitAll();
              }
              auth.requestMatchers("/api/v1/invites", "/api/v1/invites/**").hasRole("ADMIN");
              auth.anyRequest().authenticated();
            })
        .addFilterBefore(
            new JwtAuthenticationFilter(jwt, entryPoint),
            UsernamePasswordAuthenticationFilter.class)
        .build();
  }

  @Bean
  UrlBasedCorsConfigurationSource corsConfigurationSource(
      @Value("${app.cors.allowed-origins:}") String configuredOrigins) {
    var configuration = new CorsConfiguration();
    configuration.setAllowedOrigins(
        Arrays.stream(configuredOrigins.split(","))
            .map(String::trim)
            .filter(origin -> !origin.isEmpty())
            .toList());
    configuration.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE"));
    configuration.setAllowedHeaders(
        List.of(
            "Authorization",
            "Content-Type",
            "If-Match",
            Language.HEADER,
            "X-Refresh-Transport",
            "X-Request-Id"));
    configuration.setExposedHeaders(List.of("Location", "Retry-After", "X-Request-Id"));
    configuration.setAllowCredentials(false);
    var source = new UrlBasedCorsConfigurationSource();
    source.registerCorsConfiguration("/api/v1/**", configuration);
    return source;
  }

  @Bean
  PasswordEncoder passwordEncoder() {
    return new BCryptPasswordEncoder(12);
  }

  @Bean
  JwtService jwtService(
      Clock clock, Environment environment, @Value("${app.jwt.secret:}") String secret) {
    if (secret.isBlank()
        && environment.matchesProfiles("dev")
        && !environment.matchesProfiles("prod")) {
      secret = Base64.getEncoder().encodeToString(Jwts.SIG.HS512.key().build().getEncoded());
    }
    return new JwtService(clock, secret);
  }
}
