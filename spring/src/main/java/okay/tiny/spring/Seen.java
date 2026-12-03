package okay.tiny.spring;

import static okay.tiny.Fx.ensuring;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import java.util.function.Consumer;
import okay.tiny.Fx.Comp;
import okay.tiny.Fx.Handler;
import okay.tiny.Fx.Op;
import org.slf4j.Logger;

/**
 * Observers for `run(program, see)`: every operation a use case asks, as it is asked, in a log or in the metrics.
 * An operation is a record, so what is logged is its name and its arguments — `Move[from=ann, to=bob, amount=30]`.
 * Two together: `logged(log).andThen(counted(registry))`.
 */
public final class Seen {
  private Seen() {}

  /** Each operation at DEBUG. */
  public static Consumer<Op<?, ?>> logged(Logger log) {
    return op -> log.debug("{}", op);
  }

  /**
   * Each operation counted: the counter `okay.tiny.operations`, with the tags `effect` and `operation` — the names
   * of the classes, `Accounts` and `Move`; an operation of a template of `Std` has no enclosing effect and is
   * counted under its own name.
   */
  public static Consumer<Op<?, ?>> counted(MeterRegistry registry) {
    return op -> {
      Class<?> operation = op.getClass(), effect = operation.getEnclosingClass();
      registry.counter("okay.tiny.operations", "effect", (effect != null ? effect : operation).getSimpleName(),
          "operation", operation.getSimpleName()).increment();
    };
  }

  /**
   * Each operation of an effect timed, from asked to answered: the timer `okay.tiny.operation`, with the tags
   * `effect` and `operation`. An observer sees an operation only before it is answered; this is a handler, put
   * inside the one that answers — {@code .then(p -> putAccounts(p, handlers.accounts()))
   * .then(p -> putAccounts(p, Seen.timed(registry, Accounts.class)))} — which asks each operation again, outside, and stops the clock when the answer has come
   * or the asking has failed.
   */
  public static <F, B, R extends F> Handler<F, B, B, R> timed(MeterRegistry registry, Class<F> effect) {
    return Each.of(effect, new Each.Around<F>() {
      @Override public <X, Q extends F> Comp<X, Q> around(Op<X, F> op, Comp<X, Q> asked) {
        Timer.Sample started = Timer.start(registry);
        return ensuring(asked, () -> started.stop(registry.timer("okay.tiny.operation",
            "effect", effect.getSimpleName(), "operation", op.getClass().getSimpleName())));
      }
    });
  }

  /**
   * Each operation of an effect as an observation of Micrometer's — what Spring Boot makes its metrics AND its
   * traces of: a timer and a span named `okay.tiny.operation` (`Accounts.Move` in a trace), with `effect`,
   * `operation` and `outcome` — `answered`, or `not answered` where the asking failed or the part was left. Put
   * as `timed` is, inside the handler that answers. The observation is not made the current one: what that
   * handler does is not a child of it — a program may go on on another thread, and a scope is a thread's.
   */
  public static <F, B, R extends F> Handler<F, B, B, R> observed(ObservationRegistry registry, Class<F> effect) {
    return Each.of(effect, new Each.Around<F>() {
      @Override public <X, Q extends F> Comp<X, Q> around(Op<X, F> op, Comp<X, Q> asked) {
        String operation = op.getClass().getSimpleName();
        Observation observation = Observation.createNotStarted("okay.tiny.operation", registry)
            .contextualName(effect.getSimpleName() + "." + operation)
            .lowCardinalityKeyValue("effect", effect.getSimpleName())
            .lowCardinalityKeyValue("operation", operation).start();
        boolean[] answered = {false};
        return ensuring(asked.map(answer -> {
          answered[0] = true;
          return answer;
        }), () -> observation.lowCardinalityKeyValue("outcome", answered[0] ? "answered" : "not answered").stop());
      }
    });
  }
}
