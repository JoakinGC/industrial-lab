package dev.industriallab.gateway.it;

import static org.assertj.core.api.Assertions.assertThatCode;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import org.junit.jupiter.api.Test;

class TcpProxyTest {

  /** It used to fail once in 200 times, which made other tests fail now and then. */
  @Test
  void itCanBeOpenedAgainRightAfterACut() throws Exception {
    try (var target = new ServerSocket(Ports.free(), 50, InetAddress.getLoopbackAddress());
        var proxy = new TcpProxy(target.getLocalPort())) {
      for (int i = 0; i < 1_000; i++) {
        try (var client = new Socket(InetAddress.getLoopbackAddress(), proxy.port())) {
          client.getOutputStream().write(1);
          target.accept().close();
          proxy.cut();
          assertThatCode(proxy::open).doesNotThrowAnyException();
        }
      }
    }
  }
}
