package tools.vitruv.transactions.management.locking;

import java.util.List;
import org.eclipse.emf.ecore.EObject;
import tools.vitruv.change.atomic.EChange;

/**
 * Computes the {@link Lock}s an operation ({@link EChange}) requires.
 * Two implementations
 *
 * <ul>
 *   <li>{@link ModelLevelLockComputer}: the locks on the model elements and features</li>
 *   <li>{@link MetamodelLevelLockComputer}: additionally the locks on metamodel-level nodes
 *   (metamodels, classes, features on all instances) of what propagating the change may access,
 *   and the intention locks the model-level locks imply on them.</li>
 * </ul>
 */
@FunctionalInterface
public interface LockComputer {
  /**
    Computes the required {@link Lock}s that an {@link EChange} requires.
   *
   * @param change - {@link EChange}
   * @return {@link List}
   */
  List<Lock<EObject>> locksFor(EChange<EObject> change);
}
