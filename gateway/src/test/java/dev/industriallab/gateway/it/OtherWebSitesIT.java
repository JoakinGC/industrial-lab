package dev.industriallab.gateway.it;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The name of another site made to resolve to this machine ("DNS rebinding"). */
class OtherWebSitesIT extends Scenario {

  @Test
  void onlyKnownHostNamesCanRead() throws Exception {
    startGateway();
    for (String path : List.of("/api/status", "/api/stream", "/actuator/health", "/probe.txt")) {
      for (String host : List.of("evil.example", "localhost.evil.example:" + httpPort)) {
        assertThat(rawGet(path, host)).as("%s %s", path, host).startsWith("HTTP/1.1 403");
      }
    }
    for (String host : List.of("127.0.0.1:" + httpPort, "LocalHost", "[::1]:" + httpPort)) {
      assertThat(rawGet("/api/status", host)).as(host).startsWith("HTTP/1.1 200");
    }
  }

  @Test
  void theNamesCanBeChosen() throws Exception {
    startGateway("--gateway.allowed-hosts=gateway.example,127.0.0.1");
    assertThat(rawGet("/api/status", "gateway.example:" + httpPort)).startsWith("HTTP/1.1 200");
    assertThat(rawGet("/api/status", "localhost")).startsWith("HTTP/1.1 403");
  }

  /** The client of Java does not let the host be changed. */
  private String rawGet(String path, String host) throws IOException {
    try (var socket = new Socket("127.0.0.1", httpPort)) {
      socket
          .getOutputStream()
          .write(
              ("GET " + path + " HTTP/1.1\r\nHost: " + host + "\r\nConnection: close\r\n\r\n")
                  .getBytes(StandardCharsets.US_ASCII));
      return new BufferedReader(
              new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))
          .readLine();
    }
  }
}
