package tools.vitruv.transactions.management.locking.deadlocks;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import tools.vitruv.transactions.management.TransactionState;

/**
 * Chooses the youngest transaction of a deadlock cycle as victim, where age is the order of first
 * submission.
 *
 * <p>A resubmitted transaction is equal to its aborted predecessor and keeps its age.
 * Eventually, every transaction becomes the oldest transaction and is no longer aborted,
 * avoiding starvation.
 *
 * @param <E> The Element type.
 */
public class YoungestDiesResolutionStrategy<E>
    extends AbstractDeadlockResolutionStrategy<E> {
  /**
   * Age of each transaction (lower = older), by submission order.
   */
  private final Map<TransactionState<E>, Long> admissionOrder = new HashMap<>();
  /**
   * Age of the next newly admitted transaction.
   */
  private long nextAdmission = 0;

  @Override
  public void registerNewTransaction(TransactionState<E> transaction) {
    admissionOrder.putIfAbsent(transaction, nextAdmission++);
  }

  @Override
  public TransactionState<E> findDeadlockVictim(List<TransactionState<E>> cycle,
                                                TransactionInfo<E> info) {
    return cycle.stream()
        .max(Comparator.comparingLong(t -> admissionOrder.getOrDefault(t, Long.MAX_VALUE)))
        .orElseThrow();
  }

  @Override
  public void handleAbort(TransactionState<E> victim, boolean mayRetry) {
    super.handleAbort(victim, mayRetry);
    if (!mayRetry) {
      admissionOrder.remove(victim);
    }
  }

  @Override
  public void handleCommit(TransactionState<E> transaction) {
    super.handleCommit(transaction);
    admissionOrder.remove(transaction);
  }

  @Override
  public void handleVictim(TransactionState<E> victim) {
    // Nothing to do by default.
  }
}
