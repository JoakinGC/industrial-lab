package dev.industriallab.gateway.buffer;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.zip.CRC32C;

/**
 * A message as a line of text: {@code <crc32c> <sequence> <topic>TAB<payload>LF}. The checksum
 * covers everything after it, so a line cut or damaged by a crash is told from a good one.
 */
final class LineFormat {

  record Line(long sequence, String topic, byte[] payload) {}

  private static final int CHECKSUM_LENGTH = 8;

  private LineFormat() {}

  static byte[] encode(long sequence, String topic, byte[] payload) {
    byte[] head = (sequence + " " + topic + "\t").getBytes(StandardCharsets.UTF_8);
    byte[] body = ByteBuffer.allocate(head.length + payload.length).put(head).put(payload).array();
    return ByteBuffer.allocate(CHECKSUM_LENGTH + 1 + body.length + 1)
        .put(checksum(body, 0, body.length))
        .put((byte) ' ')
        .put(body)
        .put((byte) '\n')
        .array();
  }

  /** The message in {@code length} bytes, without the line feed, or null if it is damaged. */
  static Line decode(byte[] bytes, int offset, int length) {
    int body = offset + CHECKSUM_LENGTH + 1;
    int end = offset + length;
    if (length <= CHECKSUM_LENGTH + 1) {
      return null;
    }
    byte[] expected = checksum(bytes, body, end - body);
    for (int i = 0; i < CHECKSUM_LENGTH; i++) {
      if (bytes[offset + i] != expected[i]) {
        return null;
      }
    }
    int space = indexOf(bytes, (byte) ' ', body, end);
    int tab = indexOf(bytes, (byte) '\t', body, end);
    if (space < 0 || tab < space) {
      return null;
    }
    try {
      long sequence =
          Long.parseLong(new String(bytes, body, space - body, StandardCharsets.US_ASCII));
      String topic = new String(bytes, space + 1, tab - space - 1, StandardCharsets.UTF_8);
      byte[] payload = Arrays.copyOfRange(bytes, tab + 1, end);
      return new Line(sequence, topic, payload);
    } catch (NumberFormatException e) {
      return null;
    }
  }

  static int indexOf(byte[] bytes, byte wanted, int from, int to) {
    for (int i = from; i < to; i++) {
      if (bytes[i] == wanted) {
        return i;
      }
    }
    return -1;
  }

  private static byte[] checksum(byte[] bytes, int offset, int length) {
    var crc = new CRC32C();
    crc.update(bytes, offset, length);
    return "%08x".formatted(crc.getValue()).getBytes(StandardCharsets.US_ASCII);
  }
}
