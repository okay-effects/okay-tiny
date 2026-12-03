package okay.tiny.spring;

import static okay.tiny.Fx.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationHandler;
import io.micrometer.observation.ObservationRegistry;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import okay.tiny.Has;
import okay.tiny.Fx;
import org.junit.jupiter.api.Test;
import org.springframework.cache.Cache;
import org.springframework.cache.concurrent.ConcurrentMapCache;

/** A cache and a timer on a whole effect: handlers that ask every operation again, outside. */
class EachTest {
  sealed interface Accounts {
    record Balance(String account) implements Accounts, Op<Long, Accounts> {}
    record Move(String from, String to, long amount) implements Accounts, Op<Void, Accounts> {}
    record Closed(String account) implements Accounts, Op<String, Accounts> {}       // answered with null
  }

  /** The handler that answers — a database, here a map — and what it was asked. */
  static final class Bank {
    final Map<String, Long> balances = new HashMap<>(Map.of("ann", 100L, "bob", 0L));
    final List<Accounts> asked = new ArrayList<>();

    <B, R> Handler<Accounts, B, B, R> accounts() {
      return handling(Accounts.class, op -> {
        asked.add(op);
        return switch (op) {
          case Accounts.Balance balance -> answer(balance, balances.get(balance.account()));
          case Accounts.Move move -> {
            if (move.amount() < 0) throw new IllegalArgumentException("a negative amount");
            balances.merge(move.from(), -move.amount(), Long::sum);
            balances.merge(move.to(), move.amount(), Long::sum);
            yield answer(move, null);
          }
          case Accounts.Closed closed -> answer(closed, null);
        };
      });
    }
  }

  static <R extends Accounts> Comp<List<Long>, R> twiceThenMoveThenAgain() {
    return perform(new Accounts.Balance("ann")).flatMap(first ->
        perform(new Accounts.Balance("ann")).flatMap(second ->
            perform(new Accounts.Move("ann", "bob", 30)).flatMap(moved ->
                perform(new Accounts.Balance("ann")).map(third -> List.of(first, second, third)))));
  }

  @Test
  void aReadAskedAgainIsAnsweredFromTheCacheAndAWriteClearsIt() {
    Bank bank = new Bank();
    Cache cache = new ConcurrentMapCache("accounts");
    List<Long> balances = run(Has.<List<Long>>top().then(at -> putAccounts(at, bank.accounts()))
        .then(at -> putAccounts(at, Cached.by(cache, Accounts.class, op -> op instanceof Accounts.Balance)))
        .handle(twiceThenMoveThenAgain()));
    assertEquals(List.of(100L, 100L, 70L), balances);
    // the second balance was not asked of the bank; the one after the move was
    assertEquals(List.of(new Accounts.Balance("ann"), new Accounts.Move("ann", "bob", 30),
        new Accounts.Balance("ann")), bank.asked);

    // the cache is Spring's, and outlives a run: the next use case is answered from it
    bank.asked.clear();
    assertEquals(70L, run(Has.<Long>top().then(at -> putAccounts(at, bank.accounts()))
        .then(at -> putAccounts(at, Cached.by(cache, Accounts.class, op -> op instanceof Accounts.Balance)))
        .handle(perform(new Accounts.Balance("ann")))));
    assertEquals(List.of(), bank.asked);
  }

  /** An answer of null is cached as any other: asked once. */
  @Test
  void anAnswerOfNullIsCached() {
    Bank bank = new Bank();
    Cache cache = new ConcurrentMapCache("accounts");
    Comp<String, Accounts> twice = perform(new Accounts.Closed("ann"))
        .flatMap(first -> perform(new Accounts.Closed("ann")));
    assertEquals(null, run(Has.<String>top().then(at -> putAccounts(at, bank.accounts()))
        .then(at -> putAccounts(at, Cached.by(cache, Accounts.class, op -> op instanceof Accounts.Closed)))
        .handle(twice)));
    assertEquals(1, bank.asked.size());
  }

  @Test
  void everyOperationOfAnEffectIsTimed() {
    Bank bank = new Bank();
    SimpleMeterRegistry registry = new SimpleMeterRegistry();
    run(Has.<List<Long>>top().then(at -> putAccounts(at, bank.accounts()))
        .then(at -> putAccounts(at, Seen.timed(registry, Accounts.class)))
        .handle(twiceThenMoveThenAgain()));
    assertEquals(3, registry.timer("okay.tiny.operation", "effect", "Accounts", "operation", "Balance").count());
    assertEquals(1, registry.timer("okay.tiny.operation", "effect", "Accounts", "operation", "Move").count());

    // an operation whose handler throws is timed too, and the exception is thrown as it is
    assertThrows(IllegalArgumentException.class, () -> run(Has.<Void>top().then(at -> putAccounts(at, bank.accounts()))
        .then(at -> putAccounts(at, Seen.timed(registry, Accounts.class)))
        .handle(perform(new Accounts.Move("ann", "bob", -1)))));
    assertEquals(2, registry.timer("okay.tiny.operation", "effect", "Accounts", "operation", "Move").count());
  }

  /** An observation is what Spring Boot makes metrics and traces of: one for each operation, with how it ended. */
  @Test
  void everyOperationOfAnEffectIsAnObservation() {
    Bank bank = new Bank();
    List<String> stopped = new ArrayList<>();
    ObservationRegistry registry = ObservationRegistry.create();
    registry.observationConfig().observationHandler(new ObservationHandler<Observation.Context>() {
      @Override public boolean supportsContext(Observation.Context context) { return true; }

      @Override public void onStop(Observation.Context context) {
        stopped.add(context.getContextualName() + " " + context.getLowCardinalityKeyValue("outcome").getValue());
      }
    });
    run(Has.<List<Long>>top().then(at -> putAccounts(at, bank.accounts()))
        .then(at -> putAccounts(at, Seen.observed(registry, Accounts.class)))
        .handle(twiceThenMoveThenAgain()));
    assertEquals(List.of("Accounts.Balance answered", "Accounts.Balance answered", "Accounts.Move answered",
        "Accounts.Balance answered"), stopped);

    stopped.clear();
    assertThrows(IllegalArgumentException.class, () -> run(Has.<Void>top().then(at -> putAccounts(at, bank.accounts()))
        .then(at -> putAccounts(at, Seen.observed(registry, Accounts.class)))
        .handle(perform(new Accounts.Move("ann", "bob", -1)))));
    assertEquals(List.of("Accounts.Move not answered"), stopped);
  }

  /** A write that fails half-way has cleared the cache before it was asked: nothing stale is left behind it. */
  @Test
  void aWriteThatFailsHasClearedTheCache() {
    Bank bank = new Bank();
    Cache cache = new ConcurrentMapCache("accounts");
    assertEquals(100L, run(Has.<Long>top().then(at -> putAccounts(at, bank.accounts()))
        .then(at -> putAccounts(at, Cached.by(cache, Accounts.class, op -> op instanceof Accounts.Balance)))
        .handle(perform(new Accounts.Balance("ann")))));
    assertThrows(IllegalArgumentException.class, () -> run(Has.<Void>top().then(at -> putAccounts(at, bank.accounts()))
        .then(at -> putAccounts(at, Cached.by(cache, Accounts.class, op -> op instanceof Accounts.Balance)))
        .handle(perform(new Accounts.Move("ann", "bob", -1)))));
    assertEquals(null, cache.get(new Accounts.Balance("ann")));
  }

  @SuppressWarnings("unchecked")
  static <R, P, M extends P, X, A, B> Has<R, M, ? extends Accounts, X, B> putAccounts(Has<R, P, M, A, B> in,
      Handler<Accounts, X, A, ? super M> h) {
    return (Has<R, M, ? extends Accounts, X, B>) Has.put(in, h);
  }
}
