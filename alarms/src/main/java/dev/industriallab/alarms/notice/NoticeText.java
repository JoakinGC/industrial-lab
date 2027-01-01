package dev.industriallab.alarms.notice;

import dev.industriallab.alarms.notice.Notice.Item;
import dev.industriallab.alarms.notice.Notice.Kind;
import dev.industriallab.alarms.notice.Notice.Summary;
import dev.industriallab.alarms.rule.Priority;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

/** A notice in words, for people. In Spanish, like the rest of what users see. */
public final class NoticeText {

  private static final DateTimeFormatter TIME =
      DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss 'UTC'").withZone(ZoneOffset.UTC);

  private NoticeText() {}

  public static String of(Notice notice) {
    return switch (notice.kind()) {
      case RAISED -> alarm("ALARMA " + name(notice.priority()), notice.alarm());
      case ESCALATED ->
          alarm("SIN RECONOCER, prioridad " + name(notice.priority()), notice.alarm());
      case SUMMARY -> summary(notice.summary());
    };
  }

  private static String alarm(String title, Item alarm) {
    var lines = new ArrayList<String>();
    lines.add(title + ": " + alarm.message());
    if (alarm.tag() != null) {
      lines.add("Etiqueta: " + alarm.tag() + (alarm.value() == null ? "" : " = " + value(alarm)));
    }
    lines.add("Desde: " + time(alarm.raisedAt()));
    if (alarm.kind() == Kind.ESCALATED && !alarm.state().isActive()) {
      lines.add("Ya ha vuelto a la normalidad");
    }
    lines.add("Alarma n.º " + alarm.id());
    return String.join("\n", lines);
  }

  private static String summary(Summary summary) {
    String priorities =
        List.of(Priority.values()).reversed().stream()
            .filter(summary.byPriority()::containsKey)
            .map(p -> summary.byPriority().get(p) + " " + name(p))
            .collect(Collectors.joining(", "));
    var lines = new ArrayList<String>();
    lines.add(
        "RESUMEN: %d avisos (%s); %d siguen activas"
            .formatted(summary.total(), priorities, summary.active()));
    for (Item item : summary.items()) {
      lines.add(
          "- %s%s: %s (n.º %d)"
              .formatted(
                  item.kind() == Kind.ESCALATED ? "SIN RECONOCER, " : "",
                  name(item.priority()),
                  item.message(),
                  item.id()));
    }
    if (summary.omitted() > 0) {
      lines.add("y " + summary.omitted() + " más");
    }
    return String.join("\n", lines);
  }

  private static String name(Priority priority) {
    return switch (priority) {
      case LOW -> "BAJA";
      case MEDIUM -> "MEDIA";
      case HIGH -> "ALTA";
      case CRITICAL -> "CRÍTICA";
    };
  }

  private static String value(Item alarm) {
    if (alarm.value() instanceof Boolean value) {
      return value ? "sí" : "no";
    }
    String number =
        alarm.value() instanceof Number value
            ? String.format(Locale.ROOT, "%.2f", value.doubleValue())
            : String.valueOf(alarm.value());
    return alarm.unit() == null ? number : number + " " + alarm.unit();
  }

  private static String time(Instant instant) {
    return TIME.format(instant);
  }
}
