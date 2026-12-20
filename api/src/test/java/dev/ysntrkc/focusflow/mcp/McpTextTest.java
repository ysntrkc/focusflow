package dev.ysntrkc.focusflow.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class McpTextTest {

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      value = {
        "See [draft](https://overleaf.com/project/thesis_(v2)/read/SECRET) now | See draft now",
        "[notes](file:///Users/y/Thesis_(2026)/private.pdf) | notes",
        "[plain](https://example.org/a) and more | plain and more"
      })
  void should_removeTheWholeDestination_when_aMarkdownLinkHasParentheses(
      String note, String expected) {
    assertThat(McpText.withoutLinks(note)).isEqualTo(expected);
  }
}
