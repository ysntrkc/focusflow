package dev.ysntrkc.focusflow.config;

import java.time.Clock;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

import dev.ysntrkc.focusflow.apitoken.ApiTokenService;
import dev.ysntrkc.focusflow.oauth.OAuthProperties;
import dev.ysntrkc.focusflow.oauth.OAuthTokenStore;
import dev.ysntrkc.focusflow.security.McpAuthenticationFilter;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(OAuthProperties.class)
class McpSecurityConfig {
  @Bean
  @Order(1)
  SecurityFilterChain mcpChain(
      HttpSecurity http,
      OAuthProperties properties,
      ApiTokenService personal,
      OAuthTokenStore oauth,
      Clock clock)
      throws Exception {
    return http.securityMatcher(OAuthProperties.MCP)
        .csrf(csrf -> csrf.disable())
        .sessionManagement(
            session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .exceptionHandling(
            exceptions ->
                exceptions.authenticationEntryPoint(
                    (request, response, failure) ->
                        McpAuthenticationFilter.challenge(response, properties)))
        .authorizeHttpRequests(
            auth ->
                auth.requestMatchers(HttpMethod.POST, OAuthProperties.MCP)
                    .authenticated()
                    .anyRequest()
                    .permitAll())
        .addFilterBefore(
            new McpAuthenticationFilter(properties, personal, oauth, clock),
            UsernamePasswordAuthenticationFilter.class)
        .build();
  }
}
