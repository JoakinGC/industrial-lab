package dev.industriallab.gateway.it;

import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import org.eclipse.milo.opcua.sdk.server.EndpointConfig;
import org.eclipse.milo.opcua.sdk.server.ManagedNamespaceWithLifecycle;
import org.eclipse.milo.opcua.sdk.server.OpcUaServer;
import org.eclipse.milo.opcua.sdk.server.OpcUaServerConfig;
import org.eclipse.milo.opcua.sdk.server.nodes.UaVariableNode;
import org.eclipse.milo.opcua.sdk.server.nodes.filters.AttributeFilter;
import org.eclipse.milo.opcua.sdk.server.nodes.filters.AttributeFilterContext;
import org.eclipse.milo.opcua.stack.core.AttributeId;
import org.eclipse.milo.opcua.stack.core.NodeIds;
import org.eclipse.milo.opcua.stack.core.security.DefaultCertificateManager;
import org.eclipse.milo.opcua.stack.core.security.SecurityPolicy;
import org.eclipse.milo.opcua.stack.core.transport.TransportProfile;
import org.eclipse.milo.opcua.stack.core.types.builtin.DataValue;
import org.eclipse.milo.opcua.stack.core.types.builtin.DateTime;
import org.eclipse.milo.opcua.stack.core.types.builtin.LocalizedText;
import org.eclipse.milo.opcua.stack.core.types.builtin.NodeId;
import org.eclipse.milo.opcua.stack.core.types.builtin.StatusCode;
import org.eclipse.milo.opcua.stack.core.types.builtin.Variant;
import org.eclipse.milo.opcua.stack.core.types.enumerated.MessageSecurityMode;
import org.eclipse.milo.opcua.stack.transport.server.tcp.OpcTcpServerTransport;
import org.eclipse.milo.opcua.stack.transport.server.tcp.OpcTcpServerTransportConfig;

/**
 * An OPC UA server with two variables: {@code Level}, set by the test, and {@code Counter}, one
 * more every time it is sampled. As only the gateway samples it, a number missing in the messages
 * is a sample lost on the way.
 */
final class TestPlant implements AutoCloseable {

  static final String NAMESPACE = "urn:industrial-lab:test";

  private static final AtomicLong COUNTER = new AtomicLong();

  private final Map<String, Supplier<DataValue>> values = new ConcurrentHashMap<>();
  private final OpcUaServer server;
  private final Plant namespace;

  /**
   * @param otherNamespaces added before the one of the plant, to move its index.
   */
  TestPlant(int port, int otherNamespaces) throws Exception {
    server =
        new OpcUaServer(
            OpcUaServerConfig.builder()
                .setApplicationUri("urn:industrial-lab:test-server")
                .setApplicationName(LocalizedText.english("test"))
                .setCertificateManager(new DefaultCertificateManager())
                .setEndpoints(
                    Set.of(
                        EndpointConfig.newBuilder()
                            .setTransportProfile(TransportProfile.TCP_UASC_UABINARY)
                            .setBindAddress("127.0.0.1")
                            .setBindPort(port)
                            // The gateway has to use the configured address and not this one.
                            .setHostname("name-that-does-not-resolve.invalid")
                            .setSecurityPolicy(SecurityPolicy.None)
                            .setSecurityMode(MessageSecurityMode.None)
                            .build()))
                .build(),
            profile ->
                new OpcTcpServerTransport(OpcTcpServerTransportConfig.newBuilder().build()));
    for (int i = 0; i < otherNamespaces; i++) {
      server.getNamespaceTable().add("urn:industrial-lab:other:" + i);
    }
    setLevel(50.0, StatusCode.GOOD, Instant.now());
    values.put(
        "Counter",
        () ->
            new DataValue(
                new Variant(COUNTER.incrementAndGet()), StatusCode.GOOD, new DateTime()));
    namespace = new Plant(server);
    namespace.startup();
    server.startup().get(10, TimeUnit.SECONDS);
  }

  int namespaceIndex() {
    return namespace.getNamespaceIndex().intValue();
  }

  void setLevel(Object value, StatusCode status, Instant sourceTime) {
    var data = new DataValue(new Variant(value), status, new DateTime(sourceTime));
    values.put("Level", () -> data);
  }

  /** Forgets every session and subscription, as if they had expired. */
  void expireSessions() {
    server
        .getSessionManager()
        .getAllSessions()
        .forEach(s -> server.getSessionManager().killSession(s.getSessionId(), true));
  }

  @Override
  public void close() throws Exception {
    namespace.shutdown();
    server.shutdown().get(10, TimeUnit.SECONDS);
  }

  private final class Plant extends ManagedNamespaceWithLifecycle {

    Plant(OpcUaServer server) {
      super(server, NAMESPACE);
      getLifecycleManager()
          .addStartupTask(
              () -> {
                add("Level", NodeIds.Double);
                add("Counter", NodeIds.Int64);
              });
    }

    private void add(String name, NodeId type) {
      UaVariableNode node =
          new UaVariableNode.UaVariableNodeBuilder(getNodeContext())
              .setNodeId(newNodeId(name))
              .setBrowseName(newQualifiedName(name))
              .setDisplayName(LocalizedText.english(name))
              .setDataType(type)
              .setTypeDefinition(NodeIds.BaseDataVariableType)
              .setMinimumSamplingInterval(0.0)
              .build();
      node.getFilterChain()
          .addLast(
              new AttributeFilter() {
                @Override
                public Object getAttribute(AttributeFilterContext context, AttributeId attribute) {
                  return attribute == AttributeId.Value
                      ? values.get(name).get()
                      : context.getAttribute(attribute);
                }
              });
      getNodeManager().addNode(node);
    }
  }
}
