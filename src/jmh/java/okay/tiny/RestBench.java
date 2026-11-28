package okay.tiny;

import static okay.tiny.Fx.*;
import static okay.tiny.Shop.*;

import java.util.List;
import java.util.concurrent.TimeUnit;
import okay.tiny.Fx.Comp;
import okay.tiny.Fx.Handler;
import okay.tiny.Shop.Clock;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OperationsPerInvocation;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Warmup;

/**
 * The rest of a program taken off and gone on with: what StateBench does not measure, where every operation is
 * answered in place. ns for one going on with a rest.
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations = 4, time = 1)
@Measurement(iterations = 6, time = 1)
@Fork(1)
public class RestBench {
  static final int N = 1_000;
  static final int DEPTH = 10;                       // 2^10 ways, 2^11 - 2 rests gone on with

  interface Tick { Std.State<Integer, Tick> state = Std.State.of(Tick.class); }

  static <R extends Clock> Comp<Long, R> ask(int left, long sum) {
    return left == 0 ? pure(sum) : perform(new Clock.Now()).flatMap(t -> ask(left - 1, sum + t));
  }

  /** A clause that does something after its rest has ended: the rest is taken off, and put back. */
  static <R> Handler<Clock, Long, Long, R> after() {
    return handling(Clock.class, op -> switch (op) {
      case Clock.Now now -> on(now, (s, k) -> k.apply(1L, s).map(sum -> sum + 1));
    });
  }

  @Benchmark @OperationsPerInvocation(N) public Object takenOffAndPutBack() {
    return run(Fx.<Long>top().handler(after()).handle(ask(N, 0)));
  }

  /** The same with three handlers inside the one that takes the rest: three parts are made anew each time. */
  @Benchmark @OperationsPerInvocation(N) public Object takenOffWithThreePartsInside() {
    return run(Fx.<Long>top().handler(after()).handler(first()).handler(stock(java.util.Map.of())).handler(priced())
        .handle(ask(N, 0)));
  }

  static <R extends Std.Choice> Comp<Integer, R> ways(int depth, int sum) {
    return depth == 0 ? pure(sum) : Std.<Integer, R>choose(List.of(0, 1)).flatMap(bit -> ways(depth - 1, sum + bit));
  }

  static <R extends Std.Choice & Tick> Comp<Integer, R> waysWithAState(int depth) {
    return depth == 0 ? Tick.state.get()
        : Std.<Integer, R>choose(List.of(0, 1))
            .flatMap(bit -> Tick.state.<R>put(bit).flatMap(put -> waysWithAState(depth - 1)));
  }

  /** Every way of ten choices of two: each rest is gone on with twice. */
  @Benchmark @OperationsPerInvocation((1 << (DEPTH + 1)) - 2) public Object everyWay() {
    return run(Fx.<List<Integer>>top().handler(Std.all()).handle(ways(DEPTH, 0)));
  }

  /** The same with a state inside the choice: a part with its state is made anew for each way. */
  @Benchmark @OperationsPerInvocation((1 << (DEPTH + 1)) - 2) public Object everyWayWithAStateInside() {
    return run(Fx.<List<Std.Final<Integer, Integer>>>top().handler(Std.all()).handler(Tick.state.from(0))
        .handle(waysWithAState(DEPTH)));
  }
}
