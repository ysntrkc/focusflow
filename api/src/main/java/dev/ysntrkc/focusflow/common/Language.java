package dev.ysntrkc.focusflow.common;

/**
 * The language of server-written text (design §6.7). Clients send the interface language in {@link
 * #HEADER} on the calls that return such text. It is not {@code Accept-Language}: browsers and web
 * views fill that from the operating system, which would override the language chosen in the app.
 */
public enum Language {
  TR,
  EN;

  public static final String HEADER = "X-Interface-Language";

  /** Turkish unless the header asks for English, so older clients keep the text they had. */
  public static Language fromHeader(String value) {
    return value != null && "en".equalsIgnoreCase(value.strip()) ? EN : TR;
  }

  public String pick(String turkish, String english) {
    return this == EN ? english : turkish;
  }

  /** The group for focus time on tasks without a project. */
  public String noProject() {
    return pick("Projesiz", "No project");
  }
}
