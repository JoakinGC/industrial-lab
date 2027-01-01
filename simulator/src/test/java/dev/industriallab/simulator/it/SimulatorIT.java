package dev.industriallab.simulator.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.industriallab.simulator.engine.SimulationEngine;
import dev.industriallab.simulator.link.LinkSupervisor;
import dev.industriallab.simulator.plant.Tag;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import org.awaitility.Awaitility;
import org.awaitility.core.ConditionFactory;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The whole application on free ports, driven only from outside. All the integration tests share
 * one instance, with short ticks so that changes show up soon; each test starts without faults,
 * in automatic mode and with the pumps stopped.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.DEFINED_PORT)
abstract class SimulatorIT {

  static final int OPCUA_PORT = freePort();
  static final int MODBUS_PORT = freePort();
  static final int HTTP_PORT = freePort();

  private static final JsonMapper JSON = JsonMapper.builder().build();
  static final HttpClient HTTP = HttpClient.newHttpClient();

  @LocalServerPort int httpPort;
  @Autowired private SimulationEngine engine;
  @Autowired private LinkSupervisor links;

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) throws IOException {
    Path dataDir = Files.createTempDirectory("simulator-it");
    registry.add("server.port", () -> HTTP_PORT);
    registry.add("simulator.data-dir", dataDir::toString);
    registry.add("simulator.opcua.port", () -> OPCUA_PORT);
    registry.add("simulator.modbus.port", () -> MODBUS_PORT);
    registry.add("simulator.tick", () -> "50ms");
    registry.add("simulator.stream-interval", () -> "200ms");
  }

  @BeforeEach
  void reset() {
    if (engine.snapshot().replay() != null) {
      engine.stopReplay();
    }
    if (engine.snapshot().recordingId() != null) {
      engine.stopRecording();
    }
    engine.clearFaults();
    engine.write(Map.of(Tag.AUTO_MODE, true, Tag.PUMP1_COMMAND, false, Tag.PUMP2_COMMAND, false));
    await().until(() -> !links.status().containsValue(false));
  }

  static ConditionFactory await() {
    return Awaitility.await()
        .pollDelay(Duration.ZERO)
        .pollInterval(Duration.ofMillis(25))
        .atMost(Duration.ofSeconds(30));
  }

  /** Status and body (a missing node if it is empty) of a request with an optional JSON body. */
  record Response(int status, JsonNode body) {}

  Response http(String method, String path, String body) {
    HttpRequest.Builder request = HttpRequest.newBuilder(uri(path));
    request.method(
        method,
        body == null
            ? HttpRequest.BodyPublishers.noBody()
            : HttpRequest.BodyPublishers.ofString(body));
    // Every POST has to declare it, with or without a body.
    if (body != null || method.equals("POST")) {
      request.header("Content-Type", "application/json");
    }
    try {
      HttpResponse<String> response =
          HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
      return new Response(response.statusCode(), JSON.readTree(response.body()));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    } catch (InterruptedException e) {
      throw new IllegalStateException(e);
    }
  }

  static JsonNode json(String text) {
    return JSON.readTree(text);
  }

  URI uri(String path) {
    return URI.create("http://127.0.0.1:" + httpPort + path);
  }

  /** Adds a fault through the API and returns its id. */
  String addFault(String body) {
    Response response = http("POST", "/api/faults", body);
    assertThat(response.status()).as("%s", response.body()).isEqualTo(201);
    return response.body().path("id").asString();
  }

  void removeFault(String id) {
    assertThat(http("DELETE", "/api/faults/" + id, null).status()).isEqualTo(204);
  }

  /** Records for at least half a second with that fault active, removes it and returns the id. */
  String recordWithFault(String fault) {
    String faultId = addFault(fault);
    String id = http("POST", "/api/recordings/start", null).body().path("id").asString();
    await()
        .until(
            () ->
                http("GET", "/api/recordings", null).body().path(0).path("durationMs").asLong()
                    >= 500);
    assertThat(http("POST", "/api/recordings/stop", null).status()).isEqualTo(200);
    removeFault(faultId);
    return id;
  }

  /** Starts a replay slow enough not to end while the test looks at it. */
  void startSlowReplay(String id) {
    assertThat(http("POST", "/api/recordings/" + id + "/replay?speed=0.1", null).status())
        .isEqualTo(200);
  }

  void stopReplay() {
    assertThat(http("POST", "/api/recordings/replay/stop", null).status()).isEqualTo(204);
  }

  static void assertRefused(int port) {
    assertThatThrownBy(() -> new Socket(InetAddress.getLoopbackAddress(), port).close())
        .isInstanceOf(ConnectException.class);
  }

  /** Below the range Linux gives to outgoing connections, which could take it during a cut. */
  private static int freePort() {
    int start = ThreadLocalRandom.current().nextInt(10_000);
    for (int i = 0; i < 10_000; i++) {
      int port = 20_000 + (start + i) % 10_000;
      try (var socket = new ServerSocket(port, 1, InetAddress.getLoopbackAddress())) {
        return socket.getLocalPort();
      } catch (IOException e) {
        // Taken: try the next one.
      }
    }
    throw new IllegalStateException("No free port");
  }
}
