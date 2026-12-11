package tools.vitruv.transactions.management;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import allElementTypes.AllElementTypesPackage;
import allElementTypes.NonRoot;
import allElementTypes.Root;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.awaitility.Awaitility;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.vitruv.change.atomic.EChange;
import tools.vitruv.change.atomic.TypeInferringAtomicEChangeFactory;
import tools.vitruv.change.testutils.TestUserInteraction;
import tools.vitruv.change.testutils.metamodels.AllElementTypesCreators;
import tools.vitruv.framework.views.CommittableView;
import tools.vitruv.framework.views.View;
import tools.vitruv.framework.views.ViewTypeFactory;
import tools.vitruv.framework.vsum.VirtualModel;
import tools.vitruv.framework.vsum.VirtualModelBuilder;
import tools.vitruv.framework.vsum.internal.InternalVirtualModel;
import tools.vitruv.transactions.management.locking.Lock;
import tools.vitruv.transactions.management.locking.MetamodelLevelLockComputer;
import tools.vitruv.transactions.management.locking.ReactionFootprintLockComputer;
import tools.vitruv.transactions.management.locking.S2PLLockManager;
import tools.vitruv.transactions.management.locking.S2PLScheduler;

/**
 * Scenario tests for the {@link S2PLScheduler}: transactions without conflicts, a transaction
 * that waits for another one, and transactions that wait for each other (deadlock).
 *
 * <p>The waiting scenarios are deterministic through <em>gate</em> transactions: a gate holds the
 * locks of a later operation of the transaction under test, so that this transaction waits at that
 * operation while it already holds the locks of its earlier operations. Committing the gate lets
 * the transaction continue.
 */
class S2PLSchedulerTest {
  private static final TypeInferringAtomicEChangeFactory FACTORY =
      TypeInferringAtomicEChangeFactory.getInstance();
  private static final String MARKER = "marker";
  private static final long TIMEOUT_SECONDS = 30;

  private InternalVirtualModel environment;

  /**
   * An {@link S2PLScheduler} that gives the tests access to its lock manager, to place gates and
   * to observe wait-for edges.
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

  private void setupEnvironment(Path testPath) throws IOException {
    environment = new VirtualModelBuilder()
        .withStorageFolder(testPath)
        .withUserInteractorForResultProvider(
            new TestUserInteraction.ResultProvider(new TestUserInteraction()))
        .buildAndInitialize();
    var root = CommonCreatorClasses.ROOT;
    var nonRoot = CommonCreatorClasses.NON_ROOT;
    var view = getDefaultView(environment).withChangeRecordingTrait();
    modifyView(view, v -> {
      root.setSingleValuedEAttribute(0);
      root.setSingleValuedPrimitiveTypeEAttribute(0);
      nonRoot.setValue(MARKER);
      v.registerRoot(root, URI.createFileURI(testPath + "/models/root.xml"));
    });
    modifyView(view, v ->
        v.registerRoot(nonRoot, URI.createFileURI(testPath + "/models/nonroot.xml")));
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

  private Optional<Root> getRoot() {
    return selectableElements().stream()
        .filter(Root.class::isInstance).map(e -> (Root) e).findFirst();
  }

  private Optional<NonRoot> getNonRoot() {
    return selectableElements().stream()
        .filter(NonRoot.class::isInstance).map(e -> (NonRoot) e).findFirst();
  }

  private Set<EObject> selectableElements() {
    return Set.copyOf(environment
        .createSelector(ViewTypeFactory.createIdentityMappingViewType("Root"))
        .getSelectableElements());
  }

  /** Creates a new NonRoot with value {@code value} and inserts it into the root. */
  private List<EChange<EObject>> insertNewNonRoot(int value, Root root) {
    return new ArrayList<>(C2PLSchedulerTest.createNonRootAndInsertionTransaction(value, root));
  }

  /** Sets the {@code NonRoot} value from {@link #MARKER} to {@code newValue}. */
  private EChange<EObject> setNonRootValue(NonRoot nonRoot, String newValue) {
    return FACTORY.createReplaceSingleAttributeChange(
        nonRoot, AllElementTypesPackage.eINSTANCE.getNonRoot_Value(), MARKER, newValue);
  }

  /**
   * A gated step that replaces the value of the existing NonRoot. The gate only locks it (the
   * gate never applies it), the transaction that contains it applies it once it got the locks.
   */
  private EChange<EObject> gateStepOnNonRootValue() {
    return setNonRootValue(getNonRoot().get(), "gated");
  }

  /** A second gated step, on another existing element and feature: the Root's attribute. */
  private EChange<EObject> gateStepOnRootAttribute() {
    return FACTORY.createReplaceSingleAttributeChange(
        getRoot().get(), AllElementTypesPackage.eINSTANCE.getRoot_SingleValuedEAttribute(), 0, 1);
  }

  /** A running transaction that holds the locks of the {@code gated} changes. */
  private static TransactionState<EObject> placeGate(
      TestScheduler scheduler, List<EChange<EObject>> gated) throws Exception {
    var locks = new ArrayList<Lock<EObject>>();
    for (var change : gated) {
      locks.addAll(new MetamodelLevelLockComputer().locksFor(change));
    }
    var gate = scheduler.lockManager().submitTransaction(S2PLTestSupport.newChange());
    gate.setToRunning();
    scheduler.lockManager().acquireLocks(gate, locks);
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

  // ------------------------------------------------------------------ tests

  /**
   * Two changes without a common lock run side by side, and both commit.
   */
  @Test
  void testNonConflictingChangesBothCommit(@TempDir Path testPath) throws IOException {
    setupEnvironment(testPath);
    var scheduler = new TestScheduler(environment, 2);
    var tracker = new TransactionStatusTracker<EObject>();
    scheduler.addListener(tracker);

    // Change 1 works on the Root, change 2 on the NonRoot
    var change1 = CommonCreatorClasses.createTransactionFrom(insertNewNonRoot(1, getRoot().get()));
    var change2 = CommonCreatorClasses.createTransactionFrom(
        List.of(setNonRootValue(getNonRoot().get(), "changed")));
    var transaction1 = scheduler.admitTransaction(change1);
    var transaction2 = scheduler.admitTransaction(change2);
    awaitAllTransactions(scheduler);

    assertEquals(Set.of(transaction1, transaction2), tracker.getCommitedTransactions().keySet());
    assertTrue(tracker.getAbortedTransactions().isEmpty());
    assertTrue(tracker.getDeadlockVictimTransactions().isEmpty());
    assertEquals("changed", getNonRoot().get().getValue());
    assertEquals("1", getRoot().get().getMultiValuedContainmentEReference().getFirst().getValue());
  }

  /**
   * Change 1 waits for change 2, which holds the lock of the Root. Both changes are applicable in
   * either order; both commit, change 2 first.
   */
  @Test
  void testChangeOneBlocksOnChangeTwoAndBothCommit(@TempDir Path testPath) throws Exception {
    runBlockingScenario(testPath, true);
  }

  /**
   * Change 2 waits for change 1, which holds the lock of the Root. Both changes are applicable in
   * either order; both commit, change 1 first.
   */
  @Test
  void testChangeTwoBlocksOnChangeOneAndBothCommit(@TempDir Path testPath) throws Exception {
    runBlockingScenario(testPath, false);
  }

  /**
   * Runs two changes that both insert a new NonRoot into the Root, so they conflict on the Root.
   * The holder additionally changes a gated feature after inserting, so it holds the Root lock
   * while the other change is admitted and waits for it.
   *
   * @param change1Blocks whether change 1 is the waiting one; otherwise, change 2 is
   */
  private void runBlockingScenario(Path testPath, boolean change1Blocks) throws Exception {
    setupEnvironment(testPath);
    var scheduler = new TestScheduler(environment, 2);
    var tracker = new TransactionStatusTracker<EObject>();
    scheduler.addListener(tracker);
    var root = getRoot().get();

    var gatedStep = gateStepOnNonRootValue();
    var gate = placeGate(scheduler, List.of(gatedStep));

    var holderValue = change1Blocks ? 2 : 1;
    var waiterValue = change1Blocks ? 1 : 2;
    var holderChanges = insertNewNonRoot(holderValue, root);
    holderChanges.add(gatedStep);
    var holder = scheduler.admitTransaction(
        CommonCreatorClasses.createTransactionFrom(holderChanges));
    awaitWaiting(scheduler, holder);

    var waiter = scheduler.admitTransaction(
        CommonCreatorClasses.createTransactionFrom(insertNewNonRoot(waiterValue, root)));
    awaitWaiting(scheduler, waiter);
    assertTrue(scheduler.lockManager().getWaitsFor(waiter).contains(holder),
        "the waiting change waits for the holder");

    scheduler.lockManager().commit(gate);
    awaitAllTransactions(scheduler);

    assertEquals(Set.of(holder, waiter), tracker.getCommitedTransactions().keySet());
    assertTrue(tracker.getAbortedTransactions().isEmpty());
    assertTrue(tracker.getDeadlockVictimTransactions().isEmpty());
    // Both NonRoots are inserted at index 0, so the one inserted last is first
    var nonRoots = getRoot().get().getMultiValuedContainmentEReference();
    assertEquals(String.valueOf(waiterValue), nonRoots.get(0).getValue());
    assertEquals(String.valueOf(holderValue), nonRoots.get(1).getValue());
  }

  /**
   * Inserts a new NonRoot into {@code feature} of the root. Element locks are intention locks and
   * do not conflict, so the lock that two changes compete for is the (root, feature) lock.
   */
  private List<EChange<EObject>> insertNewNonRootInto(Root root,
      EReference feature) {
    var newNonRoot = AllElementTypesCreators.aet.NonRoot();
    return new ArrayList<>(List.of(
        FACTORY.createCreateEObjectChange(newNonRoot),
        FACTORY.createInsertReferenceChange(root, feature, newNonRoot, 0)));
  }

  /**
   * Change 1 holds feature A of the Root and requests feature B, change 2 holds B and requests A.
   * The youngest (change 2) is the deadlock victim, undoes its operations and restarts; both
   * changes commit.
   *
   * <p>Each change inserts a new NonRoot into both features, so the changes are applicable in
   * either order.
   */
  @Test
  void testChangesBlockOnEachOtherDeadlockVictimRestarts(@TempDir Path testPath)
      throws Exception {
    setupEnvironment(testPath);
    var scheduler = new TestScheduler(environment, 2);
    var tracker = new TransactionStatusTracker<EObject>();
    scheduler.addListener(tracker);
    var root = getRoot().get();
    var featureA = AllElementTypesPackage.eINSTANCE.getRoot_MultiValuedContainmentEReference();
    var featureB =
        AllElementTypesPackage.eINSTANCE.getRoot_MultiValuedUnorderedContainmentEReference();
    int sizeA = root.getMultiValuedContainmentEReference().size();
    int sizeB = root.getMultiValuedUnorderedContainmentEReference().size();

    // Gated steps in the middle: both changes hold their first lock before they request the second
    var gatedStep1 = gateStepOnNonRootValue();
    var gatedStep2 = gateStepOnRootAttribute();
    var gate = placeGate(scheduler, List.of(gatedStep1, gatedStep2));

    // Change 1: A, then B. Change 2: B, then A.
    var changes1 = insertNewNonRootInto(root, featureA);
    changes1.add(gatedStep1);
    changes1.addAll(insertNewNonRootInto(root, featureB));
    var changes2 = insertNewNonRootInto(root, featureB);
    changes2.add(gatedStep2);
    changes2.addAll(insertNewNonRootInto(root, featureA));
    var transaction1 = scheduler.admitTransaction(
        CommonCreatorClasses.createTransactionFrom(changes1));
    var transaction2 = scheduler.admitTransaction(
        CommonCreatorClasses.createTransactionFrom(changes2));
    awaitWaiting(scheduler, transaction1);
    awaitWaiting(scheduler, transaction2);

    scheduler.lockManager().commit(gate);
    awaitAllTransactions(scheduler);

    assertEquals(Set.of(transaction1, transaction2), tracker.getCommitedTransactions().keySet());
    assertTrue(tracker.getAbortedTransactions().isEmpty());
    assertEquals(Set.of(transaction2), tracker.getDeadlockVictimTransactions().keySet());
    assertEquals(sizeA + 2, getRoot().get().getMultiValuedContainmentEReference().size());
    assertEquals(sizeB + 2, getRoot().get().getMultiValuedUnorderedContainmentEReference().size());
  }
}
