package dev.ysntrkc.focusflow;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration;

@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
public class FocusFlowApplication {
  public static void main(String[] args) {
    SpringApplication.run(FocusFlowApplication.class, args);
  }
}
