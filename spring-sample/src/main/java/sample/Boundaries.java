package sample;

import okay.tiny.Async;
import okay.tiny.Boundary;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import sample.Payments.Accounts;
import sample.Payments.Clock;
import sample.Payments.Refuse;
import sample.Payments.Who;

/**
 * The handlers of the service, put once — as beans. A use case's method then runs a program in a line,
 * `ledger.run(Payments.pay(from, to, amount))`, and javac checks both ends: here, that every effect a row names
 * has its handler; at the call, that the program asks nothing the row does not name.
 */
@Configuration
public class Boundaries {
  /** What a use case of the ledger may ask. */
  public static final class Ledger<V extends Accounts & Clock & Refuse> extends Boundary.Named<V> {
    Ledger(Boundary.Fixed<? extends V> handlers) { super(handlers); }
  }

  /** The same, and it may wait: under `run` the thread waits with it, under `future` none does. */
  public static final class WaitingLedger<V extends Accounts & Clock & Refuse & Async> extends Boundary.Named<V> {
    WaitingLedger(Boundary.Fixed<? extends V> handlers) { super(handlers); }
  }

  @Bean
  Ledger<?> ledger(Handlers handlers) {
    return Boundary.top().handler(handlers::refusing).handler(handlers::clock).handler(handlers::accounts)
        .as(Ledger::new);
  }

  @Bean
  WaitingLedger<?> waitingLedger(Handlers handlers) {
    return Boundary.top().handler(Async.waits).handler(handlers::refusing).handler(handlers::clock)
        .handler(handlers::accounts).as(WaitingLedger::new);
  }

  /** And it may ask who is signed in. */
  public static final class SignedLedger<V extends Accounts & Clock & Refuse & Async & Who>
      extends Boundary.Named<V> {
    SignedLedger(Boundary.Fixed<? extends V> handlers) { super(handlers); }
  }

  @Bean
  SignedLedger<?> signedLedger(Handlers handlers) {
    return Boundary.top().handler(Async.waits).handler(SignedPayments::who).handler(handlers::refusing)
        .handler(handlers::clock).handler(handlers::accounts).as(SignedLedger::new);
  }
}
