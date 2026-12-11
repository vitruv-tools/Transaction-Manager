package tools.vitruv.transactions.management;

import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.awaitility.Awaitility;
import org.eclipse.emf.ecore.EObject;
import tools.vitruv.change.composite.description.impl.TransactionalChangeImpl;
import tools.vitruv.transactions.management.locking.Lock;
import tools.vitruv.transactions.management.locking.S2PLLockManager;

/**
 * Helpers for tests of the {@link S2PLLockManager}, whose lock requests may wait: requests run on
 * an executor, and the tests observe whether they wait or complete.
 */
final class S2PLTestSupport {
  static final long TIMEOUT_SECONDS = 10;

  private final S2PLLockManager lockManager;
  private final ExecutorService executor;

  S2PLTestSupport(S2PLLockManager lockManager, ExecutorService executor) {
    this.lockManager = lockManager;
    this.executor = executor;
  }

  static TransactionalChangeImpl<EObject> newChange() {
    return new TransactionalChangeImpl<>(List.of(
        CommonCreatorClasses.getRootIntegerReplaceSingleValuedEAttributeChange(
            CommonCreatorClasses.ROOT)));
  }

  TransactionState<EObject> newTransaction() {
    var transaction = lockManager.submitTransaction(newChange());
    transaction.setToRunning();
    return transaction;
  }

  /** Waits until {@code transaction} waits for another transaction (has wait-for edges). */
  void awaitWaiting(TransactionState<EObject> transaction) {
    Awaitility.await("transaction waits")
        .atMost(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .pollInterval(5, TimeUnit.MILLISECONDS)
        .until(() -> !lockManager.getWaitsFor(transaction).isEmpty());
  }

  Future<?> acquireInBackground(TransactionState<EObject> transaction,
      List<? extends Lock<EObject>> locks) {
    return executor.submit(() -> {
      lockManager.acquireLocks(transaction, locks);
      return null;
    });
  }

  static void assertCompletes(Future<?> future)
      throws InterruptedException, ExecutionException, TimeoutException {
    future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
  }

  static void assertStillWaiting(Future<?> future) {
    assertThrows(TimeoutException.class,
        () -> future.get(50, TimeUnit.MILLISECONDS),
        "request should still wait");
  }
}
