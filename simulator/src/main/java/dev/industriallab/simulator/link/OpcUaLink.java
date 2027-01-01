package dev.industriallab.simulator.link;

import dev.industriallab.simulator.Protocol;
import dev.industriallab.simulator.engine.SimulationEngine;
import java.net.InetSocketAddress;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import org.eclipse.milo.opcua.sdk.server.EndpointConfig;
import org.eclipse.milo.opcua.sdk.server.OpcUaServer;
import org.eclipse.milo.opcua.sdk.server.OpcUaServerConfig;
import org.eclipse.milo.opcua.stack.core.security.DefaultCertificateManager;
import org.eclipse.milo.opcua.stack.core.security.SecurityPolicy;
import org.eclipse.milo.opcua.stack.core.transport.TransportProfile;
import org.eclipse.milo.opcua.stack.core.types.builtin.DateTime;
import org.eclipse.milo.opcua.stack.core.types.builtin.LocalizedText;
import org.eclipse.milo.opcua.stack.core.types.enumerated.MessageSecurityMode;
import org.eclipse.milo.opcua.stack.core.types.structured.BuildInfo;
import org.eclipse.milo.opcua.stack.transport.server.tcp.OpcTcpServerTransport;
import org.eclipse.milo.opcua.stack.transport.server.tcp.OpcTcpServerTransportConfig;

/**
 * OPC UA server.
 *
 * <p>Closing the link only takes the TCP side down, as a cut cable would: sessions and
 * subscriptions live on until they time out, so a client that reconnects in time resumes them.
 */
final class OpcUaLink implements PlantLink {

  private static final String APPLICATION_URI = "urn:industrial-lab:simulator";

  private final InetSocketAddress address;
  private final OpcTcpServerTransport transport;
  private final OpcUaServer server;
  private final PlantNamespace namespace;
  private boolean started;
  private volatile boolean open;

  /**
   * @param advertisedHost host name clients are told to connect to.
   */
  OpcUaLink(SimulationEngine engine, String bindAddress, int port, String advertisedHost) {
    address = new InetSocketAddress(bindAddress, port);

    transport =
        new OpcTcpServerTransport(
            OpcTcpServerTransportConfig.newBuilder()
                // A connection accepted while the link was going down.
                .setChannelPipelineCustomizer(
                    pipeline -> {
                      if (!open) {
                        pipeline.channel().close();
                      }
                    })
                .build());

    EndpointConfig endpoint =
        EndpointConfig.newBuilder()
            .setTransportProfile(TransportProfile.TCP_UASC_UABINARY)
            .setBindAddress(bindAddress)
            .setBindPort(port)
            .setHostname(advertisedHost)
            .setSecurityPolicy(SecurityPolicy.None)
            .setSecurityMode(MessageSecurityMode.None)
            .build();

    server =
        new OpcUaServer(
            OpcUaServerConfig.builder()
                .setApplicationUri(APPLICATION_URI)
                .setApplicationName(LocalizedText.english("industrial-lab plant simulator"))
                .setProductUri(APPLICATION_URI)
                .setBuildInfo(
                    new BuildInfo(
                        APPLICATION_URI, "industrial-lab", "simulator", "", "", DateTime.now()))
                // Only SecurityPolicy None is offered, so there are no certificates to manage.
                .setCertificateManager(new DefaultCertificateManager())
                .setEndpoints(Set.of(endpoint))
                .build(),
            profile -> transport);

    namespace = new PlantNamespace(server, engine);
    namespace.startup();
  }

  @Override
  public Protocol protocol() {
    return Protocol.OPCUA;
  }

  @Override
  public void open() throws Exception {
    open = true;
    try {
      if (started) {
        transport.bind(server.getApplicationContext(), address);
      } else {
        server.startup().get(30, TimeUnit.SECONDS);
        started = true;
      }
    } catch (Exception e) {
      open = false;
      throw e;
    }
  }

  @Override
  public void close() {
    open = false;
    transport.unbind();
  }

  @Override
  public boolean isOpen() {
    return open;
  }

  @Override
  public void shutdown() throws Exception {
    open = false;
    namespace.shutdown();
    server.shutdown().get(10, TimeUnit.SECONDS);
  }
}
