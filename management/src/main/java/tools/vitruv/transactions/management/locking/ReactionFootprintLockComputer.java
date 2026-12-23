package tools.vitruv.transactions.management.locking;

import com.google.common.collect.Streams;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EPackage;
import tools.vitruv.change.atomic.EChange;
import tools.vitruv.dsls.reactions.runtime.access.AccessSummary;
import tools.vitruv.dsls.reactions.runtime.access.PropagationFootprint;
import tools.vitruv.dsls.reactions.runtime.access.ReactionsPropagationFootprints;
import tools.vitruv.framework.vsum.VirtualModel;

/**
 * Computes the locks for one propagation step of an {@link EChange} through reactions: the
 * model-level locks of the change itself ({@link ModelLevelLockComputer}), plus
 * {@link MetamodelLevelLock}s for what the reactions that react to it directly may read and write
 * (their {@link ReactionsPropagationFootprints#stepFootprintOf(EChange) step footprint}).
 *
 * <p>Mapping of the footprint:
 * <ul>
 *   <li>read feature: {@link LockMode#SHARED} on a {@link org.eclipse.emf.ecore.EStructuralFeature};
 *   written feature:{@link LockMode#EXCLUSIVE},</li>
 *   <li>read class: {@link LockMode#SHARED} on the {@link EClass}; written, created,
 *   or deleted class: {@link LockMode#EXCLUSIVE},</li>
 *   <li>{@code mm:<nsURI>} key: {@link LockMode#SHARED} (read) or {@link LockMode#EXCLUSIVE}
 *   (write) on the metamodel node.</li>
 * </ul>
 *
 * <p>The result is combined with {@link MetamodelLevelLockComputer#withIntentions}, which adds the
 * implied intention locks.
 *
 * <p>Suitable for strict 2PL, where transactions are supposed to dynamically grow through CPRs,
 * and where no explicit changes can be inferred.
 *
 * <p>Not covered yet, as there is no lock for them: the {@code corr:} (correspondence) and
 * {@code res} (resources and roots) keys of the footprint.
 */
public final class ReactionFootprintLockComputer implements LockComputer {
  private static final String METAMODEL_PREFIX = "mm:";

  /**
   * The footprints of the reactions.
   */
  private final ReactionsPropagationFootprints footprints;

  /**
   * Creates a new {@link ReactionFootprintLockComputer}.
   *
   * @param vsum {@link VirtualModel}
   */
  public ReactionFootprintLockComputer(
      VirtualModel vsum) {
    this.footprints = new ReactionsPropagationFootprints(vsum.getChangePropagationSpecifications());
  }

  @Override
  public List<Lock<EObject>> locksFor(EChange<EObject> change) {
    return MetamodelLevelLockComputer.withIntentions(
        ModelLevelLockComputer.instance.locksFor(change),
        metamodelLevelLocksFor(footprints.stepFootprintOf(change)));
  }

  /**
   * The {@link MetamodelLevelLock}s that {@code footprint} requires, one per node; if a node is
   * both read and written, both requests are present and merged by
   * {@link MetamodelLevelLockComputer#withIntentions}.
   *
   * @param footprint - {@link PropagationFootprint}
   * @return {@link List}
   */
  static List<Lock<EObject>> metamodelLevelLocksFor(PropagationFootprint footprint) {
    AccessSummary summary = footprint.summary();
    List<Lock<EObject>> locks = new ArrayList<>();
    // Feature-Level locks
    summary.getReadFeatures().forEach(
        f -> locks.add(MetamodelLevelLock.onFeature(f, LockMode.SHARED)));
    summary.getWrittenFeatures().forEach(
        f -> locks.add(MetamodelLevelLock.onFeature(f, LockMode.EXCLUSIVE)));

    // Metaclass-Level locks
    summary.getReadClasses().forEach(
        c -> locks.add(MetamodelLevelLock.onClass(c, LockMode.SHARED)));
    Streams.concat(
        summary.getWrittenClasses().stream(),
        summary.getCreatedClasses().stream(),
        summary.getDeletedClasses().stream()
    ).forEach(clazz -> locks.add(
        MetamodelLevelLock.onClass(clazz, LockMode.EXCLUSIVE)
    ));

    addMetamodelLocks(locks, footprint.readKeys(), LockMode.SHARED);
    addMetamodelLocks(locks, footprint.writeKeys(), LockMode.EXCLUSIVE);
    return locks;
  }

  private static void addMetamodelLocks(
      List<Lock<EObject>> locks, Set<String> keys, LockMode mode) {
    for (String key : keys) {
      if (key.startsWith(METAMODEL_PREFIX)) {
        EPackage ePackage = EPackage.Registry.INSTANCE.getEPackage(
            key.substring(METAMODEL_PREFIX.length()));
        if (ePackage == null) {
          throw new IllegalStateException("Metamodel not registered: " + key);
        }
        locks.add(MetamodelLevelLock.onMetamodel(ePackage, mode));
      }
    }
  }
}
