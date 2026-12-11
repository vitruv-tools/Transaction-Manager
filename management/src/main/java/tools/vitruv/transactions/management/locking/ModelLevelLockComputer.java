package tools.vitruv.transactions.management.locking;

import java.util.List;
import org.eclipse.emf.ecore.EObject;
import tools.vitruv.change.atomic.EChange;
import tools.vitruv.change.atomic.eobject.CreateEObject;
import tools.vitruv.change.atomic.eobject.DeleteEObject;
import tools.vitruv.change.atomic.feature.attribute.ReplaceSingleValuedEAttribute;
import tools.vitruv.change.atomic.feature.reference.InsertEReference;
import tools.vitruv.change.atomic.feature.reference.RemoveEReference;
import tools.vitruv.change.atomic.feature.reference.ReplaceSingleValuedEReference;
import tools.vitruv.change.atomic.root.InsertRootEObject;
import tools.vitruv.change.atomic.root.RemoveRootEObject;

/**
 * Singleton class that computes lists of {@link Lock}s that an operation/{@link EChange}
 * must acquire to be admitted.
 *
 * <p>{@link ModelLevelLockComputer} only computes locks at the <a>model level</a>,
 * not on the metamodel level.
 */

public final class ModelLevelLockComputer implements LockComputer {
  public static final ModelLevelLockComputer instance = new ModelLevelLockComputer();

  private ModelLevelLockComputer() {}

  /**
   * Computes the required {@link Lock}s that an {@link EChange} requires.
   *
   * @param change {@link EChange}
   * @return {@link List} of {@link Lock}s
   */
  @Override
  public List<Lock<EObject>> locksFor(EChange<EObject> change) {
    if (change instanceof CreateEObject<EObject> c) {
      return List.of(
          new ElementLock<>(c.getAffectedElement(), LockMode.EXCLUSIVE)
      );
    }
    if (change instanceof DeleteEObject<EObject> d) {
      return List.of(
          new ElementLock<>(d.getAffectedElement(),  LockMode.EXCLUSIVE)
      );
    }
    if (change instanceof ReplaceSingleValuedEAttribute<EObject, ?> s) {
      return List.of(
          new ElementLock<>(s.getAffectedElement(),
              LockMode.INTENTION_EXCLUSIVE),
          new FeatureLock<>(s.getAffectedElement(), s.getAffectedFeature())
      );
    }
    if (change instanceof InsertEReference<EObject> a) {
      return List.of(
          new ElementLock<>(a.getAffectedElement(), LockMode.INTENTION_EXCLUSIVE),
          new ElementLock<>(a.getNewValue(), LockMode.INTENTION_EXCLUSIVE),
          new FeatureLock<>(a.getAffectedElement(), a.getAffectedFeature())
      );
    }
    if (change instanceof RemoveEReference<EObject> r) {
      return List.of(
          new ElementLock<>(r.getAffectedElement(), LockMode.INTENTION_EXCLUSIVE),
          new ElementLock<>(r.getOldValue(), LockMode.INTENTION_EXCLUSIVE),
          new FeatureLock<>(r.getAffectedElement(), r.getAffectedFeature())
      );
    }
    if (change instanceof ReplaceSingleValuedEReference<EObject> rs) {
      return List.of(
          new ElementLock<>(rs.getAffectedElement(), LockMode.INTENTION_EXCLUSIVE),
          new ElementLock<>(rs.getOldValue(), LockMode.INTENTION_EXCLUSIVE),
          new FeatureLock<>(rs.getAffectedElement(), rs.getAffectedFeature())
      );
    }
    if (change instanceof InsertRootEObject<EObject> iR) {
      return List.of(
          new ElementLock<>(iR.getNewValue(), LockMode.EXCLUSIVE)
      );
    }
    if (change instanceof RemoveRootEObject<EObject> rR) {
      return List.of(
          new ElementLock<>(rR.getOldValue(), LockMode.EXCLUSIVE)
      );
    }
    return List.of();
  }
}
