package tools.vitruv.transactions.management.locking.deadlocks;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import tools.vitruv.transactions.management.TransactionState;
import tools.vitruv.transactions.management.locking.LockManager;

/**
 * Strategy of a {@link LockManager} to detect and resolve deadlocks under 2PL.
 *
 * <p>Implementing strategies must maintain their own wait-for graph between transactions.
 * The lock manager reports every change of the edges with
 * {@link #onWait(TransactionState, Set)}. If a transaction starts to wait, the lock manager asks
 * for a cycle through it ({@link #findWaitForCycle(TransactionState)}), lets the strategy choose
 * a victim from that cycle ({@link #findDeadlockVictim(List, TransactionInfo)}) and notifies the
 * victim. The notification itself (throwing {@link DeadlockVictimException}, waking up waiting
 * threads) is not part of the strategy.
 *
 * @param <E> - The Element type.
 */
public interface DeadlockResolutionStrategy<E> {
  /**
   * Adds {@code transaction} as node when it is submitted to the lock manager.
   * Resubmitting a transaction registers an equal transaction, so the strategy can
   * treat it as the same transaction.
   *
   * @param transaction {@link TransactionState}
   */
  void registerNewTransaction(TransactionState<E> transaction);

  /**
   * Updates the wait-for edges of {@code blocked}: it now waits for {@code blockers}.
   * An empty set removes all edges of {@code blocked}.
   *
   * @param blocked {@link TransactionState}
   * @param blockers {@link Set}, may be empty
   */
  void onWait(TransactionState<E> blocked, Set<TransactionState<E>> blockers);

  /**
   * Searches the wait-for graph for a cycle through {@code involving}.
   *
   * @param involving {@link TransactionState}
   * @return the transactions on the cycle, starting with {@code involving},
   *      or {@link Optional#empty()}, if no cycle exists
   */
  Optional<List<TransactionState<E>>> findWaitForCycle(TransactionState<E> involving);

  /**
   * Selects the deadlock victim in {@code cycle} that has to abort to resolve the deadlock.
   *
   * @param cycle {@link List}, not empty, as returned by {@link #findWaitForCycle}
   * @param info {@link TransactionInfo}, valid only during this call
   * @return {@link TransactionState}, an element of {@code cycle}
   */
  TransactionState<E> findDeadlockVictim(List<TransactionState<E>> cycle,
                                         TransactionInfo<E> info);

  /**
   * Called when {@code victim} has been chosen, before it undoes its changes.
   *
   * @param victim - {@link TransactionState}
   */
  void handleVictim(TransactionState<E> victim);

  /**
   * Called after {@code victim} has been aborted.
   * Removes the aborted victim from the wait-for graph.
   *
   * @param victim - {@link TransactionState}
   * @param mayRetry - whether the same change may be submitted again, so the strategy may keep
   *                 information such as the age of {@code victim}
   */
  void handleAbort(TransactionState<E> victim, boolean mayRetry);

  /**
   * Called when {@code transaction} committed.
   * Removes {@code transaction} from the wait-for graph.
   *
   * @param transaction - {@link TransactionState}
   */
  void handleCommit(TransactionState<E> transaction);
}
