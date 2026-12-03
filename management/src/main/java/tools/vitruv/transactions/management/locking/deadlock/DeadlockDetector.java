package tools.vitruv.transactions.management.locking.deadlock;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import tools.vitruv.transactions.management.TransactionState;
import tools.vitruv.transactions.management.locking.S2PLLockManager;

/**
 * Handles deadlock detection and handing for a {@link S2PLLockManager}.
 * Manages the wait-for graph (submit, abort, commit or cancel), detects cycles, and
 * breaks them by aborting one involved transaction, chosen by a {@link VictimSelectionStrategy}.
 *
 * <p>Not thread-safe on its own: the lock manager calls it while holding its monitor.
 *
 * @param <E> The Element type.
 */
public class DeadlockDetector<E> {
  /**
   * The strategy that chooses a transaction in a cycle to abort.
   */
  private final VictimSelectionStrategy<E> strategy;
  /**
   * Wait-for edges: the transactions each waiting transaction waits for.
   */
  private final Map<TransactionState<E>, Set<TransactionState<E>>> waitsFor = new HashMap<>();
  /**
   * The transactions that may still be resubmitted (a resubmitted one equals its aborted
   * predecessor): admitted, and neither committed nor canceled.
   */
  private final Set<TransactionState<E>> known = new HashSet<>();
  /**
   * Transactions chosen as victims that need to be notified.
   */
  private final Set<TransactionState<E>> victims = new HashSet<>();

  /**
   * Creates a new {@link DeadlockDetector}.
   *
   * @param strategy - {@link VictimSelectionStrategy}
   */
  public DeadlockDetector(VictimSelectionStrategy<E> strategy) {
    this.strategy = strategy;
  }

  /**
   * Registers a submitted transaction, also a resubmitted one, and tells the strategy.
   *
   * @param transaction - {@link TransactionState}
   */
  public void admit(TransactionState<E> transaction) {
    known.add(transaction);
    strategy.onSubmit(transaction);
  }

  /**
   * Records that {@code transaction} now waits for {@code blockers} (replacing earlier edges: a
   * transaction waits for one request at a time), searches for a cycle through it, and if there
   * is one, lets the strategy choose a victim.
   *
   * @param transaction - {@link TransactionState}
   * @param blockers - the transactions holding a requested lock in an incompatible mode
   * @return the victim, if a deadlock was found
   */
  public Optional<TransactionState<E>> waitFor(TransactionState<E> transaction,
      Collection<TransactionState<E>> blockers) {
    if (blockers.isEmpty()) {
      waitsFor.remove(transaction);
      return Optional.empty();
    }
    waitsFor.put(transaction, new HashSet<>(blockers));
    return findCycle(transaction).map(cycle -> {
      TransactionState<E> victim = strategy.chooseVictim(cycle);
      victims.add(victim);
      return victim;
    });
  }

  /**
   * If {@code transaction} was chosen as victim, forgets that choice and its wait-for edges and
   * throws.
   *
   * @param transaction - {@link TransactionState}
   * @throws DeadlockVictimException if {@code transaction} is a victim
   */
  public void raiseDeadlockExceptionFor(TransactionState<E> transaction)
      throws DeadlockVictimException {
    if (victims.remove(transaction)) {
      var cycle = findCycle(transaction).orElse(List.of(transaction));
      waitsFor.remove(transaction);
      throw new DeadlockVictimException(cycle);
    }
  }

  /**
   * Forgets the wait-for edges and victim mark of an ended transaction.
   *
   * @param transaction - {@link TransactionState}
   * @param mayBeResubmitted - false if the transaction committed or is cancelled; it is
   *                         forgotten as well
   */
  public void end(TransactionState<E> transaction, boolean mayBeResubmitted) {
    waitsFor.remove(transaction);
    victims.remove(transaction);
    if (!mayBeResubmitted) {
      known.remove(transaction);
    }
    strategy.onEnd(transaction, mayBeResubmitted);
  }

  /**
   * Returns the transactions that {@code transaction} currently waits for.
   *
   * @param transaction - {@link TransactionState}
   * @return {@link Set}
   */
  public Set<TransactionState<E>> getWaitedFor(TransactionState<E> transaction) {
    return Set.copyOf(waitsFor.getOrDefault(transaction, Set.of()));
  }

  /**
   * Whether {@code transaction} may still be resubmitted: it was admitted and has neither
   * committed nor been cancelled.
   *
   * @param transaction - {@link TransactionState}
   * @return boolean
   */
  public boolean allowsResubmissionOf(TransactionState<E> transaction) {
    return known.contains(transaction);
  }

  /**
   * Searches the wait-for graph for a cycle through {@code transaction}.
   *
   * @param transaction - {@link TransactionState}
   * @return the transactions on the cycle, starting with {@code transaction}, or empty
   */
  public Optional<List<TransactionState<E>>> findCycle(TransactionState<E> transaction) {
    // depth-first search for a path from the successors of transaction back to it
    Map<TransactionState<E>, TransactionState<E>> predecessor = new HashMap<>();
    Deque<TransactionState<E>> stack = new ArrayDeque<>();
    stack.push(transaction);
    Set<TransactionState<E>> visited = new HashSet<>();
    while (!stack.isEmpty()) {
      var current = stack.pop();
      if (!visited.add(current)) {
        continue;
      }
      for (var next : waitsFor.getOrDefault(current, Set.of())) {
        if (next.equals(transaction)) {
          var cycle = new ArrayList<TransactionState<E>>();
          for (var t = current; t != null; t = predecessor.get(t)) {
            cycle.addFirst(t);
          }
          return Optional.of(cycle);
        }
        if (!visited.contains(next)) {
          predecessor.putIfAbsent(next, current);
          stack.push(next);
        }
      }
    }
    return Optional.empty();
  }
}
