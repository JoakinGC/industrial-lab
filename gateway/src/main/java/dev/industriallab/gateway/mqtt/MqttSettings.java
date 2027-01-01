package dev.industriallab.gateway.mqtt;

import com.hivemq.client.mqtt.datatypes.MqttQos;
import java.nio.file.Path;
import java.time.Duration;

/**
 * How to connect to the broker and publish.
 *
 * @param username null for none.
 * @param password null for none.
 * @param caFile null for the authorities of the Java runtime.
 * @param statusTopic where the state of the gateway and the Last Will go.
 */
public record MqttSettings(
    String host,
    int port,
    String clientId,
    MqttQos qos,
    boolean retain,
    Duration keepAlive,
    String username,
    String password,
    boolean tls,
    Path caFile,
    String statusTopic) {

  /** Without the user or the password, in case it ends up in the log. */
  @Override
  public String toString() {
    return clientId + "@" + host + ":" + port;
  }
}
