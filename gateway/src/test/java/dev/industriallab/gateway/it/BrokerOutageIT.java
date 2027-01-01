package dev.industriallab.gateway.it;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class BrokerOutageIT extends Scenario {

  @Test
  void nothingIsLostOrReorderedWhenTheConnectionIsCut() throws Exception {
    startGateway();
    awaitMoreCounter(10);
    for (int outage = 1; outage <= 3; outage++) {
      brokerProxy.cut();
      await().until(() -> link(status(), "MQTT").equals("DOWN"));
      await().until(() -> buffered() >= 50);
      brokerProxy.open();
      // Samples keep arriving while the buffer is being sent.
      await().until(() -> buffered() <= 5);
      awaitMoreCounter(20);
    }
    assertNothingLost(consumer.distinctCounter());
    JsonNode status = status();
    assertThat(status.path("messages").path("discarded").asLong()).isZero();
    assertThat(status.path("links").path("MQTT").path("reconnections").asLong())
        .isGreaterThanOrEqualTo(3);
    // The error stays visible, with its time, after the recovery.
    assertThat(status.path("lastError").path("source").asString()).isEqualTo("MQTT");
  }

  @Test
  void whatTheBrokerDoesNotConfirmIsSentAgain() throws Exception {
    startGateway("--gateway.mqtt.keep-alive=1s");
    awaitMoreCounter(10);
    // The broker receives the messages, but its confirmations get lost.
    brokerProxy.silence();
    // Not many more: this broker accepts only 10 unconfirmed messages at a time.
    awaitMoreCounter(5);
    long confirmed = status().path("messages").path("published").asLong();
    await().until(() -> buffered() >= 20);
    assertThat(status().path("messages").path("published").asLong()).isEqualTo(confirmed);

    brokerProxy.cut();
    brokerProxy.open();
    await().until(() -> buffered() <= 5);
    awaitMoreCounter(10);
    assertNothingLost(consumer.distinctCounter());
    assertThat(consumer.counter()).as("at least once: some are repeated").hasSizeGreaterThan(
        consumer.distinctCounter().size());
  }

  @Test
  void aBrokerThatRestartsEmptyGetsWhatTheOldOneDidNotConfirm() throws Exception {
    int port = Ports.free();
    var proxy = closeAfterwards(new TcpProxy(port));
    List<Long> received = new ArrayList<>();
    try (var broker = new TestBroker(port);
        var before = new Consumer(broker, site)) {
      startGateway("--gateway.mqtt.port=" + proxy.port());
      await().until(() -> before.counter().size() > 20);
      proxy.cut();
      await().until(() -> link(status(), "MQTT").equals("DOWN"));
      long published = status().path("messages").path("published").asLong();
      await().until(() -> before.of("Counter").size() + before.of("Level").size() >= published);
      received.addAll(before.counter());
    }
    await().until(() -> buffered() >= 50);
    try (var broker = new TestBroker(port);
        var after = new Consumer(broker, site)) {
      proxy.open();
      await().until(() -> after.counter().size() > 70);
      await().until(() -> after.statusIs("ONLINE", "UP"));
      received.addAll(after.counter());
    }
    assertNothingLost(received.stream().distinct().toList());
  }

  @Test
  void aKilledGatewayLeavesItsLastWillAndSendsTheRestWhenItStartsAgain() throws Exception {
    Path log = directory.resolve("gateway.log");
    var killed = closeAfterwards(new GatewayProcess(log, Map.of(), arguments()));
    await().until(() -> consumer.statusIs("ONLINE", "UP"));
    awaitMoreCounter(10);
    killed.kill();
    await().until(() -> consumer.statusIs("OFFLINE", "UNKNOWN"));
    assertThat(consumer.last("$status").body().path("timestamp").isNull()).isTrue();

    // Now with a pending buffer, whose last line is left half written.
    brokerProxy.cut();
    var second = closeAfterwards(new GatewayProcess(log, Map.of(), arguments()));
    await().ignoreExceptions().until(() -> buffered() >= 50);
    second.kill();
    // The first ones may already be confirmed: a file goes away only when all of it is.
    List<Long> onDisk = counterOnDisk(0);
    List<Long> pending = counterOnDisk(confirmedSequence());
    assertThat(pending).hasSizeGreaterThan(40);
    Path newest = segments().getLast();
    Files.writeString(newest, Files.readString(newest) + "0badc0de 99999 lab/x\t{\"val");
    int before = consumer.counter().size();

    plantProxy.cut();
    startGateway();
    assertThat(status().path("messages").path("discarded").asLong()).isEqualTo(1);
    brokerProxy.open();
    await().until(() -> link(status(), "MQTT").equals("UP") && buffered() == 0);
    await().until(() -> consumer.lastQualityIs("Counter", "BAD"));
    List<Long> recovered = consumer.counter().subList(before, consumer.counter().size());
    assertThat(recovered).containsExactlyElementsOf(pending);
    assertThat(consumer.counter()).containsAll(onDisk);
  }

  private List<Path> segments() throws Exception {
    try (Stream<Path> files = Files.list(directory.resolve("buffer"))) {
      return files.filter(f -> f.toString().endsWith(".log")).sorted().toList();
    }
  }

  private long confirmedSequence() throws Exception {
    return sequence(Files.readString(directory.resolve("buffer").resolve("cursor")));
  }

  private static long sequence(String line) {
    return Long.parseLong(line.split(" ")[1]);
  }

  private List<Long> counterOnDisk(long after) throws Exception {
    var values = new ArrayList<Long>();
    for (Path segment : segments()) {
      for (String line : Files.readAllLines(segment)) {
        JsonNode body = JSON.readTree(line.substring(line.indexOf('\t') + 1));
        if (sequence(line) > after
            && line.contains("/Counter\t")
            && body.path("quality").asString().equals("GOOD")) {
          values.add(body.path("value").asLong());
        }
      }
    }
    return values;
  }

  @Test
  void aFullBufferDiscardsTheOldestAndCountsThem() throws Exception {
    brokerProxy.cut();
    // Long messages, to fill it soon.
    startGateway("--gateway.buffer.max-size=64KB", "--gateway.tags[1].unit=" + "x".repeat(1000));
    await().until(() -> status().path("messages").path("discarded").asLong() > 20);
    assertThat(status().path("buffer").path("sizeBytes").asLong()).isLessThanOrEqualTo(65536);
    // Stops the source, for the figures to be final.
    plantProxy.cut();
    await().until(() -> link(status(), "OPCUA").equals("DOWN"));
    await().until(() -> tag(status(), "Counter").path("quality").asString().equals("BAD"));

    JsonNode before = status().path("messages");
    brokerProxy.open();
    await().until(() -> buffered() == 0);
    await().until(() -> consumer.lastQualityIs("Counter", "BAD"));
    JsonNode after = status().path("messages");
    assertThat(after.path("published").asLong()).isEqualTo(before.path("buffered").asLong());
    assertThat(after.path("discarded")).isEqualTo(before.path("discarded"));
    // What is left is the most recent, without holes.
    assertNothingLost(consumer.distinctCounter());
    assertThat((long) consumer.of("Counter").size() + consumer.of("Level").size())
        .isEqualTo(after.path("published").asLong());
  }

  @Test
  void onAnOrderlyStopTheStatusIsOfflineAndTheRestWaitsOnDisk() throws Exception {
    var gateway = startGateway();
    awaitMoreCounter(5);
    gateway.close();
    await().until(() -> consumer.statusIs("OFFLINE", "UNKNOWN"));
    assertThat(consumer.last("$status").body().path("timestamp").isNull()).isFalse();
    List<Long> first = consumer.distinctCounter();
    assertNothingLost(first);

    startGateway();
    await().until(() -> consumer.statusIs("ONLINE", "UP"));
    awaitMoreCounter(5);
  }
}
