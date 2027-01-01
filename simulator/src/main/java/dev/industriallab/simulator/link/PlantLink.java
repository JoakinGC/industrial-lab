package dev.industriallab.simulator.link;

import dev.industriallab.simulator.Protocol;

/** One industrial protocol server, whose network side can be cut and restored. */
interface PlantLink {

  Protocol protocol();

  /** Listens for connections. Throws if the port cannot be bound. */
  void open() throws Exception;

  /** Closes the port and every connection. */
  void close() throws Exception;

  boolean isOpen();

  /** Releases everything; the link is not used again. */
  void shutdown() throws Exception;
}
