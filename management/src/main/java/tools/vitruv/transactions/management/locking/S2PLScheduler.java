package tools.vitruv.transactions.management.locking;

import java.nio.file.Path;
import java.util.LinkedList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.eclipse.emf.ecore.EObject;
import tools.vitruv.framework.vsum.VirtualModel;
import tools.vitruv.framework.vsum.internal.InternalVirtualModel;
import tools.vitruv.transactions.management.TransactionState;
import tools.vitruv.transactions.management.locking.deadlock.YoungestDiesStrategy;
import tools.vitruv.transactions.management.scheduling.AbstractScheduler;

/**
 * A scheduler implementing the Conservative Two-Phase Locking (C2PL) algorithm.
 * This scheduler assumes that changes submitted to it are complete, i.e. the submitting
 * threads have executed the changes including CPRs for themselves.
 * Currently, this is "ensured" by checking the absence of consistency preservation rules in
 * the environment.
 */
public class S2PLScheduler extends AbstractScheduler<S2PLThread> {
  /**
   * Propagator function.
   * Propagates the transactions' changes through the
   * {@link tools.vitruv.change.propagation.ChangePropagationSpecification}
   * of {@link #multiModelEnvironment}.
   */
  private final GuardedPropagator propagation =
      (change, guard, commit) ->
          multiModelEnvironment.propagateChangeWithResult(change, guard, List.of(), commit);
  /**
   * Computes the locks of the propagation steps, used with {@link #propagation}.
   */
  private final LockComputer stepLockComputer;

  /**
   * Creates a new {@link S2PLScheduler} that does not perform consistency checks.
   *
   * @param multiModelEnvironment - {@link VirtualModel}
   * @param maximumConcurrentNumberOfThreads int
   * @param stepLockComputer - {@link LockComputer} of a propagation step, e.g. a
   *     {@link ReactionFootprintLockComputer}
   */
  public S2PLScheduler(InternalVirtualModel multiModelEnvironment,
                       int maximumConcurrentNumberOfThreads,
                       LockComputer stepLockComputer) {
    this(multiModelEnvironment, maximumConcurrentNumberOfThreads, Optional.empty(),
        stepLockComputer);
  }

  /**
   * Creates a new {@link S2PLScheduler}, checking consistency against {@code constraintsFile}
   * after propagating each transaction's change.
   *
   * @param multiModelEnvironment - {@link VirtualModel}
   * @param maximumConcurrentNumberOfThreads int
   * @param constraintsFile path to a VitruvOCL constraints file, or empty to skip the check
   * @param stepLockComputer - {@link LockComputer} of a propagation step, e.g. a
   *     {@link ReactionFootprintLockComputer}
   */
  public S2PLScheduler(InternalVirtualModel multiModelEnvironment,
                       int maximumConcurrentNumberOfThreads,
                       Optional<Path> constraintsFile,
                       LockComputer stepLockComputer) {
    super(multiModelEnvironment, maximumConcurrentNumberOfThreads, constraintsFile,
        new S2PLLockManager(
            new MetamodelLevelLockComputer(),
            new YoungestDiesStrategy<>()
        )
    );
    this.stepLockComputer = Objects.requireNonNull(stepLockComputer);
  }

  @Override
  protected S2PLThread createNewExecutorThread(TransactionState<EObject> newTransaction) {
    return new S2PLThread(newTransaction, new LinkedList<>(observers), multiModelEnvironment,
        constraintsFile, consistencyCheckingLock,
        (S2PLLockManager) lockManager, propagation, stepLockComputer);
  }
}
