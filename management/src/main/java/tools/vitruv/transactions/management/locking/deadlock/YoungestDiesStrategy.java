package tools.vitruv.transactions.management.locking.deadlock;

import java.util.Comparator;
import java.util.List;
import tools.vitruv.transactions.management.TransactionState;

/**
 * Deadlock resolution strategy that chooses the transaction of the cycle that was admitted last.
 *
 * @param <E> element type.
 */
public final class YoungestDiesStrategy<E> extends AgeBasedVictimSelectionStrategy<E> {
  @Override
  public TransactionState<E> chooseVictim(List<TransactionState<E>> cycle) {
    return cycle.stream()
        .max(Comparator.comparingLong(t -> admissionOrder.getOrDefault(t, Long.MAX_VALUE)))
        .orElseThrow();
  }
}
