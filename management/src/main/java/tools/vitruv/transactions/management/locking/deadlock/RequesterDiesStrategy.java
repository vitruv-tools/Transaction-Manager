package tools.vitruv.transactions.management.locking.deadlock;

import java.util.List;
import tools.vitruv.transactions.management.TransactionState;

/**
 * Requester dies: the transaction whose lock request closed the cycle is aborted. Needs no
 * further information, but a transaction may be chosen again and again.
 *
 * @param <E> The Element type.
 */
public final class RequesterDiesStrategy<E> implements VictimSelectionStrategy<E> {

  @Override
  public TransactionState<E> chooseVictim(List<TransactionState<E>> cycle) {
    return cycle.getFirst();
  }
}
