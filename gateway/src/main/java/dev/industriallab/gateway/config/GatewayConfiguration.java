package dev.industriallab.gateway.config;

import com.hivemq.client.mqtt.datatypes.MqttQos;
import dev.industriallab.gateway.buffer.DiskBuffer;
import dev.industriallab.gateway.core.Backoff;
import dev.industriallab.gateway.core.Collector;
import dev.industriallab.gateway.core.LinkMonitor;
import dev.industriallab.gateway.core.Tag;
import dev.industriallab.gateway.mqtt.MqttPublisher;
import dev.industriallab.gateway.mqtt.MqttSettings;
import dev.industriallab.gateway.opcua.OpcUaSource;
import java.io.IOException;
import java.net.URI;
import java.time.Clock;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Puts the pieces together. {@link GatewayRunner} starts and stops them. */
@Configuration(proxyBeanMethods = false)
class GatewayConfiguration {

  @Bean
  Clock clock() {
    return Clock.systemUTC();
  }

  @Bean
  LinkMonitor opcUaLink(GatewayProperties properties, Clock clock) {
    return new LinkMonitor("OPCUA", properties.opcua().endpoint(), clock);
  }

  @Bean
  LinkMonitor mqttLink(GatewayProperties properties, Clock clock) {
    var mqtt = properties.mqtt();
    String scheme = mqtt.tls().enabled() ? "mqtts" : "mqtt";
    return new LinkMonitor("MQTT", scheme + "://" + mqtt.host() + ":" + mqtt.port(), clock);
  }

  @Bean(destroyMethod = "close")
  DiskBuffer diskBuffer(GatewayProperties properties) throws IOException {
    return new DiskBuffer(
        properties.buffer().directory(), properties.buffer().maxSize().toBytes());
  }

  @Bean(destroyMethod = "")
  MqttPublisher mqttPublisher(
      GatewayProperties properties,
      DiskBuffer buffer,
      LinkMonitor mqttLink,
      LinkMonitor opcUaLink,
      Clock clock) {
    var mqtt = properties.mqtt();
    var settings =
        new MqttSettings(
            mqtt.host(),
            mqtt.port(),
            properties.clientId(),
            MqttQos.fromCode(mqtt.qos()),
            mqtt.retain(),
            mqtt.keepAlive(),
            GatewayProperties.isBlank(mqtt.username()) ? null : mqtt.username(),
            mqtt.password() == null || mqtt.password().value().isEmpty()
                ? null
                : mqtt.password().value(),
            mqtt.tls().enabled(),
            GatewayProperties.hasPath(mqtt.tls().caFile()) ? mqtt.tls().caFile() : null,
            properties.topic("$status"));
    return new MqttPublisher(
        settings, buffer, mqttLink, opcUaLink::isUp, backoff(properties), clock);
  }

  @Bean
  Collector collector(
      GatewayProperties properties, DiskBuffer buffer, MqttPublisher publisher, Clock clock) {
    return new Collector(tags(properties), buffer, publisher::wakeUp, clock);
  }

  @Bean(destroyMethod = "")
  OpcUaSource opcUaSource(
      GatewayProperties properties,
      Collector collector,
      LinkMonitor opcUaLink,
      MqttPublisher publisher,
      Clock clock) {
    var opcua = properties.opcua();
    var settings =
        new OpcUaSource.Settings(
            URI.create(opcua.endpoint()), opcua.publishingInterval(), opcua.keepAlive());
    return new OpcUaSource(
        settings,
        tags(properties),
        collector,
        opcUaLink,
        publisher::wakeUp,
        backoff(properties),
        clock);
  }

  private static Backoff backoff(GatewayProperties properties) {
    return new Backoff(properties.reconnect().minDelay(), properties.reconnect().maxDelay());
  }

  private static List<Tag> tags(GatewayProperties properties) {
    return properties.tags().stream()
        .map(
            tag ->
                new Tag(
                    tag.name(),
                    GatewayProperties.isBlank(tag.label()) ? null : tag.label(),
                    properties.topic(tag.topic()),
                    properties.namespaceUri(tag),
                    tag.nodeId(),
                    GatewayProperties.isBlank(tag.unit()) ? null : tag.unit(),
                    properties.samplingInterval(tag)))
        .toList();
  }
}
