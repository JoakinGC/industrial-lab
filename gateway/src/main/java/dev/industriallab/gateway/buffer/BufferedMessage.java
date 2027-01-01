package dev.industriallab.gateway.buffer;

/** A message read from the buffer, to be given back to {@link DiskBuffer#acknowledge}. */
public final class BufferedMessage {

  private final long sequence;
  private final String topic;
  private final byte[] payload;
  final Segment segment;
  final long end;

  BufferedMessage(long sequence, String topic, byte[] payload, Segment segment, long end) {
    this.sequence = sequence;
    this.topic = topic;
    this.payload = payload;
    this.segment = segment;
    this.end = end;
  }

  /** Position in the whole history of the buffer: always increasing, also across restarts. */
  public long sequence() {
    return sequence;
  }

  public String topic() {
    return topic;
  }

  public byte[] payload() {
    return payload;
  }
}
