package dev.ysntrkc.focusflow.config;

import java.util.Arrays;
import java.util.Set;

import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

@Configuration(proxyBeanMethods = false)
class ProfileGuard {
  @Bean
  static BeanFactoryPostProcessor requireActiveProfile(Environment environment) {
    return factory -> {
      if (Arrays.stream(environment.getActiveProfiles())
          .noneMatch(Set.of("dev", "test", "prod")::contains)) {
        throw new IllegalStateException(
            "No supported active Spring profile. Set SPRING_PROFILES_ACTIVE to dev, test, or prod.");
      }
    };
  }
}
