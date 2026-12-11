package tools.vitruv.transactions.management.scheduling;

import lombok.Getter;
import tools.vitruv.change.atomic.EChange;

/**
 * A {@link ChangeApplicationFailedException} indicates that an {@link EChange}
 * could not be applied on a V-SUM.
 */
public class ChangeApplicationFailedException extends Exception {
  @Getter
  private final transient EChange<?> nonApplicableEChange;

  /**
   * Creates a new {@link ChangeApplicationFailedException}.
   *
   * @param change {@link EChange}, the failing change
   * @param cause {@link Exception}, the underlying cause
   */
  public ChangeApplicationFailedException(EChange<?> change, Exception cause) {
    super("Could not apply\n" + change + "\n due to: \n" + cause);
    this.nonApplicableEChange = change;
  }
}
