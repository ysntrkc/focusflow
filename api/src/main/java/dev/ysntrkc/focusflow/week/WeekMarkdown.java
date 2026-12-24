package dev.ysntrkc.focusflow.week;

import static org.springframework.util.StringUtils.hasText;

import java.net.URI;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.temporal.IsoFields;
import java.util.List;
import java.util.Locale;

import dev.ysntrkc.focusflow.common.Language;
import dev.ysntrkc.focusflow.task.WeekTasks.DoneTask;
import dev.ysntrkc.focusflow.task.WeekTasks.ResumeNote;
import dev.ysntrkc.focusflow.task.WeekTasks.WaitingTask;
import dev.ysntrkc.focusflow.week.WeekResponse.ProjectTime;
import dev.ysntrkc.focusflow.week.WeekResponse.ProjectWords;
import dev.ysntrkc.focusflow.week.WeekResponse.TagTime;

final class WeekMarkdown {
  private final Language language;
  private final Locale locale;
  private final DateTimeFormatter dayMonth;
  private final DateTimeFormatter fullDate;

  WeekMarkdown(Language language) {
    this.language = language;
    this.locale = Locale.forLanguageTag(language.pick("tr-TR", "en-GB"));
    this.dayMonth = DateTimeFormatter.ofPattern("d MMMM", locale);
    this.fullDate = DateTimeFormatter.ofPattern("d MMMM uuuu", locale);
  }

  String render(
      LocalDate start,
      long seconds,
      int goalSeconds,
      List<ProjectTime> projects,
      List<TagTime> tags,
      List<DoneTask> done,
      List<WaitingTask> waiting,
      List<ResumeNote> notes) {
    return render(start, seconds, goalSeconds, projects, tags, done, waiting, notes, List.of());
  }

  String render(
      LocalDate start,
      long seconds,
      int goalSeconds,
      List<ProjectTime> projects,
      List<TagTime> tags,
      List<DoneTask> done,
      List<WaitingTask> waiting,
      List<ResumeNote> notes,
      List<ProjectWords> wordCounts) {
    var markdown =
        new StringBuilder("## ")
            .append(language.pick("Hafta ", "Week "))
            .append(start.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR))
            .append(" (")
            .append(dateRange(start))
            .append(")\n\n")
            .append(language.pick("Odak: ", "Focus: "))
            .append(duration(seconds))
            .append(language.pick(" (hedef ", " (goal "))
            .append(duration(goalSeconds))
            .append(")\n");
    String accuracy = estimateAccuracyLine(done);
    if (accuracy != null) {
      markdown.append(accuracy).append('\n');
    }
    section(
        markdown,
        language.pick("Projeler", "Projects"),
        projects.stream()
            .map(project -> text(project.name()) + ": " + duration(project.seconds()))
            .toList());
    section(
        markdown,
        language.pick("Yazım", "Writing"),
        wordCounts.stream().map(this::projectWords).toList());
    section(
        markdown,
        language.pick("Etiketler", "Tags"),
        tags.stream().map(tag -> text(tag.name()) + ": " + duration(tag.seconds())).toList());
    section(
        markdown,
        language.pick("Biten görevler", "Completed tasks"),
        done.stream().map(task -> text(task.title())).toList());
    section(
        markdown,
        language.pick("Beklenenler", "Waiting"),
        waiting.stream().map(task -> waiting(task, start.getYear())).toList());
    section(
        markdown,
        language.pick("Kaldığım yerler", "Where I left off"),
        notes.stream().map(this::note).toList());
    return markdown.toString();
  }

  private String projectWords(ProjectWords entry) {
    String sign = entry.delta() >= 0 ? "+" : "-";
    String base =
        text(entry.name())
            + ": "
            + sign
            + formatNumber(Math.abs(entry.delta()))
            + language.pick(" kelime", Math.abs(entry.delta()) == 1 ? " word" : " words");
    return entry.fromFirst()
        ? base + language.pick(" (ilk ölçümden beri)", " (since the first count)")
        : base;
  }

  private static String formatNumber(int value) {
    String digits = Integer.toString(value);
    var sb = new StringBuilder(digits.length() + digits.length() / 3);
    int rem = digits.length() % 3;
    for (int i = 0; i < digits.length(); i++) {
      if (i > 0 && (i - rem) % 3 == 0) {
        sb.append(' ');
      }
      sb.append(digits.charAt(i));
    }
    return sb.toString();
  }

  String estimateAccuracyLine(List<DoneTask> done) {
    long totalFocusedSeconds = 0;
    long totalEstimateSeconds = 0;
    for (DoneTask task : done) {
      if (task.estimateMinutes() != null
          && task.estimateMinutes() > 0
          && task.focusedSeconds() > 0) {
        totalFocusedSeconds += task.focusedSeconds();
        totalEstimateSeconds += task.estimateMinutes() * 60L;
      }
    }
    if (totalEstimateSeconds == 0) {
      return null;
    }
    double ratio = (double) totalFocusedSeconds / totalEstimateSeconds;
    long percentDiff = Math.round((ratio - 1.0) * 100.0);
    String formattedRatio = String.format(locale, "%.1f", ratio);
    String detail;
    if (percentDiff == 0) {
      detail = language.pick("tam tuttu", "right on");
    } else if (percentDiff > 0) {
      detail = language.pick("%" + percentDiff + " uzun sürdü", "took " + percentDiff + "% longer");
    } else {
      long percent = Math.abs(percentDiff);
      detail = language.pick("%" + percent + " kısa sürdü", "took " + percent + "% less");
    }
    return language.pick("Tahmin isabeti: ", "Estimate accuracy: ")
        + formattedRatio
        + " ("
        + detail
        + ")";
  }

  String duration(long seconds) {
    long hours = seconds / 3600;
    long minutes = seconds / 60 % 60;
    if (hours == 0) {
      return minutes + language.pick(" dk", " min");
    }
    return hours
        + language.pick(" sa", " h")
        + (minutes == 0 ? "" : " " + minutes + language.pick(" dk", " min"));
  }

  private String dateRange(LocalDate start) {
    var end = start.plusDays(6);
    if (start.getYear() != end.getYear()) {
      return fullDate.format(start) + "–" + fullDate.format(end);
    }
    String first =
        start.getMonth() == end.getMonth()
            ? Integer.toString(start.getDayOfMonth())
            : dayMonth.format(start);
    return first + "–" + fullDate.format(end);
  }

  private String waiting(WaitingTask task, int reportYear) {
    String title = text(task.title());
    String reason = hasText(task.waitingOn()) ? text(task.waitingOn()) + " (" + title + ")" : title;
    var date = task.followUpOn();
    if (date == null) {
      return reason;
    }
    var format = date.getYear() == reportYear ? dayMonth : fullDate;
    return reason + language.pick(", takip: ", ", follow up: ") + format.format(date);
  }

  private String note(ResumeNote note) {
    String result = text(note.title());
    if (hasText(note.resumeNote())) {
      result += ": " + text(note.resumeNote());
    }
    if (hasText(note.returnLink())) {
      result += " (" + link(note.returnLink()) + ")";
    }
    return result;
  }

  private String link(String value) {
    try {
      // No entity decoding: only a literal absolute http(s) URL becomes a link, and "&" is escaped
      // in the destination, so a renderer cannot decode "javascript&#58;" into a scheme.
      String raw = value.strip();
      var target = URI.create(raw.replace(" ", "%20").replace("(", "%28").replace(")", "%29"));
      String scheme = target.getScheme();
      if (target.getHost() != null
          && ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))) {
        return language.pick("[bağlantı](", "[link](")
            + target.toASCIIString().replace("&", "&amp;")
            + ")";
      }
    } catch (IllegalArgumentException ignored) {
      // A return link may be a plain file path or other location.
    }
    return text(value);
  }

  private static String text(String value) {
    return value.replaceAll("\\R", " ").strip().replaceAll("\\p{Punct}", "\\\\$0");
  }

  private static void section(StringBuilder markdown, String title, List<String> rows) {
    if (!rows.isEmpty()) {
      markdown.append("\n### ").append(title).append('\n');
      rows.forEach(row -> markdown.append("- ").append(row).append('\n'));
    }
  }
}
