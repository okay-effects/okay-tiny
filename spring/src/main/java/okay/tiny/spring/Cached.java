package okay.tiny.spring;

import static okay.tiny.Fx.pure;

import java.util.Objects;
import java.util.function.Predicate;
import okay.tiny.Fx.Comp;
import okay.tiny.Fx.Handler;
import okay.tiny.Fx.Op;
import org.springframework.cache.Cache;

/**
 * A cache of Spring's on a whole effect. An operation is a record, and so a key as it is: `Balance[account=ann]`
 * asked again is answered from the cache, and the handler that reaches the database is not asked.
 *
 * <pre>{@code
 * .handler(handlers.accounts())                                                    // the one that answers
 * .handler(Cached.by(cache, Accounts.class, op -> op instanceof Accounts.Balance)) // inside it: nearer the program
 * }</pre>
 *
 * <p>`reads` says which operations only read: those are cached. Any other operation of the effect is passed on and,
 * once answered, clears the cache — what it wrote may be what a read gave. So the cache is one of this effect's
 * own. An answer of null is cached as any other.
 */
public final class Cached {
  private Cached() {}

  public static <F, B, R extends F> Handler<F, B, B, R> by(Cache cache, Class<F> effect, Predicate<? super F> reads) {
    Objects.requireNonNull(cache);
    Objects.requireNonNull(reads);
    return Each.of(effect, new Each.Around<F>() {
      @Override public <X, Q extends F> Comp<X, Q> around(Op<X, F> op, Comp<X, Q> asked) {
        if (!reads.test(effect.cast(op))) {
          return asked.map(answer -> {
            cache.clear();
            return answer;
          });
        }
        Cache.ValueWrapper known = cache.get(op);
        if (known != null) return pure(answer(known));
        return asked.map(answer -> {
          cache.put(op, answer);
          return answer;
        });
      }
    });
  }

  /** What the cache holds under an operation is what that operation was answered with: it was put there above. */
  @SuppressWarnings("unchecked")
  private static <X> X answer(Cache.ValueWrapper known) { return (X) known.get(); }
}
