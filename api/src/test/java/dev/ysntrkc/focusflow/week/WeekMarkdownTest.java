package dev.ysntrkc.focusflow.week;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import dev.ysntrkc.focusflow.common.Language;
import dev.ysntrkc.focusflow.task.WeekTasks.DoneTask;
import dev.ysntrkc.focusflow.task.WeekTasks.ResumeNote;
import dev.ysntrkc.focusflow.task.WeekTasks.WaitingTask;
import dev.ysntrkc.focusflow.week.WeekResponse.ProjectTime;
import dev.ysntrkc.focusflow.week.WeekResponse.ProjectWords;
import dev.ysntrkc.focusflow.week.WeekResponse.TagTime;

class WeekMarkdownTest {
  private static final WeekMarkdown TURKISH = new WeekMarkdown(Language.TR);
  private static final WeekMarkdown ENGLISH = new WeekMarkdown(Language.EN);

  @ParameterizedTest
  @CsvSource({"0, 0 dk", "59, 0 dk", "2400, 40 dk", "21600, 6 sa", "45059, 12 sa 30 dk"})
  void should_formatDurations_when_renderingWholeMinutes(long seconds, String formatted) {
    assertThat(TURKISH.duration(seconds)).isEqualTo(formatted);
  }

  @Test
  void should_renderTurkishDatesAndEveryPopulatedSection_when_theWeekHasActivity() {
    var id = UUID.randomUUID();
    String markdown =
        TURKISH.render(
            LocalDate.parse("2026-12-14"),
            45000,
            36000,
            List.of(new ProjectTime(id, "Tez", 33000), new ProjectTime(null, "Projesiz", 2400)),
            List.of(new TagTime(id, "Yazım", 21600)),
            List.of(
                new DoneTask(
                    id, "Bölüm 3.2: ilgili çalışmaları yeniden yaz", Instant.EPOCH, null, 0L)),
            List.of(
                new WaitingTask(
                    id, "Bölüm 2", "Danışman geri bildirimi", LocalDate.parse("2026-12-21"))),
            List.of(
                new ResumeNote(id, "Bölüm 3.2", "2. paragrafın ortasında", "https://example.org")));
    assertThat(markdown)
        .isEqualTo(
            """
        ## Hafta 51 (14–20 Aralık 2026)

        Odak: 12 sa 30 dk (hedef 10 sa)

        ### Projeler
        - Tez: 9 sa 10 dk
        - Projesiz: 40 dk

        ### Etiketler
        - Yazım: 6 sa

        ### Biten görevler
        - Bölüm 3\\.2\\: ilgili çalışmaları yeniden yaz

        ### Beklenenler
        - Danışman geri bildirimi (Bölüm 2), takip: 21 Aralık

        ### Kaldığım yerler
        - Bölüm 3\\.2: 2\\. paragrafın ortasında ([bağlantı](https://example.org))
        """);
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      value = {
        "javascript&#58;example | javascript\\&\\#58\\;example",
        "https&#58;//example.org | https\\&\\#58\\;\\/\\/example\\.org",
        "//example.org | \\/\\/example\\.org",
        "relative/path | relative\\/path",
        "file:///tmp/notes | file\\:\\/\\/\\/tmp\\/notes",
        "https:opaque | https\\:opaque"
      })
  void should_renderOnlyText_when_theReturnLinkIsNotAnAbsoluteHttpUrl(String link, String escaped) {
    assertThat(renderNote(link)).endsWith("- Draft (" + escaped + ")\n");
  }

  @Test
  void should_escapeAmpersands_when_theReturnLinkIsAbsoluteHttps() {
    String formatted = "[bağlantı](https://example.org/?a=1&amp;b=2)";
    assertThat(renderNote("https://example.org/?a=1&b=2")).contains(formatted);
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      value = {
        "### Başka bölüm | \\#\\#\\# Başka bölüm",
        "--- | \\-\\-\\-",
        "- liste | \\- liste",
        "+ liste | \\+ liste",
        "> alıntı | \\> alıntı",
        "2. liste | 2\\. liste",
        "2) liste | 2\\) liste",
        "'    ### Başka bölüm' | \\#\\#\\# Başka bölüm",
        "[a](b) & *c* | \\[a\\]\\(b\\) \\& \\*c\\*"
      })
  void should_escapeMarkdownPunctuation_when_renderingUserText(String value, String escaped) {
    var id = UUID.randomUUID();
    String markdown =
        TURKISH.render(
            LocalDate.parse("2026-12-14"),
            0,
            36000,
            List.of(new ProjectTime(id, value, 60)),
            List.of(new TagTime(id, value, 60)),
            List.of(new DoneTask(id, value, Instant.EPOCH, null, 0L)),
            List.of(new WaitingTask(id, value, value, null)),
            List.of(new ResumeNote(id, value, value, null)));

    assertThat(markdown)
        .contains(
            "### Projeler\n- " + escaped + ": 1 dk\n",
            "### Etiketler\n- " + escaped + ": 1 dk\n",
            "### Biten görevler\n- " + escaped + "\n",
            "### Beklenenler\n- " + escaped + " (" + escaped + ")\n",
            "### Kaldığım yerler\n- " + escaped + ": " + escaped + "\n");
  }

  @Test
  void should_renderEstimateAccuracy_when_doneTasksHaveEstimatesAndFocus() {
    var id = UUID.randomUUID();
    // Weighted sum (not average of ratios): (2100 + 6300) / (60*60 + 40*60) = 8400 / 6000 = 1.4
    var tasks =
        List.of(
            new DoneTask(id, "A", Instant.EPOCH, 60, 2100L),
            new DoneTask(id, "B", Instant.EPOCH, 40, 6300L),
            new DoneTask(id, "Off-timer", Instant.EPOCH, 120, 0L),
            new DoneTask(id, "Unestimated", Instant.EPOCH, null, 3600L));
    assertThat(TURKISH.estimateAccuracyLine(tasks))
        .isEqualTo("Tahmin isabeti: 1,4 (%40 uzun sürdü)");
    assertThat(
            TURKISH.estimateAccuracyLine(
                List.of(new DoneTask(id, "Fast", Instant.EPOCH, 100, 4800L))))
        .isEqualTo("Tahmin isabeti: 0,8 (%20 kısa sürdü)");
    assertThat(
            TURKISH.estimateAccuracyLine(
                List.of(new DoneTask(id, "Exact", Instant.EPOCH, 60, 3600L))))
        .isEqualTo("Tahmin isabeti: 1,0 (tam tuttu)");
    assertThat(
            TURKISH.estimateAccuracyLine(
                List.of(new DoneTask(id, "Off-timer", Instant.EPOCH, 60, 0L))))
        .isNull();

    String markdown =
        TURKISH.render(
            LocalDate.parse("2026-12-14"),
            8400,
            36000,
            List.of(),
            List.of(),
            tasks,
            List.of(),
            List.of());
    assertThat(markdown)
        .contains("Odak: 2 sa 20 dk (hedef 10 sa)\nTahmin isabeti: 1,4 (%40 uzun sürdü)\n");
  }

  @Test
  void should_includeTheYear_when_followUpIsOutsideTheReportYear() {
    var id = UUID.randomUUID();
    String markdown =
        TURKISH.render(
            LocalDate.parse("2026-12-14"),
            0,
            36000,
            List.of(),
            List.of(),
            List.of(),
            List.of(
                new WaitingTask(id, "Current", null, LocalDate.parse("2026-12-21")),
                new WaitingTask(id, "Next", null, LocalDate.parse("2027-12-21"))),
            List.of());

    assertThat(markdown)
        .contains("- Current, takip: 21 Aralık\n", "- Next, takip: 21 Aralık 2027\n");
  }

  @ParameterizedTest
  @CsvSource({
    "2026-01-26, 5 (26 Ocak–1 Şubat 2026)",
    "2026-12-28, 53 (28 Aralık 2026–3 Ocak 2027)",
    "2026-08-10, 33 (10–16 Ağustos 2026)"
  })
  void should_omitEmptySections_when_renderingAWeekAcrossCalendarBoundaries(
      String start, String header) {
    assertThat(
            TURKISH.render(
                LocalDate.parse(start),
                0,
                36000,
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of()))
        .isEqualTo("## Hafta " + header + "\n\nOdak: 0 dk (hedef 10 sa)\n");
  }

  @Test
  void
      should_renderWritingSectionWithSignedCountsAndFirstMeasurementLabel_when_wordCountsPresent() {
    var p1 = UUID.randomUUID();
    var p2 = UUID.randomUUID();
    String markdown =
        TURKISH.render(
            LocalDate.parse("2026-12-14"),
            3600,
            36000,
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            List.of(
                new ProjectWords(p1, "Tez", 6240, 1240, false),
                new ProjectWords(p2, "Notlar", 1200, -320, true)));
    assertThat(markdown)
        .contains(
            "### Yazım\n"
                + "- Tez: +1 240 kelime\n"
                + "- Notlar: -320 kelime (ilk ölçümden beri)\n");
  }

  @Test
  void should_renderEverySectionInEnglish_when_theLanguageIsEnglish() {
    var id = UUID.randomUUID();
    String markdown =
        ENGLISH.render(
            LocalDate.parse("2026-12-28"),
            45000,
            36000,
            List.of(new ProjectTime(id, "Thesis", 33000), new ProjectTime(null, "No project", 60)),
            List.of(new TagTime(id, "Yazım", 21600)),
            List.of(new DoneTask(id, "Draft", Instant.EPOCH, 100, 4800L)),
            List.of(new WaitingTask(id, "Review", "Advisor", LocalDate.parse("2026-12-31"))),
            List.of(new ResumeNote(id, "Draft", "second paragraph", "https://example.org")),
            List.of(
                new ProjectWords(id, "Thesis", 6240, 1240, false),
                new ProjectWords(id, "Notes", 1200, -1, true)));

    assertThat(markdown)
        .isEqualTo(
            """
        ## Week 53 (28 December 2026–3 January 2027)

        Focus: 12 h 30 min (goal 10 h)
        Estimate accuracy: 0.8 (took 20% less)

        ### Projects
        - Thesis: 9 h 10 min
        - No project: 1 min

        ### Writing
        - Thesis: +1 240 words
        - Notes: -1 word (since the first count)

        ### Tags
        - Yazım: 6 h

        ### Completed tasks
        - Draft

        ### Waiting
        - Advisor (Review), follow up: 31 December

        ### Where I left off
        - Draft: second paragraph ([link](https://example.org))
        """);
  }

  @Test
  void should_describeAccuracyInEnglish_when_theLanguageIsEnglish() {
    var id = UUID.randomUUID();
    assertThat(
            ENGLISH.estimateAccuracyLine(
                List.of(new DoneTask(id, "Slow", Instant.EPOCH, 100, 8400L))))
        .isEqualTo("Estimate accuracy: 1.4 (took 40% longer)");
    assertThat(
            ENGLISH.estimateAccuracyLine(
                List.of(new DoneTask(id, "Exact", Instant.EPOCH, 60, 3600L))))
        .isEqualTo("Estimate accuracy: 1.0 (right on)");
  }

  private static String renderNote(String link) {
    return TURKISH.render(
        LocalDate.parse("2026-12-14"),
        0,
        36000,
        List.of(),
        List.of(),
        List.of(),
        List.of(),
        List.of(new ResumeNote(UUID.randomUUID(), "Draft", null, link)));
  }
}
