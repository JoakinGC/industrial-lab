package dev.industriallab.gateway.core;

import dev.industriallab.gateway.buffer.DiskBuffer;
import dev.industriallab.gateway.core.LinkMonitor.Problem;
import java.io.IOException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

/** Takes the samples of every tag, remembers the last one and puts them all in the buffer. */
public final class Collector {

  /**
   * @param sample null until something is known of the tag.
   * @param error why the tag cannot be read, or null.
   */
  public record TagState(Tag tag, Sample sample, String error) {}

  /** Body of the messages, in this order. */
  private record Payload(Object value, Quality quality, String sourceTimestamp, String unit) {}

  private static final Logger log = LoggerFactory.getLogger(Collector.class);
  private static final JsonMapper JSON = JsonMapper.builder().build();

  private final DiskBuffer buffer;
  private final Runnable onMessage;
  private final Clock clock;
  private final Map<String, TagState> states = new LinkedHashMap<>();
  private Problem lastError;

  /**
   * @param onMessage called after each message is in the buffer.
   */
  public Collector(Collection<Tag> tags, DiskBuffer buffer, Runnable onMessage, Clock clock) {
    this.buffer = buffer;
    this.onMessage = onMessage;
    this.clock = clock;
    tags.forEach(tag -> states.put(tag.name(), new TagState(tag, null, null)));
  }

  public synchronized void accept(Tag tag, Sample sample) {
    publish(new TagState(tag, sample, null));
  }

  /** The tag cannot be read. It is published as BAD, once for each different reason. */
  public synchronized void unreadable(Tag tag, String error) {
    if (!error.equals(states.get(tag.name()).error())) {
      log.warn("{} cannot be read: {}", tag.name(), error);
      publish(new TagState(tag, Sample.bad(clock.instant()), error));
    }
  }

  /**
   * There is no contact with the server, so nothing is known of any tag from now on: they are
   * published as BAD, except those that already are.
   */
  public synchronized void disconnected() {
    for (TagState state : List.copyOf(states.values())) {
      if (state.sample() == null || state.sample().quality() != Quality.BAD) {
        publish(new TagState(state.tag(), Sample.bad(clock.instant()), null));
      }
    }
  }

  private void publish(TagState state) {
    states.put(state.tag().name(), state);
    Sample sample = state.sample();
    var payload =
        new Payload(
            sample.value(),
            sample.quality(),
            sample.sourceTimestamp().toString(),
            state.tag().unit());
    try {
      buffer.append(state.tag().topic(), JSON.writeValueAsBytes(payload));
      onMessage.run();
    } catch (IOException e) {
      String message = "Cannot write to the buffer: " + LinkMonitor.describe(e);
      if (lastError == null || !lastError.message().equals(message)) {
        log.error(message, e);
      }
      lastError = new Problem(message, clock.instant());
    }
  }

  public synchronized List<TagState> states() {
    return new ArrayList<>(states.values());
  }

  /** Last problem of the buffer, or null. */
  public synchronized Problem lastError() {
    return lastError;
  }
}
