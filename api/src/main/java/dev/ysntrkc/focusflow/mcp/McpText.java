package dev.ysntrkc.focusflow.mcp;

import java.util.regex.Pattern;

final class McpText {
  private static final Pattern MARKDOWN_LINK =
      // One level of balanced parentheses, so "(…/thesis_(v2)/secret)" is removed whole.
      Pattern.compile("!?\\[([^\\[\\]\\r\\n]*)]\\((?:[^()\\[\\r\\n]|\\([^()\\r\\n]*\\))*\\)");
  private static final Pattern LINK_DEFINITION =
      Pattern.compile("(?m)^ {0,3}\\[[^\\]\\r\\n]+]:[^\\r\\n]*");
  private static final Pattern URL =
      Pattern.compile(
          "(?i)(?<![\\w@])(?:[a-z][a-z0-9+.-]*://|(?:mailto|tel|data|file|obsidian|javascript):|www\\.|//)[^\\s<>\"'`]+");
  private static final Pattern LOCAL_PATH =
      Pattern.compile("(?<![\\w:/])(?:(?:~|\\.{1,2})?/|[A-Za-z]:[\\\\/]|\\\\\\\\)[^\\s<>\"'`]+");

  private static final String LINK_PLACEHOLDER = "[link omitted]";
  private static final String PATH_PLACEHOLDER = "[path omitted]";

  private McpText() {}

  /** Whether an assistant sees less than the stored text, so replacing it would lose something. */
  static boolean hidesPart(String value) {
    return value != null && !value.equals(withoutLinks(value));
  }

  static boolean hasPlaceholder(String value) {
    return value.contains(LINK_PLACEHOLDER) || value.contains(PATH_PLACEHOLDER);
  }

  static String withoutLinks(String value) {
    if (value == null) {
      return null;
    }
    String text = MARKDOWN_LINK.matcher(value).replaceAll("$1");
    text = LINK_DEFINITION.matcher(text).replaceAll("");
    text = URL.matcher(text).replaceAll(LINK_PLACEHOLDER);
    return LOCAL_PATH.matcher(text).replaceAll(PATH_PLACEHOLDER);
  }
}
