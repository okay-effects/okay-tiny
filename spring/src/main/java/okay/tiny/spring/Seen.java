package okay.tiny.spring;

import io.micrometer.core.instrument.MeterRegistry;
import java.util.function.Consumer;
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
}
