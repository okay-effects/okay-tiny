package sample;

import static okay.tiny.Async.blocking;
import static okay.tiny.Async.future;
import static okay.tiny.Async.goingOn;
import static okay.tiny.Fx.run;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import okay.tiny.Async;
import okay.tiny.Async.Work;
import okay.tiny.Fx;
import okay.tiny.Fx.Comp;
import okay.tiny.spring.Seen;
import okay.tiny.spring.Transactions;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sample.Payments.Accounts;
import sample.Payments.Clock;
import sample.Payments.Events;
import sample.Payments.Receipt;
import sample.Payments.Refuse;

/** The entry points. Callers, the container and the controller see an ordinary service. */
@Service
public class PaymentService {
  private static final Logger log = LoggerFactory.getLogger(PaymentService.class);

  private final Handlers handlers;
  private final Transactions transactions;      // okay-tiny-spring's: a bean wherever a transaction manager is
  private final AuditLog audit;
  private final Executor executor;              // Spring's: where a program goes on after a wait
  private final ApplicationEventPublisher events;

  public PaymentService(Handlers handlers, Transactions transactions, AuditLog audit,
                        @Qualifier("applicationTaskExecutor") Executor executor,
                        ApplicationEventPublisher events) {
    this.handlers = handlers;
    this.transactions = transactions;
    this.audit = audit;
    this.executor = executor;
    this.events = events;
  }

  /** The whole use case in the method's transaction: a refusal is an exception, and Spring rolls back. */
  @Transactional
  public Receipt pay(String from, String to, long amount) {
    return run(Fx.<Receipt>top().handler(handlers.refusing()).handler(handlers.clock()).handler(handlers.accounts())
        .handle(Payments.pay(from, to, amount)), Seen.logged(log).andThen(audit::record));
  }

  @Transactional
  public Receipt payToClosed(String from, String to, long amount) {
    return run(Fx.<Receipt>top().handler(handlers.refusing()).handler(handlers.clock()).handler(handlers.accounts())
        .handle(Payments.payToClosed(from, to, amount)));
  }

  /**
   * Two payments, each in a transaction of its own, and no exception: a payment that is refused gives none and its
   * transaction is rolled back; the other stays. No @Transactional here.
   */
  public String payBoth(String from, String to, long first, long second) {
    return run(Fx.<String>top().handler(handlers.clock()).handler(handlers.accounts())
        .handle(both(handlers, transactions, from, to, first, second)));
  }

  static <R extends Accounts & Clock> Comp<String, R> both(Handlers handlers, Transactions transactions,
                                                           String from, String to, long first, long second) {
    Comp<Optional<Receipt>, R> one =
        Fx.<R, Optional<Receipt>>row().handler(handlers.optional())
            .handle(transactions.transactional(Payments.pay(from, to, first)));
    Comp<Optional<Receipt>, R> other = Fx.<R, Optional<Receipt>>row().handler(handlers.optional())
        .handle(transactions.transactional(Payments.payToClosed(from, to, second)));
    return one.flatMap(a -> other.map(b -> said(a) + ", " + said(b)));
  }

  /**
   * A use case that waits, in the method's transaction: under blocking() the thread that runs the program waits,
   * and what Spring bound to it — the transaction — is there when the program goes on. What was written before the
   * wait and what fails after it are one transaction. On a virtual thread the wait holds no thread of the platform.
   */
  @Transactional
  public Receipt payConfirmed(String from, String to, long amount, Work<Boolean> confirmation) {
    return run(Fx.<Receipt>top().handler(blocking()).handler(handlers.refusing()).handler(handlers.clock())
        .handler(handlers.accounts()).handle(Payments.payConfirmed(from, to, amount, confirmation)));
  }

  /**
   * The same question with no thread waiting: a future, which a controller may return. After the wait the program
   * is on another thread, where nothing Spring bound to the request's thread is — so the method is not
   * transactional: the part that writes has a transaction of its own, begun and ended on that thread, and no wait
   * inside it. Which thread is said here: goingOn(executor) — Spring's executor, not the thread of the client that
   * ended the work, which is not ours to keep at a database.
   */
  public CompletableFuture<Receipt> payLater(String from, String to, long amount, Work<Boolean> confirmation) {
    return future(Fx.<Async, Receipt>row().handler(goingOn(executor)).handler(handlers.refusing())
        .handler(handlers.clock()).handler(handlers.accounts())
        .handle(later(transactions, from, to, amount, confirmation)), audit::record);
  }

  static <R extends Accounts & Clock & Refuse & Async> Comp<Receipt, R> later(
      Transactions transactions, String from, String to, long amount, Work<Boolean> confirmation) {
    return Payments.<R>confirmed(confirmation)
        .flatMap(ok -> transactions.transactional(Payments.pay(from, to, amount)));
  }

  /**
   * Spring's own way to run a method elsewhere: @Async puts the call on its executor, and there the use case is
   * an ordinary one — one thread from beginning to end, the wait included, in that thread's transaction. (The
   * annotation is named in full: in this file `Async` is okay-tiny's effect.)
   */
  @org.springframework.scheduling.annotation.Async
  @Transactional
  public CompletableFuture<Receipt> payInTheBackground(String from, String to, long amount,
                                                       Work<Boolean> confirmation) {
    return CompletableFuture.completedFuture(run(Fx.<Receipt>top().handler(blocking())
        .handler(handlers.refusing()).handler(handlers.clock()).handler(handlers.accounts())
        .handle(Payments.payConfirmed(from, to, amount, confirmation))));
  }

  /**
   * What a use case tells of is published as Spring's events: the handler of `Events` is the publisher. Who
   * listens, and when — at once, or after the commit — is Spring's to say, with its own annotations.
   */
  @Transactional
  public Receipt payAndTell(String from, String to, long amount, boolean fails) {
    return run(Fx.<Receipt>top().handler(handlers.refusing()).handler(handlers.clock()).handler(handlers.accounts())
        .handler(Events.emit.to(events::publishEvent))
        .handle(fails ? Payments.tellAndFail(from, to, amount) : Payments.payAndTell(from, to, amount)));
  }

  private static String said(Optional<Receipt> receipt) {
    return receipt.isPresent() ? "paid" : "refused";
  }
}
