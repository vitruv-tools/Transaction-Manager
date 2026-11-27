package tools.vitruv.transactions.management.locking;

import java.util.List;
import tools.vitruv.change.atomic.EChange;

/**
 * The {@link LockComputer} interface computes the required {@link Lock}s
 * that are required for each operation, i.e. {@link EChange}.
 * A {@link LockManager} uses a {@link LockComputer} to determine if a transaction
 * is in conflict with another transaction.
 *
 * <p>Lock computers come in two variants: {@link ModelLevelLockComputer}, which computes
 * fine-granular, element-wise locks, and {@link TypeLevelLockComputer}, which also computes
 * coarse-granular, type/metamodel-wise locks.
 */
@FunctionalInterface
public interface LockComputer {
  /**
   * Computes the required locks for {@code change}.
   *
   * @param change {@link EChange}
   * @return {@link List} of {@link Lock}s
   * @param <E> Element type of {@code change}
   */
  <E> List<Lock<E>> computeLocksFor(EChange<E> change);
  /**
   * A request for a {@link KeyLock}.
   *
   * @param key the canonical key
   * @param mode the mode to lock it in
   */
  record KeyRequest(String key, LockMode mode) { }
}
