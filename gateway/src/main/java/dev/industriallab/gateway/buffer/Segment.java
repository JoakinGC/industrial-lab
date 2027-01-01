package dev.industriallab.gateway.buffer;

import java.nio.file.Path;

/** One file of the buffer. Mutable, and guarded by the lock of its {@link DiskBuffer}. */
final class Segment {

  final Path file;
  /** Valid bytes; a failed write may have left more in the file. */
  long bytes;
  /** Position after the last acknowledged message. */
  long acknowledged;
  /** Messages not yet acknowledged. */
  long pending;
  /** Deleted because the buffer was full. */
  boolean dropped;

  Segment(Path file) {
    this.file = file;
  }
}
