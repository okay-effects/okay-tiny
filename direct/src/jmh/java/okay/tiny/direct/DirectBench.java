package okay.tiny.direct;

import static okay.tiny.Fx.*;
import static okay.tiny.direct.Do.$;

import java.util.Optional;
import java.util.concurrent.TimeUnit;
import okay.tiny.Has;
import okay.tiny.Fx;
import okay.tiny.Fx.Comp;
import okay.tiny.Fx.Handler;
import okay.tiny.Fx.Op;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OperationsPerInvocation;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Warmup;

/**
 * Direct style against the same program written by hand: what the plugin's code costs over a chain of flatMap.
 * ns a turn of the loop.
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@OperationsPerInvocation(DirectBench.N)
@Warmup(iterations = 4, time = 1)
@Measurement(iterations = 6, time = 1)
@Fork(1)
public class DirectBench {
  static final int N = 10_000;

  sealed interface Price { record Of(int item) implements Price, Op<Long, Price> {} }

  static <R extends Price> Comp<Long, R> price(int item) { return Fx.<Long, Price, R>perform(new Price.Of(item)); }

  static <B, R> Handler<Price, B, B, R> prices() {
    return handling(Price.class, op -> switch (op) { case Price.Of of -> answer(of, 1L); });
  }

  // ---- a loop, a $ each turn

  @Direct
  static <R extends Price> Comp<Long, R> loopInDirect() {
    long total = 0;
    for (int i = 0; i < N; i++) total += $(DirectBench.<R>price(i));
    return pure(total);
  }

  static <R extends Price> Comp<Long, R> loopByHand(int at, long total) {
    return at == N ? pure(total) : DirectBench.<R>price(at).flatMap(p -> loopByHand(at + 1, total + p));
  }

  @Benchmark public Object loopDirect() { return run(Has.<Long>top().then(at -> Puts.price(at, prices()))
      .handle(loopInDirect())); }

  @Benchmark public Object loopByHand() { return run(Has.<Long>top().then(at -> Puts.price(at, prices()))
      .handle(loopByHand(0, 0))); }

  // ---- a loop with an if, a $ in one branch: a join each turn

  @Direct
  static <R extends Price> Comp<Long, R> branchInDirect() {
    long total = 0;
    for (int i = 0; i < N; i++) {
      if (i % 2 == 0) {
        total += $(DirectBench.<R>price(i));
      } else {
        total -= 1;
      }
    }
    return pure(total);
  }

  static <R extends Price> Comp<Long, R> branchByHand(int at, long total) {
    if (at == N) return pure(total);
    return at % 2 == 0 ? DirectBench.<R>price(at).flatMap(p -> branchByHand(at + 1, total + p))
        : defer(() -> branchByHand(at + 1, total - 1));
  }

  @Benchmark public Object branchDirect() { return run(Has.<Long>top().then(at -> Puts.price(at, prices()))
      .handle(branchInDirect())); }

  @Benchmark public Object branchByHand() {
    return run(Has.<Long>top().then(at -> Puts.price(at, prices())).handle(branchByHand(0, 0)));
  }

  // ---- a method of Optional

  @Direct
  static Optional<Long> optionalInDirect() {
    long total = 0;
    for (int i = 0; i < N; i++) total += $(Optional.of((long) i));
    return Optional.of(total);
  }

  static Optional<Long> optionalWritten() {
    Optional<Long> total = Optional.of(0L);
    for (int i = 0; i < N; i++) {
      long item = i;
      total = total.flatMap(sum -> Optional.of(item).map(value -> sum + value));
    }
    return total;
  }

  @Benchmark public Object optionalDirect() { return optionalInDirect(); }

  @Benchmark public Object optionalByHand() { return optionalWritten(); }
}
