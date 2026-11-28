package okay.tiny.spring;

import static okay.tiny.Fx.handling;
import static okay.tiny.Fx.on;
import static okay.tiny.Fx.perform;

import okay.tiny.Fx.Case;
import okay.tiny.Fx.Comp;
import okay.tiny.Fx.Handler;
import okay.tiny.Fx.Op;

/**
 * A handler of an effect that answers none of its operations itself: each is asked again, outside — where the
 * handler that does answer is — with something done around the asking. It is how a cache and a timer are put on a
 * whole effect in a line, whatever its operations.
 */
final class Each {
  private Each() {}

  /** What is done around an operation asked outside: `asked` is that asking, a program of the operation's answer. */
  interface Around<F> {
    <X, R extends F> Comp<X, R> around(Op<X, F> op, Comp<X, R> asked);
  }

  static <F, B, R extends F> Handler<F, B, B, R> of(Class<F> effect, Around<F> around) {
    return handling(effect, op -> again(operation(op), around));
  }

  /**
   * An operation of the effect F is an `Op<?, F>`: every record of F says so (`implements F, Op<Answer, F>`), and
   * the kernel finds a handler by it. The effect's own type does not — an effect interface has no supertype — so it
   * is said here, once, for all of them.
   */
  @SuppressWarnings("unchecked")
  private static <F> Op<?, F> operation(F op) { return (Op<?, F>) op; }

  private static <X, F, B, R extends F> Case<F, Void, B, R> again(Op<X, F> op, Around<F> around) {
    return on(op, (s, k) -> around.<X, R>around(op, perform(op)).flatMap(answer -> k.apply(answer, s)));
  }
}
