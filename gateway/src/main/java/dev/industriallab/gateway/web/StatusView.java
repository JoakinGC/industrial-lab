package dev.industriallab.gateway.web;

import dev.industriallab.gateway.buffer.DiskBuffer;
import dev.industriallab.gateway.core.Collector.TagState;
import dev.industriallab.gateway.core.LinkMonitor;
import dev.industriallab.gateway.core.LinkMonitor.Problem;
import dev.industriallab.gateway.core.Quality;
import dev.industriallab.gateway.core.Sample;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;

/** JSON of {@code /api/status} and of each event of the stream; described in docs/SPEC.md. */
record StatusView(
    Instant timestamp,
    Instant startedAt,
    String site,
    Map<String, LinkView> links,
    MessagesView messages,
    BufferView buffer,
    List<TagView> tags,
    ErrorView lastError) {

  record LinkView(
      String status, String endpoint, Instant since, long reconnections, ErrorView lastError) {}

  record MessagesView(long published, long buffered, long discarded) {}

  record BufferView(long sizeBytes, long maxBytes) {}

  record TagView(
      String tag,
      String label,
      String topic,
      String nodeId,
      String namespaceUri,
      String unit,
      long samplingIntervalMs,
      Object value,
      Quality quality,
      Instant sourceTimestamp,
      String error) {}

  record ErrorView(String source, String message, Instant timestamp) {}

  static StatusView of(
      Instant now,
      Instant startedAt,
      String site,
      LinkMonitor opcUa,
      LinkMonitor mqtt,
      long published,
      DiskBuffer.Stats buffer,
      List<TagState> tags,
      Problem bufferError) {
    var links = new LinkedHashMap<String, LinkView>();
    links.put(opcUa.name(), linkView(opcUa));
    links.put(mqtt.name(), linkView(mqtt));
    ErrorView lastError =
        Stream.concat(
                links.values().stream().map(LinkView::lastError),
                Stream.of(bufferError).map(problem -> errorView("BUFFER", problem)))
            .filter(Objects::nonNull)
            .max(Comparator.comparing(ErrorView::timestamp))
            .orElse(null);
    return new StatusView(
        now,
        startedAt,
        site,
        links,
        new MessagesView(published, buffer.pending(), buffer.discarded()),
        new BufferView(buffer.pendingBytes(), buffer.maxBytes()),
        tags.stream().map(StatusView::tagView).toList(),
        lastError);
  }

  private static LinkView linkView(LinkMonitor link) {
    LinkMonitor.State state = link.state();
    return new LinkView(
        state.up() ? "UP" : "DOWN",
        link.endpoint(),
        state.since(),
        state.reconnections(),
        errorView(link.name(), state.lastError()));
  }

  private static ErrorView errorView(String source, Problem problem) {
    return problem == null
        ? null
        : new ErrorView(source, problem.message(), problem.timestamp());
  }

  private static TagView tagView(TagState state) {
    Sample sample = state.sample();
    return new TagView(
        state.tag().name(),
        state.tag().label(),
        state.tag().topic(),
        state.tag().nodeId(),
        state.tag().namespaceUri(),
        state.tag().unit(),
        state.tag().samplingInterval().toMillis(),
        sample == null ? null : sample.value(),
        sample == null ? null : sample.quality(),
        sample == null ? null : sample.sourceTimestamp(),
        state.error());
  }
}
