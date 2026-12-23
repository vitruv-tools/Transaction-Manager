package tools.vitruv.graphs.consistency;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EAttribute;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EEnum;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.EStructuralFeature;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.xmi.impl.XMIResourceFactoryImpl;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.vitruv.change.testutils.TestUserInteraction;
import tools.vitruv.framework.views.View;
import tools.vitruv.framework.views.ViewTypeFactory;
import tools.vitruv.framework.vsum.VirtualModel;
import tools.vitruv.framework.vsum.VirtualModelBuilder;

/**
 * Tests the isomorphism rules between the graph metamodels {@code labelgraph1..5} in the
 * "all" topology (every pair of metamodels has rules): a graph that is created (or changed) in any one of the metamodels must show up as an
 * isomorphic graph in every other metamodel. The five metamodels are structurally equal, so the
 * test works on the EMF reflection API and does not depend on the generated classes.
 */
class GraphTopologyTest {
  private static final String NS_URI = "http://st.tud.de/labelgraph";

  @BeforeAll
  static void registerResourceFactory() {
    Resource.Factory.Registry.INSTANCE.getExtensionToFactoryMap()
        .put("*", new XMIResourceFactoryImpl());
  }

  @ParameterizedTest(name = "new graph in labelgraph{0} reaches all others")
  @ValueSource(ints = {1, 2, 3, 4, 5})
  void insertedGraphIsMirroredInAllMetamodels(int start, @TempDir Path testPath)
      throws IOException {
    var vsum = createVsum(testPath);
    var graph = createSampleGraph(start);

    var view = getDefaultView(vsum).withChangeRecordingTrait();
    view.registerRoot(graph, URI.createFileURI(testPath + "/models/start.labelgraph" + start));
    view.commitChanges();

    assertIsomorphicInAllMetamodels(vsum, describe(graph));
  }

  @ParameterizedTest(name = "changes in labelgraph{0} are propagated to all others")
  @ValueSource(ints = {1, 2, 3, 4, 5})
  void changesAreMirroredInAllMetamodels(int start, @TempDir Path testPath)
      throws IOException {
    var vsum = createVsum(testPath);
    var graph = createSampleGraph(start);
    var view = getDefaultView(vsum).withChangeRecordingTrait();
    view.registerRoot(graph, URI.createFileURI(testPath + "/models/start.labelgraph" + start));
    view.commitChanges();

    // change the graph that is now part of the V-SUM (rename a node, relabel it, add a node and an
    // edge, delete a node)
    var changeView = getDefaultView(vsum).withChangeRecordingTrait();
    var rootOfStart = rootsOf(changeView, start).get(0);
    var nodes = children(rootOfStart, "nodes");
    var first = nodes.get(0);
    first.eSet(feature(first, "name"), "renamed");
    var second = nodes.get(1);
    second.eSet(feature(second, "label"), enumLiteral(second, "label", "GREEN"));
    var added = create(start, "SimpleNode", "added", "n-added");
    manyAdd(rootOfStart, "nodes", added);
    var edge = create(start, "Edge", null, "e-added");
    manyAdd(rootOfStart, "edges", edge);
    manyAdd(edge, "nodes", first);
    manyAdd(edge, "nodes", added);
    changeView.commitChanges();

    var expected = describe(rootsOf(getDefaultView(vsum), start).get(0));
    assertTrue(expected.contains("renamed") && expected.contains("n-added"), expected);
    assertIsomorphicInAllMetamodels(vsum, expected);
  }

  // ---------------------------------------------------------------- helpers

  private static VirtualModel createVsum(Path testPath) throws IOException {
    var builder = new VirtualModelBuilder()
        .withStorageFolder(testPath)
        .withUserInteractorForResultProvider(
            new TestUserInteraction.ResultProvider(new TestUserInteraction()));
    GraphTopology.changePropagationSpecifications().forEach(builder::withChangePropagationSpecification);
    return builder.buildAndInitialize();
  }

  private static View getDefaultView(VirtualModel vsum) {
    var selector = vsum.createSelector(ViewTypeFactory.createIdentityMappingViewType("default"));
    selector.getSelectableElements().forEach(it -> selector.setSelected(it, true));
    return selector.createView();
  }

  /** The root graphs of metamodel {@code number} that are visible in the view. */
  private static List<EObject> rootsOf(View view, int number) {
    return view.getRootObjects().stream()
        .filter(root -> (NS_URI + number).equals(root.eClass().getEPackage().getNsURI()))
            .toList();
  }

  /** Each metamodel has exactly one root graph, and it looks like {@code expected}. */
  private static void assertIsomorphicInAllMetamodels(VirtualModel vsum, String expected) {
    var view = getDefaultView(vsum);
    for (int number = 1; number <= GraphTopology.GRAPH_COUNT; number++) {
      var roots = rootsOf(view, number);
      assertEquals(1, roots.size(), "number of root graphs in labelgraph" + number);
      assertEquals(expected, describe(roots.get(0)), "graph in labelgraph" + number);
    }
  }

  /**
   * A graph with two simple nodes, an edge between them, and a region that contains a graph with a
   * node: all kinds of elements the rules have to map.
   */
  private static EObject createSampleGraph(int number) {
    var graph = create(number, "Graph", null, "graph-" + number);
    var n1 = create(number, "SimpleNode", "n1", "node-1");
    n1.eSet(feature(n1, "label"), enumLiteral(n1, "label", "BLUE"));
    var n2 = create(number, "SimpleNode", "n2", "node-2");
    var region = create(number, "Region", "r1", "region-1");
    var inner = create(number, "Graph", null, "inner-graph");
    region.eSet(feature(region, "graph"), inner);
    manyAdd(inner, "nodes", create(number, "SimpleNode", "inner-node", "node-inner"));
    var edge = create(number, "Edge", null, "edge-1");
    manyAdd(graph, "nodes", n1);
    manyAdd(graph, "nodes", n2);
    manyAdd(graph, "nodes", region);
    manyAdd(graph, "edges", edge);
    manyAdd(edge, "nodes", n1);
    manyAdd(edge, "nodes", n2);
    return graph;
  }

  private static EObject create(int number, String className, String name, String id) {
    var ePackage = EPackage.Registry.INSTANCE.getEPackage(NS_URI + number);
    var eClass = (EClass) ePackage.getEClassifier(className);
    var object = ePackage.getEFactoryInstance().create(eClass);
    if (name != null) {
      object.eSet(feature(object, "name"), name);
    }
    object.eSet(feature(object, "id"), id);
    return object;
  }

  private static EStructuralFeature feature(EObject object, String name) {
    return object.eClass().getEStructuralFeature(name);
  }

  private static Object enumLiteral(EObject object, String featureName, String literal) {
    var type = (EEnum) feature(object, featureName).getEType();
    return type.getEEnumLiteral(literal).getInstance();
  }

  @SuppressWarnings("unchecked")
  private static void manyAdd(EObject object, String featureName, EObject value) {
    ((List<EObject>) object.eGet(feature(object, featureName))).add(value);
  }

  @SuppressWarnings("unchecked")
  private static List<EObject> children(EObject object, String featureName) {
    return new ArrayList<>((List<EObject>) object.eGet(feature(object, featureName)));
  }

  /**
   * A metamodel-independent, canonical description of a graph: class names, attribute values and
   * edge endpoints (by node id); children are sorted, as their order has no meaning.
   */
  private static String describe(EObject object) {
    var parts = new ArrayList<String>();
    var features = new ArrayList<>(object.eClass().getEAllStructuralFeatures());
    features.sort(Comparator.comparing(EStructuralFeature::getName));
    for (var feature : features) {
      var value = object.eGet(feature);
      if (feature instanceof EAttribute) {
        parts.add(feature.getName() + "=" + value);
      } else if (((EReference) feature).isContainment()) {
        var contained = feature.isMany() ? (List<?>) value
            : value == null ? List.of() : List.of(value);
        var described = contained.stream().map(it -> describe((EObject) it)).sorted()
                .toList();
        parts.add(feature.getName() + described);
      } else {
        var targets = feature.isMany() ? (List<?>) value
            : value == null ? List.of() : List.of(value);
        var ids = targets.stream()
            .map(it -> String.valueOf(((EObject) it).eGet(feature((EObject) it, "id"))))
                .toList();
        parts.add(feature.getName() + "->" + ids);
      }
    }
    return object.eClass().getName() + "(" + String.join(", ", parts) + ")";
  }
}
