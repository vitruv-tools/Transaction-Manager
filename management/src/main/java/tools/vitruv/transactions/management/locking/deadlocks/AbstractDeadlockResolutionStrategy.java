package tools.vitruv.transactions.management.locking.deadlocks;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import tools.vitruv.transactions.management.TransactionState;

/**
 * Base class of {@link DeadlockResolutionStrategy}s that keeps the wait-for graph
 * and finds cycles by depth-first search.
 *
 * Subclasses choose the victim and may keep further information,
 * calling the {@code super} implementation of the lifecycle methods.
 *
 * @param <E> - The Element type.
 */
public abstract class AbstractDeadlockResolutionStrategy<E>
    implements DeadlockResolutionStrategy<E> {
  /**
   * The wait-for graph: each transaction maps to the transactions it waits for. Transactions
   * that wait for no other transaction have no entry.
   */
  private final Map<TransactionState<E>, Set<TransactionState<E>>> waitsFor = new HashMap<>();

  @Override
  public void onWait(TransactionState<E> blocked, Set<TransactionState<E>> blockers) {
    if (blockers.isEmpty()) {
      waitsFor.remove(blocked);
    } else {
      waitsFor.put(blocked, Set.copyOf(blockers));
    }
  }

  /**
   * {@inheritDoc}
   * Implemented through Depth-First Search over {@code waitsFor}.
   */
  @Override
  public Optional<List<TransactionState<E>>> findWaitForCycle(TransactionState<E> involved) {
    // depth-first search for a path from the successors of involved back to it
    Map<TransactionState<E>, TransactionState<E>> predecessor = new HashMap<>();
    Deque<TransactionState<E>> stack = new ArrayDeque<>();
    stack.push(involved);
    Set<TransactionState<E>> visited = new HashSet<>();
    while (!stack.isEmpty()) {
      var current = stack.pop();
      if (!visited.add(current)) {
        continue;
      }
      for (var next : waitsFor.getOrDefault(current, Set.of())) {
        if (next.equals(involved)) {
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

  @Override
  public void handleAbort(TransactionState<E> victim, boolean mayRetry) {
    removeFromGraph(victim);
  }

  @Override
  public void handleCommit(TransactionState<E> transaction) {
    removeFromGraph(transaction);
  }

  /**
   * Removes {@code transaction} and all edges to it from the wait-for graph.
   *
   * @param transaction - {@link TransactionState}
   */
  private void removeFromGraph(TransactionState<E> transaction) {
    waitsFor.remove(transaction);
    for (var iterator = waitsFor.entrySet().iterator(); iterator.hasNext(); ) {
      var edges = iterator.next();
      if (edges.getValue().contains(transaction)) {
        var remaining = new HashSet<>(edges.getValue());
        remaining.remove(transaction);
        if (remaining.isEmpty()) {
          iterator.remove();
        } else {
          edges.setValue(Set.copyOf(remaining));
        }
      }
    }
  }
}
