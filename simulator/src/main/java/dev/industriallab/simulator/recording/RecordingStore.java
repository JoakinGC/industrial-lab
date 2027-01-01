package dev.industriallab.simulator.recording;

import dev.industriallab.simulator.SimulatorException;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** The recordings of one directory, one {@code <id>.jsonl} file each. */
public final class RecordingStore {

  private static final Logger log = LoggerFactory.getLogger(RecordingStore.class);

  private static final String EXTENSION = ".jsonl";
  /** Also what keeps a request from naming a file outside the directory. */
  private static final Pattern ID = Pattern.compile("[A-Za-z0-9_-]{1,64}");
  private static final DateTimeFormatter ID_TIME =
      DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmssSSS'Z'").withZone(ZoneOffset.UTC);
  /** Several times the size of a frame. */
  private static final int TAIL_BYTES = 16 * 1024;

  private final Path directory;
  private final RecordingFormat format = new RecordingFormat();

  public RecordingStore(Path directory) {
    this.directory = directory.toAbsolutePath().normalize();
  }

  public RecordingWriter create(Instant now) throws IOException {
    Files.createDirectories(directory);
    String base = "rec-" + ID_TIME.format(now);
    for (int attempt = 1; ; attempt++) {
      String id = attempt == 1 ? base : base + "-" + attempt;
      try {
        return new RecordingWriter(id, file(id), now, format);
      } catch (FileAlreadyExistsException e) {
        if (attempt == 100) {
          throw e;
        }
      }
    }
  }

  /** Opens a recording for replay. */
  public RecordingReader open(String id) {
    if (!ID.matcher(id).matches() || !Files.isRegularFile(file(id))) {
      throw SimulatorException.notFound("There is no recording '" + id + "'");
    }
    try {
      return new RecordingReader(id, file(id), info(id, null).durationMs(), format);
    } catch (IOException e) {
      throw SimulatorException.conflict(
          "Recording '" + id + "' cannot be replayed: " + e.getMessage());
    }
  }

  /**
   * All readable recordings, newest first.
   *
   * @param activeId the one being written, or {@code null}.
   */
  public List<RecordingInfo> list(String activeId) {
    if (!Files.isDirectory(directory)) {
      return List.of();
    }
    List<String> ids;
    try (Stream<Path> files = Files.list(directory)) {
      ids =
          files
              .map(path -> path.getFileName().toString())
              .filter(name -> name.endsWith(EXTENSION))
              .map(name -> name.substring(0, name.length() - EXTENSION.length()))
              .filter(id -> ID.matcher(id).matches())
              .toList();
    } catch (IOException e) {
      throw new java.io.UncheckedIOException("Cannot list " + directory, e);
    }
    var result = new ArrayList<RecordingInfo>();
    for (String id : ids) {
      try {
        result.add(info(id, activeId));
      } catch (IOException e) {
        log.warn("Ignoring recording {}: {}", id, e.getMessage());
      }
    }
    result.sort(
        Comparator.comparing(RecordingInfo::startedAt).thenComparing(RecordingInfo::id).reversed());
    return result;
  }

  private RecordingInfo info(String id, String activeId) throws IOException {
    Path file = file(id);
    Instant startedAt;
    try (BufferedReader reader = Files.newBufferedReader(file)) {
      startedAt = format.parseHeader(String.valueOf(reader.readLine()));
    }
    return new RecordingInfo(
        id, startedAt, lastFrameTime(file), Files.size(file), id.equals(activeId));
  }

  /** Time of the last complete frame, found without reading the whole file. */
  private long lastFrameTime(Path file) throws IOException {
    byte[] tail;
    try (var access = new RandomAccessFile(file.toFile(), "r")) {
      long length = access.length();
      tail = new byte[(int) Math.min(length, TAIL_BYTES)];
      access.seek(length - tail.length);
      access.readFully(tail);
    }
    String text = new String(tail, StandardCharsets.UTF_8);
    int end = text.lastIndexOf('\n');
    int start = end <= 0 ? -1 : text.lastIndexOf('\n', end - 1);
    // Without a line break before it, the last line is the header.
    return start < 0 ? 0 : format.parseFrame(text.substring(start + 1, end)).t();
  }

  private Path file(String id) {
    return directory.resolve(id + EXTENSION);
  }
}
