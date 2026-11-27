package tools.vitruv.transactions.management;

import static java.lang.Thread.sleep;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static tools.vitruv.transactions.management.TransactionStatus.COMMITED;
import static tools.vitruv.transactions.management.TransactionStatus.STARTED;


import allElementTypes.AllElementTypesFactory;
import allElementTypes.AllElementTypesPackage;
import allElementTypes.Root;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import lombok.Getter;
import org.eclipse.emf.common.command.Command;
import org.eclipse.emf.ecore.EAttribute;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EStructuralFeature;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.vitruv.change.atomic.EChange;
import tools.vitruv.change.atomic.TypeInferringAtomicEChangeFactory;
import tools.vitruv.change.atomic.command.internal.ApplyEChangeSwitch;
import tools.vitruv.change.composite.description.VitruviusChange;
import tools.vitruv.change.composite.description.impl.TransactionalChangeImpl;
import tools.vitruv.change.testutils.metamodels.AllElementTypesCreators;
import tools.vitruv.transactions.management.locking.ElementLock;
import tools.vitruv.transactions.management.locking.FeatureLock;
import tools.vitruv.transactions.management.locking.Lock;
import tools.vitruv.transactions.management.locking.MetamodelLevelLockComputer;
import tools.vitruv.transactions.management.locking.ModelLevelLockProvider;
import tools.vitruv.transactions.management.locking.C2PLLockManager;
import tools.vitruv.transactions.management.locking.ModelLevelLockComputer;
import tools.vitruv.transactions.management.locking.LockManager;
import tools.vitruv.transactions.management.locking.LockMode;
import tools.vitruv.transactions.management.locking.MetamodelLevelLock;
import tools.vitruv.transactions.management.locking.S2PLLockManager;
import tools.vitruv.transactions.management.locking.deadlocks.YoungestDiesResolutionStrategy;
import tools.vitruv.transactions.management.locking.TransactionLockingData;

/**
 * Tests for locking capabilities of the transaction manager.
 */
public class LockingTest {

  private static final Random random = new Random();
  private C2PLLockManager<EObject> lockManager;

  @BeforeEach
  void setup() {
    lockManager = new C2PLLockManager<>();
  }

  /**
   * Tests that a {@link LockManager} determines the required {@link Lock}s for given
   * types of {@link EChange}.
   */
  @Test
  void testCorrectComputationOfLocks() {
    // CreateEChange
    var createRootChange = CommonCreatorClasses.getCreateRootEObjectChange();
    var locksForCreateRootChange = ModelLevelLockProvider.computeLocksFor(createRootChange);
    var locksForCreateRootChange = ModelLevelLockComputer.instance.computeLocksFor(createRootChange);
    assertEquals(1, locksForCreateRootChange.size());
    var createLock = (ElementLock<EObject>) locksForCreateRootChange.get(0);
    assertEquals(CommonCreatorClasses.ROOT, createLock.getRoot());
    assertEquals(LockMode.EXCLUSIVE, createLock.getMode());

    // DeleteEChange
    var deleteRootChange = CommonCreatorClasses
            .getDeleteRootEObjectChange(CommonCreatorClasses.ROOT);
    var locksForDeleteRootChange = ModelLevelLockProvider.computeLocksFor(deleteRootChange);
    var locksForDeleteRootChange = ModelLevelLockComputer.instance.computeLocksFor(deleteRootChange);

    assertEquals(1, locksForDeleteRootChange.size());
    var deleteLock = (ElementLock<EObject>) locksForDeleteRootChange.get(0);
    assertEquals(CommonCreatorClasses.ROOT, deleteLock.getRoot());
    assertEquals(LockMode.EXCLUSIVE, deleteLock.getMode());

    // ReplaceEAttributeEChange
    var setRootEAttributeChange = CommonCreatorClasses
            .getRootIntegerReplaceSingleValuedEAttributeChange(CommonCreatorClasses.ROOT);
    var locksForReplaceAttributeChange = ModelLevelLockProvider.computeLocksFor(setRootEAttributeChange);
    var locksForReplaceAttributeChange = ModelLevelLockComputer.instance.computeLocksFor(setRootEAttributeChange);
    assertEquals(2, locksForReplaceAttributeChange.size());
    var lockOnRoot = (ElementLock<EObject>) locksForReplaceAttributeChange.get(0);
    assertEquals(CommonCreatorClasses.ROOT, lockOnRoot.getRoot());
    assertEquals(LockMode.INTENTION_EXCLUSIVE, lockOnRoot.getMode());
    var lockOnAttribute = (FeatureLock<EObject>) locksForReplaceAttributeChange.get(1);
    assertEquals(CommonCreatorClasses.ROOT, lockOnAttribute.getRoot());
    assertEquals(LockMode.EXCLUSIVE, lockOnAttribute.getMode());
    assertEquals(CommonCreatorClasses.ROOT_INTEGER_E_ATTRIBUTE, lockOnAttribute.getFeature());

    // InsertReferenceEChange
    var insertRootEReferenceChange = CommonCreatorClasses.getIdentifiedInsertReferenceChange();

    var locksForInsertReferenceChange = ModelLevelLockProvider.computeLocksFor(insertRootEReferenceChange);
    var locksForInsertReferenceChange = ModelLevelLockComputer.instance.computeLocksFor(insertRootEReferenceChange);
    assertEquals(3, locksForInsertReferenceChange.size());
    var lockOnRootInsert = (ElementLock<EObject>) locksForInsertReferenceChange.get(0);
    assertEquals(CommonCreatorClasses.ROOT, lockOnRootInsert.getRoot());
    assertEquals(LockMode.INTENTION_EXCLUSIVE, lockOnRootInsert.getMode());
    var lockOnNonRootInsert = (ElementLock<EObject>) locksForInsertReferenceChange.get(1);
    assertEquals(CommonCreatorClasses.NON_ROOT, lockOnNonRootInsert.getRoot());
    assertEquals(LockMode.INTENTION_EXCLUSIVE, lockOnNonRootInsert.getMode());
    var lockOnReferenceInsert = (FeatureLock<EObject>) locksForInsertReferenceChange.get(2);
    assertEquals(CommonCreatorClasses.ROOT, lockOnReferenceInsert.getRoot());
    assertEquals(LockMode.EXCLUSIVE, lockOnReferenceInsert.getMode());
    assertEquals(CommonCreatorClasses.ROOT_NON_ROOT_E_REFERENCE,
            lockOnReferenceInsert.getFeature());

    // RemoveReferenceEChange
    var removeRootEReferenceChange = CommonCreatorClasses.getIdentifiedRemoveEReferenceChange();

    var locksForRemoveReferenceChange = ModelLevelLockProvider.computeLocksFor(removeRootEReferenceChange);
    var locksForRemoveReferenceChange = ModelLevelLockComputer.instance.computeLocksFor(removeRootEReferenceChange);
    assertEquals(3, locksForRemoveReferenceChange.size());
    var lockOnRootRemove = (ElementLock<EObject>) locksForRemoveReferenceChange.get(0);
    assertEquals(CommonCreatorClasses.ROOT, lockOnRootRemove.getRoot());
    assertEquals(LockMode.INTENTION_EXCLUSIVE, lockOnRootRemove.getMode());
    var lockOnNonRootRemove = (ElementLock<EObject>) locksForRemoveReferenceChange.get(1);
    assertEquals(CommonCreatorClasses.NON_ROOT, lockOnNonRootRemove.getRoot());
    assertEquals(LockMode.INTENTION_EXCLUSIVE, lockOnNonRootRemove.getMode());
    var lockOnReferenceRemove = (FeatureLock<EObject>) locksForRemoveReferenceChange.get(2);
    assertEquals(CommonCreatorClasses.ROOT, lockOnReferenceRemove.getRoot());
    assertEquals(LockMode.EXCLUSIVE, lockOnReferenceRemove.getMode());
    assertEquals(CommonCreatorClasses.ROOT_NON_ROOT_E_REFERENCE,
            lockOnReferenceRemove.getFeature());
  }

  /**
   * Empty transactions are not accepted by a {@link LockManager}.
   */
  @Test
  void testEmptyTransactionsDoNotWork() {
    var emptyVitruviusChange = new TransactionalChangeImpl<EObject>(
        List.of()
    );
    assertThrows(IllegalStateException.class,
            () -> lockManager.submitTransaction(emptyVitruviusChange));
  }

  /**
   * Two threads do the following:
   *
   * <ol>
   *   <li>Add new, blocking transactions to a {@link TransactionLockingData} object.
   *   If these are the same, then only addition is registered</li>
   *   <li>Remove these transactions afterward. Only once it is reported that this succeeded.</li>
   * </ol>
   */
  @Test
  void testBehaviorOfTransactionLockingData() throws InterruptedException {
    TransactionLockingData<EObject> lockingData = new TransactionLockingData();
    var noOfTransactions = 2 << 16;
    Set<TransactionState<EObject>> transactionStates = new HashSet<>();
    for (int i = 0; i < noOfTransactions; i++) {
      Root newEObject = AllElementTypesFactory.eINSTANCE.createRoot();
      EChange<EObject> newEChange = CommonCreatorClasses.getDeleteRootEObjectChange(newEObject);
      VitruviusChange<EObject> newVChange = CommonCreatorClasses.createTransactionFrom(List.of(newEChange));
      transactionStates.add(new TransactionState<>(newVChange));
    }

    // Shuffle transactionStates twice
    // Two threads try to add states; only one succeeds.
    var blockingStatesOne = new ArrayList<>(transactionStates);
    Collections.shuffle(blockingStatesOne);
    var blockingStatesTwo = new ArrayList<>(transactionStates);
    Collections.shuffle(blockingStatesTwo);

    var thread1 = new Thread(() -> {
      for (var blockingState: blockingStatesOne) {
        lockingData.blockOn(blockingState);
      }
    });
    var thread2 = new Thread(() -> {
      for (var blockingState: blockingStatesTwo) {
        lockingData.blockOn(blockingState);
      }
    });

    thread1.start();
    thread2.start();
    thread1.join();
    thread2.join();

    // Check correct insertion
    assertEquals(lockingData.getWaitsFor(), transactionStates);

    // Shuffle again
    Collections.shuffle(blockingStatesOne);
    Collections.shuffle(blockingStatesTwo);
    // AtomicInteger counter
    AtomicInteger counter = new AtomicInteger();
    // Unblock in different orders
    thread1 = new Thread(() -> {
      for (var unblockingState: blockingStatesOne) {
        if (lockingData.unblock(unblockingState)) {
          counter.incrementAndGet();
        }
      }
    });
    thread2 = new Thread(() -> {
      for (var unblockingState: blockingStatesTwo) {
        if (lockingData.unblock(unblockingState)) {
          counter.incrementAndGet();
        }
      }
    });

    thread1.start();
    thread2.start();
    thread1.join();
    thread2.join();
    // Only one unblock registered
    assertEquals(1, counter.get());
  }

  @Test
  void testCorrectReleaseOfTransactions() throws InterruptedException {
    var noOfSubgraphs = 1024;
    var noOfWaitedTxs = 4;

    // Subgraphs to process
    List<List<TransactionState<EObject>>>
        transactionsToProcessForEachThread = new ArrayList<>();
    // Locks to release

    for (int i = 0; i < noOfWaitedTxs; i++) {
      transactionsToProcessForEachThread.add(new ArrayList<>());
    }

    // Attributes to modify
    AllElementTypesPackage ePackage = AllElementTypesPackage.eINSTANCE;
    EAttribute [] attributes = {
        ePackage.getRoot_SingleValuedEAttribute(),
        ePackage.getNonRoot_Value(),
        ePackage.getRoot_SingleValuedPrimitiveTypeEAttribute(),
        ePackage.getIdentified_Id()
    };
    TypeInferringAtomicEChangeFactory changeFactory = TypeInferringAtomicEChangeFactory.getInstance();

    // Mapping of waiting Txs to counters how often they were unlocked
    Map<TransactionState<EObject>, AtomicInteger> unlockCounter = new ConcurrentHashMap<>();

    // Create subgraphs:
    for (int i = 0; i < noOfSubgraphs; i++) {
      Root root = AllElementTypesFactory.eINSTANCE.createRoot();
      root.setId(String.valueOf(i));

      List<TransactionalChangeImpl<EObject>> waitedChanges =
          Arrays.stream(attributes).map(attribute -> CommonCreatorClasses.createTransactionFrom(
              List.of(
                  changeFactory.createReplaceSingleAttributeChange(
                      root, attribute, 0, 3
                  )
              )
          ))
          .toList();
      Set<TransactionState<EObject>> waitedTxs = new HashSet<>();

      // Submit waited Txs, acquire all locks
      for (int j = 0; j < noOfWaitedTxs; j++) {
        var waitedChange = waitedChanges.get(j);
        var tState = lockManager.submitTransaction(waitedChange);
        transactionsToProcessForEachThread.get(j).add(tState);
        waitedTxs.add(tState);
        tState.setToRunning();
        assertTrue(lockManager.acquireLocksForNextOperation(tState, true).isEmpty());
      }

      TransactionalChangeImpl<EObject> waitingChange =
          CommonCreatorClasses.createTransactionFrom(
              List.of(CommonCreatorClasses.getDeleteRootEObjectChange(root))
          );
      // Submit waiting Tx, assume it blocks on waited Txs
      var waitingTx = lockManager.submitTransaction(waitingChange);
      unlockCounter.put(waitingTx, new AtomicInteger());
      waitingTx.setToRunning();
      assertEquals(waitedTxs, lockManager.acquireLocksForNextOperation(waitingTx, true).get());
    }

    // Run 4 threads in parallel
    // Each thread commits a waited transaction
    // It retrieves any unblocked transactions
    // And from there, it increments the unblocked counter
//    Thread unlockingThread = new Thread(() -> {
//      for (var transactionsToUnlock: transactionsToProcessForEachThread.get(0)) {
//        lockManager.releaseLock();
//      }
//    });

  }

  /**
   * Tests that one transaction only "succeeds", i.e.
   * it can be submitted in a STARTING state, set to running,
   * and all four of its operations can be "applied".
   * After this, it can be commited.
   */
  @Test
  void testLifecycleOfOneTransaction() throws InterruptedException{
    List<? extends EChange<EObject>> changes = List.of(
            CommonCreatorClasses.getRootIntegerReplaceSingleValuedEAttributeChange(
                    CommonCreatorClasses.ROOT
            ),
            CommonCreatorClasses.getIdentifiedInsertReferenceChange(),
            CommonCreatorClasses.getIdentifiedRemoveEReferenceChange(),
            CommonCreatorClasses.getDeleteRootEObjectChange(CommonCreatorClasses.ROOT)
    );
    var vitruviusChange = new TransactionalChangeImpl<>(changes);
    var lockManager = new C2PLLockManager<EObject>();
    var lockManager = new LockManager<EObject>(new YoungestDiesResolutionStrategy<>());

    // Submit transaction
    var transaction = lockManager.submitTransaction(vitruviusChange);
    assertEquals(STARTED, transaction.getStatus());
    assertTrue(transaction.wantsToAcquireLocks());
    // Run transaction
    transaction.setToRunning();

    for (int i = 0; i < changes.size(); i++) {
      lockManager.acquireLocksForNextOperation(transaction, true);
    }
    // All operations have been processed
    assertFalse(transaction.wantsToAcquireLocks());

    // Check locks
    var locksHeldByTransaction = lockManager.getLocksHeldBy(transaction);
    assertLock(locksHeldByTransaction, CommonCreatorClasses.ROOT, LockMode.EXCLUSIVE, null);
    assertLock(locksHeldByTransaction, CommonCreatorClasses.NON_ROOT,
            LockMode.INTENTION_EXCLUSIVE, null);
    assertLock(locksHeldByTransaction, CommonCreatorClasses.ROOT,
            LockMode.EXCLUSIVE, CommonCreatorClasses.ROOT_INTEGER_E_ATTRIBUTE);
    assertLock(locksHeldByTransaction, CommonCreatorClasses.ROOT,
            LockMode.EXCLUSIVE, CommonCreatorClasses.ROOT_NON_ROOT_E_REFERENCE);

    // Unlock everything
    for (var lock : locksHeldByTransaction) {
      lockManager.releaseLock(lock, transaction, true);
    }
    // Commit
    lockManager.commit(transaction);
    transaction.setToCommited();
    assertEquals(COMMITED, transaction.getStatus());
  }

  @Test
  void testsForNoLockConflicts() throws InterruptedException {
    assertLockCompatibility(
            CommonCreatorClasses.getIdentifiedInsertReferenceChange(),
            CommonCreatorClasses.getRootIntegerReplaceSingleValuedEAttributeChange(
                    CommonCreatorClasses.ROOT
            )
    );
    assertLockCompatibility(
            CommonCreatorClasses.getRootIntegerReplaceSingleValuedEAttributeChange(
                    CommonCreatorClasses.ROOT
            ),
            CommonCreatorClasses.getIdentifiedRemoveEReferenceChange()
    );
    assertLockCompatibility(
            CommonCreatorClasses.getCreateRootEObjectChange(),
            CommonCreatorClasses.E_CHANGE_FACTORY.createDeleteEObjectChange(
                    CommonCreatorClasses.NON_ROOT
            )
    );
    assertLockCompatibility(
            CommonCreatorClasses.getDeleteRootEObjectChange(CommonCreatorClasses.ROOT),
            CommonCreatorClasses.E_CHANGE_FACTORY.createCreateEObjectChange(
                    CommonCreatorClasses.NON_ROOT
            )
    );
    assertLockCompatibility(
            CommonCreatorClasses.getRootIntegerReplaceSingleValuedEAttributeChange(
                    CommonCreatorClasses.ROOT
            ),
            CommonCreatorClasses.E_CHANGE_FACTORY.createReplaceSingleAttributeChange(
                    CommonCreatorClasses.ROOT,
                    CommonCreatorClasses.ROOT_INTEGER_E_ATTRIBUTE_2,
                    0,
                    6477
            )
    );
    assertLockCompatibility(
            CommonCreatorClasses.getIdentifiedInsertReferenceChange(),
            CommonCreatorClasses.E_CHANGE_FACTORY.createRemoveReferenceChange(
                    CommonCreatorClasses.ROOT,
                    CommonCreatorClasses.ROOT_NON_ROOT_E_REFERENCE_2,
                    CommonCreatorClasses.NON_ROOT,
                    0
            )
    );
    assertLockCompatibility(
            CommonCreatorClasses.getIdentifiedInsertReferenceChange(),
            CommonCreatorClasses.E_CHANGE_FACTORY.createDeleteEObjectChange(
                    AllElementTypesCreators.aet.ValueBased()
            )
    );
  }

  @Test
  void testsForLockConflicts() throws InterruptedException {
    assertLockConflict(
            CommonCreatorClasses.getIdentifiedRemoveEReferenceChange(),
            CommonCreatorClasses.getIdentifiedInsertReferenceChange()
    );
    assertLockConflict(
            CommonCreatorClasses.getRootIntegerReplaceSingleValuedEAttributeChange(
                    CommonCreatorClasses.ROOT
            ),
            CommonCreatorClasses.getDeleteRootEObjectChange(CommonCreatorClasses.ROOT)
    );
    assertLockConflict(
            CommonCreatorClasses.getIdentifiedInsertReferenceChange(),
            CommonCreatorClasses.getIdentifiedRemoveEReferenceChange()
    );
    assertLockConflict(
            CommonCreatorClasses.getDeleteRootEObjectChange(CommonCreatorClasses.ROOT),
            CommonCreatorClasses.getIdentifiedRemoveEReferenceChange()
    );
  }

  @Test
  void testSingleTransactionUnlocking() throws InterruptedException{
    // Create transaction, with two operations
    var transaction1 = lockManager.submitTransaction(
        new TransactionalChangeImpl<>(
            List.of(
                    CommonCreatorClasses.getIdentifiedInsertReferenceChange(),
                    CommonCreatorClasses.getDeleteRootEObjectChange(CommonCreatorClasses.ROOT)
            )
        )
    );
    // Create second transaction
    var transaction2 = lockManager.submitTransaction(
            new TransactionalChangeImpl<>(
                    List.of(CommonCreatorClasses.getRootIntegerReplaceSingleValuedEAttributeChange(
                            CommonCreatorClasses.ROOT
                    ), CommonCreatorClasses.getDeleteRootEObjectChange(CommonCreatorClasses.ROOT))
            )
    );
    // T1 acquires lock for op1
    transaction1.setToRunning();
    assertTrue(lockManager.acquireLocksForNextOperation(transaction1, true).isEmpty());
    // T2 acquires lock for op1, but not for op2
    transaction2.setToRunning();
    assertTrue(lockManager.acquireLocksForNextOperation(transaction2, true).isEmpty());
    assertFalse(lockManager.acquireLocksForNextOperation(transaction2, false).isEmpty());

    // Get current locks of t1, expect 3 of them
    var currentLocks = lockManager.getLocksHeldBy(transaction1);
    assertEquals(3, currentLocks.size());

    // Release each lock for the first operation
    for (var lockOfT1Op1 : currentLocks) {
      lockManager.releaseLock(lockOfT1Op1, transaction1, true);
    }
    // Transaction 1 must not hold locks now
    assertTrue(lockManager.getLocksHeldBy(transaction1).isEmpty());
    // Transaction 2 retains its locks
    var locksOfT2 = lockManager.getLocksHeldBy(transaction2);
    assertEquals(2, locksOfT2.size());
    assertLock(locksOfT2,
            CommonCreatorClasses.ROOT, LockMode.INTENTION_EXCLUSIVE, null);
    assertLock(locksOfT2,
            CommonCreatorClasses.ROOT,
            LockMode.EXCLUSIVE,
            CommonCreatorClasses.ROOT_INTEGER_E_ATTRIBUTE);
    // Transaction 2 can proceed with op2
    assertTrue(lockManager.acquireLocksForNextOperation(transaction2, true).isEmpty());

    // Transaction 1 should fail to acquire further locks
    assertThrows(IllegalArgumentException.class,
            () -> lockManager.acquireLocksForNextOperation(transaction1, true));
  }

  void assertLockConflict(EChange<EObject> change1, EChange<EObject> change2) throws InterruptedException{
    setup();
    // Create two transactions
    var transaction1 = lockManager.submitTransaction(
            new TransactionalChangeImpl<>(List.of(change1))
    );
    var transaction2 = lockManager.submitTransaction(
            new TransactionalChangeImpl<>(List.of(change2))
    );
    // Run
    transaction1.setToRunning();
    transaction2.setToRunning();
    // Run op1 of Transaction 1
    assertTrue(lockManager.acquireLocksForNextOperation(transaction1, true).isEmpty());
    // Run op2 of Transaction 2, Transaction 1 causes conflict
    var blockingTransactions = lockManager.acquireLocksForNextOperation(transaction2, true);
    assertTrue(blockingTransactions.isPresent());
    assertEquals(1, blockingTransactions.get().size());
    assertEquals(transaction1, blockingTransactions.get().toArray()[0]);

    // Assert op2 does not hold locks afterward
    assertTrue(lockManager.getLocksHeldBy(transaction2).isEmpty());
  }

  void assertLockCompatibility(EChange<EObject> change1, EChange<EObject> change2) throws InterruptedException {
    setup();
    // Create two transactions
    var transaction1 = lockManager.submitTransaction(
            new TransactionalChangeImpl<>(List.of(change1))
    );
    var transaction2 = lockManager.submitTransaction(
            new TransactionalChangeImpl<>(List.of(change2))
    );
    transaction1.setToRunning();
    transaction2.setToRunning();
    // Run op1 of Transaction 1
    assertTrue(lockManager.acquireLocksForNextOperation(transaction1, true).isEmpty());
    // Run op2 of Transaction 2, expect no conflict
    var blockingTransactions = lockManager.acquireLocksForNextOperation(transaction2, true);
    assertTrue(blockingTransactions.isEmpty());
    // Assert Transaction 2 holds its requested locks
    assertEquals(
            lockManager.getLocksHeldBy(transaction2),
            new HashSet<>(ModelLevelLockComputer.instance.computeLocksFor(change2))
    );
  }

  @Test
  void testLockUpgrade() throws InterruptedException {
    var transaction1 = lockManager.submitTransaction(
        new TransactionalChangeImpl<>(
            List.of(
                CommonCreatorClasses.getRootIntegerReplaceSingleValuedEAttributeChange(
                    CommonCreatorClasses.ROOT
                ),
                CommonCreatorClasses.getDeleteRootEObjectChange(CommonCreatorClasses.ROOT)
            )
        )
    );


    // T1 -> first operation, SIX lock on ROOT and X lock on integer EAttribute
    transaction1.setToRunning();
    var locks = lockManager.computeNextLocksFor(transaction1);
    transaction1.markNextOperationAsExecutable();
    for (var lock: locks) {
      lockManager.testLock(lock, transaction1);
    }

    assertEquals(2, locks.size());
    assertLock(locks,
            CommonCreatorClasses.ROOT, LockMode.INTENTION_EXCLUSIVE, null);
    assertLock(locks,
            CommonCreatorClasses.ROOT,
            LockMode.EXCLUSIVE,
            CommonCreatorClasses.ROOT_INTEGER_E_ATTRIBUTE);
    assertEquals(new HashSet<>(locks), lockManager.getLocksHeldBy(transaction1));

    // T1 -> second operation, X locks on ROOT and on EAttribute
    var locksOp2 = lockManager.computeNextLocksFor(transaction1);
    transaction1.markNextOperationAsExecutable();
    for (var lock : locksOp2) {
      lockManager.testLock(lock, transaction1);
    }
    var locksOfT1 = lockManager.getLocksHeldBy(transaction1);
    assertEquals(2, locksOfT1.size());
    assertLock(locksOfT1, CommonCreatorClasses.ROOT, LockMode.EXCLUSIVE, null);
    assertLock(locksOfT1,
            CommonCreatorClasses.ROOT,
            LockMode.EXCLUSIVE,
            CommonCreatorClasses.ROOT_INTEGER_E_ATTRIBUTE);

    var transaction2 = lockManager.submitTransaction(
            new TransactionalChangeImpl<>(
                    List.of(
                            CommonCreatorClasses.getIdentifiedInsertReferenceChange()
                    )
            )
    );
    // T2 -> first operation, only second lock request should succeed
    transaction2.setToRunning();
    var locksT2Op1 = lockManager.computeNextLocksFor(transaction2);
    var conflicts = lockManager.testLock(locksT2Op1.get(0), transaction2);
    assertTrue(conflicts.isPresent());
    assertEquals(transaction1, conflicts.get().toArray()[0]);
    // Lock 2
    assertFalse(lockManager.testLock(locksT2Op1.get(1), transaction2).isPresent());
    // Lock 3
    conflicts = lockManager.testLock(locksT2Op1.get(2), transaction2);
    assertFalse(conflicts.isPresent());
  }

  @Test
  void testTransactionCorrectBehavior() {
    List<? extends EChange<EObject>> changes = List.of(
            CommonCreatorClasses.getRootIntegerReplaceSingleValuedEAttributeChange(
                    CommonCreatorClasses.ROOT
            ),
            CommonCreatorClasses.getIdentifiedInsertReferenceChange(),
            CommonCreatorClasses.getIdentifiedRemoveEReferenceChange(),
            CommonCreatorClasses.getDeleteRootEObjectChange(CommonCreatorClasses.ROOT)
    );
    var vitruviusChange = new TransactionalChangeImpl<>(changes);

    var transaction = lockManager.submitTransaction(vitruviusChange);
    // Started transactions cannot return operations, only running ones
    assertThrows(IllegalStateException.class, transaction::peekNextOperationForExecutionChecking);

    // Set transaction to running
    transaction.setToRunning();
    // Transaction cannot be commited or set to running
    assertThrows(IllegalStateException.class, transaction::setToRunning);
    assertThrows(IllegalStateException.class, transaction::setToCommited);
    // Peek operation, allow double peek
    assertEquals(
            transaction.peekNextOperationForExecutionChecking(),
            transaction.peekNextOperationForExecutionChecking()
    );
  }

  @Test
  void testC2PLBlockingResolutionStrategy() throws InterruptedException {
    // Force block
    lockManager.submitTransaction(
            new TransactionalChangeImpl<>(
                    List.of(
                            CommonCreatorClasses.getDeleteRootEObjectChange(
                                    CommonCreatorClasses.ROOT
                            )
                    )
            )
    );

    var transactionThatIsBlocked = lockManager.submitTransaction(
            new TransactionalChangeImpl<>(
                    List.of(
                            CommonCreatorClasses.getIdentifiedRemoveEReferenceChange(),
                            CommonCreatorClasses.getIdentifiedInsertReferenceChange(),
                            CommonCreatorClasses.getRootIntegerReplaceSingleValuedEAttributeChange(
                                    CommonCreatorClasses.ROOT
                            )
                    )
            )
    );

    // Execute operations 1 and 2 of transactionThatIsBlocked
    transactionThatIsBlocked.setToRunning();
    assertFalse(lockManager.acquireLocksForNextOperation(transactionThatIsBlocked, true).isPresent());
    assertFalse(lockManager.acquireLocksForNextOperation(transactionThatIsBlocked, true).isPresent());

    // Now pretend that we need to release locks
    transactionThatIsBlocked.setToBlocked();
    assertTrue(transactionThatIsBlocked.goToPreviousOperationForExecutionCheck());
    assertTrue(transactionThatIsBlocked.goToPreviousOperationForExecutionCheck());
    assertFalse(transactionThatIsBlocked.goToPreviousOperationForExecutionCheck());
    assertTrue(
            EcoreUtil.equals(
                    CommonCreatorClasses.getIdentifiedRemoveEReferenceChange(),
                    transactionThatIsBlocked.peekNextOperationForExecutionChecking())
    );
  }

  @Test
  void testMultipleLockCorrectness() throws InterruptedException {
    var numberOfThreads = 64;
    // Create Runnables
    var runnables = new ArrayList<LockRequestingRunnable>();
    for (int i = 0; i < numberOfThreads; i++) {
      runnables.add(new LockRequestingRunnable(lockManager));
    }
    // Start threads and wait for join
    var threads = new ArrayList<Thread>();
    for (int i = 0; i < numberOfThreads; i++) {
      threads.add(new Thread(runnables.get(i), "LockRequestingRunnable " + i));
    }
    threads.forEach(Thread::start);
    for (var thread : threads) {
      thread.join();
    }
    // Exactly one runnable has locks at all.
    var lockingRunnables = runnables.stream()
            .filter(runnable -> !runnable.locks.isEmpty())
            .toList();
    assertEquals(1, lockingRunnables.size());

  }

  private static class LockRequestingRunnable implements Runnable {
    @Getter
    private final Set<Lock<EObject>> locks = new HashSet<>();
    private final C2PLLockManager<EObject> manager;
    @Getter
    private TransactionState<EObject> transactionState;

    LockRequestingRunnable(C2PLLockManager<EObject> manager) {
      this.manager = manager;
    }

    @Override
    public void run()  {
      try {
        var waitInMs = random.nextInt(50);
        sleep(waitInMs);
      } catch (InterruptedException ignored) {
        return;
      }

      var attributeChange = CommonCreatorClasses.getRootIntegerReplaceSingleValuedEAttributeChange(
              CommonCreatorClasses.ROOT
      );
      transactionState = manager.submitTransaction(new TransactionalChangeImpl<>(
              List.of(attributeChange)
      ));
      transactionState.setToRunning();
      // Request locks
      Optional<Set<TransactionState<EObject>>> blockingTransactions = Optional.empty();
      try {
        blockingTransactions = manager.acquireLocksForNextOperation(transactionState, true);
      } catch (InterruptedException e) {
        System.out.println("oops");
      }
      // Add locks
      locks.addAll(manager.getLocksHeldBy(transactionState));
    }
  }

  /**
   * Checks the behavior of {@link LockMode}s and their strength.
   */
  @Test
  void testLockModeBehavior() {
    var lockModeX = LockMode.EXCLUSIVE;
    var lockModeIX = LockMode.INTENTION_EXCLUSIVE;
    assertTrue(lockModeX.compareTo(lockModeIX) > 0);
    assertTrue(lockModeIX.compareTo(lockModeX) < 0);

    assertEquals(lockModeX, LockMode.highestLockMode(lockModeX, lockModeX));
    assertEquals(lockModeX, LockMode.highestLockMode(lockModeX, lockModeIX));
    assertEquals(lockModeX, LockMode.highestLockMode(lockModeIX, lockModeX));
    assertEquals(lockModeIX, LockMode.highestLockMode(lockModeIX, lockModeIX));
  }

  /**
   * Checks the behavior of computing inverse operations.
   * Inverse commands should compute the expected inverse commands,
   * ignoring the editing domain.
   */
  @Test
  void testInverseChangeResults() {
    var createEChange = CommonCreatorClasses.getCreateRootEObjectChange();
    checkCorrectBehaviorOfInversion(createEChange);
    Root root = CommonCreatorClasses.ROOT;
    var deleteEChange = CommonCreatorClasses.getDeleteRootEObjectChange(root);
    checkCorrectBehaviorOfInversion(deleteEChange);

    var addReferenceEChange = CommonCreatorClasses.getIdentifiedInsertReferenceChange();
    checkCorrectBehaviorOfInversion(addReferenceEChange);
    var removeReferenceEChange = CommonCreatorClasses.getIdentifiedRemoveEReferenceChange();
    checkCorrectBehaviorOfInversion(removeReferenceEChange);

    var setAttributeEChange = CommonCreatorClasses
            .getRootIntegerReplaceSingleValuedEAttributeChange(root);
    checkCorrectBehaviorOfInversion(setAttributeEChange);
  }

  /**
   * Transaction T1 and T2 are running, T1 blocks T2.
   * Another transaction, T3, should not be unblocked by T1, only T2.
   */
  @Test
  void testUnblockingBehavior() throws InterruptedException {
    // T1 to T3 have the same content
    var change1 = CommonCreatorClasses.createTransactionFrom(List.of(
        CommonCreatorClasses.getRootIntegerReplaceSingleValuedEAttributeChange(
            CommonCreatorClasses.ROOT
        )
    ));
    var change2 = CommonCreatorClasses.createTransactionFrom(List.of(
        CommonCreatorClasses.getRootIntegerReplaceSingleValuedEAttributeChange(
            CommonCreatorClasses.ROOT
        )
    ));
    var change3 = CommonCreatorClasses.createTransactionFrom(List.of(
        CommonCreatorClasses.getRootIntegerReplaceSingleValuedEAttributeChange(
            CommonCreatorClasses.ROOT
        )
    ));
    // Submit T1 to T3
    var t1 = lockManager.submitTransaction(change1);
    var t2 = lockManager.submitTransaction(change2);
    var t3 = lockManager.submitTransaction(change3);

    // Run T2
    t2.setToRunning();
    assertTrue(lockManager.acquireLocksForNextOperation(t2, true).isEmpty());
    // Run T1, expect conflict
    t1.setToRunning();
    t3.setToRunning();
    var lockRequestForT1 = lockManager.acquireLocksForNextOperation(t1, true);
    assertTrue(lockRequestForT1.isPresent());
    var blockingForT1 =  lockRequestForT1.get();
    assertEquals(1, blockingForT1.size());
    assertTrue(blockingForT1.contains(t2));
    t1.setToBlocked();

    // Commit T2
    for (var lock : lockManager.getLocksHeldBy(t2)) {
      lockManager.releaseLock(lock, t2, true);
    }
    var unblockedTransactions = lockManager.commit(t2);
    assertEquals(1, unblockedTransactions.size());
    assertTrue(unblockedTransactions.contains(t1));
  }

  private static void checkCorrectBehaviorOfInversion(EChange<EObject> eChange) {
    var expectedInverseCommands = ApplyEChangeSwitch.getCommands(eChange, false);
    var inverseCreateEChange = InverseEChangeComputer.computeInverseOf(eChange);
    var actualInverseCommands = ApplyEChangeSwitch.getCommands(inverseCreateEChange, true);

    var labelsExpected = expectedInverseCommands.stream().map(Command::getLabel).toList();
    var labelsActual = actualInverseCommands.stream().map(Command::getLabel).toList();
    assertEquals(labelsExpected, labelsActual);

    var objectsExpected = expectedInverseCommands
            .stream()
            .map(Command::getAffectedObjects)
            .toList();
    var objectsActual = actualInverseCommands
            .stream()
            .map(Command::getAffectedObjects)
            .toList();
    assertEquals(objectsExpected, objectsActual);

    var descriptionsExpected = expectedInverseCommands
            .stream()
            .map(Command::getDescription)
            .toList();
    var descriptionsActual = actualInverseCommands
            .stream()
            .map(Command::getDescription)
            .toList();
    assertEquals(descriptionsExpected, descriptionsActual);

    var resultExpected = expectedInverseCommands.stream().map(Command::getResult).toList();
    var resultActual = actualInverseCommands.stream().map(Command::getResult).toList();
    assertEquals(resultExpected, resultActual);
  }

  /**
   * Checks the behavior of aborting transactions:
   * <ol>
   *     <li>They may not acquire locks, only release them</li>
   *     <li>Aborting transactions may only be aborted when all operations have been undone</li>
   *     <li>Aborting transactions can only be aborted</li>
   *     <li>Previously held locks are released after abort</li>
   * </ol>
   */
  @Test
  void testLockingBehaviorOfAbortingTransactions() throws InterruptedException{
    var root = CommonCreatorClasses.ROOT;

    var transactionToAbort = lockManager.submitTransaction(
        new TransactionalChangeImpl<>(
            List.of(
                CommonCreatorClasses.getRootIntegerReplaceSingleValuedEAttributeChange(root),
                CommonCreatorClasses.getIdentifiedInsertReferenceChange(),
                CommonCreatorClasses.getIdentifiedRemoveEReferenceChange()
            )
        )
    );
    transactionToAbort.setToRunning();
    // Acquire locks for the first two operations
    assertTrue(lockManager.acquireLocksForNextOperation(transactionToAbort, true).isEmpty());
    assertTrue(lockManager.acquireLocksForNextOperation(transactionToAbort, true).isEmpty());
    transactionToAbort.getNextOperationForExecution();
    transactionToAbort.getNextOperationForExecution();

    // Now abort transaction
    transactionToAbort.setToAborting();
    // Check state transitions
    assertThrows(IllegalStateException.class, transactionToAbort::setToBlocked);
    assertThrows(IllegalStateException.class, transactionToAbort::setToCommited);
    assertThrows(IllegalStateException.class, transactionToAbort::setToRunning);
    // Acquiring locks should fail
    assertThrows(IllegalArgumentException.class,
            () -> lockManager.acquireLocksForNextOperation(transactionToAbort, true));
    // Executing operations should fail
    assertThrows(IllegalStateException.class, transactionToAbort::getNextOperationForExecution);
    // Abort should fail at this point in time
    assertThrows(IllegalStateException.class, transactionToAbort::setToAborted);

    // We should be able to "undo" two operations, no more
    transactionToAbort.getNextInverseOperation();
    transactionToAbort.getNextInverseOperation();
    assertThrows(IllegalStateException.class, transactionToAbort::getNextInverseOperation);
    // Unlock and Abort
    for (var lock : lockManager.getLocksHeldBy(transactionToAbort)) {
      lockManager.releaseLock(lock, transactionToAbort, true);
    }
    lockManager.abort(transactionToAbort);
    // Check that transaction has been aborted.
  }

  /**
   * Test that some locks exist in {@code heldLocks}.
   */
  static <E> void assertLock(Collection<Lock<E>> heldLocks,
                             E element, LockMode mode, EStructuralFeature feature) {
    assertTrue(heldLocks.stream()
            .filter(lock -> lock.getMode().equals(mode) && lock.getRoot() == element)
            .anyMatch(lock -> {
              if (feature != null && lock instanceof FeatureLock<E> featureLock) {
                return featureLock.getFeature().equals(feature);
              } else {
                return true;
              }
            }));
  }

  // ------------------------------------------------------------------ lock modes

  /** Compatibility, join and intention of the multi-granularity lock modes. */
  @Test
  void testCompatibilityMatrix() {
    LockMode is = LockMode.INTENTION_SHARED;
    LockMode ix = LockMode.INTENTION_EXCLUSIVE;
    LockMode s = LockMode.SHARED;
    LockMode six = LockMode.SHARED_INTENTION_EXCLUSIVE;
    LockMode x = LockMode.EXCLUSIVE;
    Map<LockMode, Set<LockMode>> compatible = Map.of(
        is, Set.of(is, ix, s, six),
        ix, Set.of(is, ix),
        s, Set.of(is, s),
        six, Set.of(is),
        x, Set.of());
    for (LockMode first : LockMode.values()) {
      for (LockMode second : LockMode.values()) {
        assertEquals(compatible.get(first).contains(second), first.isCompatibleWith(second),
            first + " vs " + second);
      }
    }
    assertEquals(six, LockMode.highestLockMode(ix, s));
    assertEquals(six, LockMode.highestLockMode(s, six));
    assertEquals(x, LockMode.highestLockMode(six, x));
    assertEquals(s, LockMode.highestLockMode(is, s));
    assertEquals(ix, LockMode.highestLockMode(ix, is));
    assertEquals(ix, six.intention());
    assertEquals(is, s.intention());
    assertEquals(ix, x.intention());
  }

  /** Several readers may hold a lock; a writer is blocked by all of them. */
  @Test
  void testSharedReadersBlockWriter() throws InterruptedException {
    var manager = new S2PLLockManager<EObject>();
    var support = new S2PLTestSupport(manager, null);
    var t1 = support.newTransaction();
    var t2 = support.newTransaction();
    var t3 = support.newTransaction();
    var roots = MetamodelLevelLock.<EObject>onClass(AllElementTypesPackage.eINSTANCE.getRoot(),
        LockMode.SHARED);
    assertTrue(manager.testLock(roots, t1).isEmpty());
    assertTrue(manager.testLock(roots, t2).isEmpty());
    assertEquals(Set.of(t1, t2),
        manager.testLock(roots.convert(LockMode.EXCLUSIVE), t3).orElseThrow());
  }

  /** A transaction upgrading its own lock is blocked only by other holders. */
  @Test
  void testUpgradeIsBlockedOnlyByOthers() throws InterruptedException {
    var manager = new S2PLLockManager<EObject>();
    var support = new S2PLTestSupport(manager, null);
    var t1 = support.newTransaction();
    var t2 = support.newTransaction();
    var roots = MetamodelLevelLock.<EObject>onClass(AllElementTypesPackage.eINSTANCE.getRoot(),
        LockMode.INTENTION_SHARED);
    assertTrue(manager.testLock(roots, t1).isEmpty());
    assertTrue(manager.testLock(roots, t2).isEmpty());
    assertEquals(Set.of(t2), manager.testLock(roots.convert(LockMode.EXCLUSIVE), t1).orElseThrow());
    // sole holder upgrades
    manager.releaseAllLocks(t2, true);
    assertTrue(manager.testLock(roots.convert(LockMode.EXCLUSIVE), t1).isEmpty());
    assertEquals(Set.of(roots), manager.getLocksHeldBy(t1));
    assertEquals(LockMode.EXCLUSIVE, manager.getLocksHeldBy(t1).iterator().next().getMode());
  }

  // ------------------------------------------------------------------ strict 2PL

  /** A waiting request of the strict 2PL lock manager is granted when the holder ends. */
  @Test
  void testWaitingRequestIsGrantedAfterHolderEnds() throws Exception {
    var manager = new S2PLLockManager<EObject>();
    var executor = java.util.concurrent.Executors.newCachedThreadPool();
    try {
      var support = new S2PLTestSupport(manager, executor);
      var t1 = support.newTransaction();
      var t2 = support.newTransaction();
      var element = new ElementLock<EObject>(CommonCreatorClasses.ROOT, LockMode.EXCLUSIVE);
      manager.acquireLocks(t1, List.of(element));
      var request = support.acquireInBackground(t2, List.of(element.convert(LockMode.SHARED)));
      S2PLTestSupport.assertStillWaiting(request);
      manager.endTransaction(t1, true);
      S2PLTestSupport.assertCompletes(request);
      assertEquals(Set.of(element), manager.getLocksHeldBy(t2));
    } finally {
      executor.shutdownNow();
    }
  }

  // ------------------------------------------------------------------ metamodel-level locks

  private static final MetamodelLevelLockComputer MODEL_LEVEL_ONLY =
      new MetamodelLevelLockComputer(change -> List.of());

  private static Map<String, LockMode> metamodelLevelLocks(List<Lock<EObject>> locks) {
    Map<String, LockMode> result = new java.util.HashMap<>();
    for (Lock<EObject> lock : locks) {
      if (lock instanceof MetamodelLevelLock<EObject> node) {
        result.put(node.getKind() + " " + node.getNode().getName(), lock.getMode());
      }
    }
    return result;
  }

  /** Model-level locks imply intention locks on the metamodel-level nodes above them. */
  @Test
  void testModelLevelLocksImplyMetamodelLevelIntentions() {
    EChange<EObject> change =
        CommonCreatorClasses.getRootIntegerReplaceSingleValuedEAttributeChange(
            CommonCreatorClasses.ROOT);
    var nodes = metamodelLevelLocks(MODEL_LEVEL_ONLY.locksFor(change));
    var ix = LockMode.INTENTION_EXCLUSIVE;
    assertEquals(ix, nodes.get("FEATURE "
        + CommonCreatorClasses.ROOT_INTEGER_E_ATTRIBUTE.getName()));
    assertEquals(ix, nodes.get("CLASS Root"));
    assertEquals(ix, nodes.get("METAMODEL " + AllElementTypesPackage.eINSTANCE.getName()));
    // reading all roots while writing one: the requests merge into SIX
    var readAllRoots = new MetamodelLevelLockComputer(c -> List.of(
        MetamodelLevelLock.onClass(AllElementTypesPackage.eINSTANCE.getRoot(), LockMode.SHARED)));
    assertEquals(LockMode.SHARED_INTENTION_EXCLUSIVE,
        metamodelLevelLocks(readAllRoots.locksFor(change)).get("CLASS Root"));
  }

  /**
   * Writing a feature on all instances conflicts with writing it on one element, not with writing
   * another feature.
   */
  @Test
  void testMetamodelLevelWriteConflictsWithModelLevelWrite() throws Exception {
    var manager = new S2PLLockManager<EObject>();
    var executor = java.util.concurrent.Executors.newCachedThreadPool();
    try {
      var support = new S2PLTestSupport(manager, executor);
      // t1's propagation writes the integer attribute of any root
      var writer = new MetamodelLevelLockComputer(change -> List.of(MetamodelLevelLock.onFeature(
          CommonCreatorClasses.ROOT_INTEGER_E_ATTRIBUTE, LockMode.EXCLUSIVE)));
      var t1 = support.newTransaction();
      var t2 = support.newTransaction();
      var t3 = support.newTransaction();
      manager.acquireLocks(t1,
          writer.locksFor(CommonCreatorClasses.getIdentifiedInsertReferenceChange()));

      // t2 changes that attribute of ROOT: waits for t1
      var conflicting = support.acquireInBackground(t2, MODEL_LEVEL_ONLY.locksFor(
          CommonCreatorClasses.getRootIntegerReplaceSingleValuedEAttributeChange(
              CommonCreatorClasses.ROOT)));
      S2PLTestSupport.assertStillWaiting(conflicting);

      // t3 changes another attribute of ROOT: compatible
      EChange<EObject> otherAttribute = CommonCreatorClasses.E_CHANGE_FACTORY
          .createReplaceSingleAttributeChange((EObject) CommonCreatorClasses.ROOT,
              CommonCreatorClasses.ROOT_INTEGER_E_ATTRIBUTE_2, 0, 1);
      S2PLTestSupport.assertCompletes(
          support.acquireInBackground(t3, MODEL_LEVEL_ONLY.locksFor(otherAttribute)));
      support.awaitWaiting(t2);

      manager.endTransaction(t1, true);
      S2PLTestSupport.assertCompletes(conflicting);
    } finally {
      executor.shutdownNow();
    }
  }

  /** Reading all instances of a class conflicts with writing one of them. */
  @Test
  void testMetamodelLevelReadOfAllInstancesConflictsWithModelLevelWrite() throws Exception {
    var manager = new S2PLLockManager<EObject>();
    var support = new S2PLTestSupport(manager, null);
    var t1 = support.newTransaction();
    var t2 = support.newTransaction();
    var t3 = support.newTransaction();
    manager.acquireLocks(t1, MODEL_LEVEL_ONLY.locksFor(
        CommonCreatorClasses.getRootIntegerReplaceSingleValuedEAttributeChange(
            CommonCreatorClasses.ROOT)));
    // reading all roots (e.g. a reaction iterating over them) waits for the model-level write
    var readAllRoots = MetamodelLevelLock.<EObject>onClass(
        AllElementTypesPackage.eINSTANCE.getRoot(), LockMode.SHARED);
    assertEquals(Set.of(t1), manager.testLock(readAllRoots, t2).orElseThrow());
    manager.endTransaction(t1, true);
    // two readers of all roots do not conflict
    assertTrue(manager.testLock(readAllRoots, t2).isEmpty());
    assertTrue(manager.testLock(readAllRoots, t3).isEmpty());
  }
}
