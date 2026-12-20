package dev.ysntrkc.focusflow.config;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

import org.springframework.context.annotation.Import;

import dev.ysntrkc.focusflow.exception.SecurityProblemResponses;

@Retention(RetentionPolicy.RUNTIME)
@Import({SecurityConfig.class, SecurityProblemResponses.class})
public @interface WithApiSecurity {}
