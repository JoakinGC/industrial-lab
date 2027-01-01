package dev.industriallab.gateway.it;

import com.hivemq.embedded.EmbeddedExtension;
import com.hivemq.embedded.EmbeddedHiveMQ;
import com.hivemq.extension.sdk.api.ExtensionMain;
import com.hivemq.extension.sdk.api.auth.SimpleAuthenticator;
import com.hivemq.extension.sdk.api.parameter.ExtensionStartInput;
import com.hivemq.extension.sdk.api.parameter.ExtensionStartOutput;
import com.hivemq.extension.sdk.api.parameter.ExtensionStopInput;
import com.hivemq.extension.sdk.api.parameter.ExtensionStopOutput;
import com.hivemq.extension.sdk.api.services.Services;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

/**
 * A real MQTT broker inside the test: HiveMQ Community Edition, only in memory. It accepts
 * everybody, except that the user {@link #USER} needs {@link #PASSWORD}.
 */
final class TestBroker implements AutoCloseable {

  static final String USER = "gateway-user";
  static final String PASSWORD = "s3cret-only-for-tests";

  private static final String CONFIG =
      """
      <hivemq>
        <listeners>
          <tcp-listener><port>%d</port><bind-address>127.0.0.1</bind-address></tcp-listener>
        </listeners>
        <persistence><mode>in-memory</mode></persistence>
        <anonymous-usage-statistics><enabled>false</enabled></anonymous-usage-statistics>
      </hivemq>
      """;

  private static TestBroker shared;

  private final int port;
  private final EmbeddedHiveMQ broker;

  TestBroker(int port) throws Exception {
    this.port = port;
    Path home = Files.createTempDirectory("broker");
    Path conf = Files.createDirectory(home.resolve("conf"));
    Files.writeString(conf.resolve("config.xml"), CONFIG.formatted(port));
    broker =
        EmbeddedHiveMQ.builder()
            .withConfigurationFolder(conf)
            .withDataFolder(Files.createDirectory(home.resolve("data")))
            .withExtensionsFolder(Files.createDirectory(home.resolve("extensions")))
            .withEmbeddedExtension(
                EmbeddedExtension.builder()
                    .withId("test-auth")
                    .withName("test-auth")
                    .withVersion("1")
                    .withExtensionMain(new Authentication())
                    .build())
            .withoutLoggingBootstrap()
            .build();
    broker.start().get(60, TimeUnit.SECONDS);
  }

  /** One for all the tests that do not need to stop it; each uses topics of its own. */
  static synchronized TestBroker shared() throws Exception {
    if (shared == null) {
      shared = new TestBroker(Ports.free());
    }
    return shared;
  }

  int port() {
    return port;
  }

  @Override
  public void close() throws Exception {
    broker.stop().get(30, TimeUnit.SECONDS);
    broker.close();
  }

  private static final class Authentication implements ExtensionMain {

    @Override
    public void extensionStart(ExtensionStartInput input, ExtensionStartOutput output) {
      SimpleAuthenticator authenticator =
          (connect, result) -> {
            var packet = connect.getConnectPacket();
            boolean named = packet.getUserName().filter(USER::equals).isPresent();
            boolean valid =
                packet
                    .getPassword()
                    .map(StandardCharsets.UTF_8::decode)
                    .filter(password -> PASSWORD.contentEquals(password))
                    .isPresent();
            if (!named || valid) {
              result.authenticateSuccessfully();
            } else {
              result.failAuthentication();
            }
          };
      Services.securityRegistry().setAuthenticatorProvider(provider -> authenticator);
    }

    @Override
    public void extensionStop(ExtensionStopInput input, ExtensionStopOutput output) {}
  }
}
