package tools.vitruv.transactions.management.locking;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import org.eclipse.emf.ecore.EObject;
import tools.vitruv.framework.vsum.internal.InternalVirtualModel;
import tools.vitruv.transactions.management.TransactionState;
import tools.vitruv.transactions.management.TransactionStatus;
import tools.vitruv.transactions.management.locking.deadlock.DeadlockVictimException;
import tools.vitruv.transactions.management.scheduling.ChangeApplicationFailedException;
import tools.vitruv.transactions.management.scheduling.SchedulingEventObserver;
import tools.vitruv.transactions.management.scheduling.TransactionExecutorThread;
import tools.vitruv.transactions.management.scheduling.VitruviusTransactionExecutorThread;

/**
 * A {@link S2PLThread} executes a {@link TransactionState} following the S2PL protocol.
 *
 * <p>A lock request waits inside the executing thread, so the scheduler's pool needs at least as
 * many threads as there are transactions that wait concurrently.
 */
public class S2PLThread extends VitruviusTransactionExecutorThread {
  /**
   * Blocking lock manager.
   */
  private final S2PLLockManager lockManager;

  /**
   * Creates a new {@link S2PLThread}.
   *
   * @param transactionState       {@link TransactionState}
   * @param observers {@link List} of {@link SchedulingEventObserver}s
   * @param multiModelEnvironment  {@link InternalVirtualModel}
   * @param constraintsFile Path
   * @param constraintCheckingLock {@link ReentrantReadWriteLock}
   */
  protected S2PLThread(
      TransactionState<EObject> transactionState,
      List<SchedulingEventObserver<EObject>> observers,
      InternalVirtualModel multiModelEnvironment,
      Optional<Path> constraintsFile,
      ReentrantReadWriteLock constraintCheckingLock,
      S2PLLockManager lockManager) {
    super(transactionState, observers, multiModelEnvironment, constraintsFile, constraintCheckingLock);
    this.lockManager = lockManager;
  }

  /**
   * Runs the scheduling algorithm, with the following steps.
   *
   * <ol>
   *   <li>Go through each operation in the original {@link TransactionState}.</li>
   *   <li>Wait for each operation to acquire the relevant locks, then apply it.</li>
   *   <li>When an operation cannot be applied/an exception is thrown, undo the entire transaction
   *       and return {@link TransactionStatus#ABORTED}.</li>
   *   <li>When the transaction is chosen as deadlock victim, it becomes
   *       {@link TransactionStatus#DEADLOCK_VICTIM}, undoes its operations, releases its locks and
   *       becomes {@link TransactionStatus#BLOCKED}. The result lists the transaction itself as
   *       unblocked, so that the scheduler restarts it.</li>
   *   <li>Otherwise, run change propagation:</li>
   * </ol>
   *
   * @return result {@link TransactionExecutorThread.Result} result contains the {@link
   *     TransactionStatus} described above, and in the case of {@link TransactionStatus#COMMITED},
   *     also the unblocked transactions.
   * @throws Exception
   */
  @Override
  public Result<EObject> call() throws Exception {
    startExecutionOfEChanges();
    observers.forEach(observer -> observer.observeRunning(transactionState));
    transactionState.setToRunning();

    // Execute the first part of the transaction, i.e. the user changes
    try {
      while (transactionState.wantsToAcquireLocks()) {
        var nextOperation = transactionState.peekNextOperationForExecutionChecking();
        lockManager.acquireLocksFor(transactionState, nextOperation);
        transactionState.markNextOperationAsExecutable();
        super.applyEChangeForward();
      }
    } catch (DeadlockVictimException e) {
      // Undo everything, release the locks (the transaction acquires them again) and restart.
      // The operation whose locks were requested was only peeked at, so nothing is discarded.
      transactionState.markAsDeadlockVictim();
      observers.forEach(observer -> observer.observeMarkAsDeadlockVictim(transactionState));
      while (transactionState.hasOperationsToInvert()) {
        super.applyEChangeBackward();
      }
      finishExecutionOfEChanges();
      lockManager.releaseAllLocks(transactionState, false);
      transactionState.setToBlockedAfterDeadlock();
      // The victim is its own unblocked transaction, which the scheduler resubmits
      return new Result<>(TransactionStatus.BLOCKED, List.of(transactionState));
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      transactionState.markAsDeadlockVictim();
      observers.forEach(observer -> observer.observeMarkAsDeadlockVictim(transactionState));
      while (transactionState.hasOperationsToInvert()) {
        super.applyEChangeBackward();
      }
      finishExecutionOfEChanges();
      lockManager.releaseAllLocks(transactionState, true);
      transactionState.setToAborted();
      return new Result<>(
          TransactionStatus.BLOCKED,
          List.of(transactionState));
    } catch (ChangeApplicationFailedException c) {
      // Non-applicable changes imply transaction abort, nothing can be done except retry
      transactionState.setToAborting();
      observers.forEach(observer -> observer.observeAbort(transactionState));
      // The failing operation was taken for execution, but not applied
      undoAllEChanges();

      lockManager.releaseAllLocks(transactionState, true);
      transactionState.setToAborted();
      return new Result<>(
          TransactionStatus.ABORTED,
          lockManager.abort(transactionState));
    }

    // TODO Apply CPRs

    // Commit Case
    transactionState.setToCommited();
    observers.forEach(observer -> observer.observeCommit(transactionState));
    lockManager.releaseAllLocks(transactionState, true);
    return new Result<>(
        TransactionStatus.COMMITED,
        lockManager.commit(transactionState));
  }

  private void undoAllEChanges() throws ChangeApplicationFailedException {
    // Throw away failing operation
    if (transactionState.hasOperationsToInvert()) {
      transactionState.getNextInverseOperation();
    }
    // Undo all previous operations
    while (transactionState.hasOperationsToInvert()) {
      super.applyEChangeBackward();
    }
    finishExecutionOfEChanges();
  }
}
