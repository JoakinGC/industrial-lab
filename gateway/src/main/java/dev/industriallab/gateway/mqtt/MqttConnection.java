package dev.industriallab.gateway.mqtt;

import com.hivemq.client.mqtt.MqttClientSslConfig;
import com.hivemq.client.mqtt.MqttClientTransportConfig;
import com.hivemq.client.mqtt.mqtt5.Mqtt5AsyncClient;
import com.hivemq.client.mqtt.mqtt5.Mqtt5Client;
import com.hivemq.client.mqtt.mqtt5.Mqtt5ClientBuilder;
import com.hivemq.client.mqtt.mqtt5.message.publish.Mqtt5Publish;
import com.hivemq.client.mqtt.mqtt5.message.publish.Mqtt5PublishResult;
import dev.industriallab.gateway.core.LinkMonitor;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import javax.net.ssl.TrustManagerFactory;
import tools.jackson.databind.json.JsonMapper;

/**
 * One connection to the broker, without the reconnection or the session of the MQTT client: what
 * was not confirmed is sent again from the buffer, which is the only queue.
 */
final class MqttConnection {

  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final long TIMEOUT_S = 5;

  private final MqttSettings settings;
  private final Mqtt5AsyncClient client;
  private volatile String lost;

  private MqttConnection(MqttSettings settings, Runnable onLoss)
      throws IOException, GeneralSecurityException {
    this.settings = settings;
    var transport =
        MqttClientTransportConfig.builder()
            .serverHost(settings.host())
            .serverPort(settings.port())
            .socketConnectTimeout(TIMEOUT_S, TimeUnit.SECONDS)
            .mqttConnectTimeout(TIMEOUT_S, TimeUnit.SECONDS);
    if (settings.tls()) {
      // Here and not in the client builder, which ignores it if there is a transport config.
      transport = transport.sslConfig(sslConfig(settings.caFile()));
    }
    Mqtt5ClientBuilder builder =
        Mqtt5Client.builder()
            .identifier(settings.clientId())
            .transportConfig(transport.build())
            .willPublish()
            .topic(settings.statusTopic())
            .payload(JSON.writeValueAsBytes(GatewayState.WILL))
            .qos(settings.qos())
            .retain(true)
            .contentType("application/json")
            .applyWillPublish()
            .addDisconnectedListener(
                context -> {
                  lost = "Connection lost: " + LinkMonitor.describe(context.getCause());
                  onLoss.run();
                });
    if (settings.username() != null) {
      var auth = builder.simpleAuth().username(settings.username());
      if (settings.password() != null) {
        auth = auth.password(settings.password().getBytes(StandardCharsets.UTF_8));
      }
      builder = auth.applySimpleAuth();
    }
    client = builder.buildAsync();
  }

  /**
   * Connects.
   *
   * @param onLoss called if the connection ends later, from a thread of the client.
   */
  static MqttConnection open(MqttSettings settings, Runnable onLoss) throws Exception {
    var connection = new MqttConnection(settings, onLoss);
    try {
      connection
          .client
          .connectWith()
          .cleanStart(true)
          .noSessionExpiry()
          .keepAlive((int) settings.keepAlive().toSeconds())
          .send()
          .get(3 * TIMEOUT_S, TimeUnit.SECONDS);
      return connection;
    } catch (TimeoutException e) {
      connection.abandon();
      throw new IOException("The broker does not answer");
    } catch (InterruptedException e) {
      connection.abandon();
      throw e;
    } catch (ExecutionException e) {
      throw e.getCause() instanceof Exception cause ? cause : e;
    }
  }

  /** Why the connection was lost, or null if it is still there. */
  String lost() {
    return lost;
  }

  /** The result says whether the broker took charge of the message. */
  CompletableFuture<Mqtt5PublishResult> publish(String topic, byte[] payload) {
    return publish(topic, payload, settings.retain());
  }

  CompletableFuture<Mqtt5PublishResult> publishState(GatewayState state) {
    return publish(settings.statusTopic(), JSON.writeValueAsBytes(state), true);
  }

  private CompletableFuture<Mqtt5PublishResult> publish(
      String topic, byte[] payload, boolean retain) {
    return client.publish(
        Mqtt5Publish.builder()
            .topic(topic)
            .payload(payload)
            .qos(settings.qos())
            .retain(retain)
            .contentType("application/json")
            .build());
  }

  /** Says goodbye, so the broker does not publish the Last Will. */
  void close() {
    try {
      client.disconnect().get(1, TimeUnit.SECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    } catch (ExecutionException | TimeoutException e) {
      // Already closed, or about to be with the process.
    }
  }

  /** Closes without waiting, after a failure. */
  void abandon() {
    client.disconnect();
  }

  private static MqttClientSslConfig sslConfig(Path caFile)
      throws IOException, GeneralSecurityException {
    var config = MqttClientSslConfig.builder();
    if (caFile != null) {
      config = config.trustManagerFactory(trust(caFile));
    }
    return config.build();
  }

  private static TrustManagerFactory trust(Path caFile)
      throws IOException, GeneralSecurityException {
    KeyStore store = KeyStore.getInstance(KeyStore.getDefaultType());
    store.load(null, null);
    try (InputStream in = Files.newInputStream(caFile)) {
      int i = 0;
      for (Certificate certificate :
          CertificateFactory.getInstance("X.509").generateCertificates(in)) {
        store.setCertificateEntry("ca-" + i++, certificate);
      }
      if (i == 0) {
        throw new GeneralSecurityException("There is no certificate in " + caFile);
      }
    }
    var factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
    factory.init(store);
    return factory;
  }
}
