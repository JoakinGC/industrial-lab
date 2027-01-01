package dev.industriallab.gateway.buffer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.Random;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class DiskBufferTest {

  private static final int BIG = 1024 * 1024;

  @TempDir Path directory;
  private DiskBuffer buffer;

  @BeforeEach
  void open() throws IOException {
    buffer = new DiskBuffer(directory, BIG);
  }

  @AfterEach
  void close() throws IOException {
    buffer.close();
  }

  private void reopen(int maxBytes) throws IOException {
    buffer.close();
    buffer = new DiskBuffer(directory, maxBytes);
  }

  private void append(String... payloads) throws IOException {
    for (String payload : payloads) {
      buffer.append("lab/süd/tag", payload.getBytes(StandardCharsets.UTF_8));
    }
  }

  private static String text(BufferedMessage message) {
    return message == null ? null : new String(message.payload(), StandardCharsets.UTF_8);
  }

  private List<BufferedMessage> readAll() throws IOException {
    var all = new ArrayList<BufferedMessage>();
    BufferedMessage message;
    while ((message = buffer.next()) != null) {
      all.add(message);
    }
    return all;
  }

  private List<String> readTexts() throws IOException {
    return readAll().stream().map(DiskBufferTest::text).toList();
  }

  private List<Path> segments() throws IOException {
    try (Stream<Path> files = Files.list(directory)) {
      return files.filter(f -> f.toString().endsWith(".log")).sorted().toList();
    }
  }

  @Test
  void messagesComeOutInOrderAndStayUntilAcknowledged() throws IOException {
    append("a", "b €", "c");
    BufferedMessage first = buffer.next();
    assertThat(first.topic()).isEqualTo("lab/süd/tag");
    assertThat(text(first)).isEqualTo("a");
    assertThat(text(buffer.next())).isEqualTo("b €");
    buffer.acknowledge(first);
    append("d");
    assertThat(readTexts()).containsExactly("c", "d");
    buffer.rewind();
    assertThat(readTexts()).containsExactly("b €", "c", "d");
    assertThat(buffer.stats().pending()).isEqualTo(3);
  }

  @Test
  void whatIsNotAcknowledgedSurvivesARestart() throws IOException {
    append("a", "b", "c");
    buffer.acknowledge(buffer.next());
    reopen(BIG);
    append("d");
    List<BufferedMessage> all = readAll();
    assertThat(all).extracting(DiskBufferTest::text).containsExactly("b", "c", "d");
    assertThat(all).extracting(BufferedMessage::sequence).containsExactly(2L, 3L, 4L);
    for (BufferedMessage message : all) {
      buffer.acknowledge(message);
    }
    reopen(BIG);
    assertThat(buffer.next()).isNull();
    assertThat(segments()).isEmpty();
    append("e");
    assertThat(buffer.next().sequence()).as("numbers are not used twice").isEqualTo(5);
  }

  @ParameterizedTest
  @ValueSource(ints = {1, 2, 10, 20})
  void aLastLineCutByACrashIsSkippedAndCounted(int missing) throws IOException {
    append("a", "b", "last message");
    buffer.close();
    Path file = segments().getLast();
    byte[] bytes = Files.readAllBytes(file);
    Files.write(file, Arrays.copyOf(bytes, bytes.length - missing));
    buffer = new DiskBuffer(directory, BIG);
    append("after");
    assertThat(readTexts()).containsExactly("a", "b", "after");
    assertThat(buffer.stats().discarded()).isEqualTo(1);
    assertThat(buffer.stats().pending()).isEqualTo(3);
  }

  @Test
  void aDamagedLineDoesNotBlockTheRest() throws IOException {
    append("a", "damaged", "c");
    buffer.close();
    Path file = segments().getLast();
    Files.writeString(file, Files.readString(file).replace("damaged", "dam\0ged"));
    buffer = new DiskBuffer(directory, BIG);
    List<BufferedMessage> all = readAll();
    assertThat(all).extracting(DiskBufferTest::text).containsExactly("a", "c");
    for (BufferedMessage message : all) {
      buffer.acknowledge(message);
    }
    assertThat(buffer.stats().pending()).isZero();
    assertThat(buffer.stats().discarded()).isEqualTo(1);
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "garbage", "garbage\n"})
  void withoutAValidPositionEverythingIsSentAgain(String cursor) throws IOException {
    append("a", "b");
    buffer.acknowledge(buffer.next());
    buffer.close();
    Files.writeString(directory.resolve("cursor"), cursor);
    buffer = new DiskBuffer(directory, BIG);
    assertThat(readTexts()).containsExactly("a", "b");
  }

  @Test
  void whenItIsFullTheOldestAreDiscardedAndCounted() throws IOException {
    int max = 16 * 1024;
    reopen(max);
    String[] sent = IntStream.range(0, 2000).mapToObj(i -> "message " + i).toArray(String[]::new);
    append(sent);
    DiskBuffer.Stats stats = buffer.stats();
    assertThat(stats.pendingBytes()).isBetween(max * 3L / 4, (long) max);
    long onDisk = 0;
    for (Path segment : segments()) {
      onDisk += Files.size(segment);
    }
    assertThat(onDisk).isLessThanOrEqualTo(max);
    assertThat(stats.pending() + stats.discarded()).isEqualTo(sent.length);
    assertThat(readTexts())
        .containsExactly(
            Arrays.copyOfRange(sent, (int) stats.discarded(), sent.length));
  }

  @Test
  void aMessageDiscardedWhileItWasBeingSentCanStillBeAcknowledged() throws IOException {
    reopen(4 * 1024);
    append("first");
    BufferedMessage first = buffer.next();
    for (int i = 0; i < 500; i++) {
      append("filler " + i);
    }
    DiskBuffer.Stats before = buffer.stats();
    buffer.acknowledge(first);
    assertThat(buffer.stats()).isEqualTo(before);
    BufferedMessage next = buffer.next();
    assertThat(next.sequence()).isEqualTo(before.discarded() + 1);
    buffer.acknowledge(next);
    assertThat(buffer.stats().pending()).isEqualTo(before.pending() - 1);
  }

  @Test
  void aRejectedMessageCountsAsDiscarded() throws IOException {
    append("a", "b");
    buffer.reject(buffer.next());
    assertThat(buffer.stats().discarded()).isEqualTo(1);
    buffer.rewind();
    assertThat(readTexts()).containsExactly("b");
  }

  @Test
  void aMessageLargerThanTheBufferIsRefusedWithoutHarm() throws IOException {
    reopen(4 * 1024);
    append("a");
    assertThatThrownBy(() -> append("x".repeat(5000)))
        .isInstanceOf(IOException.class)
        .hasMessageContaining("larger than the whole buffer");
    append("y".repeat(3000), "b");
    assertThat(readTexts()).last().isEqualTo("b");
    assertThat(buffer.stats().discarded()).isEqualTo(1);
    assertThat(buffer.stats().failing()).isFalse();
  }

  @Test
  void messagesLongerThanTheReadBlockAreReadWhole() throws IOException {
    reopen(16 * BIG);
    String big = "z".repeat(300_000);
    append("a", big, "b");
    assertThat(readTexts()).containsExactly("a", big, "b");
  }

  @Test
  void afterADiskErrorItCountsTheLossAndGoesOn() throws IOException {
    append("a");
    for (Path file : segments()) {
      Files.delete(file);
    }
    Path moved = directory.resolveSibling(directory.getFileName() + "-moved");
    // Fills the segment so that the next message needs a new file, which cannot be created.
    Files.move(directory, moved);
    try {
      assertThatThrownBy(
              () -> {
                for (int i = 0; i < BIG / 16; i++) {
                  append("filler " + i);
                }
              })
          .isInstanceOf(IOException.class);
      assertThat(buffer.stats().failing()).isTrue();
      assertThat(buffer.stats().discarded()).isEqualTo(1);
    } finally {
      Files.move(moved, directory);
    }
    append("b");
    assertThat(buffer.stats().failing()).isFalse();
  }

  @Test
  void twoGatewaysCannotShareTheDirectory() {
    assertThatThrownBy(() -> new DiskBuffer(directory, BIG))
        .isInstanceOf(IOException.class)
        .hasMessageContaining("in use by another gateway");
  }

  /** Random operations, restarts included, compared with a queue in memory. */
  @ParameterizedTest
  @ValueSource(longs = {1, 2, 3, 4, 5})
  void behavesLikeAQueue(long seed) throws IOException {
    var random = new Random(seed);
    reopen(64 * 1024);
    Deque<String> expected = new ArrayDeque<>();
    Deque<BufferedMessage> read = new ArrayDeque<>();
    for (int step = 0; step < 3000; step++) {
      int action = random.nextInt(100);
      if (action < 45 && expected.size() < 300) {
        String payload = step + "-" + "p".repeat(random.nextInt(100));
        append(payload);
        expected.add(payload);
      } else if (action < 70) {
        BufferedMessage next = buffer.next();
        if (next != null) {
          read.add(next);
        } else {
          assertThat(read).hasSameSizeAs(expected);
        }
      } else if (action < 95 && !read.isEmpty()) {
        BufferedMessage first = read.poll();
        assertThat(text(first)).isEqualTo(expected.poll());
        buffer.acknowledge(first);
      } else if (action < 98) {
        buffer.rewind();
        read.clear();
      } else if (action == 98) {
        reopen(64 * 1024);
        read.clear();
      } else if (action == 99) {
        buffer.sync();
      }
      assertThat(buffer.stats().pending()).isEqualTo(expected.size());
    }
    buffer.rewind();
    assertThat(readTexts()).containsExactlyElementsOf(expected);
    assertThat(buffer.stats().discarded()).isZero();
  }
}
