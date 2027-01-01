package dev.industriallab.gateway.opcua;

import static org.eclipse.milo.opcua.stack.core.types.builtin.unsigned.Unsigned.uint;

import dev.industriallab.gateway.core.Collector;
import dev.industriallab.gateway.core.LinkMonitor;
import dev.industriallab.gateway.core.Tag;
import dev.industriallab.gateway.opcua.OpcUaSource.Settings;
import dev.industriallab.gateway.opcua.ValueConverter.UnsupportedValueException;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.eclipse.milo.opcua.sdk.client.OpcUaClient;
import org.eclipse.milo.opcua.sdk.client.SessionActivityListener;
import org.eclipse.milo.opcua.sdk.client.UaSession;
import org.eclipse.milo.opcua.sdk.client.subscriptions.MonitoredItemServiceOperationResult;
import org.eclipse.milo.opcua.sdk.client.subscriptions.OpcUaMonitoredItem;
import org.eclipse.milo.opcua.sdk.client.subscriptions.OpcUaSubscription;
import org.eclipse.milo.opcua.stack.core.NamespaceTable;
import org.eclipse.milo.opcua.stack.core.StatusCodes;
import org.eclipse.milo.opcua.stack.core.UaException;
import org.eclipse.milo.opcua.stack.core.security.SecurityPolicy;
import org.eclipse.milo.opcua.stack.core.types.builtin.DataValue;
import org.eclipse.milo.opcua.stack.core.types.builtin.LocalizedText;
import org.eclipse.milo.opcua.stack.core.types.builtin.NodeId;
import org.eclipse.milo.opcua.stack.core.types.builtin.StatusCode;
import org.eclipse.milo.opcua.stack.core.types.builtin.unsigned.UShort;
import org.eclipse.milo.opcua.stack.core.types.enumerated.UserTokenType;
import org.eclipse.milo.opcua.stack.core.types.structured.EndpointDescription;
import org.eclipse.milo.opcua.stack.core.types.structured.UserTokenPolicy;
import org.eclipse.milo.opcua.stack.core.util.EndpointUtil;

/** One connection to the server with its subscription, from the first attempt to its loss. */
final class OpcUaSession {

  private static final String APPLICATION_URI = "urn:industrial-lab:gateway";
  private static final long TIMEOUT_MS = 10_000;
  /** Sessions of cut connections stay in the server for this long. */
  private static final int SESSION_TIMEOUT_MS = 30_000;
  private static final int MIN_QUEUE = 10;

  private final Settings settings;
  private final List<Tag> tags;
  private final Collector collector;
  private final ValueConverter converter;
  private final CompletableFuture<String> lost = new CompletableFuture<>();

  private OpcUaClient client;
  private OpcUaSubscription subscription;
  /** Guards the order between the last sample accepted and what follows {@link #discard}. */
  private final Object deliveryLock = new Object();
  private boolean discarded;

  OpcUaSession(
      Settings settings, List<Tag> tags, Collector collector, ValueConverter converter) {
    this.settings = settings;
    this.tags = tags;
    this.collector = collector;
    this.converter = converter;
  }

  /** Connects and subscribes. A tag the server rejects does not stop the rest. */
  void open() throws Exception {
    client =
        OpcUaClient.create(
            settings.endpoint().toString(),
            this::selectEndpoint,
            transport -> transport.setConnectTimeout(uint(5_000)),
            config ->
                config
                    .setApplicationName(LocalizedText.english("industrial-lab gateway"))
                    .setApplicationUri(APPLICATION_URI)
                    .setProductUri(APPLICATION_URI)
                    .setSessionTimeout(uint(SESSION_TIMEOUT_MS))
                    .setRequestTimeout(uint(TIMEOUT_MS))
                    .setKeepAliveInterval(uint(settings.keepAlive().toMillis()))
                    .setKeepAliveTimeout(uint(settings.keepAlive().toMillis())));
    client.addSessionActivityListener(
        new SessionActivityListener() {
          @Override
          public void onSessionInactive(UaSession session) {
            lost.complete("The connection or the session was lost");
          }
        });
    await(client.connectAsync());
    NamespaceTable namespaces = await(client.readNamespaceTableAsync());

    subscription = new OpcUaSubscription(client);
    subscription.setPublishingInterval((double) settings.publishingInterval().toMillis());
    subscription.setSubscriptionListener(new Listener());
    await(subscription.createAsync().toCompletableFuture());
    for (Tag tag : tags) {
      UShort index = namespaces.getIndex(tag.namespaceUri());
      if (index == null) {
        // Tried again only on the next connection: the namespaces are read once.
        collector.unreadable(tag, "The server has no namespace " + tag.namespaceUri());
      } else {
        subscription.addMonitoredItem(item(tag, index));
      }
    }
    if (subscription.getMonitoredItems().isEmpty()) {
      throw new UaException(
          StatusCodes.Bad_NotFound, "The server has none of the configured namespaces");
    }
    createItems();
  }

  private Optional<EndpointDescription> selectEndpoint(List<EndpointDescription> endpoints) {
    return endpoints.stream()
        .filter(e -> SecurityPolicy.None.getUri().equals(e.getSecurityPolicyUri()))
        .filter(OpcUaSession::isAnonymous)
        .findFirst()
        // Servers often announce a name that only resolves in their own network.
        .map(
            e ->
                EndpointUtil.updateUrl(
                    e, settings.endpoint().getHost(), settings.endpoint().getPort()));
  }

  private static boolean isAnonymous(EndpointDescription endpoint) {
    UserTokenPolicy[] policies = endpoint.getUserIdentityTokens();
    return policies != null
        && List.of(policies).stream().anyMatch(p -> p.getTokenType() == UserTokenType.Anonymous);
  }

  private OpcUaMonitoredItem item(Tag tag, UShort namespaceIndex) {
    var item =
        OpcUaMonitoredItem.newDataItem(NodeId.parse("ns=" + namespaceIndex + ";" + tag.nodeId()));
    double sampling = tag.samplingInterval().toMillis();
    item.setSamplingInterval(sampling);
    // Room for the samples of several publishing intervals, in case the server gets no requests.
    double perPublish = Math.ceil(settings.publishingInterval().toMillis() / sampling);
    item.setQueueSize(uint(Math.max(MIN_QUEUE, (int) perPublish * 4)));
    item.setUserObject(tag);
    return item;
  }

  private void createItems() throws UaException {
    for (MonitoredItemServiceOperationResult result : subscription.createMonitoredItems()) {
      if (!result.serviceResult().isGood()) {
        throw new UaException(result.serviceResult());
      }
      StatusCode created = result.operationResult().orElse(StatusCode.GOOD);
      if (!created.isGood()) {
        collector.unreadable(
            tagOf(result.monitoredItem()), "The server rejected the node: " + name(created));
      }
    }
  }

  private static Tag tagOf(OpcUaMonitoredItem item) {
    return (Tag) item.getUserObject().orElseThrow();
  }

  private static String name(StatusCode status) {
    return StatusCodes.lookup(status.value()).map(names -> names[0]).orElse(status.toString());
  }

  /** Blocks until the connection is lost, and says why. */
  String awaitLoss(Duration tagRetry) throws InterruptedException, ExecutionException, UaException {
    while (true) {
      try {
        return lost.get(tagRetry.toMillis(), TimeUnit.MILLISECONDS);
      } catch (TimeoutException e) {
        // Only acts on the items not created yet.
        createItems();
      }
    }
  }

  /** Nothing received after this gets to the collector. */
  void discard() {
    synchronized (deliveryLock) {
      discarded = true;
    }
  }

  /**
   * @param wait whether to wait for the server to be told; if the connection is cut it takes a
   *     few seconds, which are better spent connecting again.
   */
  void close(boolean wait) {
    discard();
    if (client == null) {
      return;
    }
    CompletableFuture<OpcUaClient> closed = client.disconnectAsync();
    if (wait) {
      try {
        closed.get(3, TimeUnit.SECONDS);
      } catch (InterruptedException | ExecutionException | TimeoutException e) {
        // The process is ending anyway; the server will expire the session.
      }
    }
  }

  private static <T> T await(CompletableFuture<T> future) throws Exception {
    try {
      return future.get(TIMEOUT_MS + 5_000, TimeUnit.MILLISECONDS);
    } catch (TimeoutException e) {
      throw new UaException(StatusCodes.Bad_Timeout, "The server does not answer");
    } catch (ExecutionException e) {
      throw e.getCause() instanceof Exception cause ? cause : e;
    }
  }

  private final class Listener implements OpcUaSubscription.SubscriptionListener {

    @Override
    public void onDataReceived(
        OpcUaSubscription source, List<OpcUaMonitoredItem> items, List<DataValue> values) {
      synchronized (deliveryLock) {
        for (int i = 0; i < items.size() && !discarded; i++) {
          Tag tag = tagOf(items.get(i));
          try {
            collector.accept(tag, converter.convert(values.get(i)));
          } catch (UnsupportedValueException e) {
            collector.unreadable(tag, LinkMonitor.describe(e));
          }
        }
      }
    }

    @Override
    public void onWatchdogTimerElapsed(OpcUaSubscription source) {
      lost.complete("The server has stopped sending data");
    }

    @Override
    public void onStatusChanged(OpcUaSubscription source, StatusCode status) {
      if (status.isBad()) {
        lost.complete("The server ended the subscription: " + name(status));
      }
    }

    @Override
    public void onTransferFailed(OpcUaSubscription source, StatusCode status) {
      lost.complete("The subscription was lost: " + name(status));
    }
  }
}
