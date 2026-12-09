package tools.vitruv.transactions.management;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import mir.reactions.model2Model2.Model2Model2ChangePropagationSpecification;
import org.awaitility.Awaitility;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.xmi.impl.XMIResourceFactoryImpl;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.vitruv.change.atomic.EChange;
import tools.vitruv.change.atomic.TypeInferringAtomicEChangeFactory;
import tools.vitruv.change.testutils.TestUserInteraction;
import tools.vitruv.framework.views.CommittableView;
import tools.vitruv.framework.views.View;
import tools.vitruv.framework.views.ViewTypeFactory;
import tools.vitruv.framework.vsum.VirtualModel;
import tools.vitruv.framework.vsum.VirtualModelBuilder;
import tools.vitruv.framework.vsum.internal.InternalVirtualModel;
import tools.vitruv.methodologisttemplate.model.model.Component;
import tools.vitruv.methodologisttemplate.model.model.ModelFactory;
import tools.vitruv.methodologisttemplate.model.model.ModelPackage;
import tools.vitruv.methodologisttemplate.model.model2.Entity;
import tools.vitruv.methodologisttemplate.model.model2.Model2Package;
import tools.vitruv.methodologisttemplate.model.model2.Root;
import tools.vitruv.transactions.management.locking.Lock;
import tools.vitruv.transactions.management.locking.LockMode;
import tools.vitruv.transactions.management.locking.MetamodelLevelLock;
import tools.vitruv.transactions.management.locking.MetamodelLevelLockComputer;
import tools.vitruv.transactions.management.locking.ReactionFootprintLockComputer;
import tools.vitruv.transactions.management.locking.S2PLLockManager;
import tools.vitruv.transactions.management.locking.S2PLScheduler;

/**
 * Tests the {@link S2PLScheduler} with the reactions of the methodologist template case study
 * ({@code templateReactions.reactions}: a {@code Component} of the {@code System} is mapped to an
 * {@code Entity} of the model2 {@code Root}), so that the propagation steps are locked with the
 * footprints of real reactions ({@link ReactionFootprintLockComputer}).
 *
 * <p>The waiting scenarios use <em>gate</em> transactions that hold a metamodel-level lock which
 * the reactions need, as {@link S2PLSchedulerTest} does for model-level locks.
 */
class S2PLTemplateReactionsTest {
  private static final TypeInferringAtomicEChangeFactory FACTORY =
      TypeInferringAtomicEChangeFactory.getInstance();
  private static final long TIMEOUT_SECONDS = 30;

  private InternalVirtualModel environment;

  /**
   * An {@link S2PLScheduler} that gives the tests access to its lock manager.
   */
  private static final class TestScheduler extends S2PLScheduler {
    TestScheduler(InternalVirtualModel environment, int maximumConcurrentNumberOfThreads) {
      super(environment,
          maximumConcurrentNumberOfThreads,
          new ReactionFootprintLockComputer(environment));
    }

    S2PLLockManager lockManager() {
      return (S2PLLockManager) lockManager;
    }
  }

  @BeforeAll
  static void registerResourceFactory() {
    Resource.Factory.Registry.INSTANCE.getExtensionToFactoryMap()
        .put("*", new XMIResourceFactoryImpl());
  }

  /**
   * Creates the V-SUM with the template reactions and registers a {@code System}, which the
   * reactions map to a model2 {@code Root}.
   */
  private void setupEnvironment(Path testPath) throws IOException {
    environment = new VirtualModelBuilder()
        .withStorageFolder(testPath)
        .withUserInteractorForResultProvider(
            new TestUserInteraction.ResultProvider(new TestUserInteraction()))
        .withChangePropagationSpecifications(new Model2Model2ChangePropagationSpecification())
        .buildAndInitialize();
    var system = ModelFactory.eINSTANCE.createSystem();
    var view = getDefaultView(environment).withChangeRecordingTrait();
    modifyView(view, v ->
        v.registerRoot(system, URI.createFileURI(testPath + "/models/system.xmi")));
    assertEquals(1, getDefaultView(environment)
        .getRootObjects(tools.vitruv.methodologisttemplate.model.model.System.class).size());
    assertEquals(1, getDefaultView(environment).getRootObjects(Root.class).size());
  }

  private static void modifyView(CommittableView view, Consumer<CommittableView> modification) {
    modification.accept(view);
    view.commitChanges();
  }

  private static View getDefaultView(VirtualModel vsum) {
    var selector = vsum.createSelector(ViewTypeFactory.createIdentityMappingViewType("default"));
    selector.getSelectableElements().forEach(it -> selector.setSelected(it, true));
    return selector.createView();
  }

  /** The {@code System} instance of the V-SUM, which the locks are keyed by. */
  private tools.vitruv.methodologisttemplate.model.model.System getSystem() {
    return environment
        .createSelector(ViewTypeFactory.createIdentityMappingViewType("System"))
        .getSelectableElements().stream()
        .filter(tools.vitruv.methodologisttemplate.model.model.System.class::isInstance)
        .map(tools.vitruv.methodologisttemplate.model.model.System.class::cast)
        .findFirst().orElseThrow();
  }

  /** The changes that create a Component with {@code name} and insert it into the System. */
  private List<EChange<EObject>> insertComponent(String name) {
    Component component = ModelFactory.eINSTANCE.createComponent();
    var changes = new ArrayList<EChange<EObject>>();
    changes.add(FACTORY.createCreateEObjectChange(component));
    changes.add(FACTORY.createReplaceSingleAttributeChange(
        component, ModelPackage.Literals.COMPONENT__NAME, null, name));
    changes.add(FACTORY.createInsertReferenceChange(
        getSystem(), ModelPackage.Literals.SYSTEM__COMPONENTS, component, 0));
    return changes;
  }

  /** A running transaction that holds {@code locks} (and their intention locks). */
  private static TransactionState<EObject> placeGate(
      TestScheduler scheduler, List<Lock<EObject>> locks) throws Exception {
    var gate = scheduler.lockManager().submitTransaction(S2PLTestSupport.newChange());
    gate.setToRunning();
    scheduler.lockManager().acquireLocks(gate,
        MetamodelLevelLockComputer.withIntentions(List.of(), locks));
    return gate;
  }

  private static void awaitWaiting(TestScheduler scheduler, TransactionState<EObject> tx) {
    Awaitility.await("transaction waits")
        .atMost(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .pollInterval(5, TimeUnit.MILLISECONDS)
        .until(() -> !scheduler.lockManager().getWaitsFor(tx).isEmpty());
  }

  /** Waits for all transactions to finish; fails instead of hanging if a transaction never does. */
  private static void awaitAllTransactions(TestScheduler scheduler) {
    assertTrue(assertTimeoutPreemptively(Duration.ofSeconds(TIMEOUT_SECONDS),
        scheduler::waitForApplicationOfRunningTransactions));
  }

  private List<String> entityNames() {
    return getDefaultView(environment).getRootObjects(Root.class).iterator().next()
        .getEntities().stream().map(Entity::getName).sorted().toList();
  }

  private List<String> componentNames() {
    return getDefaultView(environment)
        .getRootObjects(tools.vitruv.methodologisttemplate.model.model.System.class)
        .iterator().next().getComponents().stream().map(Component::getName).sorted().toList();
  }

  // ------------------------------------------------------------------ tests

  /**
   * The footprint locks of inserting a Component into the System contain the metamodel-level
   * locks of what its reactions write: the entities of the model2 Root (exclusive).
   */
  @Test
  void testFootprintLocksOfComponentInsertion(@TempDir Path testPath) throws Exception {
    setupEnvironment(testPath);
    var insertion = insertComponent("c").get(2);

    var locks = new ReactionFootprintLockComputer(environment).locksFor(insertion);

    var rootEntities = Model2Package.Literals.ROOT__ENTITIES;
    assertTrue(locks.stream().anyMatch(lock ->
            lock instanceof MetamodelLevelLock<EObject> mm
                && mm.getKind() == MetamodelLevelLock.Kind.FEATURE
                && mm.getNode() == rootEntities
                && mm.getMode() == LockMode.EXCLUSIVE),
        "the reactions write Root.entities, got " + locks);
  }

  /**
   * Two Components are inserted concurrently: both propagations run the reactions under the guard
   * and commit; the System has both Components and the Root both Entities.
   */
  @Test
  void testTwoComponentInsertionsBothCommit(@TempDir Path testPath) throws Exception {
    setupEnvironment(testPath);
    var scheduler = new TestScheduler(environment, 2);
    var tracker = new TransactionStatusTracker<EObject>();
    scheduler.addListener(tracker);

    var first = scheduler.admitTransaction(
        CommonCreatorClasses.createTransactionFrom(insertComponent("first")));
    var second = scheduler.admitTransaction(
        CommonCreatorClasses.createTransactionFrom(insertComponent("second")));
    awaitAllTransactions(scheduler);

    assertEquals(Set.of(first, second), tracker.getCommitedTransactions().keySet());
    assertTrue(tracker.getAbortedTransactions().isEmpty());
    assertEquals(List.of("first", "second"), componentNames());
    assertEquals(List.of("first", "second"), entityNames());
  }

  /**
   * A gate holds the metamodel-level lock of {@code Root.entities}, which the reaction of the
   * Component insertion needs: the transaction waits before its propagation step, and continues
   * when the gate commits.
   */
  @Test
  void testPropagationStepWaitsForFootprintLock(@TempDir Path testPath) throws Exception {
    setupEnvironment(testPath);
    var scheduler = new TestScheduler(environment, 2);
    var tracker = new TransactionStatusTracker<EObject>();
    scheduler.addListener(tracker);
    var gate = placeGate(scheduler, List.of(MetamodelLevelLock.onFeature(
        Model2Package.Literals.ROOT__ENTITIES, LockMode.EXCLUSIVE)));

    var transaction = scheduler.admitTransaction(
        CommonCreatorClasses.createTransactionFrom(insertComponent("waiting")));
    awaitWaiting(scheduler, transaction);
    assertTrue(scheduler.lockManager().getWaitsFor(transaction).contains(gate));
    assertTrue(tracker.getCommitedTransactions().isEmpty());

    scheduler.lockManager().commit(gate);
    awaitAllTransactions(scheduler);

    assertEquals(Set.of(transaction), tracker.getCommitedTransactions().keySet());
    assertEquals(List.of("waiting"), entityNames());
  }

  /**
   * A gate holds a lock on a feature that the reactions of the Component insertion do not touch
   * ({@code Root.links}): the transaction does not wait and commits while the gate is held.
   */
  @Test
  void testDisjointFootprintDoesNotWait(@TempDir Path testPath) throws Exception {
    setupEnvironment(testPath);
    var scheduler = new TestScheduler(environment, 2);
    var tracker = new TransactionStatusTracker<EObject>();
    scheduler.addListener(tracker);
    var gate = placeGate(scheduler, List.of(MetamodelLevelLock.onFeature(
        Model2Package.Literals.ROOT__LINKS, LockMode.EXCLUSIVE)));

    var transaction = scheduler.admitTransaction(
        CommonCreatorClasses.createTransactionFrom(insertComponent("free")));
    awaitAllTransactions(scheduler);

    assertEquals(Set.of(transaction), tracker.getCommitedTransactions().keySet());
    assertFalse(scheduler.lockManager().getWaitsFor(transaction).contains(gate));
    assertEquals(List.of("free"), entityNames());
    scheduler.lockManager().commit(gate);
  }
}
