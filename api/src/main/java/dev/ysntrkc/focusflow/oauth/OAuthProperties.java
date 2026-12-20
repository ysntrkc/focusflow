package dev.ysntrkc.focusflow.oauth;

import java.net.URI;
import java.time.Duration;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app")
public record OAuthProperties(URI publicUrl, OAuth oauth) {
  public static final String PROTECTED_METADATA = "/.well-known/oauth-protected-resource";
  public static final String AUTHORIZATION_METADATA = "/.well-known/oauth-authorization-server";
  public static final String MCP = "/mcp";

  public OAuthProperties {
    if (publicUrl == null
        || !safeWebUri(publicUrl)
        || publicUrl.getRawQuery() != null
        || !publicUrl.getRawPath().isEmpty()) {
      throw new IllegalArgumentException(
          "app.public-url must be an HTTPS origin or HTTP loopback origin");
    }
  }

  public String issuer() {
    return publicUrl.toString();
  }

  public String resource() {
    return issuer() + MCP;
  }

  static boolean safeWebUri(URI uri) {
    return uri.getHost() != null
        && uri.getRawUserInfo() == null
        && uri.getRawFragment() == null
        && ("https".equals(uri.getScheme()) || RedirectUris.isLoopback(uri))
        && uri.getPort() != 0
        && uri.getPort() <= 65535;
  }

  public record OAuth(List<Client> clients, Duration accessTtl, Duration refreshTtl) {
    public OAuth {
      clients = List.copyOf(clients);
      for (Client client : clients) {
        URI uri = URI.create(client.id());
        if (!"https".equals(uri.getScheme()) || !safeWebUri(uri) || client.name().isBlank()) {
          throw new IllegalArgumentException(
              "OAuth client IDs must be HTTPS metadata document URLs");
        }
      }
      if (accessTtl.isNegative() || accessTtl.isZero() || refreshTtl.compareTo(accessTtl) < 0) {
        throw new IllegalArgumentException("OAuth token lifetimes are invalid");
      }
    }
  }

  public record Client(String id, String name) {}
}
