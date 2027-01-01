package dev.industriallab.gateway.mqtt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.hivemq.client.mqtt.datatypes.MqttQos;
import dev.industriallab.gateway.it.Ports;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class MqttConnectionTest {

  private static final byte TLS_HANDSHAKE = 0x16;
  private static final byte MQTT_CONNECT = 0x10;

  /** The first bytes the client sends to a server that then closes the connection. */
  private static byte[] firstBytes(boolean tls) throws Exception {
    var received = new CompletableFuture<byte[]>();
    try (var server = new ServerSocket(Ports.free(), 1, InetAddress.getLoopbackAddress())) {
      Thread.ofVirtual()
          .start(
              () -> {
                try (var socket = server.accept()) {
                  byte[] bytes = new byte[4096];
                  int length = socket.getInputStream().read(bytes);
                  received.complete(Arrays.copyOf(bytes, length));
                } catch (Exception e) {
                  received.completeExceptionally(e);
                }
              });
      var settings =
          new MqttSettings(
              "127.0.0.1", server.getLocalPort(), "id", MqttQos.AT_LEAST_ONCE, true,
              Duration.ofSeconds(10), "user", "pass-word", tls, null, "lab/x/$status");
      assertThat(settings.toString()).doesNotContain("pass-word");
      assertThatThrownBy(() -> MqttConnection.open(settings, () -> {})).isNotNull();
      return received.get(10, TimeUnit.SECONDS);
    }
  }

  @Test
  void withTlsThePasswordIsNotSentInTheClear() throws Exception {
    byte[] bytes = firstBytes(true);
    assertThat(bytes[0]).isEqualTo(TLS_HANDSHAKE);
    assertThat(new String(bytes, StandardCharsets.ISO_8859_1)).doesNotContain("pass-word");
  }

  @Test
  void withoutTlsItSpeaksPlainMqtt() throws Exception {
    assertThat(firstBytes(false)[0]).isEqualTo(MQTT_CONNECT);
  }
}
