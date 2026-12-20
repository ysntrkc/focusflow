package dev.ysntrkc.focusflow.security;

import java.io.IOException;
import java.util.List;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.web.filter.OncePerRequestFilter;

import dev.ysntrkc.focusflow.exception.UnauthenticatedException;
import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor
public class JwtAuthenticationFilter extends OncePerRequestFilter {
  private static final String PREFIX = "Bearer ";
  private final JwtService jwtService;
  private final AuthenticationEntryPoint entryPoint;

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    String header = request.getHeader("Authorization");
    if (SecurityContextHolder.getContext().getAuthentication() == null
        && header != null
        && header.regionMatches(true, 0, PREFIX, 0, PREFIX.length())) {
      String token = header.substring(PREFIX.length());
      if (token.startsWith("ff_")
          && request.getRequestURI().startsWith(request.getContextPath() + "/api/")) {
        entryPoint.commence(request, response, new BadCredentialsException("JWT required"));
        return;
      }
      authenticate(token);
    }
    chain.doFilter(request, response);
  }

  private void authenticate(String token) {
    try {
      CurrentUser user = jwtService.parse(token);
      var authority = new SimpleGrantedAuthority("ROLE_" + user.role().name());
      var authentication =
          UsernamePasswordAuthenticationToken.authenticated(user, null, List.of(authority));
      SecurityContextHolder.getContext().setAuthentication(authentication);
    } catch (UnauthenticatedException e) {
      SecurityContextHolder.clearContext();
    }
  }
}
