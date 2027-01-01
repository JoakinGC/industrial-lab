package dev.industriallab.gateway.it;

import com.hivemq.client.mqtt.MqttClient;
import com.hivemq.client.mqtt.datatypes.MqttQos;
import com.hivemq.client.mqtt.mqtt5.Mqtt5AsyncClient;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** An MQTT client subscribed to one site, connected straight to the broker. */
final class Consumer implements AutoCloseable {

  record Message(String topic, JsonNode body, boolean retained) {
    String quality() {
      return body.path("quality").asString(null);
    }
  }

  private static final JsonMapper JSON = JsonMapper.builder().build();

  private final String site;
  private final List<Message> messages = new CopyOnWriteArrayList<>();
  private final Mqtt5AsyncClient client;

  Consumer(TestBroker broker, String site) throws Exception {
    this.site = site;
    client =
        MqttClient.builder()
            .useMqttVersion5()
            .serverHost("127.0.0.1")
            .serverPort(broker.port())
            .buildAsync();
    client.connect().get(10, TimeUnit.SECONDS);
    client
        .subscribeWith()
        .topicFilter("lab/" + site + "/#")
        .qos(MqttQos.AT_LEAST_ONCE)
        .callback(
            publish ->
                messages.add(
                    new Message(
                        publish.getTopic().toString(),
                        JSON.readTree(publish.getPayloadAsBytes()),
                        publish.isRetain())))
        .send()
        .get(10, TimeUnit.SECONDS);
  }

  /** Received for a tag, or for {@code $status}, oldest first. */
  List<Message> of(String name) {
    return messages.stream().filter(m -> m.topic().equals("lab/" + site + "/" + name)).toList();
  }

  Message last(String name) {
    List<Message> all = of(name);
    return all.isEmpty() ? null : all.getLast();
  }

  boolean lastQualityIs(String name, String quality) {
    Message last = last(name);
    return last != null && quality.equals(last.quality());
  }

  /** Whether the last status has these two fields. */
  boolean statusIs(String state, String opcua) {
    Message last = last("$status");
    return last != null
        && last.body().path("state").asString().equals(state)
        && last.body().path("opcua").asString().equals(opcua);
  }

  /** Good values of the counter as they came, repeated ones included. */
  List<Long> counter() {
    return of("Counter").stream()
        .filter(m -> "GOOD".equals(m.quality()))
        .map(m -> m.body().path("value").asLong())
        .toList();
  }

  /** The same without the repetitions, in order of first arrival. */
  List<Long> distinctCounter() {
    return List.copyOf(new LinkedHashSet<>(counter()));
  }

  @Override
  public void close() throws Exception {
    client.disconnect().get(5, TimeUnit.SECONDS);
  }
}
