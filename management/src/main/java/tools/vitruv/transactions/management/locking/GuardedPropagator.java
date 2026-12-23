package tools.vitruv.transactions.management.locking;

import java.util.List;
import java.util.function.Consumer;
import tools.vitruv.change.atomic.uuid.Uuid;
import tools.vitruv.change.composite.description.PropagatedChange;
import tools.vitruv.change.composite.description.VitruviusChange;
import tools.vitruv.change.propagation.PropagationReport;
import tools.vitruv.change.propagation.PropagationStepGuard;

/**
 * Propagates a change through the consistency preservation rules of a V-SUM under a
 * {@link PropagationStepGuard}.
 */
@FunctionalInterface
public interface GuardedPropagator {
  /**
   * Applies and propagates {@code change}.
   *
   * @param change {@link VitruviusChange}, the initial user change
   * @param guard {@link PropagationStepGuard}, e.g. {@link S2PLStepGuard}.
   * @param commit to be run by the propagator on the propagated changes when propagation
   *                completes
   * @return {@link PropagationReport}
   */
  PropagationReport propagate(
      VitruviusChange<Uuid> change,
      PropagationStepGuard guard,
      Consumer<List<PropagatedChange>> commit);
}
