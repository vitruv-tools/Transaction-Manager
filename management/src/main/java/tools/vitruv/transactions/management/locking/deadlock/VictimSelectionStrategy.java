package tools.vitruv.transactions.management.locking.deadlock;

import java.util.List;
import tools.vitruv.transactions.management.TransactionState;

/**
 * Chooses which transaction of a deadlock (a cycle in the wait-for graph) is aborted.
 *
 * <p>A strategy decides on whatever it knows: the cycle, the {@link TransactionState}s in it, or
 * state it keeps itself. For the latter, the {@link DeadlockDetector} notifies it when
 * transactions are admitted and ended, see {@link #onSubmit(TransactionState)} and
 * {@link #onEnd(TransactionState, boolean)}. A strategy that keeps state belongs to one detector,
 * so create a new one for each lock manager.
 *
 * @param <E> The Element type.
 */
@FunctionalInterface
public interface VictimSelectionStrategy<E> {
  /**
   * Chooses the victim among the transactions of {@code cycle}.
   *
   * @param cycle - the wait-for cycle, starting with the transaction whose request closed it
   * @return a transaction of {@code cycle}
   */
  TransactionState<E> chooseVictim(List<TransactionState<E>> cycle);

  /**
   * Called when a transaction is submitted, also when an aborted one is resubmitted.
   * Does nothing by default.
   *
   * @param transaction - {@link TransactionState}
   */
  default void onSubmit(TransactionState<E> transaction) {
    // stateless strategies need nothing
  }

  /**
   * Called when a transaction ends by commit or abort. Does nothing by default.
   *
   * @param transaction - {@link TransactionState}
   * @param mayBeResubmitted - false if it committed or is cancelled, i.e. will not return;
   *                         true if it was aborted and may be resubmitted
   */
  default void onEnd(TransactionState<E> transaction, boolean mayBeResubmitted) {
    // stateless strategies need nothing
  }

  /**
   * Youngest dies: the transaction admitted last is aborted, so the least work is lost, and a
   * restarted victim, which keeps its place in the admission order, eventually is the oldest and
   * is not chosen again (no starvation). Keeps state, so it is not shared between lock managers.
   *
   * @param <E> - The Element type.
   * @return a new {@link YoungestDiesStrategy}
   */
  static <E> VictimSelectionStrategy<E> youngestDies() {
    return new YoungestDiesStrategy<>();
  }

  /**
   * Requester dies: the transaction whose lock request closed the cycle is aborted. Needs no
   * further information, but a transaction may be chosen again and again.
   *
   * @param <E> - The Element type.
   * @return a new {@link RequesterDiesStrategy}
   */
  static <E> VictimSelectionStrategy<E> requesterDies() {
    return new RequesterDiesStrategy<>();
  }
}
