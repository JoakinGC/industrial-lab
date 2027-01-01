package dev.industriallab.simulator.recording;

import dev.industriallab.simulator.plant.TagSample;
import dev.industriallab.simulator.plant.Tag;
import java.io.BufferedReader;
import java.io.Closeable;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Walks a recording forwards, holding only the current frame and the next one in memory. */
public final class RecordingReader implements Closeable {

  private static final Logger log = LoggerFactory.getLogger(RecordingReader.class);

  private final String id;
  private final long durationMs;
  private final RecordingFormat format;
  private final BufferedReader reader;
  private RecordingFormat.Frame current;
  private RecordingFormat.Frame next;

  RecordingReader(String id, Path file, long durationMs, RecordingFormat format)
      throws IOException {
    this.id = id;
    this.durationMs = durationMs;
    this.format = format;
    this.reader = Files.newBufferedReader(file);
    try {
      format.parseHeader(String.valueOf(reader.readLine()));
      String first = reader.readLine();
      if (first == null) {
        throw new IOException("it has no frames");
      }
      current = format.parseFrame(first);
      next = readNext();
    } catch (IOException e) {
      reader.close();
      throw e;
    }
  }

  public String id() {
    return id;
  }

  public long durationMs() {
    return durationMs;
  }

  public long position() {
    return current.t();
  }

  /**
   * Moves to the frame in effect at {@code t} milliseconds.
   *
   * @return false if the recording ended before {@code t}.
   */
  public boolean advanceTo(long t) {
    while (next != null && next.t() <= t) {
      current = next;
      next = readNext();
    }
    return next != null || current.t() >= t;
  }

  /** Current frame, with its time stamps moved so that the frame happens at {@code now}. */
  public Map<Tag, TagSample> samples(Instant now) {
    return current.samples(now);
  }

  /** A frame that cannot be read, typically cut short by a crash, ends the recording. */
  private RecordingFormat.Frame readNext() {
    try {
      String line = reader.readLine();
      return line == null ? null : format.parseFrame(line);
    } catch (IOException e) {
      log.warn("Recording {} ends early after {} ms: {}", id, current.t(), e.getMessage());
      return null;
    }
  }

  @Override
  public void close() throws IOException {
    reader.close();
  }
}
