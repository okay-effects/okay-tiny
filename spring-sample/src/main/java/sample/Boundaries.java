package sample;

import okay.tiny.Async;
import okay.tiny.Fx.Handler;
import okay.tiny.Has;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import sample.JpaHandlers.Entities;
import sample.Payments.Accounts;
import sample.Payments.Clock;
import sample.Payments.Events;
import sample.Payments.Refuse;
import sample.Payments.Who;

/**
 * The handlers of the service, put once — as beans. A use case's method then runs a program in a line,
 * `ledger.run(Payments.pay(from, to, amount))`, and javac alone checks both ends: here, that every effect a ledger
 * names has its handler; at the call, that the program asks nothing the ledger does not name. Each run makes the
 * handlers anew (Has.Named).
 */
@Configuration
public class Boundaries {
  /** What a use case of the ledger may ask. */
  public static final class Ledger<V extends Accounts & Clock & Refuse> extends Has.Named<V> {
    Ledger(Has.Fixed<? extends V> handlers) { super(handlers); }
  }

  /** The same, and it may wait: under `run` the thread waits with it, under `future` none does. */
  public static final class WaitingLedger<V extends Accounts & Clock & Refuse & Async> extends Has.Named<V> {
    WaitingLedger(Has.Fixed<? extends V> handlers) { super(handlers); }
  }

  /** And it may ask who is signed in. */
  public static final class SignedLedger<V extends Accounts & Clock & Refuse & Async & Who>
      extends Has.Named<V> {
    SignedLedger(Has.Fixed<? extends V> handlers) { super(handlers); }
  }

  @Bean
  Ledger<?> ledger(Handlers handlers) {
    return Has.top().then(p -> Puts.refuse(p, handlers.refusing())).then(p -> Puts.clock(p, handlers.clock()))
        .then(p -> Puts.accounts(p, handlers.accounts())).then(p -> Has.as(p, Ledger::new));
  }

  @Bean
  WaitingLedger<?> waitingLedger(Handlers handlers) {
    return Has.top().then(Async::blocking).then(p -> Puts.refuse(p, handlers.refusing()))
        .then(p -> Puts.clock(p, handlers.clock())).then(p -> Puts.accounts(p, handlers.accounts()))
        .then(p -> Has.as(p, WaitingLedger::new));
  }

  @Bean
  SignedLedger<?> signedLedger(Handlers handlers) {
    return Has.top().then(Async::blocking).then(p -> Puts.who(p, SignedPayments.who()))
        .then(p -> Puts.refuse(p, handlers.refusing())).then(p -> Puts.clock(p, handlers.clock()))
        .then(p -> Puts.accounts(p, handlers.accounts())).then(p -> Has.as(p, SignedLedger::new));
  }

  /** One function an effect, apart from it: puts any handler of it among those of a Has. */
  @SuppressWarnings("unchecked")
  static final class Puts {
    static <R, P, M extends P, X, A, B> Has<R, M, ? extends Accounts, X, B> accounts(Has<R, P, M, A, B> in,
                                                                               Handler<Accounts, X, A, ? super M> h) {
      return (Has<R, M, ? extends Accounts, X, B>) Has.put(in, h);
    }

    static <R, P, M extends P, X, A, B> Has<R, M, ? extends Clock, X, B> clock(Has<R, P, M, A, B> in,
                                                                         Handler<Clock, X, A, ? super M> h) {
      return (Has<R, M, ? extends Clock, X, B>) Has.put(in, h);
    }

    static <R, P, M extends P, X, A, B> Has<R, M, ? extends Refuse, X, B> refuse(Has<R, P, M, A, B> in,
                                                                           Handler<Refuse, X, A, ? super M> h) {
      return (Has<R, M, ? extends Refuse, X, B>) Has.put(in, h);
    }

    static <R, P, M extends P, X, A, B> Has<R, M, ? extends Who, X, B> who(Has<R, P, M, A, B> in,
                                                                     Handler<Who, X, A, ? super M> h) {
      return (Has<R, M, ? extends Who, X, B>) Has.put(in, h);
    }

    static <R, P, M extends P, X, A, B> Has<R, M, ? extends Events, X, B> events(Has<R, P, M, A, B> in,
        Handler<Events, X, A, ? super M> h) {
      return (Has<R, M, ? extends Events, X, B>) Has.put(in, h);
    }

    static <R, P, M extends P, X, A, B> Has<R, M, ? extends Entities, X, B> entities(Has<R, P, M, A, B> in,
        Handler<Entities, X, A, ? super M> h) {
      return (Has<R, M, ? extends Entities, X, B>) Has.put(in, h);
    }
  }
}
