package tools.vitruv.transactions.management;

import lombok.experimental.UtilityClass;
import org.eclipse.emf.ecore.EObject;
import tools.vitruv.change.atomic.EChange;
import tools.vitruv.change.atomic.TypeInferringAtomicEChangeFactory;
import tools.vitruv.change.atomic.eobject.CreateEObject;
import tools.vitruv.change.atomic.eobject.DeleteEObject;
import tools.vitruv.change.atomic.eobject.EobjectFactory;
import tools.vitruv.change.atomic.feature.attribute.ReplaceSingleValuedEAttribute;
import tools.vitruv.change.atomic.feature.reference.InsertEReference;
import tools.vitruv.change.atomic.feature.reference.RemoveEReference;
import tools.vitruv.change.atomic.feature.reference.ReplaceSingleValuedEReference;
import tools.vitruv.change.atomic.root.InsertRootEObject;
import tools.vitruv.change.atomic.root.RemoveRootEObject;

/**
 * Utility class that computes inverse {@link EChange}s for undoing {@link TransactionState}s
 * when they are aborted.
 */
@UtilityClass
public class InverseEChangeComputer {
  private static final TypeInferringAtomicEChangeFactory eChangeFactory =
      TypeInferringAtomicEChangeFactory.getInstance();

  /**
   * Given the {@link EChange} {@code input}, returns the {@link EChange} that would reverse it,
   * i.e. applying {@code computeInverseOf(input)} after {@code input} would leave a multimodel
   * environment in the state as it was before applying {@code input}.
   *
   * @param <E> Type of the elements.
   * @param input - {@link EChange}
   * @return {@link EChange}
   */
  public static <E> EChange<E> computeInverseOf(EChange<E> input) {
    if (input instanceof CreateEObject<E> create) {
      var newDeleteEObjectChange = EobjectFactory.eINSTANCE.createDeleteEObject();
      newDeleteEObjectChange.setAffectedElement(create.getAffectedElement());
      newDeleteEObjectChange.setAffectedElement(create.getAffectedElement());
      return (EChange<E>) newDeleteEObjectChange;
    }
    if (input instanceof DeleteEObject<E> delete) {
      var newCreateEObjectChange = EobjectFactory.eINSTANCE.createCreateEObject();
      newCreateEObjectChange.setAffectedElement(delete.getAffectedElement());
      newCreateEObjectChange.setAffectedEObjectType(delete.getAffectedEObjectType());
      return (EChange<E>) newCreateEObjectChange;
    }
    if (input instanceof ReplaceSingleValuedEAttribute<E, ?> replaceAttr) {
      return eChangeFactory.createReplaceSingleAttributeChange(
          replaceAttr.getAffectedElement(),
          replaceAttr.getAffectedFeature(),
          replaceAttr.getNewValue(),
          replaceAttr.getOldValue()
      );
    }
    if (input instanceof ReplaceSingleValuedEReference<E> replaceRef) {
      return eChangeFactory.createReplaceSingleReferenceChange(
          replaceRef.getAffectedElement(),
          replaceRef.getAffectedFeature(),
          replaceRef.getNewValue(),
          replaceRef.getOldValue()
      );
    }
    if (input instanceof InsertEReference<E> insert) {
      return eChangeFactory.createRemoveReferenceChange(
          insert.getAffectedElement(),
          insert.getAffectedFeature(),
          insert.getNewValue(),
          insert.getIndex()
      );
    }
    if (input instanceof RemoveEReference<E> remove) {
      return eChangeFactory.createInsertReferenceChange(
          remove.getAffectedElement(),
          remove.getAffectedFeature(),
          remove.getOldValue(),
          remove.getIndex()
      );
    }
    if (input instanceof InsertRootEObject<E> rootInsert) {
      return (EChange<E>) eChangeFactory.createRemoveRootChange(
          (EObject) rootInsert.getNewValue(),
          rootInsert.getResource(),
          rootInsert.getIndex()
      );
    }
    if (input instanceof RemoveRootEObject<E> rootRemove) {
      return (EChange<E>) eChangeFactory.createInsertRootChange(
          (EObject) rootRemove.getOldValue(),
          rootRemove.getResource(),
          rootRemove.getIndex()
      );
    }
    throw new IllegalArgumentException(String.format("Change type %s is unknown!",
        input.eClass()));
  }
}

