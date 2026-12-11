package tools.vitruv.transactions.management.locking;

import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EcoreFactory;
import tools.vitruv.change.atomic.EChange;
import tools.vitruv.change.atomic.eobject.CreateEObject;
import tools.vitruv.change.atomic.resolve.AtomicEChangeResolverHelper;
import tools.vitruv.change.atomic.uuid.Uuid;
import tools.vitruv.change.atomic.uuid.UuidResolver;
import tools.vitruv.change.composite.description.TransactionalChange;
import tools.vitruv.change.composite.description.VitruviusChange;
import tools.vitruv.change.propagation.ChangePropagationSpecification;
import tools.vitruv.change.propagation.PropagationAbortedException;
import tools.vitruv.change.propagation.PropagationStepGuard;
import tools.vitruv.transactions.management.TransactionState;
import tools.vitruv.transactions.management.locking.deadlock.DeadlockVictimException;

/**
 * A {@link PropagationStepGuard} that makes the propagation of one transaction follow strict
 * two-phase locking with an {@link S2PLLockManager}: the propagator calls it on the propagating
 * thread.
 * The step guard acquires the relevant locks, blocking until they are free:
 *
 * <ul>
 *   <li>{@link #beforeApply}: the model-level locks of each atomic change of the user's change,
 *   plus the implied intention locks (like {@link MetamodelLevelLockComputer}),</li>
 *   <li>{@link #beforeStep}: the locks of the {@link ReactionFootprintLockComputer} for each
 *   atomic change of the change that is about to be propagated: its model-level locks and the
 *   metamodel-level locks of what the reactions reacting to it may access. The footprint covers
 *   the writes of that step, which produce the consequential changes that the next
 *   {@code beforeStep} then locks on the model level.</li>
 * </ul>
 *
 * <p>Under strict 2PL, locks are only released at the end of each transaction.
 * This is the task of the {@link S2PLThread} itself.
 * A step guard only needs to acquire the relevant locks beforehand.
 *
 * <p>A {@link DeadlockVictimException} or an interrupt while waiting aborts the propagation
 * by throwing a {@link PropagationAbortedException}.
 */
public final class S2PLStepGuard implements PropagationStepGuard {
  /**
   * Stands for elements that the transaction created itself and that do not exist in the V-SUM
   * yet, see {@link #modelLevelLocksFor}.
   */
  private static final EObject TRANSACTION_LOCAL = EcoreFactory.eINSTANCE.createEObject();

  private final TransactionState<EObject> transactionState;
  private final S2PLLockManager lockManager;
  private final LockComputer stepLockComputer;
  private final UuidResolver uuidResolver;

  /**
   * The changes whose step locks were acquired already ({@link #beforeStep} is called once for
   * each specification that handles a change).
   */
  private final Set<TransactionalChange<EObject>> lockedSteps =
      Collections.newSetFromMap(new IdentityHashMap<>());

  /**
   * Creates a new {@link S2PLStepGuard}.
   *
   * @param transactionState - the {@link TransactionState} the locks are acquired for
   * @param lockManager - {@link S2PLLockManager}
   * @param stepLockComputer - computes the locks of a propagation step for an atomic change,
   *     e.g. a {@link ReactionFootprintLockComputer}
   * @param uuidResolver - {@link UuidResolver} of the V-SUM, to resolve the user's change
   */
  public S2PLStepGuard(
      TransactionState<EObject> transactionState,
      S2PLLockManager lockManager,
      LockComputer stepLockComputer,
      UuidResolver uuidResolver) {
    this.transactionState = transactionState;
    this.lockManager = lockManager;
    this.stepLockComputer = stepLockComputer;
    this.uuidResolver = uuidResolver;
  }

  @Override
  public void beginPropagation(VitruviusChange<Uuid> change) {
    // called again when the change is resubmitted: the steps have to be locked again
    lockedSteps.clear();
  }

  /**
   * {@inheritDoc}
   * Acquires model-level locks for all changes in {@code change}.
   */
  @Override
  public void beforeApply(TransactionalChange<Uuid> change) {
    for (EChange<Uuid> eChange : change.getEChanges()) {
      acquire(modelLevelLocksFor(eChange));
    }
  }

  @Override
  public void beforeStep(
      TransactionalChange<EObject> change, ChangePropagationSpecification specification) {
    if (!lockedSteps.add(change)) {
      return;
    }
    for (EChange<EObject> eChange : change.getEChanges()) {
      acquire(stepLockComputer.locksFor(eChange));
    }
  }

  /**
   * The model-level locks (and intention locks) for an atomic change of the user's change, which
   * is not applied yet and thus refers to its elements by {@link Uuid}. Elements that the
   * transaction creates itself cannot be resolved yet; no other transaction can reach them, so
   * they get no lock, and neither does the creation. The other locks of such a change (e.g. the
   * feature lock on the existing parent that a created element is inserted into) are kept.
   */
  private List<Lock<EObject>> modelLevelLocksFor(EChange<Uuid> change) {
    if (change instanceof CreateEObject<Uuid>) {
      return List.of();
    }
    EChange<EObject> resolved = AtomicEChangeResolverHelper.resolveChange(
        change,
        uuid -> uuidResolver.hasEObject(uuid) ? uuidResolver.getEObject(uuid) : TRANSACTION_LOCAL,
        resource -> uuidResolver.getResource(resource.getURI()));
    List<Lock<EObject>> locks = ModelLevelLockComputer.instance.locksFor(resolved).stream()
        .filter(lock -> lock.getRoot() != TRANSACTION_LOCAL)
        .toList();
    return MetamodelLevelLockComputer.withIntentions(locks, List.of());
  }

  private void acquire(Collection<? extends Lock<EObject>> locks) {
    if (locks.isEmpty()) {
      return;
    }
    try {
      lockManager.acquireLocks(transactionState, locks);
    } catch (DeadlockVictimException e) {
      throw new PropagationAbortedException("Deadlock victim: " + transactionState, e);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new PropagationAbortedException("Interrupted while waiting for locks", e);
    }
  }
}
