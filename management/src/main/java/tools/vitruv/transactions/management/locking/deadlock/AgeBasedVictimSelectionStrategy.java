package tools.vitruv.transactions.management.locking.deadlock;

import java.util.HashMap;
import java.util.Map;
import tools.vitruv.transactions.management.TransactionState;

/**
 * Base of victim selection strategies that decide by the logical age of the transactions, i.e. by
 * admission order (lower = older). The age survives aborts, and is forgotten
 * when a transaction is commited or canceled.
 *
 * @param <E> the Element type.
 */
public abstract class AgeBasedVictimSelectionStrategy<E> implements VictimSelectionStrategy<E> {
  /**
   * Order of first admission of each transaction that may still be resubmitted (lower = older).
   */
  protected final Map<TransactionState<E>, Long> admissionOrder = new HashMap<>();
  private long nextAdmission = 0;

  @Override
  public void onSubmit(TransactionState<E> transaction) {
    admissionOrder.putIfAbsent(transaction, nextAdmission++);
  }

  @Override
  public void onEnd(TransactionState<E> transaction, boolean mayBeResubmitted) {
    if (!mayBeResubmitted) {
      admissionOrder.remove(transaction);
    }
  }
}
