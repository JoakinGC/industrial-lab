package dev.industriallab.alarms.it;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Stands between the application and a server to cut the cable, or to make the server go silent. */
final class TcpProxy implements AutoCloseable {

  private final int port = Ports.free();
  private final int target;
  private final Set<Socket> sockets = ConcurrentHashMap.newKeySet();
  private volatile ServerSocket listener;
  private volatile Thread acceptor;
  private volatile boolean silent;

  /** Starts open. */
  TcpProxy(int target) throws IOException {
    this.target = target;
    open();
  }

  int port() {
    return port;
  }

  void open() throws IOException {
    silent = false;
    var socket = new ServerSocket();
    socket.setReuseAddress(true);
    socket.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), port));
    listener = socket;
    acceptor = Thread.ofVirtual().start(() -> accept(socket));
  }

  /** Closes every connection and refuses new ones. */
  void cut() throws IOException {
    listener.close();
    try {
      // The port is not free until the thread that was accepting has left it.
      acceptor.join();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
    for (Socket socket : sockets) {
      socket.close();
    }
    sockets.clear();
  }

  /** From now on the server receives everything, but nothing of what it says arrives. */
  void silence() {
    silent = true;
  }

  private void accept(ServerSocket from) {
    while (!from.isClosed()) {
      try {
        Socket client = from.accept();
        sockets.add(client);
        var server = new Socket(InetAddress.getLoopbackAddress(), target);
        sockets.add(server);
        if (from.isClosed()) {
          client.close();
          server.close();
        }
        Thread.ofVirtual().start(() -> copy(client, server, false));
        Thread.ofVirtual().start(() -> copy(server, client, true));
      } catch (IOException e) {
        // Closed on purpose, or the target is not there and the client is left waiting.
        if (!from.isClosed()) {
          sockets.forEach(TcpProxy::closeQuietly);
        }
      }
    }
  }

  private void copy(Socket from, Socket to, boolean answers) {
    byte[] bytes = new byte[8192];
    try (from; to) {
      int read;
      while ((read = from.getInputStream().read(bytes)) >= 0) {
        if (!(answers && silent)) {
          to.getOutputStream().write(bytes, 0, read);
        }
      }
    } catch (IOException e) {
      // One of the two ends has gone; both are closed.
    }
  }

  private static void closeQuietly(Socket socket) {
    try {
      socket.close();
    } catch (IOException e) {
      // Nothing else to do.
    }
  }

  @Override
  public void close() throws IOException {
    cut();
  }
}
