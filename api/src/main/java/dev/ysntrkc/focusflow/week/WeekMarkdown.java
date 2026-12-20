package dev.ysntrkc.focusflow.week;

import static org.springframework.util.StringUtils.hasText;

import java.net.URI;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.temporal.IsoFields;
import java.util.List;
import java.util.Locale;

import dev.ysntrkc.focusflow.task.WeekTasks.DoneTask;
import dev.ysntrkc.focusflow.task.WeekTasks.ResumeNote;
import dev.ysntrkc.focusflow.task.WeekTasks.WaitingTask;
import dev.ysntrkc.focusflow.week.WeekResponse.ProjectTime;
import dev.ysntrkc.focusflow.week.WeekResponse.ProjectWords;
import dev.ysntrkc.focusflow.week.WeekResponse.TagTime;

final class WeekMarkdown {
  private static final Locale TURKISH = Locale.forLanguageTag("tr-TR");
  private static final DateTimeFormatter DAY_MONTH = DateTimeFormatter.ofPattern("d MMMM", TURKISH);
  private static final DateTimeFormatter FULL_DATE =
      DateTimeFormatter.ofPattern("d MMMM uuuu", TURKISH);

  private WeekMarkdown() {}

  static String render(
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

  static String render(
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
        new StringBuilder("## Hafta ")
            .append(start.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR))
            .append(" (")
            .append(dateRange(start))
            .append(")\n\n")
            .append("Odak: ")
            .append(duration(seconds))
            .append(" (hedef ")
            .append(duration(goalSeconds))
            .append(")\n");
    String accuracy = estimateAccuracyLine(done);
    if (accuracy != null) {
      markdown.append(accuracy).append('\n');
    }
    section(
        markdown,
        "Projeler",
        projects.stream()
            .map(project -> text(project.name()) + ": " + duration(project.seconds()))
            .toList());
    section(markdown, "Yazım", wordCounts.stream().map(WeekMarkdown::projectWords).toList());
    section(
        markdown,
        "Etiketler",
        tags.stream().map(tag -> text(tag.name()) + ": " + duration(tag.seconds())).toList());
    section(markdown, "Biten görevler", done.stream().map(task -> text(task.title())).toList());
    section(
        markdown,
        "Beklenenler",
        waiting.stream().map(task -> waiting(task, start.getYear())).toList());
    section(markdown, "Kaldığım yerler", notes.stream().map(WeekMarkdown::note).toList());
    return markdown.toString();
  }

  private static String projectWords(ProjectWords entry) {
    String sign = entry.delta() >= 0 ? "+" : "-";
    String base =
        text(entry.name()) + ": " + sign + formatNumber(Math.abs(entry.delta())) + " kelime";
    return entry.fromFirst() ? base + " (ilk ölçümden beri)" : base;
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

  static String estimateAccuracyLine(List<DoneTask> done) {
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
    String formattedRatio = String.format(TURKISH, "%.1f", ratio);
    String detail;
    if (percentDiff == 0) {
      detail = "tam tuttu";
    } else if (percentDiff > 0) {
      detail = "%" + percentDiff + " uzun sürdü";
    } else {
      detail = "%" + Math.abs(percentDiff) + " kısa sürdü";
    }
    return "Tahmin isabeti: " + formattedRatio + " (" + detail + ")";
  }

  static String duration(long seconds) {
    long hours = seconds / 3600;
    long minutes = seconds / 60 % 60;
    if (hours == 0) {
      return minutes + " dk";
    }
    return hours + " sa" + (minutes == 0 ? "" : " " + minutes + " dk");
  }

  private static String dateRange(LocalDate start) {
    var end = start.plusDays(6);
    if (start.getYear() != end.getYear()) {
      return FULL_DATE.format(start) + "–" + FULL_DATE.format(end);
    }
    String first =
        start.getMonth() == end.getMonth()
            ? Integer.toString(start.getDayOfMonth())
            : DAY_MONTH.format(start);
    return first + "–" + FULL_DATE.format(end);
  }

  private static String waiting(WaitingTask task, int reportYear) {
    String title = text(task.title());
    String reason = hasText(task.waitingOn()) ? text(task.waitingOn()) + " (" + title + ")" : title;
    var date = task.followUpOn();
    if (date == null) {
      return reason;
    }
    var format = date.getYear() == reportYear ? DAY_MONTH : FULL_DATE;
    return reason + ", takip: " + format.format(date);
  }

  private static String note(ResumeNote note) {
    String result = text(note.title());
    if (hasText(note.resumeNote())) {
      result += ": " + text(note.resumeNote());
    }
    if (hasText(note.returnLink())) {
      result += " (" + link(note.returnLink()) + ")";
    }
    return result;
  }

  private static String link(String value) {
    try {
      // No entity decoding: only a literal absolute http(s) URL becomes a link, and "&" is escaped
      // in the destination, so a renderer cannot decode "javascript&#58;" into a scheme.
      String raw = value.strip();
      var target = URI.create(raw.replace(" ", "%20").replace("(", "%28").replace(")", "%29"));
      String scheme = target.getScheme();
      if (target.getHost() != null
          && ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))) {
        return "[bağlantı](" + target.toASCIIString().replace("&", "&amp;") + ")";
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
