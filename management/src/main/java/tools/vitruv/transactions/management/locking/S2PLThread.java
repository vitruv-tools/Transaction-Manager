package tools.vitruv.transactions.management.locking;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.eclipse.emf.ecore.EObject;
import tools.vitruv.change.atomic.EChange;
import tools.vitruv.change.atomic.uuid.Uuid;
import tools.vitruv.change.composite.description.VitruviusChange;
import tools.vitruv.change.composite.description.VitruviusChangeFactory;
import tools.vitruv.change.propagation.ChangePropagationStatus;
import tools.vitruv.change.propagation.PropagationAbortedException;
import tools.vitruv.change.propagation.PropagationReport;
import tools.vitruv.framework.vsum.internal.InternalVirtualModel;
import tools.vitruv.transactions.management.TransactionState;
import tools.vitruv.transactions.management.TransactionStatus;
import tools.vitruv.transactions.management.locking.deadlock.DeadlockVictimException;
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
  private static final Logger LOGGER = LogManager.getLogger(S2PLThread.class);

  /**
   * Blocking lock manager.
   */
  private final S2PLLockManager lockManager;
  /**
   * Propagates the change under an {@link S2PLStepGuard}.
   */
  private final GuardedPropagator propagation;
  /**
   * Computes the locks of the propagation steps.
   */
  private final LockComputer stepLockComputer;

  /**
   * Creates a new {@link S2PLThread}, which propagates the transaction's change through the
   * consistency preservation rules, locking each step ({@link S2PLStepGuard}).
   *
   * @param transactionState       {@link TransactionState}
   * @param observers {@link List} of {@link SchedulingEventObserver}s
   * @param multiModelEnvironment  {@link InternalVirtualModel}
   * @param constraintsFile Path
   * @param constraintCheckingLock {@link ReentrantReadWriteLock}
   * @param lockManager {@link S2PLLockManager}
   * @param propagation {@link GuardedPropagator}
   * @param stepLockComputer {@link LockComputer} for the propagation steps
   */
  protected S2PLThread(
      TransactionState<EObject> transactionState,
      List<SchedulingEventObserver<EObject>> observers,
      InternalVirtualModel multiModelEnvironment,
      Optional<Path> constraintsFile,
      ReentrantReadWriteLock constraintCheckingLock,
      S2PLLockManager lockManager,
      GuardedPropagator propagation,
      LockComputer stepLockComputer) {
    super(transactionState,
        observers,
        multiModelEnvironment,
        constraintsFile,
        constraintCheckingLock);
    this.lockManager = lockManager;
    this.propagation = propagation;
    this.stepLockComputer = stepLockComputer;
  }

  /**
   * Runs the scheduling algorithm: the change of the {@link TransactionState} is applied and
   * propagated through the consistency preservation rules, see {@link #callWithPropagation()}.
   *
   * <ul>
   *   <li>When the propagation fails or violates a constraint, its changes are reverted and the
   *       result is {@link TransactionStatus#ABORTED}.</li>
   *   <li>When the transaction is chosen as deadlock victim, its changes are reverted, it
   *       releases its locks and becomes {@link TransactionStatus#BLOCKED}. The result lists the
   *       transaction itself as unblocked, so that the scheduler restarts it.</li>
   *   <li>Otherwise, it becomes {@link TransactionStatus#COMMITED}.</li>
   * </ul>
   *
   * @return result {@link TransactionExecutorThread.Result} result contains the {@link
   *     TransactionStatus} described above, and in the case of {@link TransactionStatus#COMMITED}
   *     or {@link TransactionStatus#ABORTED}, also the unblocked transactions.
   */
  @Override
  public Result<EObject> call() {
    startExecutionOfEChanges();
    observers.forEach(observer -> observer.observeRunning(transactionState));
    transactionState.setToRunning();
    return callWithPropagation();
  }

  /**
   * Runs the transaction through the propagation of its change: the propagator applies the
   * change and runs the consistency preservation rules, and the {@link S2PLStepGuard} acquires
   * the locks before each piece of work. The propagator reverts the changes of a propagation that
   * does not complete, before this thread releases the locks.
   *
   * <p>The consistency check runs as commit action of the propagator, i.e. while the locks are
   * held. It does not take the read side of the constraint checking lock for the application of
   * the changes, as the propagator applies them itself.
   *
   * <p>TODO The user interactions of a halted propagation are not passed on when the transaction
   * restarts, so the user is asked again.
   */
  private Result<EObject> callWithPropagation() {
    var guard = new S2PLStepGuard(
        transactionState, lockManager, stepLockComputer, multiModelEnvironment.getUuidResolver());
    PropagationReport report;
    try {
      report = propagation.propagate(toUuidChange(), guard, propagated -> checkConsistency());
    } catch (RuntimeException e) {
      LOGGER.warn("Propagation of {} failed, aborting it", transactionState, e);
      // Failed rule or violated constraint: reverted by the propagator, nothing can be done
      // except retry
      return abortAfterPropagation(e);
    } finally {
      finishExecutionOfEChanges();
    }

    if (report.abort() != null) {
      return restartAfterPropagation(report.abort());
    }
    if (report.status() != ChangePropagationStatus.SUCCEEDED) {
      LOGGER.warn("Propagation of {} ended with {}, aborting it: {}",
          transactionState, report.status(), report.result());
      return abortAfterPropagation(report.result().cause().orElse(null));
    }

    // Mark all operations as executed; use for being compatible with C2PL
    while (transactionState.wantsToAcquireLocks()) {
      transactionState.peekNextOperationForExecutionChecking();
      transactionState.markNextOperationAsExecutable();
    }
    transactionState.setToCommited();
    observers.forEach(observer -> observer.observeCommit(transactionState));
    lockManager.releaseAllLocks(transactionState, true);
    return new Result<>(
        TransactionStatus.COMMITED,
        lockManager.commit(transactionState));
  }

  private Result<EObject> abortAfterPropagation(Throwable cause) {
    transactionState.setToAborting();
    observers.forEach(observer ->
        observer.observeAbort(transactionState, cause));
    lockManager.releaseAllLocks(transactionState, true);
    transactionState.setToAborted();
    return new Result<>(
        TransactionStatus.ABORTED,
        lockManager.abort(transactionState));
  }

  /**
   * The propagation was aborted by the guard, which reverted it: the transaction was chosen as
   * deadlock victim, or interrupted while it waited. It releases its locks and is resubmitted.
   */
  private Result<EObject> restartAfterPropagation(PropagationAbortedException abort) {
    transactionState.markAsDeadlockVictim();
    observers.forEach(observer -> observer.observeMarkAsDeadlockVictim(transactionState));
    lockManager.releaseAllLocks(transactionState, false);
    if (abort.getCause() instanceof DeadlockVictimException) {
      transactionState.setToBlockedAfterDeadlock();
    } else {
      transactionState.setToBlocked();
    }
    return new Result<>(TransactionStatus.BLOCKED, List.of(transactionState));
  }

  /**
   * The change of the transaction with {@link Uuid}s instead of elements, as the propagator
   * applies it. Elements that the change creates get a new {@link Uuid}.
   */
  private VitruviusChange<Uuid> toUuidChange() {
    List<EChange<Uuid>> changes = transactionState.getUnderlyingChange().getEChanges().stream()
        .map(this::assignUuidToEChange)
        .toList();
    return VitruviusChangeFactory.getInstance().createTransactionalChange(changes);
  }
}
