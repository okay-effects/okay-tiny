package sample;

import static okay.tiny.Async.await;
import static okay.tiny.Fx.*;

import okay.tiny.Async;
import okay.tiny.Async.Work;
import okay.tiny.Fx.Comp;
import okay.tiny.Fx.Op;

/** The business logic: programs over declared effects. Nothing of Spring is known here. */
public final class Payments {
  private Payments() {}

  public sealed interface Accounts {
    record Balance(String account) implements Accounts, Op<Long, Accounts> {}
    record Move(String from, String to, long amount) implements Accounts, Op<Void, Accounts> {}
  }
  public sealed interface Clock {
    record Now() implements Clock, Op<Long, Clock> {}
  }
  public sealed interface Refuse {
    record Because(String why) implements Refuse, Op<Void, Refuse> {}
  }

  public sealed interface Who {
    record Current() implements Who, Op<String, Who> {}
  }

  public record Receipt(String from, String to, long amount, long at) {}

  static <R extends Refuse> Comp<Void, R> require(boolean holds, String why) {
    return holds ? pure(null) : perform(new Refuse.Because(why));
  }

  public static <R extends Accounts & Clock & Refuse> Comp<Receipt, R> pay(String from, String to, long amount) {
    return require(amount > 0, "amount")
        .flatMap(ok -> perform(new Accounts.Balance(from)))
        .flatMap(balance -> require(balance >= amount, "insufficient funds"))
        .flatMap(ok -> perform(new Accounts.Move(from, to, amount)))
        .flatMap(moved -> perform(new Clock.Now()))
        .map(at -> new Receipt(from, to, amount, at));
  }

  /** A use case that fails after it has written: the money is moved, and then the receiver is found to be closed. */
  public static <R extends Accounts & Clock & Refuse> Comp<Receipt, R> payToClosed(String from, String to,
                                                                                  long amount) {
    return perform(new Accounts.Move(from, to, amount))
        .flatMap(moved -> require(false, "the account " + to + " is closed"))
        .flatMap(never -> perform(new Clock.Now()))
        .map(at -> new Receipt(from, to, amount, at));
  }

  /**
   * A use case that waits in the middle: the money is moved, the receiver's bank is asked to confirm — a call that
   * ends later — and unconfirmed, the payment is refused. What waiting means is the handler's.
   */
  public static <R extends Accounts & Clock & Refuse & Async> Comp<Receipt, R> payConfirmed(
      String from, String to, long amount, Work<Boolean> confirmation) {
    return perform(new Accounts.Move(from, to, amount))
        .flatMap(moved -> await(confirmation))
        .flatMap(confirmed -> require(confirmed, "the payment was not confirmed"))
        .flatMap(ok -> perform(new Clock.Now()))
        .map(at -> new Receipt(from, to, amount, at));
  }

  /** The same question asked first: nothing is written until it is answered. */
  public static <R extends Refuse & Async> Comp<Void, R> confirmed(Work<Boolean> confirmation) {
    return await(confirmation).flatMap(confirmed -> require(confirmed, "the payment was not confirmed"));
  }

  /** A payment that waits to be confirmed, and is signed by who makes it — asked AFTER the wait. */
  public static <R extends Accounts & Clock & Refuse & Async & Who> Comp<String, R> signed(
      String from, String to, long amount, Work<Boolean> confirmation) {
    return Payments.<R>confirmed(confirmation)
        .flatMap(ok -> perform(new Who.Current()))
        .flatMap(who -> Payments.<R>pay(from, to, amount).map(receipt -> who + " paid " + receipt.amount()));
  }
}
