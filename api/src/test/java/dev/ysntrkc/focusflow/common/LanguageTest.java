package dev.ysntrkc.focusflow.common;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class LanguageTest {
  @ParameterizedTest
  @CsvSource(
      nullValues = "-",
      value = {"en, EN", "EN, EN", "tr, TR", "de, TR", "'', TR", "-, TR"})
  void should_useTurkish_when_theHeaderDoesNotAskForEnglish(String header, Language expected) {
    assertThat(Language.fromHeader(header)).isEqualTo(expected);
  }
}
