package dev.ysntrkc.focusflow.timer;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.AsyncHandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration(proxyBeanMethods = false)
class EventStreamConfig implements WebMvcConfigurer {
  private static final String START_WRITER = EventStreamConfig.class.getName() + ".startWriter";

  static void startWhenReady(HttpServletRequest request, Runnable start) {
    request.setAttribute(START_WRITER, start);
  }

  @Override
  public void addInterceptors(InterceptorRegistry registry) {
    registry
        .addInterceptor(
            new AsyncHandlerInterceptor() {
              @Override
              public void afterConcurrentHandlingStarted(
                  HttpServletRequest request, HttpServletResponse response, Object handler) {
                // Spring buffers sends made before it initializes the emitter.
                if (request.getAttribute(START_WRITER) instanceof Runnable start) {
                  request.removeAttribute(START_WRITER);
                  start.run();
                }
              }
            })
        .addPathPatterns("/api/v1/events");
  }
}
