package dev.industriallab.gateway.buffer;

import static java.nio.file.StandardOpenOption.CREATE;
import static java.nio.file.StandardOpenOption.READ;
import static java.nio.file.StandardOpenOption.TRUNCATE_EXISTING;
import static java.nio.file.StandardOpenOption.WRITE;

import java.io.Closeable;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.ClosedChannelException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Bounded first-in, first-out queue of messages kept in files.
 *
 * <p>Messages are appended to numbered files (segments) and read in the same order. Reading does
 * not remove them: only {@link #acknowledge} does, and {@link #rewind} goes back to the first one
 * not acknowledged. The position reached is kept in a small file, {@code cursor}; if that is lost
 * or out of date after a crash, some messages are read again, never skipped.
 *
 * <p>When a message does not fit, the oldest segment is deleted, that is, about one sixteenth of
 * the buffer: with telemetry the latest values matter most.
 *
 * <p>A message is safe from a crash of the process as soon as {@link #append} returns, and from a
 * power cut after the next {@link #sync}. Safe for use by several threads.
 */
public final class DiskBuffer implements Closeable {

  /**
   * @param pending messages waiting to be acknowledged.
   * @param pendingBytes what they take on disk.
   * @param discarded messages lost since the start: buffer full, disk error, damaged on
   *     disk or impossible to send.
   * @param failing whether the last write failed.
   */
  public record Stats(
      long pending, long pendingBytes, long maxBytes, long discarded, boolean failing) {}

  private static final Logger log = LoggerFactory.getLogger(DiskBuffer.class);

  private static final String SUFFIX = ".log";
  private static final int SEGMENTS = 16;
  private static final int READ_BYTES = 64 * 1024;

  private final Path directory;
  private final long maxBytes;
  private final long segmentBytes;
  private final FileChannel lockFile;
  private final FileLock lock;
  private final FileChannel cursor;

  /** Oldest first. The last one is being written if {@link #writer} is not null. */
  private final Deque<Segment> segments = new ArrayDeque<>();

  private FileChannel writer;
  private long nextSequence;
  private long totalBytes;
  private long pending;
  private long discarded;
  private boolean failing;
  private boolean dirty;
  private boolean fullReported;

  /** Where to go on reading, and what is already read from there. */
  private Segment reading;
  private long readPosition;
  private final Deque<BufferedMessage> readAhead = new ArrayDeque<>();

  /**
   * Opens the buffer with whatever a previous run left in it.
   *
   * @throws IOException if the directory cannot be used, or another process is using it.
   */
  public DiskBuffer(Path directory, long maxBytes) throws IOException {
    this.directory = directory;
    this.maxBytes = maxBytes;
    this.segmentBytes = maxBytes / SEGMENTS;
    Files.createDirectories(directory);
    lockFile = FileChannel.open(directory.resolve("lock"), CREATE, WRITE);
    try {
      lock = lock();
      cursor = FileChannel.open(directory.resolve("cursor"), CREATE, READ, WRITE);
      try {
        load();
      } catch (IOException | RuntimeException e) {
        cursor.close();
        throw e;
      }
    } catch (IOException | RuntimeException e) {
      lockFile.close();
      throw e;
    }
  }

  private FileLock lock() throws IOException {
    FileLock acquired;
    try {
      acquired = lockFile.tryLock();
    } catch (OverlappingFileLockException e) {
      acquired = null;
    }
    if (acquired == null) {
      throw new IOException(
          "The buffer " + directory.toAbsolutePath() + " is in use by another gateway");
    }
    return acquired;
  }

  private void load() throws IOException {
    long acknowledged = readCursor();
    long last = acknowledged;
    List<Path> files;
    try (Stream<Path> found = Files.list(directory)) {
      files = found.filter(f -> f.getFileName().toString().endsWith(SUFFIX)).sorted().toList();
    }
    for (Path file : files) {
      var segment = new Segment(file);
      last = Math.max(last, scan(segment, acknowledged));
      if (segment.pending == 0) {
        Files.delete(file);
      } else {
        segments.addLast(segment);
        totalBytes += segment.bytes;
        pending += segment.pending;
      }
    }
    nextSequence = last + 1;
    rewind();
    if (pending > 0) {
      log.info("{} messages from the previous run are waiting in the buffer", pending);
    }
  }

  /** Counts the messages of a file left by a previous run and returns the last sequence in it. */
  private long scan(Segment segment, long acknowledged) throws IOException {
    segment.bytes = Files.size(segment.file);
    long damaged = 0;
    long last = 0;
    long position = 0;
    while (position < segment.bytes) {
      Chunk chunk = readChunk(segment, position);
      for (Chunk.Part part : chunk.parts()) {
        position = part.end();
        if (part.line() == null) {
          damaged++;
          continue;
        }
        last = part.line().sequence();
        if (last <= acknowledged) {
          segment.acknowledged = position;
          damaged = 0;
        } else {
          segment.pending++;
        }
      }
    }
    if (damaged > 0) {
      discarded += damaged;
      log.warn(
          "Skipped {} damaged or incomplete message(s) in {}, probably cut by a crash",
          damaged,
          segment.file.getFileName());
    }
    return last;
  }

  /**
   * Adds a message at the end, deleting the oldest ones if it does not fit.
   *
   * @throws IOException if it cannot be written; the message is lost, and counted as discarded.
   */
  public synchronized void append(String topic, byte[] payload) throws IOException {
    byte[] line = LineFormat.encode(nextSequence, topic, payload);
    if (line.length > maxBytes) {
      discarded++;
      throw new IOException("A message for " + topic + " is larger than the whole buffer");
    }
    try {
      if (writer == null || segments.getLast().bytes + line.length > segmentBytes) {
        closeWriter();
        makeRoom(line.length);
        startSegment();
      } else {
        makeRoom(line.length);
        if (segments.isEmpty()) {
          startSegment();
        }
      }
      writeFully(writer, line);
    } catch (IOException e) {
      discarded++;
      failing = true;
      abandonWriter();
      throw e;
    }
    failing = false;
    dirty = true;
    Segment segment = segments.getLast();
    segment.bytes += line.length;
    segment.pending++;
    totalBytes += line.length;
    pending++;
    nextSequence++;
  }

  private void makeRoom(int bytes) throws IOException {
    while (totalBytes + bytes > maxBytes && !segments.isEmpty()) {
      if (writer != null && segments.size() == 1) {
        writer.close();
        writer = null;
      }
      if (!fullReported && segments.getFirst().pending > 0) {
        fullReported = true;
        log.warn("The buffer is full: from now on the oldest messages are discarded");
      }
      discard(segments.getFirst());
    }
  }

  private void discard(Segment segment) throws IOException {
    discarded += segment.pending;
    pending -= segment.pending;
    segment.dropped = true;
    remove(segment);
  }

  private void startSegment() throws IOException {
    var segment = new Segment(directory.resolve("%020d%s".formatted(nextSequence, SUFFIX)));
    writer = FileChannel.open(segment.file, CREATE, WRITE, TRUNCATE_EXISTING);
    segments.addLast(segment);
    if (reading == null) {
      reading = segment;
      readPosition = 0;
    }
  }

  /** Ends the segment being written. If it was all acknowledged, it is of no more use. */
  private void closeWriter() throws IOException {
    if (writer == null) {
      return;
    }
    try (FileChannel closing = writer) {
      writer = null;
      closing.force(false);
    }
    if (segments.getLast().pending == 0) {
      remove(segments.getLast());
    }
  }

  /** After an error: what follows goes to a new file, away from a line perhaps half written. */
  private void abandonWriter() {
    try {
      if (writer != null) {
        writer.truncate(segments.getLast().bytes);
      }
      closeWriter();
    } catch (IOException e) {
      log.debug("Error closing a buffer file", e);
    }
  }

  private void remove(Segment segment) throws IOException {
    segments.remove(segment);
    totalBytes -= segment.bytes;
    if (reading == segment) {
      readAhead.clear();
      reading = segments.peekFirst();
      readPosition = reading == null ? 0 : reading.acknowledged;
    }
    Files.deleteIfExists(segment.file);
  }

  /** The next message not read since the last {@link #rewind}, or null if there are no more. */
  public synchronized BufferedMessage next() throws IOException {
    while (readAhead.isEmpty() && reading != null) {
      if (readPosition < reading.bytes) {
        for (Chunk.Part part : readChunk(reading, readPosition).parts()) {
          readPosition = part.end();
          if (part.line() != null) {
            LineFormat.Line line = part.line();
            readAhead.add(
                new BufferedMessage(
                    line.sequence(), line.topic(), line.payload(), reading, part.end()));
          }
        }
      } else {
        Segment following = after(reading);
        if (following == null) {
          return null;
        }
        reading = following;
        readPosition = following.acknowledged;
      }
    }
    return readAhead.poll();
  }

  private Segment after(Segment segment) {
    boolean found = false;
    for (Segment candidate : segments) {
      if (found) {
        return candidate;
      }
      found = candidate == segment;
    }
    return null;
  }

  /**
   * Removes a message. They must be acknowledged in the order they were read; one that was
   * discarded meanwhile, because the buffer got full, is ignored.
   */
  public synchronized void acknowledge(BufferedMessage message) throws IOException {
    Segment segment = message.segment;
    if (segment.dropped) {
      return;
    }
    if (message.end <= segment.acknowledged) {
      throw new IllegalStateException("Acknowledged out of order: " + message.sequence());
    }
    while (segments.getFirst() != segment) {
      // Reading went past it, so anything still pending there could not be read.
      discard(segments.getFirst());
    }
    segment.acknowledged = message.end;
    segment.pending--;
    pending--;
    try {
      writeCursor(message.sequence());
    } finally {
      boolean beingWritten = writer != null && segments.size() == 1;
      if (segment.pending == 0 && !beingWritten) {
        remove(segment);
      }
    }
  }

  /** Removes, as {@link #acknowledge} does, a message that can never be sent. */
  public synchronized void reject(BufferedMessage message) throws IOException {
    if (!message.segment.dropped) {
      discarded++;
      acknowledge(message);
    }
  }

  /** Makes {@link #next} start again from the first message not acknowledged. */
  public synchronized void rewind() {
    readAhead.clear();
    reading = segments.peekFirst();
    readPosition = reading == null ? 0 : reading.acknowledged;
  }

  /** Forces what is waiting to the disk, so that it also survives a power cut. */
  public void sync() throws IOException {
    FileChannel channel;
    synchronized (this) {
      if (!dirty || pending == 0 || writer == null) {
        return;
      }
      dirty = false;
      channel = writer;
    }
    try {
      // Without the lock: it may take long, and messages keep arriving.
      channel.force(false);
    } catch (ClosedChannelException e) {
      // The segment was finished meanwhile, which forces it too.
    }
  }

  public synchronized Stats stats() {
    Segment oldest = segments.peekFirst();
    long acknowledged = oldest == null ? 0 : oldest.acknowledged;
    return new Stats(pending, totalBytes - acknowledged, maxBytes, discarded, failing);
  }

  @Override
  public synchronized void close() throws IOException {
    try (lockFile; lock; cursor) {
      closeWriter();
      cursor.force(false);
    }
  }

  /** Lines read together. */
  private record Chunk(List<Part> parts) {
    /**
     * @param line null if it is damaged.
     * @param end position in the file after it.
     */
    record Part(LineFormat.Line line, long end) {}
  }

  /** Reads some whole lines, at least one. What is left at the end without a line feed is one. */
  private static Chunk readChunk(Segment segment, long position) throws IOException {
    long available = segment.bytes - position;
    int size = (int) Math.min(READ_BYTES, available);
    try (FileChannel channel = FileChannel.open(segment.file, READ)) {
      while (true) {
        ByteBuffer buffer = ByteBuffer.allocate(size);
        while (buffer.hasRemaining()) {
          if (channel.read(buffer, position + buffer.position()) < 0) {
            throw new IOException("The buffer file " + segment.file + " has been cut");
          }
        }
        byte[] bytes = buffer.array();
        var parts = new ArrayList<Chunk.Part>();
        int start = 0;
        int end;
        while ((end = LineFormat.indexOf(bytes, (byte) '\n', start, size)) >= 0) {
          parts.add(
              new Chunk.Part(LineFormat.decode(bytes, start, end - start), position + end + 1));
          start = end + 1;
        }
        if (size == available && start < size) {
          parts.add(new Chunk.Part(null, position + size));
        }
        if (!parts.isEmpty()) {
          return new Chunk(parts);
        }
        // A line longer than what was read.
        size = (int) Math.min(size * 2L, Math.min(available, Integer.MAX_VALUE - 8));
      }
    }
  }

  private static void writeFully(FileChannel channel, byte[] bytes) throws IOException {
    ByteBuffer buffer = ByteBuffer.wrap(bytes);
    while (buffer.hasRemaining()) {
      channel.write(buffer);
    }
  }

  /** The cursor has the format of a message without topic or payload. */
  private void writeCursor(long sequence) throws IOException {
    ByteBuffer buffer = ByteBuffer.wrap(LineFormat.encode(sequence, "", new byte[0]));
    int position = 0;
    while (buffer.hasRemaining()) {
      position += cursor.write(buffer, position);
    }
  }

  private long readCursor() throws IOException {
    ByteBuffer buffer = ByteBuffer.allocate(64);
    cursor.read(buffer, 0);
    String text = new String(buffer.array(), 0, buffer.position(), StandardCharsets.US_ASCII);
    int end = text.indexOf('\n');
    LineFormat.Line line = end < 0 ? null : LineFormat.decode(buffer.array(), 0, end);
    if (line == null && !text.isEmpty()) {
      log.warn("The position of the buffer is damaged: everything left in it will be sent again");
    }
    return line == null ? 0 : line.sequence();
  }
}
