package tools.vitruv.transactions.management;

import static com.google.common.base.Preconditions.checkState;

import java.util.ListIterator;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import tools.vitruv.change.atomic.EChange;
import tools.vitruv.change.composite.description.VitruviusChange;

/**
 * {@link TransactionState}s describe the execution state of a {@link VitruviusChange}
 * in a transactional context.
 *
 * @param <E> Element type that is modified through operations.
 */
@EqualsAndHashCode()
public class TransactionState<E> {
  /**
   * The underlying change that is executed.
   */
  @Getter
  private final VitruviusChange<E> underlyingChange;
  /**
   * Execution status of this transaction.
   */
  @Getter
  @EqualsAndHashCode.Exclude
  private TransactionStatus status;

  /**
   * Pointer to the next single operation whose executability we want to test,
   * i.e. through locking.
   */
  @EqualsAndHashCode.Exclude
  private final ListIterator<EChange<E>> operationToTestPointer;
  /**
   * Operation that we are currently peeking for executability.
   */
  @EqualsAndHashCode.Exclude
  private EChange<E> peeking = null;
  /**
   * Current index of the {@link TransactionState#operationToTestPointer}.
   */
  @Getter
  @EqualsAndHashCode.Exclude
  private int operationTestIndex = -1;

  /**
   * Pointer to the next operations that we want to execute.
   */
  @EqualsAndHashCode.Exclude
  private final ListIterator<EChange<E>> operationToExecutePointer;
  /**
   * Current index of the {@link TransactionState#operationToExecutePointer}.
   */
  @Getter
  @EqualsAndHashCode.Exclude
  private int operationExecuteIndex = -1;

  /**
   * Creates a new transaction.
   *
   * @param underlyingChange - {@link VitruviusChange}
   */
  public TransactionState(VitruviusChange<E> underlyingChange) {
    checkState(underlyingChange.containsConcreteChange(),
        "Transactions can only be created for non-empty VitruviusChanges!");
    this.underlyingChange = underlyingChange;
    status = TransactionStatus.STARTED;
    operationToTestPointer = underlyingChange.getEChanges().listIterator();
    operationToExecutePointer = underlyingChange.getEChanges().listIterator();
  }

  /**
   * Sets a {@code STARTED} transaction to {@code RUNNING}.
   */
  public synchronized void setToRunning() {
    checkState(status == TransactionStatus.STARTED || status == TransactionStatus.BLOCKED,
        "Can only set a started or blocked transaction to running, but this transaction is %s!",
        status);
    status = TransactionStatus.RUNNING;
  }

  /**
   * Sets a {@code RUNNING} transaction to {@code BLOCKED}.
   */
  public synchronized void setToBlocked() {
    checkState(status == TransactionStatus.RUNNING,
        "Can only set a running transaction to blocked!");
    status = TransactionStatus.BLOCKED;
  }

  /**
   * Sets a {@code RUNNING} transaction to {@code DEADLOCK_VICTIM}.
   * The transaction then has to undo its executed operations, see
   * {@link #setToBlockedAfterDeadlock()}.
   */
  public synchronized void markAsDeadlockVictim() {
    checkState(status == TransactionStatus.RUNNING,
        "Can only choose a running transaction as deadlock victim, but this transaction is %s!",
        status);
    status = TransactionStatus.DEADLOCK_VICTIM;
  }

  /**
   * Sets a {@code DEADLOCK_VICTIM} that has undone all its operations to {@code BLOCKED}, and
   * rewinds the executability checks to the first operation, so that the restarted transaction
   * begins from scratch.
   */
  public synchronized void setToBlockedAfterDeadlock() {
    checkState(status == TransactionStatus.DEADLOCK_VICTIM,
        "Can only restart a deadlock victim, but this transaction is %s!", status);
    checkState(!hasOperationsToInvert(), "Some operations still need to be inverted!");
    while (operationToTestPointer.hasPrevious()) {
      operationToTestPointer.previous();
    }
    peeking = null;
    operationTestIndex = -1;
    status = TransactionStatus.BLOCKED;
  }

  /**
   * Sets a {@code RUNNING} or {@code BLOCKING} transaction to {@code ABORTING}.
   */
  public synchronized void setToAborting() {
    checkState(status == TransactionStatus.RUNNING || status == TransactionStatus.BLOCKED,
        "Can only abort a running or blocked transaction!");
    status = TransactionStatus.ABORTING;
  }

  /**
   * Sets an {@code ABORTING} transaction to {@code ABORTED}.
   */
  public synchronized void setToAborted() {
    checkState(status == TransactionStatus.ABORTING, "Can only abort from ABORTING!");
    checkState(!hasOperationsToInvert(), "Some operations still need to be inverted!");
    status = TransactionStatus.ABORTED;
  }

  /**
   * Sets a {@code RUNNING} transaction to {@code COMMITED}.
   * This only is possible after all operations have been executed.
   */
  public synchronized void setToCommited() {
    checkState(status == TransactionStatus.RUNNING, "Can only commit a running transaction!");
    checkState(!wantsToAcquireLocks(),
        "Can only commit a transaction if all operations have been executed!");
    status = TransactionStatus.COMMITED;
  }

  /**
   * Checks if the transaction still has operations to acquire locks for,
   * and should therefore still be {@code RUNNING}.
   *
   * @return boolean
   */
  public synchronized boolean wantsToAcquireLocks() {
    return peeking != null || operationToTestPointer.hasNext();
  }

  /**
   * Moves the iterator one step forward and returns the next {@link EChange},
   * for which we need to test if it can be executed.
   * Sets the transaction also to peeking for operations.
   *
   * @return {@link EChange}
   */
  public synchronized EChange<E> peekNextOperationForExecutionChecking() {
    checkState(wantsToAcquireLocks(), "This transaction has no operation to acquire locks for!");
    checkState(status == TransactionStatus.RUNNING || status == TransactionStatus.BLOCKED,
        "Cannot peek further operations");

    if (peeking == null) {
      peeking = operationToTestPointer.next();
    }
    return peeking;
  }

  /**
   * Accepts the next operation when in peeking mode, because the tests for it have succeeded.
   */
  public synchronized void markNextOperationAsExecutable() {
    checkState(status == TransactionStatus.RUNNING, "Can only advance a running transaction!");
    checkState(peeking != null, "We are not peeking for some operation!");
    peeking = null;
    operationTestIndex++;
  }

  /**
   * Checks if there are operations to execute, i.e. that have not been executed yet, but for which
   * the executability check has succeeded.
   *
   * @return boolean
   */
  public synchronized boolean hasExecutableOperations() {
    return status == TransactionStatus.RUNNING && operationExecuteIndex < operationTestIndex;
  }

  /**
   * Checks if there are operations to invert when aborting, i.e. that have been executed already.
   *
   * @return boolean
   */
  public synchronized boolean hasOperationsToInvert() {
    return (status == TransactionStatus.ABORTING || status == TransactionStatus.DEADLOCK_VICTIM)
        && operationExecuteIndex >= 0;
  }

  /**
   * Returns the next operation/{@link EChange} that can be executed by a transaction.
   * Conditions:
   * <ul>
   *     <li>Only operations can be executed for which the execution check has passed
   *     (cf. {@link TransactionState#hasExecutableOperations()})</li>
   * </ul>
   *
   * @return {@link EChange}
   */
  public synchronized EChange<E> getNextOperationForExecution() {
    checkState(status == TransactionStatus.RUNNING,
        "Can only execute operations of a running transaction!");
    checkState(hasExecutableOperations(),
        "Cannot execute the next operation because its tests have not succeeded yet!");
    var operationToExecute = operationToExecutePointer.next();
    operationExecuteIndex++;
    return operationToExecute;
  }

  /**
   * Returns the next operation/{@link EChange} to be undone.
   *
   * @return {@link EChange}.
   */
  public synchronized EChange<E> getNextInverseOperation() {
    checkState(status == TransactionStatus.ABORTING
            || status == TransactionStatus.DEADLOCK_VICTIM,
        "Can only invert operations when aborting a transaction or for a deadlock victim!");
    checkState(hasOperationsToInvert(),
        "All operations have been inverted already!");
    var operationToInvert = operationToExecutePointer.previous();
    operationExecuteIndex--;
    return operationToInvert;
  }

  /**
   * Goes back to the previous operation because the current operation cannot be executed right now.
   * Assumes that any locks for the previous operation have been released.
   *
   * @return boolean - true if there is another operation that has been accepted,
   *      false if there is none other.
   */
  public synchronized boolean goToPreviousOperationForExecutionCheck() {
    checkState(status == TransactionStatus.BLOCKED,
        "Can not go back to previous operation for non-blocking transactions, transaction is %s",
        status);
    var hasPrevious = operationToTestPointer.hasPrevious();
    if (hasPrevious) {
      peeking = operationToTestPointer.previous();
      operationTestIndex--;
    }
    return hasPrevious;
  }
}