package dev.industriallab.simulator.recording;

import dev.industriallab.simulator.plant.Quality;
import dev.industriallab.simulator.plant.TagSample;
import dev.industriallab.simulator.plant.Tag;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * JSON Lines format of a recording. The first line is a header; each of the others is a frame with
 * the values clients saw at that moment:
 *
 * <pre>
 * {"format":"industrial-lab-recording","version":1,"startedAt":"2026-01-01T00:00:00Z"}
 * {"t":200,"tags":{"PumpStation1.Tank.Level":{"v":50.1},"PumpStation1.Inflow":{"q":"BAD"}, ...}}
 * </pre>
 *
 * <p>{@code t} is in milliseconds since the start; {@code q} is omitted when GOOD; {@code age} is
 * how many milliseconds older than the frame the sample was, omitted when 0.
 */
final class RecordingFormat {

  private static final String FORMAT = "industrial-lab-recording";
  private static final int VERSION = 1;

  /** Samples are kept with their age; {@link #samples} places them on a new time line. */
  record Frame(long t, Map<Tag, AgedSample> tags) {
    Map<Tag, TagSample> samples(Instant now) {
      var samples = new EnumMap<Tag, TagSample>(Tag.class);
      tags.forEach(
          (tag, s) ->
              samples.put(tag, new TagSample(s.value(), s.quality(), now.minusMillis(s.age()))));
      return Collections.unmodifiableMap(samples);
    }
  }

  record AgedSample(Object value, Quality quality, long age) {}

  private final JsonMapper mapper = JsonMapper.builder().build();

  String header(Instant startedAt) {
    return mapper
        .createObjectNode()
        .put("format", FORMAT)
        .put("version", VERSION)
        .put("startedAt", startedAt.toString())
        .toString();
  }

  Instant parseHeader(String line) throws IOException {
    JsonNode node = parse(line);
    if (!FORMAT.equals(node.path("format").asString(""))
        || node.path("version").asInt(0) != VERSION) {
      throw new IOException("not a version " + VERSION + " recording");
    }
    try {
      return Instant.parse(node.path("startedAt").asString(""));
    } catch (java.time.DateTimeException e) {
      throw new IOException("bad start time in recording header", e);
    }
  }

  String frame(long t, Instant now, Map<Tag, TagSample> samples) {
    ObjectNode root = mapper.createObjectNode().put("t", t);
    ObjectNode tags = root.putObject("tags");
    samples.forEach(
        (tag, sample) -> {
          ObjectNode node = tags.putObject(tag.id());
          if (sample.value() instanceof Double d) {
            node.put("v", d);
          } else if (sample.value() instanceof Boolean b) {
            node.put("v", b);
          }
          if (sample.quality() != Quality.GOOD) {
            node.put("q", sample.quality().name());
          }
          long age = Duration.between(sample.sourceTimestamp(), now).toMillis();
          if (age > 0) {
            node.put("age", age);
          }
        });
    return root.toString();
  }

  Frame parseFrame(String line) throws IOException {
    JsonNode root = parse(line);
    JsonNode t = root.path("t");
    if (!t.isIntegralNumber() || t.asLong() < 0) {
      throw new IOException("frame without a valid time");
    }
    var tags = new EnumMap<Tag, AgedSample>(Tag.class);
    for (Tag tag : Tag.values()) {
      JsonNode node = root.path("tags").path(tag.id());
      long age = Math.max(0, node.path("age").asLong(0));
      if ("BAD".equals(node.path("q").asString("GOOD"))) {
        tags.put(tag, new AgedSample(null, Quality.BAD, age));
        continue;
      }
      JsonNode v = node.path("v");
      Object value =
          tag.type() == Tag.Type.DOUBLE
              ? (v.isNumber() ? (Object) v.asDouble() : null)
              : (v.isBoolean() ? (Object) v.asBoolean() : null);
      if (value == null) {
        throw new IOException("frame at " + t.asLong() + " ms has no valid value for " + tag.id());
      }
      tags.put(tag, new AgedSample(value, Quality.GOOD, age));
    }
    return new Frame(t.asLong(), tags);
  }

  private JsonNode parse(String line) throws IOException {
    try {
      return mapper.readTree(line);
    } catch (JacksonException e) {
      throw new IOException("malformed JSON", e);
    }
  }
}
