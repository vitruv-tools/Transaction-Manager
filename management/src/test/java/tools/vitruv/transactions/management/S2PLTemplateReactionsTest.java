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
import methodologisttemplate.model.model.Component;
import methodologisttemplate.model.model.ModelFactory;
import methodologisttemplate.model.model.ModelPackage;
import methodologisttemplate.model.model.Protocol;
import methodologisttemplate.model.model2.Entity;
import methodologisttemplate.model.model2.Model2Factory;
import methodologisttemplate.model.model2.Model2Package;
import methodologisttemplate.model.model2.Root;
import mir.reactions.model2Model2.Model2Model2ChangePropagationSpecification;
import mir.reactions.model2ToModel.Model2ToModelChangePropagationSpecification;
import org.awaitility.Awaitility;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.xmi.impl.XMIResourceFactoryImpl;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.RepeatedTest;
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
  private TestUserInteraction userInteraction;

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
    setupEnvironment(testPath, false);
  }

  /**
   * Creates the V-SUM with the template reactions, and, if {@code withReverseReactions}, also those
   * of {@code templateReactions2.reactions} (model2 to model), and registers a {@code System},
   * which the reactions map to a model2 {@code Root}. With both, the changes of a reaction are
   * propagated by the reactions of the other direction (transitive propagation).
   */
  private void setupEnvironment(Path testPath, boolean withReverseReactions) throws IOException {
    userInteraction = new TestUserInteraction();
    var builder = new VirtualModelBuilder()
        .withStorageFolder(testPath)
        .withUserInteractorForResultProvider(
            new TestUserInteraction.ResultProvider(userInteraction))
        .withChangePropagationSpecification(new Model2Model2ChangePropagationSpecification());
    if (withReverseReactions) {
      builder.withChangePropagationSpecification(new Model2ToModelChangePropagationSpecification());
    }
    environment = builder.buildAndInitialize();
    var system = ModelFactory.eINSTANCE.createSystem();
    var view = getDefaultView(environment).withChangeRecordingTrait();
    modifyView(view, v ->
        v.registerRoot(system, URI.createFileURI(testPath + "/models/system.xmi")));
    assertEquals(1, getDefaultView(environment)
        .getRootObjects(methodologisttemplate.model.model.System.class).size());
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
  private methodologisttemplate.model.model.System getSystem() {
    return environment
        .createSelector(ViewTypeFactory.createIdentityMappingViewType("System"))
        .getSelectableElements().stream()
        .filter(methodologisttemplate.model.model.System.class::isInstance)
        .map(methodologisttemplate.model.model.System.class::cast)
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

  /** The model2 {@code Root} instance of the V-SUM, which the locks are keyed by. */
  private Root getModel2Root() {
    return environment
        .createSelector(ViewTypeFactory.createIdentityMappingViewType("Root"))
        .getSelectableElements().stream()
        .filter(Root.class::isInstance)
        .map(Root.class::cast)
        .findFirst().orElseThrow();
  }

  /** The changes that create an Entity with {@code name} and insert it into the model2 Root. */
  private List<EChange<EObject>> insertEntity(String name) {
    Entity entity = Model2Factory.eINSTANCE.createEntity();
    var changes = new ArrayList<EChange<EObject>>();
    changes.add(FACTORY.createCreateEObjectChange(entity));
    changes.add(FACTORY.createReplaceSingleAttributeChange(
        entity, Model2Package.Literals.ENTITY__NAME, null, name));
    changes.add(FACTORY.createInsertReferenceChange(
        getModel2Root(), Model2Package.Literals.ROOT__ENTITIES, entity, 0));
    return changes;
  }

  /** The changes that create a model2 Link and insert it into the model2 Root. */
  private List<EChange<EObject>> insertLink() {
    var link = Model2Factory.eINSTANCE.createLink();
    var changes = new ArrayList<EChange<EObject>>();
    changes.add(FACTORY.createCreateEObjectChange(link));
    changes.add(FACTORY.createInsertReferenceChange(
        getModel2Root(), Model2Package.Literals.ROOT__LINKS, link, 0));
    return changes;
  }

  /** The changes that create a Protocol with {@code name} and insert it into the System. */
  private List<EChange<EObject>> insertProtocol(String name) {
    Protocol protocol = ModelFactory.eINSTANCE.createProtocol();
    var changes = new ArrayList<EChange<EObject>>();
    changes.add(FACTORY.createCreateEObjectChange(protocol));
    changes.add(FACTORY.createReplaceSingleAttributeChange(
        protocol, ModelPackage.Literals.PROTOCOL__NAME, null, name));
    changes.add(FACTORY.createInsertReferenceChange(
        getSystem(), ModelPackage.Literals.SYSTEM__PROTOCOLS, protocol, 0));
    return changes;
  }

  /** The changes that remove {@code protocol} from the System and delete it. */
  private List<EChange<EObject>> deleteProtocol(Protocol protocol) {
    var changes = new ArrayList<EChange<EObject>>();
    changes.add(FACTORY.createRemoveReferenceChange(
        getSystem(), ModelPackage.Literals.SYSTEM__PROTOCOLS, protocol, 0));
    changes.add(FACTORY.createDeleteEObjectChange(protocol));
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
        .getRootObjects(methodologisttemplate.model.model.System.class)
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

  // ------------------------------------------------------------------ transitive propagation

  /**
   * Level 1 of the chain: the Entity inserted into the model2 Root is mirrored as a Component of
   * the System by {@code EntityInsertedIntoRoot}; level 2: the model-to-model2 reactions react to
   * the Component's changes, but find the correspondence and do nothing. The transaction commits,
   * and there is one Component and one Entity.
   */
  @Test
  void testTransitivePropagationCommits(@TempDir Path testPath) throws Exception {
    setupEnvironment(testPath, true);
    var scheduler = new TestScheduler(environment, 2);
    var tracker = new TransactionStatusTracker<EObject>();
    scheduler.addListener(tracker);

    var transaction = scheduler.admitTransaction(
        CommonCreatorClasses.createTransactionFrom(insertEntity("chained")));
    awaitAllTransactions(scheduler);

    assertEquals(Set.of(transaction), tracker.getCommitedTransactions().keySet());
    assertTrue(tracker.getAbortedTransactions().isEmpty());
    assertEquals(List.of("chained"), componentNames());
    assertEquals(List.of("chained"), entityNames());
  }

  @RepeatedTest(40)
  void testTransitivePropagationCommitsWithChain(@TempDir Path testPath) throws Exception {
    setupEnvironment(testPath, true);
    var scheduler = new TestScheduler(environment, 2);
    var tracker = new TransactionStatusTracker<EObject>();
    scheduler.addListener(tracker);

    var transaction = scheduler.admitTransaction(
        CommonCreatorClasses.createTransactionFrom(insertEntity("chained")));
    var transaction2 = scheduler.admitTransaction(
        CommonCreatorClasses.createTransactionFrom(insertEntity("also")));
    awaitAllTransactions(scheduler);

    assertEquals(Set.of(transaction, transaction2), tracker.getCommitedTransactions().keySet());
    assertTrue(tracker.getAbortedTransactions().isEmpty());
    assertEquals(List.of("also", "chained"), componentNames());
    assertEquals(List.of("also", "chained"), entityNames());
  }

  /**
   * The same cycle started from the model side: inserting a Component creates the Entity (level 1),
   * whose insertion triggers the reverse reaction (level 2), which does nothing. It terminates, and
   * nothing is duplicated.
   */
  @Test
  void testCyclicPropagationTerminates(@TempDir Path testPath) throws Exception {
    setupEnvironment(testPath, true);
    var scheduler = new TestScheduler(environment, 2);
    var tracker = new TransactionStatusTracker<EObject>();
    scheduler.addListener(tracker);

    var transaction = scheduler.admitTransaction(
        CommonCreatorClasses.createTransactionFrom(insertComponent("cycle")));
    awaitAllTransactions(scheduler);

    assertEquals(Set.of(transaction), tracker.getCommitedTransactions().keySet());
    assertEquals(List.of("cycle"), componentNames());
    assertEquals(List.of("cycle"), entityNames());
  }

  /**
   * A gate holds an intention lock on {@code Root.entities}. The transaction takes its own
   * intention lock there for the Entity insertion, so it passes its first locks, and the Component
   * is created (level 1). The reactions of level 2 write {@code Root.entities}, which needs the
   * exclusive lock: the transaction waits for the gate in the middle of the chain, with the
   * changes of level 1 applied, and commits when the gate does.
   */
  @Test
  void testSecondLevelWaitsForFootprintLock(@TempDir Path testPath) throws Exception {
    setupEnvironment(testPath, true);
    var scheduler = new TestScheduler(environment, 2);
    var tracker = new TransactionStatusTracker<EObject>();
    scheduler.addListener(tracker);
    var gate = placeGate(scheduler, List.of(MetamodelLevelLock.onFeature(
        Model2Package.Literals.ROOT__ENTITIES, LockMode.INTENTION_EXCLUSIVE)));

    var transaction = scheduler.admitTransaction(
        CommonCreatorClasses.createTransactionFrom(insertEntity("midway")));
    awaitWaiting(scheduler, transaction);

    assertTrue(scheduler.lockManager().getWaitsFor(transaction).contains(gate));
    assertTrue(tracker.getCommitedTransactions().isEmpty());
    assertEquals(List.of("midway"), getSystem().getComponents().stream()
            .map(Component::getName).toList(),
        "level 1 is applied while the transaction waits for level 2");

    scheduler.lockManager().commit(gate);
    awaitAllTransactions(scheduler);

    assertEquals(Set.of(transaction), tracker.getCommitedTransactions().keySet());
    assertEquals(List.of("midway"), componentNames());
    assertEquals(List.of("midway"), entityNames());
  }

  /**
   * Two Entity insertions deadlock on an upgrade: both hold an intention lock on
   * {@code Root.entities} and, after a gate on {@code System.components} is released, one gets the
   * exclusive lock there for level 1 while the other holds it back; the first then needs the
   * exclusive lock on {@code Root.entities} for level 2. The younger transaction is the deadlock
   * victim; the propagator reverts its changes of level 1, and it restarts. Both commit.
   */
  @Test
  void testUpgradeDeadlockVictimRestarts(@TempDir Path testPath) throws Exception {
    setupEnvironment(testPath, true);
    var scheduler = new TestScheduler(environment, 2);
    var tracker = new TransactionStatusTracker<EObject>();
    scheduler.addListener(tracker);
    var gate = placeGate(scheduler, List.of(MetamodelLevelLock.onFeature(
        ModelPackage.Literals.SYSTEM__COMPONENTS, LockMode.EXCLUSIVE)));

    var first = scheduler.admitTransaction(
        CommonCreatorClasses.createTransactionFrom(insertEntity("first")));
    var second = scheduler.admitTransaction(
        CommonCreatorClasses.createTransactionFrom(insertEntity("second")));
    awaitWaiting(scheduler, first);
    awaitWaiting(scheduler, second);

    scheduler.lockManager().commit(gate);
    awaitAllTransactions(scheduler);

    assertEquals(Set.of(first, second), tracker.getCommitedTransactions().keySet());
    assertTrue(tracker.getAbortedTransactions().isEmpty());
    assertEquals(Set.of(second), tracker.getDeadlockVictimTransactions().keySet());
    assertEquals(List.of("first", "second"), componentNames());
    assertEquals(List.of("first", "second"), entityNames());
  }

  /**
   * A transitive chain that changes the models on every level. The user inserts a model2 Link:
   * level 1 ({@code LinkInsertedIntoRoot}) creates the System's Link, and, as the System has no
   * protocol yet, the Protocol "FOOBAR" which it assigns to the Link; level 2 (the reactions of
   * {@code templateReactions.reactions}) creates the CommunicationStandard for the Protocol
   * and sets it as the standard of the model2 Link;
   * no reaction handles that, so level 3 ends the chain.
   */
  @Test
  void testLinkChainChangesTheModelsOnEveryLevel(@TempDir Path testPath) throws Exception {
    setupEnvironment(testPath, true);
    var scheduler = new TestScheduler(environment, 2);
    var tracker = new TransactionStatusTracker<EObject>();
    scheduler.addListener(tracker);

    var transaction = scheduler.admitTransaction(
        CommonCreatorClasses.createTransactionFrom(insertLink()));
    awaitAllTransactions(scheduler);

    assertEquals(Set.of(transaction), tracker.getCommitedTransactions().keySet());
    assertTrue(tracker.getAbortedTransactions().isEmpty());
    var view = getDefaultView(environment);
    var system = view
        .getRootObjects(methodologisttemplate.model.model.System.class)
        .iterator().next();
    assertEquals(1, system.getLinks().size());
    assertEquals(1, system.getProtocols().size());
    assertEquals("FOOBAR", system.getProtocols().getFirst().getName());
    assertEquals(system.getProtocols().getFirst(), system.getLinks().getFirst().getProtocol());
    var root = view.getRootObjects(Root.class).iterator().next();
    assertEquals(1, root.getLinks().size());
    assertEquals("FOOBAR", root.getLinks().getFirst().getStandard().getName());
  }

  /**
   * A gate holds the lock of {@code Link.standard} of model2, which only level 2 of the Link chain
   * writes: the transaction cannot hold even an intention lock on it earlier. It waits for the gate
   * in the middle of the chain, with level 1 applied (the System has the Link already), and commits
   * when the gate does.
   */
  @Test
  void testLinkChainWaitsForALockOnlyLevelTwoNeeds(@TempDir Path testPath) throws Exception {
    setupEnvironment(testPath, true);
    var scheduler = new TestScheduler(environment, 2);
    var tracker = new TransactionStatusTracker<EObject>();
    scheduler.addListener(tracker);
    var gate = placeGate(scheduler, List.of(MetamodelLevelLock.onFeature(
        Model2Package.Literals.LINK__STANDARD, LockMode.EXCLUSIVE)));

    var transaction = scheduler.admitTransaction(
        CommonCreatorClasses.createTransactionFrom(insertLink()));
    awaitWaiting(scheduler, transaction);

    assertTrue(scheduler.lockManager().getWaitsFor(transaction).contains(gate));
    assertTrue(tracker.getCommitedTransactions().isEmpty());
    assertEquals(1, getSystem().getLinks().size(),
        "level 1 is applied while the transaction waits for level 2");

    scheduler.lockManager().commit(gate);
    awaitAllTransactions(scheduler);

    assertEquals(Set.of(transaction), tracker.getCommitedTransactions().keySet());
    var root = getDefaultView(environment).getRootObjects(Root.class).iterator().next();
    assertEquals("FOOBAR", root.getLinks().getFirst().getStandard().getName());
  }

  /**
   * A Link is inserted on the Root side while two Protocols are added on the System side; then the
   * Protocol that the Root side chose is deleted on the System side, and the next Link insertion
   * on the Root side is aborted.
   *
   * <ol>
   *   <li>A gate holds {@code Root.links}, so the first Link insertion (A1) waits before it
   *   starts, and the two Protocol insertions (B1, B2) overtake it and commit; their reactions
   *   create the model2 CommunicationStandards. Two are needed: the dialog that selects one of the
   *   existing Protocols requires at least two choices.</li>
   *   <li>When the gate commits, A1 runs. The System has Protocols now, so
   *   {@code assignProtocolToSystemLink} asks the user, who selects the first Protocol: the Link
   *   gets it, and level 2 sets the standard of the model2 Link.</li>
   *   <li>A second gate holds {@code Root.links}; a second Link insertion (A2) waits. Meanwhile,
   *   the deletion of the Protocol that the Root side chose (C) commits on the System side. When
   *   the gate commits, A2 finds a single Protocol, which the selection dialog rejects, so A2
   *   is aborted and rolled back.</li>
   * </ol>
   */
  @Test
  void testProtocolChosenOnRootSideIsDeletedOnSystemSideAndAbortsTheNextLinkInsertion(
      @TempDir Path testPath) throws Exception {
    setupEnvironment(testPath, true);
    // "Select existing protocols", then the first protocol of the System
    userInteraction.onMultipleChoiceSingleSelection(it -> true).always().respondWithChoiceAt(0);
    var scheduler = new TestScheduler(environment, 4);
    var tracker = new TransactionStatusTracker<EObject>();
    scheduler.addListener(tracker);
    final var gate = placeGate(scheduler, List.of(MetamodelLevelLock.onFeature(
        Model2Package.Literals.ROOT__LINKS, LockMode.EXCLUSIVE)));

    var firstLink = scheduler.admitTransaction(
        CommonCreatorClasses.createTransactionFrom(insertLink()));
    awaitWaiting(scheduler, firstLink);
    var firstProtocol = scheduler.admitTransaction(
        CommonCreatorClasses.createTransactionFrom(insertProtocol("TLS")));
    var secondProtocol = scheduler.admitTransaction(
        CommonCreatorClasses.createTransactionFrom(insertProtocol("MQTT")));
    awaitCommitted(tracker, firstProtocol);
    awaitCommitted(tracker, secondProtocol);
    assertFalse(tracker.getCommitedTransactions().containsKey(firstLink));

    scheduler.lockManager().commit(gate);
    awaitCommitted(tracker, firstLink);
    var system = getDefaultView(environment)
        .getRootObjects(methodologisttemplate.model.model.System.class).iterator().next();
    assertEquals(Set.of("TLS", "MQTT"),
        Set.copyOf(system.getProtocols().stream().map(Protocol::getName).toList()));
    var chosen = system.getProtocols().getFirst();
    assertEquals(chosen, system.getLinks().getFirst().getProtocol(),
        "the Link selected an existing Protocol, no new one was created");
    var root = getDefaultView(environment).getRootObjects(Root.class).iterator().next();
    assertEquals(chosen.getName(), root.getLinks().getFirst().getStandard().getName());

    final var secondGate = placeGate(scheduler, List.of(MetamodelLevelLock.onFeature(
        Model2Package.Literals.ROOT__LINKS, LockMode.EXCLUSIVE)));
    var secondLink = scheduler.admitTransaction(
        CommonCreatorClasses.createTransactionFrom(insertLink()));
    awaitWaiting(scheduler, secondLink);
    var deletion = scheduler.admitTransaction(CommonCreatorClasses.createTransactionFrom(
        deleteProtocol(getSystem().getProtocols().getFirst())));
    awaitCommitted(tracker, deletion);
    assertFalse(tracker.getAbortedTransactions().containsKey(secondLink));

    scheduler.lockManager().commit(secondGate);
    awaitAllTransactions(scheduler);

    assertEquals(Set.of(firstLink, firstProtocol, secondProtocol, deletion),
        tracker.getCommitedTransactions().keySet());
    assertEquals(Set.of(secondLink), tracker.getAbortedTransactions().keySet());
    system = getDefaultView(environment)
        .getRootObjects(methodologisttemplate.model.model.System.class).iterator().next();
    assertEquals(1, system.getProtocols().size(), "the Protocol is deleted");
    assertEquals(1, system.getLinks().size(), "the aborted Link insertion is rolled back");
    root = getDefaultView(environment).getRootObjects(Root.class).iterator().next();
    assertEquals(1, root.getLinks().size(), "the aborted Link insertion is rolled back");
  }

  private static void awaitCommitted(
      TransactionStatusTracker<EObject> tracker, TransactionState<EObject> transaction) {
    Awaitility.await("transaction commits")
        .atMost(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .pollInterval(5, TimeUnit.MILLISECONDS)
        .until(() -> tracker.getCommitedTransactions().containsKey(transaction));
  }
}
