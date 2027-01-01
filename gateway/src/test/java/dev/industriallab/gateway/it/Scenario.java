package dev.industriallab.gateway.it;

import static org.assertj.core.api.Assertions.assertThat;

import dev.industriallab.gateway.GatewayApplication;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.LongStream;
import java.util.stream.StreamSupport;
import org.awaitility.Awaitility;
import org.awaitility.core.ConditionFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.Banner;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Base of the integration tests: the whole gateway between a real OPC UA server and a real broker,
 * each behind a proxy, and a consumer. Every test has its own site, so the broker is shared.
 */
abstract class Scenario {

  static final JsonMapper JSON = JsonMapper.builder().build();
  static final HttpClient HTTP = HttpClient.newHttpClient();
  private static final AtomicInteger SITES = new AtomicInteger();

  @TempDir Path directory;

  final String site = "site" + SITES.incrementAndGet();
  final int plantPort = Ports.free();
  final int httpPort = Ports.free();
  TestPlant plant;
  TcpProxy plantProxy;
  TcpProxy brokerProxy;
  Consumer consumer;

  private final Deque<AutoCloseable> resources = new ArrayDeque<>();

  @BeforeEach
  void surroundings() throws Exception {
    plant = closeAfterwards(new TestPlant(plantPort, 0));
    plantProxy = closeAfterwards(new TcpProxy(plantPort));
    brokerProxy = closeAfterwards(new TcpProxy(TestBroker.shared().port()));
    consumer = closeAfterwards(new Consumer(TestBroker.shared(), site));
  }

  @AfterEach
  void close() throws Exception {
    while (!resources.isEmpty()) {
      resources.pop().close();
    }
  }

  /** Closed after the test, the last one first. */
  <T extends AutoCloseable> T closeAfterwards(T resource) {
    resources.push(resource);
    return resource;
  }

  /** Command line of the gateway: fast intervals, and the two variables of the plant. */
  List<String> arguments(String... more) {
    var arguments = new LinkedHashMap<String, String>();
    for (String argument :
        List.of(
            "--server.port=" + httpPort,
            "--gateway.site=" + site,
            "--gateway.stream-interval=100ms",
            "--gateway.reconnect.min-delay=50ms",
            "--gateway.reconnect.max-delay=200ms",
            "--gateway.opcua.endpoint=opc.tcp://127.0.0.1:" + plantProxy.port(),
            "--gateway.opcua.namespace-uri=" + TestPlant.NAMESPACE,
            "--gateway.opcua.sampling-interval=20ms",
            "--gateway.opcua.publishing-interval=50ms",
            "--gateway.opcua.keep-alive=300ms",
            "--gateway.mqtt.port=" + brokerProxy.port(),
            "--gateway.buffer.directory=" + directory.resolve("buffer"),
            "--gateway.tags[0].node-id=s=Level",
            "--gateway.tags[0].topic=Level",
            "--gateway.tags[0].unit=%",
            "--gateway.tags[1].node-id=s=Counter",
            "--gateway.tags[1].topic=Counter")) {
      arguments.put(argument.substring(0, argument.indexOf('=')), argument);
    }
    // The last value wins; Spring would join both.
    for (String argument : more) {
      arguments.put(argument.substring(0, argument.indexOf('=')), argument);
    }
    return List.copyOf(arguments.values());
  }

  /** Runs the gateway inside the test, until the test ends or the result is closed. */
  ConfigurableApplicationContext startGateway(String... more) {
    return closeAfterwards(
        new SpringApplicationBuilder(GatewayApplication.class)
            .registerShutdownHook(false)
            .bannerMode(Banner.Mode.OFF)
            .run(arguments(more).toArray(String[]::new)));
  }

  static ConditionFactory await() {
    return Awaitility.await()
        .pollDelay(Duration.ZERO)
        .pollInterval(Duration.ofMillis(20))
        .atMost(Duration.ofSeconds(30));
  }

  HttpResponse<String> get(String path) {
    try {
      return HTTP.send(
          HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + httpPort + path)).build(),
          HttpResponse.BodyHandlers.ofString());
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    } catch (InterruptedException e) {
      throw new IllegalStateException(e);
    }
  }

  JsonNode status() {
    HttpResponse<String> response = get("/api/status");
    assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
    return JSON.readTree(response.body());
  }

  static String link(JsonNode status, String name) {
    return status.path("links").path(name).path("status").asString();
  }

  void awaitLinks(String opcua, String mqtt) {
    await()
        .until(
            () -> {
              JsonNode status = status();
              return link(status, "OPCUA").equals(opcua) && link(status, "MQTT").equals(mqtt);
            });
  }

  static JsonNode tag(JsonNode status, String name) {
    return StreamSupport.stream(status.path("tags").spliterator(), false)
        .filter(t -> t.path("tag").asString().equals(name))
        .findFirst()
        .orElseThrow();
  }

  long buffered() {
    return status().path("messages").path("buffered").asLong();
  }

  /** Waits for that many values of the counter to arrive after the ones already received. */
  void awaitMoreCounter(int count) {
    int before = consumer.counter().size();
    await().until(() -> consumer.counter().size() >= before + count);
  }

  /** No number missing and none before its turn, apart from repetitions. */
  static void assertNothingLost(List<Long> distinct) {
    assertThat(distinct).isNotEmpty();
    assertThat(distinct)
        .containsExactlyElementsOf(
            LongStream.rangeClosed(distinct.getFirst(), distinct.getLast()).boxed().toList());
  }
}
