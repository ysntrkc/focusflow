package dev.ysntrkc.focusflow.config;

import java.time.Clock;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

import dev.ysntrkc.focusflow.apitoken.ApiTokenService;
import dev.ysntrkc.focusflow.security.IngestAuthenticationFilter;

@Configuration(proxyBeanMethods = false)
class IngestSecurityConfig {
  @Bean
  @Order(2)
  SecurityFilterChain ingestChain(
      HttpSecurity http,
      ApiTokenService personal,
      Clock clock,
      AuthenticationEntryPoint entryPoint,
      AccessDeniedHandler deniedHandler)
      throws Exception {
    return http.securityMatcher("/api/v1/ingest/**")
        .csrf(csrf -> csrf.disable())
        .sessionManagement(
            session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .exceptionHandling(
            handling ->
                handling.authenticationEntryPoint(entryPoint).accessDeniedHandler(deniedHandler))
        .authorizeHttpRequests(auth -> auth.anyRequest().authenticated())
        .addFilterBefore(
            new IngestAuthenticationFilter(personal, clock),
            UsernamePasswordAuthenticationFilter.class)
        .build();
  }
}
