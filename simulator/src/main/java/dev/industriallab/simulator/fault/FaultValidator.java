package dev.industriallab.simulator.fault;

import static dev.industriallab.simulator.SimulatorException.invalid;

import dev.industriallab.simulator.Protocol;
import dev.industriallab.simulator.plant.Tag;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/** Turns a {@link FaultRequest} into a {@link Fault}, or explains what is wrong with it. */
final class FaultValidator {

  static final String ALL = "*";
  static final String PUMP_1 = Tag.PLANT + ".Pump1";
  static final String PUMP_2 = Tag.PLANT + ".Pump2";

  static final long MAX_DELAY_MS = Duration.ofMinutes(5).toMillis();

  private static final double MAX_DURATION_SECONDS = Duration.ofDays(1).toSeconds();
  private static final double DEFAULT_NOISE_RATIO = 0.02;
  private static final double DEFAULT_FLOOD_RATIO = 0.05;
  /** Not a divisor of one second, so that clients polling every second see both sides. */
  private static final double DEFAULT_FLOOD_PERIOD_MS = 1400;

  private final Duration tick;

  FaultValidator(Duration tick) {
    this.tick = tick;
  }

  Fault validate(FaultRequest request, String id, Instant now) {
    FaultType type = parseType(request.type());
    String target = parseTarget(type, request.target());
    var reader = new ParameterReader(type, request.parameters());

    switch (type) {
      case DELAY -> reader.require("delayMs", 1, MAX_DELAY_MS);
      case SENSOR_NOISE -> {
        // For "*" the default depends on each tag, so it is only filled in for a single tag.
        reader.optional("stdDev", 0, 1e6, defaultFor(target, DEFAULT_NOISE_RATIO));
      }
      case ALARM_FLOOD -> {
        reader.optional("periodMs", 2 * tick.toMillis(), 3_600_000, DEFAULT_FLOOD_PERIOD_MS);
        if (!target.equals(ALL)) {
          reader.optional("threshold", -1e6, 1e6, defaultFor(target, 1));
          reader.optional("amplitude", 0, 1e6, defaultFor(target, DEFAULT_FLOOD_RATIO));
        }
      }
      default -> {}
    }
    Map<String, Number> parameters = reader.finish();

    return new Fault(
        id, type, target, parameters, now, expiry(request.durationSeconds(), now));
  }

  static double defaultNoise(Tag tag) {
    return tag.alarmThreshold() * DEFAULT_NOISE_RATIO;
  }

  static double defaultFloodAmplitude(Tag tag) {
    return tag.alarmThreshold() * DEFAULT_FLOOD_RATIO;
  }

  private static Double defaultFor(String target, double ratio) {
    return Tag.byId(target).map(tag -> tag.alarmThreshold() * ratio).orElse(null);
  }

  private static FaultType parseType(String type) {
    if (type == null) {
      throw invalid("'type' is required; one of " + names(FaultType.values()));
    }
    return Arrays.stream(FaultType.values())
        .filter(t -> t.name().equals(type))
        .findFirst()
        .orElseThrow(
            () -> invalid("Unknown fault type '" + type + "'; one of " + names(FaultType.values())));
  }

  private static String parseTarget(FaultType type, String target) {
    List<String> allowed =
        switch (type) {
          case CONNECTION_DROP ->
              Stream.concat(Stream.of(ALL), Arrays.stream(Protocol.values()).map(Enum::name))
                  .toList();
          case PUMP_TRIP -> List.of(PUMP_1, PUMP_2);
          case SENSOR_NOISE, ALARM_FLOOD -> tagsAndAll(true);
          case SENSOR_FREEZE, BAD_QUALITY, DELAY -> tagsAndAll(false);
        };
    if (target == null && type == FaultType.CONNECTION_DROP) {
      return ALL;
    }
    if (target == null || !allowed.contains(target)) {
      String problem =
          target == null ? "'target' is required" : "Invalid target '" + target + "'";
      throw invalid(problem + " for " + type + "; one of " + String.join(", ", allowed));
    }
    return target;
  }

  private static List<String> tagsAndAll(boolean numericOnly) {
    return Stream.concat(
            Stream.of(ALL),
            Arrays.stream(Tag.values())
                .filter(tag -> !numericOnly || tag.type() == Tag.Type.DOUBLE)
                .map(Tag::id))
        .toList();
  }

  private static Instant expiry(Double seconds, Instant now) {
    if (seconds == null) {
      return null;
    }
    if (!(seconds > 0 && seconds <= MAX_DURATION_SECONDS)) {
      throw invalid(
          "'durationSeconds' must be greater than 0 and at most " + (long) MAX_DURATION_SECONDS);
    }
    return now.plusMillis(Math.max(1, Math.round(seconds * 1000)));
  }

  private static String names(Enum<?>[] values) {
    return String.join(", ", Arrays.stream(values).map(Enum::name).toList());
  }

  /** Reads the known parameters and rejects whatever is left. */
  private static final class ParameterReader {
    private final FaultType type;
    private final Map<String, Object> pending = new LinkedHashMap<>();
    private final Map<String, Number> accepted = new LinkedHashMap<>();
    private final List<String> known = new java.util.ArrayList<>();

    ParameterReader(FaultType type, Map<String, Object> parameters) {
      this.type = type;
      if (parameters != null) {
        pending.putAll(parameters);
      }
    }

    void require(String name, double min, double max) {
      if (pending.get(name) == null) {
        throw invalid("Parameter '" + name + "' is required for " + type);
      }
      optional(name, min, max, null);
    }

    void optional(String name, double min, double max, Double defaultValue) {
      known.add(name);
      Object raw = pending.remove(name);
      if (raw == null) {
        if (defaultValue != null) {
          accepted.put(name, compact(defaultValue));
        }
        return;
      }
      if (!(raw instanceof Number number)) {
        throw invalid("Parameter '" + name + "' must be a number");
      }
      double value = number.doubleValue();
      if (!(value >= min && value <= max)) {
        throw invalid(
            "Parameter '%s' must be between %s and %s".formatted(name, compact(min), compact(max)));
      }
      accepted.put(name, compact(value));
    }

    Map<String, Number> finish() {
      if (!pending.isEmpty()) {
        throw invalid(
            "Unknown parameter(s) %s for %s; allowed: %s".formatted(pending.keySet(), type, known));
      }
      return java.util.Collections.unmodifiableMap(accepted);
    }

    /** Whole numbers as integers, so that they are shown the way they were written. */
    private static Number compact(double value) {
      return value == Math.rint(value) ? (Number) (long) value : (Number) value;
    }
  }
}
