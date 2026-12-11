package tools.vitruv.transactions.management.locking;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.eclipse.emf.ecore.EObject;
import tools.vitruv.framework.vsum.internal.InternalVirtualModel;
import tools.vitruv.transactions.management.TransactionState;
import tools.vitruv.transactions.management.TransactionStatus;
import tools.vitruv.transactions.management.scheduling.ChangeApplicationFailedException;
import tools.vitruv.transactions.management.scheduling.SchedulingEventObserver;
import tools.vitruv.transactions.management.scheduling.TransactionExecutorThread;
import tools.vitruv.transactions.management.scheduling.VitruviusTransactionExecutorThread;

/**
 * A {@link C2PLThread} executes a {@link TransactionState} following the C2PL protocol.
 */
public class C2PLThread extends VitruviusTransactionExecutorThread {
  /** Global logger instance. */
  private static final Logger LOGGER = LogManager.getLogger(C2PLThread.class);

  /** The lock manager to consult for acquiring/releasing locks. */
  private final C2PLLockManager lockManager;

  /**
   * Creates a new {@link C2PLThread} for {@code transactionState} on {@code multiModelEnvironment}
   * with {@code lockManager}.
   *
   * @param transactionState {@link TransactionState}
   * @param observers {@link ConcurrentLinkedDeque}
   * @param virtualModel {@link InternalVirtualModel}
   * @param lockManager {@link LockManager}
   */
  public C2PLThread(
      TransactionState<EObject> transactionState,
      List<SchedulingEventObserver<EObject>> observers,
      InternalVirtualModel virtualModel,
      C2PLLockManager lockManager,
      ReentrantReadWriteLock consistencyCheckingLock) {
    this(transactionState,
        observers,
        virtualModel,
        lockManager,
        Optional.empty(),
        consistencyCheckingLock);
  }

  /**
   * Creates a new {@link C2PLThread} for {@code transactionState} on {@code multiModelEnvironment}
   * with {@code lockManager}, checking consistency against {@code constraintsFile} after applying
   * the transaction's operations.
   *
   * @param transactionState {@link TransactionState}
   * @param observers {@link ConcurrentLinkedDeque}
   * @param virtualModel {@link InternalVirtualModel}
   * @param lockManager {@link LockManager}
   * @param constraintsFile path to a VitruvOCL constraints file, or empty to skip the check
   */
  public C2PLThread(
      TransactionState<EObject> transactionState,
      List<SchedulingEventObserver<EObject>> observers,
      InternalVirtualModel virtualModel,
      C2PLLockManager lockManager,
      Optional<Path> constraintsFile,
      ReentrantReadWriteLock consistencyCheckingLock) {
    super(transactionState, observers, virtualModel, constraintsFile, consistencyCheckingLock);
    this.lockManager = lockManager;
  }

  /**
   * Runs the scheduling algorithm, with the following steps.
   *
   * <ol>
   *   <li>Attempt to acquire all locks.
   *   <li>If successful, execute the transaction on {@code multiModelEnvironment}.
   *   <li>Otherwise, block the transaction, returning {@link TransactionStatus#BLOCKED}
   *   <li>When an operation cannot be applied/an exception is thrown, undo the entire transaction
   *       and return {@link TransactionStatus#ABORTED}.
   *   <li>When the transaction succeeds entirely, return {@link TransactionStatus#COMMITED}.
   * </ol>
   *
   * @return result {@link TransactionExecutorThread.Result} result contains the {@link
   *     TransactionStatus} described above, and in the case of {@link TransactionStatus#COMMITED},
   *     also the unblocked transactions.
   * @throws ChangeApplicationFailedException if during an abort, an inverse EChange cannot be applied
   */
  @Override
  public TransactionExecutorThread.Result<EObject> call()
      throws InterruptedException, ChangeApplicationFailedException {
    observers.forEach(observer -> observer.observeRunning(transactionState));
    transactionState.setToRunning();

    // Attempt to preclaim all locks
    while (transactionState.wantsToAcquireLocks()) {
      var blockingTransactions = lockManager.acquireLocksForNextOperation(transactionState, true);
      if (blockingTransactions.isPresent()) {
        handleBlock();
        // Inform observers about block
        observers.forEach(
            observer -> observer.observeBlockOf(this.transactionState, blockingTransactions.get()));
        return new Result<>(transactionState.getStatus(), List.of());
      }
    }

    // Lock request succeeded, execute all operations and check consistency
    super.startExecutionOfEChanges();
    Throwable exception = null;
    try {
      while (transactionState.hasExecutableOperations()) {
        super.applyEChangeForward();
      }
      checkConsistency();
    } catch (ChangeApplicationFailedException e) {
      LOGGER.warn(
          "Failed to apply transaction {} due to {}, rolling back",
          transactionState,
          e);
      exception = e;
      // An operation failed to execute, undo the transaction
      transactionState.setToAborting();
      // Throw away failing operation
      if (transactionState.hasOperationsToInvert()) {
        transactionState.getNextInverseOperation();
      }

      // Undo all previous operations
      while (transactionState.hasOperationsToInvert()) {
        super.applyEChangeBackward();
      }
    }

    // Release all locks
    lockManager.releaseAllLocks(this.transactionState, true);
    finishExecutionOfEChanges();

    var unblockedTransactions = new ArrayList<TransactionState<EObject>>();
    // Commit or abort
    final Throwable cause = exception;
    if (transactionState.getStatus() == TransactionStatus.ABORTING) {
      observers.forEach(observers -> observers.observeAbort(transactionState, cause));
      unblockedTransactions.addAll(lockManager.abort(transactionState));
      transactionState.setToAborted();
    } else {
      observers.forEach(observers -> observers.observeCommit(transactionState));
      unblockedTransactions.addAll(lockManager.commit(transactionState));
      transactionState.setToCommited();
    }
    return new Result<>(transactionState.getStatus(), unblockedTransactions);
  }

  /**
   * Handles a transaction block by releasing all locks that {@code transactionState} holds, marking
   * none its operations to be executable, and informing all observers.
   */
  private void handleBlock() {
    transactionState.setToBlocked();
    while (transactionState.goToPreviousOperationForExecutionCheck()) {
      // Go back to the start of the transaction, do not execute anything
    }
  }
}
