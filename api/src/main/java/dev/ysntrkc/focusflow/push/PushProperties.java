package dev.ysntrkc.focusflow.push;

import java.net.URI;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Paths rather than contents: the key stays in one file that only the service can read. */
@ConfigurationProperties("app.push")
record PushProperties(String serviceAccount, String clientConfig, URI fcmUrl) {}
