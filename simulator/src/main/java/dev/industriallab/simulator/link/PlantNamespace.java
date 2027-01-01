package dev.industriallab.simulator.link;

import dev.industriallab.simulator.SimulatorException;
import dev.industriallab.simulator.engine.SimulationEngine;
import dev.industriallab.simulator.plant.Quality;
import dev.industriallab.simulator.plant.Tag;
import dev.industriallab.simulator.plant.TagSample;
import java.util.HashMap;
import java.util.Map;
import org.eclipse.milo.opcua.sdk.core.AccessLevel;
import org.eclipse.milo.opcua.sdk.core.Reference;
import org.eclipse.milo.opcua.sdk.server.ManagedNamespaceWithLifecycle;
import org.eclipse.milo.opcua.sdk.server.OpcUaServer;
import org.eclipse.milo.opcua.sdk.server.nodes.UaFolderNode;
import org.eclipse.milo.opcua.sdk.server.nodes.UaVariableNode;
import org.eclipse.milo.opcua.sdk.server.nodes.filters.AttributeFilter;
import org.eclipse.milo.opcua.sdk.server.nodes.filters.AttributeFilterContext;
import org.eclipse.milo.opcua.stack.core.AttributeId;
import org.eclipse.milo.opcua.stack.core.NodeIds;
import org.eclipse.milo.opcua.stack.core.StatusCodes;
import org.eclipse.milo.opcua.stack.core.UaException;
import org.eclipse.milo.opcua.stack.core.types.builtin.DataValue;
import org.eclipse.milo.opcua.stack.core.types.builtin.DateTime;
import org.eclipse.milo.opcua.stack.core.types.builtin.LocalizedText;
import org.eclipse.milo.opcua.stack.core.types.builtin.StatusCode;
import org.eclipse.milo.opcua.stack.core.types.builtin.Variant;

/** The plant as OPC UA nodes. Values are taken from the engine on every read. */
final class PlantNamespace extends ManagedNamespaceWithLifecycle {

  static final String URI = "urn:industrial-lab:plant";

  private final SimulationEngine engine;

  PlantNamespace(OpcUaServer server, SimulationEngine engine) {
    super(server, URI);
    this.engine = engine;
    getLifecycleManager().addStartupTask(this::createNodes);
  }

  private void createNodes() {
    UaFolderNode plant = addFolder(Tag.PLANT, Tag.PLANT);
    plant.addReference(
        new Reference(
            plant.getNodeId(), NodeIds.Organizes, NodeIds.ObjectsFolder.expanded(), false));

    var folders = new HashMap<String, UaFolderNode>();
    for (Tag tag : Tag.values()) {
      int dot = tag.path().indexOf('.');
      UaFolderNode parent = plant;
      if (dot > 0) {
        parent =
            folders.computeIfAbsent(
                tag.path().substring(0, dot),
                name -> {
                  UaFolderNode folder = addFolder(Tag.PLANT + "." + name, name);
                  plant.addOrganizes(folder);
                  return folder;
                });
      }
      parent.addOrganizes(addVariable(tag, tag.path().substring(dot + 1)));
    }
  }

  private UaFolderNode addFolder(String id, String name) {
    var folder =
        new UaFolderNode(
            getNodeContext(),
            newNodeId(id),
            newQualifiedName(name),
            LocalizedText.english(name));
    getNodeManager().addNode(folder);
    return folder;
  }

  private UaVariableNode addVariable(Tag tag, String name) {
    var access = tag.writable() ? AccessLevel.READ_WRITE : AccessLevel.READ_ONLY;
    UaVariableNode node =
        new UaVariableNode.UaVariableNodeBuilder(getNodeContext())
            .setNodeId(newNodeId(tag.id()))
            .setBrowseName(newQualifiedName(name))
            .setDisplayName(LocalizedText.english(name))
            .setDescription(
                LocalizedText.english(tag.unit() == null ? "" : "Unit: " + tag.unit()))
            .setDataType(tag.type() == Tag.Type.DOUBLE ? NodeIds.Double : NodeIds.Boolean)
            .setTypeDefinition(NodeIds.BaseDataVariableType)
            .setAccessLevel(access)
            .setUserAccessLevel(access)
            .build();
    node.getFilterChain().addLast(new EngineValueFilter(tag));
    getNodeManager().addNode(node);
    return node;
  }

  private final class EngineValueFilter implements AttributeFilter {
    private final Tag tag;

    EngineValueFilter(Tag tag) {
      this.tag = tag;
    }

    @Override
    public Object getAttribute(AttributeFilterContext ctx, AttributeId attributeId) {
      if (attributeId != AttributeId.Value) {
        return ctx.getAttribute(attributeId);
      }
      TagSample sample = engine.snapshot().observed().get(tag);
      return new DataValue(
          new Variant(sample.value()),
          sample.quality() == Quality.GOOD ? StatusCode.GOOD : StatusCode.BAD,
          new DateTime(sample.sourceTimestamp()),
          DateTime.now());
    }

    @Override
    public void writeAttribute(AttributeFilterContext ctx, AttributeId attributeId, Object value)
        throws UaException {
      if (attributeId != AttributeId.Value) {
        ctx.writeAttribute(attributeId, value);
        return;
      }
      var written = (DataValue) value;
      if (!written.statusCode().isGood()) {
        throw new UaException(StatusCodes.Bad_WriteNotSupported, "cannot write a status code");
      }
      try {
        // A null would not survive Map.of; Milo has already rejected it and any wrong type.
        engine.write(Map.of(tag, written.value().value()));
      } catch (SimulatorException e) {
        long code =
            switch (e.reason()) {
              case INVALID -> StatusCodes.Bad_TypeMismatch;
              case NOT_FOUND -> StatusCodes.Bad_NodeIdUnknown;
              case READ_ONLY -> StatusCodes.Bad_NotWritable;
              case CONFLICT -> StatusCodes.Bad_InvalidState;
            };
        throw new UaException(code, e.getMessage());
      }
    }
  }
}
