package tools.vitruv.transactions.management.locking.deadlocks;

import java.util.Map;
import java.util.Set;
import tools.vitruv.transactions.management.TransactionState;
import tools.vitruv.transactions.management.locking.Lock;
import tools.vitruv.transactions.management.locking.LockManager;
import tools.vitruv.transactions.management.locking.LockMode;

/**
 * Read-only view on the locking information of a {@link LockManager}, handed to a
 * {@link DeadlockResolutionStrategy} to choose a deadlock victim.
 *
 * <p>The view combines the two indexes of the lock manager: the locks of each transaction and the
 * holders of each lock. Both are updated together, so {@code lock} is in
 * {@code heldLocks(tx)} if and only if {@code tx} is a key of {@code holders(lock)}. All results
 * are copies. Wait-for edges are not part of the view, the strategy maintains them itself
 * (see {@link DeadlockResolutionStrategy#onWait(TransactionState, Set)}).
 *
 * @param <E> - The Element type.
 */
public interface TransactionInfo<E> {
  /**
   * Whether {@code transaction} is currently managed by the lock manager, i.e. it has been
   * submitted and has not yet committed or aborted.
   *
   * @param transaction - {@link TransactionState}
   * @return boolean
   */
  boolean isActive(TransactionState<E> transaction);

  /**
   * The locks {@code transaction} currently holds, each in the mode it holds it in.
   *
   * @param transaction - {@link TransactionState}
   * @return {@link Set}, empty if {@code transaction} is not active
   */
  Set<Lock<E>> heldLocks(TransactionState<E> transaction);

  /**
   * The transactions that currently hold {@code lock}, each with the mode it holds it in.
   *
   * @param lock - {@link Lock}
   * @return {@link Map}, empty if nobody holds {@code lock}
   */
  Map<TransactionState<E>, LockMode> holders(Lock<E> lock);
}
