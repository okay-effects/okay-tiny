package okay.tiny.direct;

import static okay.tiny.Fx.*;

import java.util.concurrent.TimeUnit;
import okay.tiny.Has;
import okay.tiny.Fx;
import okay.tiny.Fx.Comp;
import okay.tiny.direct.DirectBench.Price;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OperationsPerInvocation;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Warmup;

/** The loop of DirectBench as the plugin writes it, and that less one thing at a time: where its cost is. */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@OperationsPerInvocation(DirectBench.N)
@Warmup(iterations = 4, time = 1)
@Measurement(iterations = 6, time = 1)
@Fork(1)
public class ShapeBench {
  static final int N = DirectBench.N;

  /** As written by the plugin. */
  static <R extends Price> Comp<Long, R> written() {
    return Fx.<Long, R>defer(() -> {
      final Do.Row<R> row = null;
      final class Join {
        Comp<Long, R> go(int i, long total) {
          if (!(i < N)) return after(total);
          final int ci = i;
          final long ct = total;
          return Do.<Long, Long, R>bindIn(row, DirectBench.<R>price(i), (Long v) -> {
            long t = ct;
            t += v;
            return next(ci, t);
          });
        }
        Comp<Long, R> next(int i, long total) {
          i++;
          return go(i, total);
        }
        Comp<Long, R> after(long total) { return pure(total); }
      }
      return new Join().go(0, 0);
    });
  }

  /** Without next: the step made where the turn ends. */
  static <R extends Price> Comp<Long, R> withoutNext() {
    return Fx.<Long, R>defer(() -> {
      final Do.Row<R> row = null;
      final class Join {
        Comp<Long, R> go(int i, long total) {
          if (!(i < N)) return pure(total);
          final int ci = i;
          final long ct = total;
          return Do.<Long, Long, R>bindIn(row, DirectBench.<R>price(i), (Long v) -> go(ci + 1, ct + v));
        }
      }
      return new Join().go(0, 0);
    });
  }

  /** Without Do.bindIn: Comp.bind. */
  static <R extends Price> Comp<Long, R> withoutBindIn() {
    return Fx.<Long, R>defer(() -> {
      final class Join {
        Comp<Long, R> go(int i, long total) {
          if (!(i < N)) return after(total);
          final int ci = i;
          final long ct = total;
          return Comp.<Long, Long, R>bind(DirectBench.<R>price(i), (Long v) -> {
            long t = ct;
            t += v;
            return next(ci, t);
          });
        }
        Comp<Long, R> next(int i, long total) {
          i++;
          return go(i, total);
        }
        Comp<Long, R> after(long total) { return pure(total); }
      }
      return new Join().go(0, 0);
    });
  }

  /** Its methods static, generic in the row: a lambda holds no object of the loop, and no row. */
  static <R extends Price> Comp<Long, R> staticMethods() {
    return Fx.<Long, R>defer(() -> {
      final class Join {
        static <Q extends Price> Comp<Long, Q> go(int i, long total) {
          if (!(i < N)) return after(total);
          final int ci = i;
          final long ct = total;
          return Do.<Long, Long, Q>bindIn(null, DirectBench.<Q>price(i), (Long v) -> {
            long t = ct;
            t += v;
            return Join.<Q>next(ci, t);
          });
        }
        static <Q extends Price> Comp<Long, Q> next(int i, long total) {
          i++;
          return go(i, total);
        }
        static <Q extends Price> Comp<Long, Q> after(long total) { return pure(total); }
      }
      return Join.<R>go(0, 0);
    });
  }

  @Benchmark public Object staticOnes() {
    return run(Has.<Long>top().then(at -> Puts.price(at, DirectBench.prices())).handle(staticMethods()));
  }

  @Benchmark public Object asWritten() { return run(Has.<Long>top().then(at -> Puts.price(at, DirectBench.prices()))
      .handle(written())); }

  @Benchmark public Object noNext() { return run(Has.<Long>top().then(at -> Puts.price(at, DirectBench.prices()))
      .handle(withoutNext())); }

  @Benchmark public Object noBindIn() { return run(Has.<Long>top().then(at -> Puts.price(at, DirectBench.prices()))
      .handle(withoutBindIn())); }

  @Benchmark public Object byHand() {
    return run(Has.<Long>top().then(at -> Puts.price(at, DirectBench.prices())).handle(DirectBench.loopByHand(0, 0)));
  }
}
