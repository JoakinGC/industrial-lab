package dev.industriallab.simulator.recording;

import dev.industriallab.simulator.plant.TagSample;
import dev.industriallab.simulator.plant.Tag;
import java.io.BufferedWriter;
import java.io.Closeable;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;

/** Appends frames to a new recording. Each one is flushed, so a crash loses at most the last. */
public final class RecordingWriter implements Closeable {

  private final String id;
  private final Instant startedAt;
  private final RecordingFormat format;
  private final BufferedWriter writer;
  private long lastTime;

  RecordingWriter(String id, Path file, Instant startedAt, RecordingFormat format)
      throws IOException {
    this.id = id;
    this.startedAt = startedAt;
    this.format = format;
    this.writer = Files.newBufferedWriter(file, StandardOpenOption.CREATE_NEW);
    writeLine(format.header(startedAt));
  }

  public String id() {
    return id;
  }

  public Duration elapsed(Instant now) {
    return Duration.between(startedAt, now);
  }

  public void append(Instant now, Map<Tag, TagSample> samples) throws IOException {
    // A system clock may be set back; the time line of the recording never goes backwards.
    lastTime = Math.max(lastTime, elapsed(now).toMillis());
    writeLine(format.frame(lastTime, now, samples));
  }

  private void writeLine(String line) throws IOException {
    writer.write(line);
    writer.write('\n');
    writer.flush();
  }

  @Override
  public void close() throws IOException {
    writer.close();
  }
}
