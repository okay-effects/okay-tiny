package okay.tiny.spring;

import static okay.tiny.Fx.defer;
import static okay.tiny.Fx.ensuring;

import java.util.Objects;
import java.util.function.Supplier;
import okay.tiny.Fx.Comp;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.DefaultTransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * A transaction of Spring around a part of a program: begun when the part is reached, committed when it ends with a
 * value, rolled back when it is left or fails. Where one use case needs two transactions, or a transaction and no
 * exception, this is what `@Transactional` on a method cannot say.
 *
 * <p>Spring's transaction is the thread's, and the machine runs a program on the thread that called `run`: so what
 * the part's handlers write is in it. Two things would break that, and each is refused by an exception that says
 * so, where it happens:
 *
 * <ul>
 * <li>a wait inside the part under `Async.start` or `Async.future` — the part would end on another thread than it
 * began on. Under `Async.blocking()` the thread waits, and it is fine;
 * <li>a rest gone on with twice inside the part by a handler outside it (`Std.all()` around the transaction): one
 * transaction cannot be ended twice. Put that handler inside the part, or a transaction in each way.
 * </ul>
 *
 * <p>In a Spring Boot application it is a bean; it takes the application's transaction manager when a part is
 * first put in a transaction. An application with several makes one of these for each: `new Transactions(manager)`.
 */
public final class Transactions {
  private final Supplier<? extends PlatformTransactionManager> found;
  private volatile PlatformTransactionManager manager;

  public Transactions(PlatformTransactionManager manager) {
    this.manager = Objects.requireNonNull(manager);
    this.found = () -> manager;
  }

  /** With a manager looked for when it is first needed: `found` gives it, or null where there is not exactly one. */
  public Transactions(Supplier<? extends PlatformTransactionManager> found) {
    this.found = Objects.requireNonNull(found);
  }

  private PlatformTransactionManager manager() {
    PlatformTransactionManager known = manager;
    if (known != null) return known;
    known = found.get();
    if (known == null) {
      throw new IllegalStateException("transactional(..) found no single PlatformTransactionManager in the "
          + "application: none is defined, or several and none of them primary. Make the bean yourself, of the "
          + "one meant: new Transactions(manager)");
    }
    return manager = known;
  }

  /** The part in a transaction of the defaults: joined to the one in force, if there is one. */
  public <A, R> Comp<A, R> transactional(Comp<A, R> part) {
    return transactional(new DefaultTransactionDefinition(), part);
  }

  /** The part in a transaction as `how` says: its propagation, its isolation, read only, a timeout. */
  public <A, R> Comp<A, R> transactional(TransactionDefinition how, Comp<A, R> part) {
    Objects.requireNonNull(how);
    Objects.requireNonNull(part);
    return defer(() -> {
      PlatformTransactionManager manager = manager();
      Begun begun = new Begun(manager, manager.getTransaction(how));
      return ensuring(part.map(value -> {
        begun.commit();
        return value;
      }), begun::end);
    });
  }

  /** The part in a transaction of its own, whatever is in force: it is committed or rolled back alone. */
  public <A, R> Comp<A, R> inNew(Comp<A, R> part) {
    return transactional(new DefaultTransactionDefinition(TransactionDefinition.PROPAGATION_REQUIRES_NEW), part);
  }

  /**
   * `then` is run when the transaction in force on this thread has been committed — and not at all if it is rolled
   * back; with none in force, at once. For what cannot be taken back: a message sent, an event published. A handler
   * says it where it would have acted: {@code Mail.emit.to(mail -> afterCommit(() -> sender.send(mail)))}. It is
   * the method's `@Transactional` or a `transactional(part)` around it, whichever is in force.
   */
  public static void afterCommit(Runnable then) {
    Objects.requireNonNull(then);
    if (!TransactionSynchronizationManager.isSynchronizationActive()) {
      then.run();
      return;
    }
    TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
      @Override public void afterCommit() { then.run(); }
    });
  }

  /** One transaction that was begun: who began it, and whether it has been ended. */
  private static final class Begun {
    private final PlatformTransactionManager manager;
    private final TransactionStatus status;
    private final Thread on = Thread.currentThread();
    private boolean ended;

    private Begun(PlatformTransactionManager manager, TransactionStatus status) {
      this.manager = manager; this.status = status;
    }

    /** The part gave a value. */
    private void commit() {
      if (ended) {
        throw new IllegalStateException("the part in transactional(..) has ended a second time: a rest was gone on "
            + "with twice inside it by a handler outside it, and one transaction cannot be ended twice. Put that "
            + "handler inside the part, or a transaction in each way");
      }
      here("commit");
      ended = true;                     // whatever commit throws, Spring has ended the transaction
      manager.commit(status);
    }

    /** The part has ended, however: one that was not committed is rolled back. */
    private void end() {
      if (ended) return;
      here("roll back");
      ended = true;
      manager.rollback(status);
    }

    private void here(String what) {
      if (Thread.currentThread() == on) return;
      ended = true;                     // it cannot be ended from here; say it once
      throw new IllegalStateException("cannot " + what + " on " + Thread.currentThread().getName() + " a "
          + "transaction begun on " + on.getName() + ": the part in transactional(..) waited under Async.start or "
          + "Async.future and went on on another thread, and Spring's transaction is the thread's — it is left "
          + "open there. Wait before the part or after it, or run the use case under Async.blocking()");
    }
  }
}
