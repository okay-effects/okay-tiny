package sample;

import static okay.tiny.Async.blocking;
import static okay.tiny.Async.future;
import static okay.tiny.Async.goingOn;
import static okay.tiny.Fx.answer;
import static okay.tiny.Fx.handling;
import static okay.tiny.Fx.perform;
import static okay.tiny.Fx.run;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import okay.tiny.Async;
import okay.tiny.Async.Work;
import okay.tiny.Fx;
import okay.tiny.Fx.Comp;
import okay.tiny.Fx.Handler;
import okay.tiny.spring.Transactions;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.concurrent.DelegatingSecurityContextExecutor;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sample.Payments.Accounts;
import sample.Payments.Clock;
import sample.Payments.Refuse;
import sample.Payments.Who;

/**
 * Spring Security with a use case: the method's annotation guards the entry point as it guards any bean's, and who
 * is signed in is an effect, answered from the security context — which is the thread's.
 */
@Service
public class SignedPayments {
  @Configuration
  @EnableMethodSecurity
  static class MethodSecurity {}

  private final Handlers handlers;
  private final Transactions transactions;
  private final Executor executor;

  public SignedPayments(Handlers handlers, Transactions transactions,
                        @Qualifier("applicationTaskExecutor") Executor executor) {
    this.handlers = handlers;
    this.transactions = transactions;
    this.executor = executor;
  }

  /** Who is signed in, where the operation is asked: the security context of the thread the program is on. */
  static <B, R> Handler<Who, B, B, R> who() {
    return handling(Who.class, op -> switch (op) {
      case Who.Current current -> {
        Authentication signedIn = SecurityContextHolder.getContext().getAuthentication();
        yield answer(current, signedIn == null ? "nobody" : signedIn.getName());
      }
    });
  }

  /** The thread waits: after the wait the program is where it was, and so is the security context. */
  @PreAuthorize("hasRole('TELLER')")
  @Transactional
  public String sign(String from, String to, long amount, Work<Boolean> confirmation) {
    return run(Fx.<String>top().handler(blocking()).handler(who()).handler(handlers.refusing())
        .handler(handlers.clock()).handler(handlers.accounts())
        .handle(Payments.signed(from, to, amount, confirmation)));
  }

  /**
   * No thread waits: the program goes on on Spring's executor, and the security context is taken there with it —
   * the one of this call, held by the executor it goes on on.
   */
  @PreAuthorize("hasRole('TELLER')")
  public CompletableFuture<String> signLater(String from, String to, long amount, Work<Boolean> confirmation) {
    return signLaterOn(new DelegatingSecurityContextExecutor(executor, SecurityContextHolder.getContext()),
        from, to, amount, confirmation);
  }

  /** On an executor that carries nothing, who is signed in is not known after the wait. */
  CompletableFuture<String> signLaterOn(Executor on, String from, String to, long amount,
                                        Work<Boolean> confirmation) {
    return future(Fx.<Async, String>row().handler(goingOn(on)).handler(who()).handler(handlers.refusing())
        .handler(handlers.clock()).handler(handlers.accounts())
        .handle(later(transactions, from, to, amount, confirmation)));
  }

  /** The wait, then who, then the payment in a transaction of its own — with no wait inside it. */
  static <R extends Accounts & Clock & Refuse & Async & Who> Comp<String, R> later(
      Transactions transactions, String from, String to, long amount, Work<Boolean> confirmation) {
    return Payments.<R>confirmed(confirmation)
        .flatMap(ok -> perform(new Who.Current()))
        .flatMap(who -> transactions.transactional(Payments.<R>pay(from, to, amount))
            .map(receipt -> who + " paid " + receipt.amount()));
  }
}
