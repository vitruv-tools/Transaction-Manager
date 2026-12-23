package tools.vitruv.transactions.management;

/**
 * The current processing status of a {@link TransactionState}.
 */
public enum TransactionStatus {
  /**
   * Transaction has started, but not yet begun to execute operations.
   */
  STARTED,
  /**
   * Transaction is currently executing operations.
   */
  RUNNING,
  /**
   * Transaction has been blocked due to another transaction.
   * It cannot execute operations because it is waiting for checks for them to succeed.
   */
  BLOCKED,
  /**
   * Transaction has executed all operations and commited.
   */
  COMMITED,
  /**
   * Transaction has encountered an error and needs to be aborted.
   * Some operations may have been executed already.
   */
  ABORTING,
  /**
   * Transactions has been aborted.
   */
  ABORTED,
  /**
   * Transaction was chosen to break a deadlock.
   * It undoes its executed operations and then becomes {@link #BLOCKED}, to be restarted.
   */
  DEADLOCK_VICTIM
}
