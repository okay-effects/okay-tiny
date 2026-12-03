package okay.tiny.sugar;

import static okay.tiny.Fx.*;
import static okay.tiny.sugar.BankOps.*;
import static okay.tiny.sugar.RefuseOps.*;
import static okay.tiny.sugar.TimeOps.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import okay.tiny.Has;
import okay.tiny.Fx;
import org.junit.jupiter.api.Test;

/** docs/ports-and-adapters.md with the sugar: the effects are written as there, what is around them is generated. */
class PaymentsTest {
  @Effect
  sealed interface Bank {
    record Balance(String account) implements Bank, Op<Long, Bank> {}
    record Move(String from, String to, long amount) implements Bank, Op<Void, Bank> {}
  }

  @Effect
  sealed interface Time {
    record Now() implements Time, Op<Long, Time> {}
  }

  /** an operation with an answer of any type: who asks it does not go on */
  @Effect
  sealed interface Refuse {
    record Because<T>(String why) implements Refuse, Op<T, Refuse> {}
  }

  record Receipt(String from, String to, long amount, long at) {}

  static final class Refused extends RuntimeException {
    private static final long serialVersionUID = 1;
    Refused(String why) { super(why); }
  }

  // ---- the use case: the operations are functions, of any row that has their effect

  static <R extends Refuse> Comp<Void, R> require(boolean holds, String why) {
    return holds ? pure(null) : because(why);
  }

  static <R extends Bank & Time & Refuse> Comp<Receipt, R> pay(String from, String to, long amount) {
    return PaymentsTest.<R>require(amount > 0, "amount")
        .flatMap(ok -> balance(from))
        .flatMap(balance -> require(balance >= amount, "insufficient funds"))
        .flatMap(ok -> move(from, to, amount))
        .flatMap(moved -> now())
        .map(at -> new Receipt(from, to, amount, at));
  }

  // ---- the adapters: plain classes that implement the ports

  static final class Accounts implements BankOps.Port {
    final Map<String, Long> balances = new HashMap<>(Map.of("ann", 80L, "bob", 0L));
    final List<String> moved = new ArrayList<>();
    public long balance(String account) { return balances.get(account); }
    public void move(String from, String to, long amount) {
      balances.merge(from, -amount, Long::sum);
      balances.merge(to, amount, Long::sum);
      moved.add(from + " -> " + to + " " + amount);
    }
  }

  static final RefuseOps.Port THROWING = new RefuseOps.Port() {
    public <T> T because(String why) { throw new Refused(why); }
  };

  static Receipt paid(Accounts accounts, String from, String to, long amount) {
    return run(Has.<Receipt>top()
        .then(at -> BankOps.put(at, BankOps.answeredBy(accounts)))
        .then(at -> TimeOps.put(at, TimeOps.answeredBy(() -> 1700L)))    // a port of one method is a lambda
        .then(at -> RefuseOps.put(at, RefuseOps.answeredBy(THROWING)))
        .handle(pay(from, to, amount)));
  }

  @Test
  void aUseCaseOverPortsThatAreThePlainInterfaces() {
    Accounts accounts = new Accounts();
    assertEquals(new Receipt("ann", "bob", 30, 1700), paid(accounts, "ann", "bob", 30));
    assertEquals(Map.of("ann", 50L, "bob", 30L), accounts.balances);
    assertEquals(List.of("ann -> bob 30"), accounts.moved);
  }

  @Test
  void anOperationOfAnyAnswerIsAGenericMethodOfThePort() {
    Accounts accounts = new Accounts();
    assertEquals("insufficient funds", assertThrows(Refused.class, () -> paid(accounts, "ann", "bob", 500))
        .getMessage());
    assertEquals(List.of(), accounts.moved);
  }

  /** A handler written by hand over the same records: the refusal is a value, and the rest is left. */
  static <R> Handler<Refuse, Receipt, Receipt, R> refusedAsAReceipt() {
    return handling(Refuse.class, op -> switch (op) {
      case Refuse.Because<?> b -> on(b, (s, k) -> pure(new Receipt("refused: " + b.why(), "", 0, -1)));
    });
  }

  @Test
  void aMarkedEffectIsStillAskedAndHandledByHand() {
    Comp<Receipt, Object> program = Has.<Receipt>top()
        .then(at -> RefuseOps.put(at, refusedAsAReceipt()))
        .then(at -> BankOps.put(at, BankOps.answeredBy(new Accounts())))
        .then(at -> TimeOps.put(at, handling(Time.class, op -> switch (op) { case Time.Now now -> answer(now, 5L); })))
        .handle(Fx.<Long, Bank, Bank>perform(new Bank.Balance("ann"))
            .flatMap(balance -> pay("ann", "bob", balance + 1)));
    assertEquals(new Receipt("refused: insufficient funds", "", 0, -1), run(program));
  }
}
