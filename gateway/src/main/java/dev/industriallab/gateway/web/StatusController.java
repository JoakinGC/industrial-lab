package dev.industriallab.gateway.web;

import dev.industriallab.gateway.buffer.DiskBuffer;
import dev.industriallab.gateway.config.GatewayProperties;
import dev.industriallab.gateway.core.Collector;
import dev.industriallab.gateway.core.LinkMonitor;
import dev.industriallab.gateway.mqtt.MqttPublisher;
import java.time.Clock;
import java.time.Instant;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@RequestMapping("/api")
class StatusController {

  private final GatewayProperties properties;
  private final Collector collector;
  private final DiskBuffer buffer;
  private final MqttPublisher publisher;
  private final LinkMonitor opcUaLink;
  private final LinkMonitor mqttLink;
  private final StatusStream stream;
  private final Clock clock;
  private final Instant startedAt;

  StatusController(
      GatewayProperties properties,
      Collector collector,
      DiskBuffer buffer,
      MqttPublisher publisher,
      LinkMonitor opcUaLink,
      LinkMonitor mqttLink,
      StatusStream stream,
      Clock clock) {
    this.properties = properties;
    this.collector = collector;
    this.buffer = buffer;
    this.publisher = publisher;
    this.opcUaLink = opcUaLink;
    this.mqttLink = mqttLink;
    this.stream = stream;
    this.clock = clock;
    this.startedAt = clock.instant();
  }

  @GetMapping("/status")
  StatusView status() {
    return StatusView.of(
        clock.instant(),
        startedAt,
        properties.site(),
        opcUaLink,
        mqttLink,
        publisher.published(),
        buffer.stats(),
        collector.states(),
        collector.lastError());
  }

  @GetMapping(path = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
  SseEmitter stream() {
    return stream.open(this::status);
  }
}
