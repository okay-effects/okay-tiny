package sample;

import static okay.tiny.Async.blocking;
import static okay.tiny.Async.future;
import static okay.tiny.Fx.run;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import okay.tiny.Async;
import okay.tiny.Async.Work;
import okay.tiny.Fx;
import okay.tiny.Fx.Comp;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sample.Payments.Accounts;
import sample.Payments.Clock;
import sample.Payments.Receipt;
import sample.Payments.Refuse;

/** The entry points. Callers, the container and the controller see an ordinary service. */
@Service
public class PaymentService {
  private final Handlers handlers;
  private final AuditLog audit;

  public PaymentService(Handlers handlers, AuditLog audit) {
    this.handlers = handlers;
    this.audit = audit;
  }

  /** The whole use case in the method's transaction: a refusal is an exception, and Spring rolls back. */
  @Transactional
  public Receipt pay(String from, String to, long amount) {
    return run(Fx.<Receipt>top().handler(handlers.refusing()).handler(handlers.clock()).handler(handlers.accounts())
        .handle(Payments.pay(from, to, amount)), audit::record);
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
        .handle(both(handlers, from, to, first, second)));
  }

  static <R extends Accounts & Clock> Comp<String, R> both(Handlers handlers, String from, String to, long first,
                                                           long second) {
    Comp<Optional<Receipt>, R> one =
        Fx.<R, Optional<Receipt>>row().handler(handlers.optional())
            .handle(handlers.transactional(Payments.pay(from, to, first)));
    Comp<Optional<Receipt>, R> other = Fx.<R, Optional<Receipt>>row().handler(handlers.optional())
        .handle(handlers.transactional(Payments.payToClosed(from, to, second)));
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
 * is on the thread that ended the work, where nothing Spring bound to the request's thread is — so no
 * @Transactional here: the part that writes has a transaction of its own, begun and ended on that thread, and
 * no wait inside it.
 */
public CompletableFuture<Receipt> payLater(String from, String to, long amount, Work<Boolean> confirmation) {
  return future(Fx.<Async, Receipt>row().handler(handlers.refusing()).handler(handlers.clock())
      .handler(handlers.accounts()).handle(later(handlers, from, to, amount, confirmation)));
}

static <R extends Accounts & Clock & Refuse & Async> Comp<Receipt, R> later(
    Handlers handlers, String from, String to, long amount, Work<Boolean> confirmation) {
  return Payments.<R>confirmed(confirmation)
      .flatMap(ok -> handlers.transactional(Payments.pay(from, to, amount)));
}

private static String said(Optional<Receipt> receipt) {
    return receipt.isPresent() ? "paid" : "refused";
  }
}
