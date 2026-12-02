package tools.vitruv.transactions.management;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static tools.vitruv.transactions.management.locking.LockMode.EXCLUSIVE;
import static tools.vitruv.transactions.management.locking.LockMode.INTENTION_EXCLUSIVE;
import static tools.vitruv.transactions.management.locking.LockMode.INTENTION_SHARED;
import static tools.vitruv.transactions.management.locking.LockMode.SHARED;
import static tools.vitruv.transactions.management.locking.LockMode.SHARED_INTENTION_EXCLUSIVE;

import allElementTypes.AllElementTypesPackage;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.eclipse.emf.ecore.EAttribute;
import org.eclipse.emf.ecore.EObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.vitruv.change.atomic.EChange;
import tools.vitruv.change.composite.description.impl.TransactionalChangeImpl;
import tools.vitruv.transactions.management.locking.Lock;
import tools.vitruv.transactions.management.locking.LockManager;
import tools.vitruv.transactions.management.locking.LockMode;
import tools.vitruv.transactions.management.locking.MetamodelLevelLock;
import tools.vitruv.transactions.management.locking.MetamodelLevelLockComputer;
import tools.vitruv.transactions.management.locking.ModelLevelLockComputer;
import tools.vitruv.transactions.management.locking.S2PLLockManager;
import tools.vitruv.transactions.management.locking.deadlock.DeadlockVictimException;
import tools.vitruv.transactions.management.locking.deadlock.VictimSelectionStrategy;

/**
 * Tests for the lock modes, strict 2PL with deadlock detection, and hierarchical (type-level)
 * locks of the {@link LockManager}.
 */
class StrictTwoPhaseLockingTest {
  private static final long TIMEOUT_SECONDS = 10;
  /** Three distinct features of Root, used as independent lock targets. */
  private static final EAttribute SINGLE_VALUED_E_ATTRIBUTE =
      AllElementTypesPackage.eINSTANCE.getRoot_SingleValuedEAttribute();
  private static final EAttribute SINGLE_VALUED_PRIMITIVE_TYPE_E_ATTRIBUTE =
      AllElementTypesPackage.eINSTANCE.getRoot_SingleValuedPrimitiveTypeEAttribute();
  private static final EAttribute SINGLE_VALUED_UNSETTABLE_E_ATTRIBUTE =
      AllElementTypesPackage.eINSTANCE.getRoot_SingleValuedUnsettableEAttribute();
  private static final MetamodelLevelLockComputer METAMODEL_LEVEL =
      new MetamodelLevelLockComputer();

  private S2PLLockManager lockManager;
  private ExecutorService executor;

  @BeforeEach
  void setup() {
    lockManager = new S2PLLockManager(
        ModelLevelLockComputer.instance,
        VictimSelectionStrategy.youngestDies());
    executor = Executors.newCachedThreadPool();
  }

  @AfterEach
  void tearDown() {
    executor.shutdownNow();
  }

  private TransactionalChangeImpl<EObject> newChange() {
    return new TransactionalChangeImpl<>(List.of(
        CommonCreatorClasses.getRootIntegerReplaceSingleValuedEAttributeChange(
            CommonCreatorClasses.ROOT)));
  }

  private TransactionState<EObject> newTransaction() {
    var transaction = lockManager.submitTransaction(newChange());
    transaction.setToRunning();
    return transaction;
  }

  private static MetamodelLevelLock<EObject> singleValuedEAttribute(LockMode mode) {
    return MetamodelLevelLock.onFeature(SINGLE_VALUED_E_ATTRIBUTE, mode);
  }

  private static MetamodelLevelLock<EObject> singleValuedPrimitiveTypeEAttribute(LockMode mode) {
    return MetamodelLevelLock.onFeature(SINGLE_VALUED_PRIMITIVE_TYPE_E_ATTRIBUTE, mode);
  }

  private static MetamodelLevelLock<EObject> singleValuedUnsettableEAttribute(LockMode mode) {
    return MetamodelLevelLock.onFeature(SINGLE_VALUED_UNSETTABLE_E_ATTRIBUTE, mode);
  }

  private static MetamodelLevelLock<EObject> rootClass(LockMode mode) {
    return MetamodelLevelLock.onClass(AllElementTypesPackage.eINSTANCE.getRoot(), mode);
  }

  /** Waits until {@code transaction} waits for another transaction (has wait-for edges). */
  private void awaitWaiting(TransactionState<EObject> transaction) throws InterruptedException {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS);
    while (lockManager.getWaitsFor(transaction).isEmpty()) {
      if (System.nanoTime() > deadline) {
        throw new AssertionError("transaction does not wait");
      }
      Thread.sleep(5);
    }
  }

  private Future<?> acquireInBackground(TransactionState<EObject> transaction,
      List<? extends Lock<EObject>> locks) {
    return executor.submit(() -> {
      lockManager.acquireLocks(transaction, locks);
      return null;
    });
  }

  private static void assertCompletes(Future<?> future)
      throws InterruptedException, ExecutionException, TimeoutException {
    future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
  }

  private static void assertStillWaiting(Future<?> future) throws InterruptedException {
    Thread.sleep(50);
    assertFalse(future.isDone(), "request should still wait");
  }

  // ------------------------------------------------------------------ modes

  @Test
  void testCompatibilityMatrix() {
    LockMode ix = INTENTION_EXCLUSIVE;
    LockMode six = SHARED_INTENTION_EXCLUSIVE;
    Map<LockMode, Set<LockMode>> compatible = Map.of(
        INTENTION_SHARED, Set.of(INTENTION_SHARED, ix, SHARED, six),
        ix, Set.of(INTENTION_SHARED, ix),
        SHARED, Set.of(INTENTION_SHARED, SHARED),
        six, Set.of(INTENTION_SHARED),
        EXCLUSIVE, Set.of());
    for (LockMode a : LockMode.values()) {
      for (LockMode b : LockMode.values()) {
        assertEquals(compatible.get(a).contains(b), a.isCompatibleWith(b), a + " vs " + b);
      }
    }
    assertEquals(six, LockMode.highestLockMode(ix, SHARED));
    assertEquals(six, LockMode.highestLockMode(SHARED, six));
    assertEquals(EXCLUSIVE, LockMode.highestLockMode(six, EXCLUSIVE));
    assertEquals(ix, six.toIntentionalMode());
    assertEquals(SHARED, LockMode.highestLockMode(INTENTION_SHARED, SHARED));
    assertEquals(ix, LockMode.highestLockMode(ix, INTENTION_SHARED));
    assertEquals(INTENTION_SHARED, SHARED.toIntentionalMode());
    assertEquals(ix, EXCLUSIVE.toIntentionalMode());
  }

  @Test
  void testSharedReadersBlockWriter() throws InterruptedException {
    var t1 = newTransaction();
    var t2 = newTransaction();
    var t3 = newTransaction();
    assertTrue(lockManager.testLock(singleValuedEAttribute(SHARED), t1).isEmpty());
    assertTrue(lockManager.testLock(singleValuedEAttribute(SHARED), t2).isEmpty());
    assertEquals(Set.of(t1, t2),
        lockManager.testLock(singleValuedEAttribute(EXCLUSIVE), t3).orElseThrow());
  }

  @Test
  void testUpgradeIsBlockedOnlyByOthers() throws InterruptedException {
    var t1 = newTransaction();
    var t2 = newTransaction();
    assertTrue(lockManager.testLock(singleValuedEAttribute(INTENTION_SHARED), t1).isEmpty());
    assertTrue(lockManager.testLock(singleValuedEAttribute(INTENTION_SHARED), t2).isEmpty());
    assertEquals(Set.of(t2),
        lockManager.testLock(singleValuedEAttribute(EXCLUSIVE), t1).orElseThrow());
    // sole holder upgrades
    lockManager.releaseAllLocks(t2, true);
    assertTrue(lockManager.testLock(singleValuedEAttribute(EXCLUSIVE), t1).isEmpty());
    assertEquals(Set.of(singleValuedEAttribute(EXCLUSIVE)), lockManager.getLocksHeldBy(t1));
    assertEquals(EXCLUSIVE, lockManager.getLocksHeldBy(t1).iterator().next().getMode());
  }

  // ------------------------------------------------------------------ strict 2PL, deadlocks

  @Test
  void testWaitingRequestIsGrantedAfterHolderEnds() throws Exception {
    var t1 = newTransaction();
    var t2 = newTransaction();
    lockManager.acquireLocks(t1, List.of(singleValuedEAttribute(EXCLUSIVE)));
    var request = acquireInBackground(t2, List.of(singleValuedEAttribute(SHARED)));
    assertStillWaiting(request);
    lockManager.commit(t1);
    assertCompletes(request);
    assertEquals(Set.of(singleValuedEAttribute(SHARED)), lockManager.getLocksHeldBy(t2));
  }

  @Test
  void testDeadlockRequesterIsYoungest() throws Exception {
    var older = newTransaction();
    var younger = newTransaction();
    lockManager.acquireLocks(older, List.of(singleValuedEAttribute(EXCLUSIVE)));
    lockManager.acquireLocks(younger, List.of(singleValuedPrimitiveTypeEAttribute(EXCLUSIVE)));
    var olderRequest = acquireInBackground(older,
        List.of(singleValuedPrimitiveTypeEAttribute(EXCLUSIVE)));
    awaitWaiting(older);
    assertStillWaiting(olderRequest);

    var victim = assertThrows(DeadlockVictimException.class,
        () -> lockManager.acquireLocks(younger, List.of(singleValuedEAttribute(EXCLUSIVE))));
    assertEquals(Set.of(older, younger), Set.copyOf(victim.getCycle()));
    // the victim keeps its locks until it ends
    assertStillWaiting(olderRequest);
    lockManager.abort(younger);
    assertCompletes(olderRequest);
    assertEquals(Set.of(singleValuedEAttribute(EXCLUSIVE),
        singleValuedPrimitiveTypeEAttribute(EXCLUSIVE)),
        lockManager.getLocksHeldBy(older));
  }

  @Test
  void testDeadlockVictimIsWokenUp() throws Exception {
    var older = newTransaction();
    var younger = newTransaction();
    lockManager.acquireLocks(older, List.of(singleValuedEAttribute(EXCLUSIVE)));
    lockManager.acquireLocks(younger, List.of(singleValuedPrimitiveTypeEAttribute(EXCLUSIVE)));
    // the younger one waits first, the older one closes the cycle
    var youngerRequest = acquireInBackground(younger, List.of(singleValuedEAttribute(EXCLUSIVE)));
    awaitWaiting(younger);
    var olderRequest = acquireInBackground(older,
        List.of(singleValuedPrimitiveTypeEAttribute(EXCLUSIVE)));

    var failure = assertThrows(ExecutionException.class,
        () -> youngerRequest.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
    assertTrue(failure.getCause() instanceof DeadlockVictimException);
    assertStillWaiting(olderRequest);
    lockManager.abort(younger);
    assertCompletes(olderRequest);
  }

  @Test
  void testThreeTransactionCycle() throws Exception {
    var t1 = newTransaction();
    var t2 = newTransaction();
    var t3 = newTransaction();
    lockManager.acquireLocks(t1, List.of(singleValuedEAttribute(EXCLUSIVE)));
    lockManager.acquireLocks(t2, List.of(singleValuedPrimitiveTypeEAttribute(EXCLUSIVE)));
    lockManager.acquireLocks(t3, List.of(singleValuedUnsettableEAttribute(SHARED)));
    var r1 = acquireInBackground(t1, List.of(singleValuedPrimitiveTypeEAttribute(SHARED)));
    awaitWaiting(t1);
    var r2 = acquireInBackground(t2, List.of(singleValuedUnsettableEAttribute(EXCLUSIVE)));
    awaitWaiting(t2);
    var victim = assertThrows(DeadlockVictimException.class,
        () -> lockManager.acquireLocks(t3, List.of(singleValuedEAttribute(INTENTION_SHARED))));
    assertEquals(3, victim.getCycle().size());
    lockManager.abort(t3);
    assertCompletes(r2);
    lockManager.commit(t2);
    assertCompletes(r1);
  }

  @Test
  void testRestartedVictimKeepsItsAge() throws Exception {
    var older = newTransaction();
    var victimChange = newChange();
    var victim = lockManager.submitTransaction(victimChange);
    victim.setToRunning();
    lockManager.acquireLocks(older, List.of(singleValuedEAttribute(EXCLUSIVE)));
    lockManager.acquireLocks(victim, List.of(singleValuedPrimitiveTypeEAttribute(EXCLUSIVE)));
    var olderRequest = acquireInBackground(older,
        List.of(singleValuedPrimitiveTypeEAttribute(EXCLUSIVE)));
    awaitWaiting(older);
    assertThrows(DeadlockVictimException.class,
        () -> lockManager.acquireLocks(victim, List.of(singleValuedEAttribute(EXCLUSIVE))));
    lockManager.abort(victim);
    assertCompletes(olderRequest);
    lockManager.commit(older);

    // restart the victim; a transaction submitted after the first attempt is younger
    var newer = newTransaction();
    var restarted = lockManager.submitTransaction(victimChange);
    restarted.setToRunning();
    lockManager.acquireLocks(restarted, List.of(singleValuedEAttribute(EXCLUSIVE)));
    lockManager.acquireLocks(newer, List.of(singleValuedPrimitiveTypeEAttribute(EXCLUSIVE)));
    var restartedRequest = acquireInBackground(restarted,
        List.of(singleValuedPrimitiveTypeEAttribute(EXCLUSIVE)));
    awaitWaiting(restarted);
    assertThrows(DeadlockVictimException.class,
        () -> lockManager.acquireLocks(newer, List.of(singleValuedEAttribute(EXCLUSIVE))));
    lockManager.abort(newer);
    assertCompletes(restartedRequest);
  }

  // ------------------------------------------------------------------ metamodel-level locks

  private static Map<String, LockMode> metamodelLevelLocks(List<Lock<EObject>> locks) {
    Map<String, LockMode> result = new java.util.HashMap<>();
    for (Lock<EObject> lock : locks) {
      if (lock instanceof MetamodelLevelLock<EObject> node) {
        result.put(node.getKind() + " " + node.getNode().getName(), lock.getMode());
      }
    }
    return result;
  }

  @Test
  void testInstanceLocksImplyMetamodelLevelIntentions() {
    EChange<EObject> change =
        CommonCreatorClasses.getRootIntegerReplaceSingleValuedEAttributeChange(
            CommonCreatorClasses.ROOT);
    var nodes = metamodelLevelLocks(METAMODEL_LEVEL.locksFor(change));
    assertEquals(INTENTION_EXCLUSIVE, nodes.get("FEATURE " + SINGLE_VALUED_E_ATTRIBUTE.getName()));
    assertEquals(INTENTION_EXCLUSIVE, nodes.get("CLASS Root"));
    assertEquals(INTENTION_EXCLUSIVE,
        nodes.get("METAMODEL " + AllElementTypesPackage.eINSTANCE.getName()));
    // reading all roots and writing one instance merge into SIX
    var merged = metamodelLevelLocks(MetamodelLevelLockComputer.withIntentions(
        ModelLevelLockComputer.instance.locksFor(change), List.of(rootClass(SHARED))));
    assertEquals(SHARED_INTENTION_EXCLUSIVE, merged.get("CLASS Root"));
  }

  @Test
  void testMetamodelLevelWriteConflictsWithInstanceWrite() throws Exception {
    var t1 = newTransaction();
    var t2 = newTransaction();
    var t3 = newTransaction();
    // t1's reactions write the integer attribute of any root
    lockManager.acquireLocks(t1, MetamodelLevelLockComputer.withIntentions(
        ModelLevelLockComputer.instance.locksFor(
            CommonCreatorClasses.getIdentifiedInsertReferenceChange()),
        List.of(singleValuedEAttribute(EXCLUSIVE))));

    // t2 changes that attribute of ROOT: waits for t1
    var conflicting = acquireInBackground(t2, METAMODEL_LEVEL.locksFor(
        CommonCreatorClasses.getRootIntegerReplaceSingleValuedEAttributeChange(
            CommonCreatorClasses.ROOT)));
    assertStillWaiting(conflicting);

    // t3 changes another attribute of ROOT: compatible
    EChange<EObject> otherAttribute = CommonCreatorClasses.E_CHANGE_FACTORY
        .createReplaceSingleAttributeChange((EObject) CommonCreatorClasses.ROOT,
            SINGLE_VALUED_PRIMITIVE_TYPE_E_ATTRIBUTE, 0, 1);
    assertCompletes(acquireInBackground(t3, METAMODEL_LEVEL.locksFor(otherAttribute)));
    awaitWaiting(t2);

    lockManager.commit(t1);
    assertCompletes(conflicting);
  }

  @Test
  void testMetamodelLevelReadOfAllInstancesConflictsWithInstanceWrite() throws Exception {
    var t1 = newTransaction();
    var t2 = newTransaction();
    var t3 = newTransaction();
    lockManager.acquireLocks(t1, METAMODEL_LEVEL.locksFor(
        CommonCreatorClasses.getRootIntegerReplaceSingleValuedEAttributeChange(
            CommonCreatorClasses.ROOT)));
    // reading all roots (e.g. a reaction iterating over them) waits for the instance write
    var blocked = lockManager.testLock(rootClass(SHARED), t2);
    assertEquals(Set.of(t1), blocked.orElseThrow());
    lockManager.commit(t1);
    // two readers of all roots do not conflict
    assertTrue(lockManager.testLock(rootClass(SHARED), t2).isEmpty());
    assertTrue(lockManager.testLock(rootClass(SHARED), t3).isEmpty());
  }
}
