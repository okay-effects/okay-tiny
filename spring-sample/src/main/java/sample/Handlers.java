package sample;

import static okay.tiny.Fx.*;

import java.util.Optional;
import okay.tiny.Fx.Handler;
import sample.Payments.Accounts;
import sample.Payments.Clock;
import sample.Payments.Refuse;

/**
 * What makes the handlers of the service: the one place its resources are reached. An interface, so that a test
 * gives another — handlers that answer in memory — and nothing else changes (`SwappedHandlersTest`).
 */
public interface Handlers {
  /** The accounts: a database. */
  <B, R> Handler<Accounts, B, B, R> accounts();

  /** The time. */
  <B, R> Handler<Clock, B, B, R> clock();

  /** A refusal as the exception the rest of the service already knows. It reaches nothing: the same everywhere. */
  default <B, R> Handler<Refuse, B, B, R> refusing() {
    return handling(Refuse.class, op -> { switch (op) { case Refuse.Because b -> throw new Refused(b.why()); } });
  }

  /** A refusal as a value: the part is left, and gives none. */
  default <A, R> Handler<Refuse, A, Optional<A>, R> optional() {
    return folding(Refuse.class, null, (s, a) -> Optional.of(a), op -> leave(Optional.empty()));
  }
}
