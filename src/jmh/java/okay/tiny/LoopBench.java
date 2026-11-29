package okay.tiny;

import static okay.tiny.Fx.*;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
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
 * The loops of Std — forEach, collect, fold, iterate — against the same loop written by hand: one operation an
 * item. ns an item.
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@OperationsPerInvocation(LoopBench.N)
@Warmup(iterations = 4, time = 1)
@Measurement(iterations = 6, time = 1)
@Fork(1)
public class LoopBench {
  static final int N = 10_000;
  static final List<Integer> ITEMS = new ArrayList<>();
  static { for (int i = 0; i < N; i++) ITEMS.add(i); }

  sealed interface Price { record Of(int item) implements Price, Op<Long, Price> {} }

  static <B, R> Handler<Price, B, B, R> prices() {
    return handling(Price.class, op -> switch (op) { case Price.Of of -> answer(of, 1L); });
  }

  static <R extends Price> Comp<Long, R> byHand(int at, long sum) {
    return at == N ? pure(sum)
        : Fx.<Long, Price, R>perform(new Price.Of(ITEMS.get(at))).flatMap(p -> byHand(at + 1, sum + p));
  }

  @Benchmark public Object byHand() { return run(Fx.<Long>top().handler(prices()).handle(byHand(0, 0))); }

  @Benchmark public Object forEach() {
    return run(Fx.<Void>top().handler(prices()).handle(Std.forEach(ITEMS, item -> perform(new Price.Of(item)))));
  }

  @Benchmark public Object collect() {
    return run(Fx.<List<Long>>top().handler(prices()).handle(Std.collect(ITEMS, item -> perform(new Price.Of(item)))));
  }

  @Benchmark public Object fold() {
    return run(Fx.<Long>top().handler(prices())
        .handle(Std.fold(ITEMS, 0L, (sum, item) -> perform(new Price.Of(item)).map(p -> sum + p))));
  }

  @Benchmark public Object iterate() {
    return run(Fx.<Long>top().handler(prices())
        .handle(Std.iterate(0L, sum -> sum < N, sum -> perform(new Price.Of(0)).map(p -> sum + p))));
  }

  // ---- the usual small idioms

  interface Count { Std.State<Long, Count> state = Std.State.of(Count.class); }

  static <R extends Count> Comp<Long, R> updated(int left) {
    return left == 0 ? Count.state.get() : Count.state.<R>update(n -> n + 1).flatMap(done -> updated(left - 1));
  }

  /** A state changed by a function of itself, each turn. */
  @Benchmark public Object update() {
    return run(Fx.<Std.Final<Long, Long>>top().handler(Count.state.from(0L)).handle(updated(N)));
  }

  static long changes;

  /** The same under a handler that sees each change: every update is asked again outside, as a get and a put. */
  @Benchmark public Object updateSeen() {
    return run(Fx.<Std.Final<Long, Long>>top().handler(Count.state.from(0L))
        .handler(Count.state.seen((before, after) -> changes += after - before)).handle(updated(N)));
  }

  static Comp<Long, Object> valuesBound(int left, long sum) {
    return left == 0 ? pure(sum) : Fx.<Long, Object>pure(1L).flatMap(one -> valuesBound(left - 1, sum + one));
  }

  /** A value, and a function of it that gives the next program: pure(x).flatMap(f). */
  @Benchmark public Object aValueThenAFunction() { return run(valuesBound(N, 0)); }
}
