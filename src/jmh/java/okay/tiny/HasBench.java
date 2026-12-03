package okay.tiny;

import static okay.tiny.Fx.*;

import java.util.concurrent.TimeUnit;
import okay.tiny.Std.Emit;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Warmup;

/**
 * A run of a small program under two handlers: kept by Has.Named (the steps done again each run), by one Has made
 * once, and by the chain written for each run. ns a run.
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations = 4, time = 1)
@Measurement(iterations = 6, time = 1)
@Fork(1)
@State(Scope.Benchmark)
@SuppressWarnings("unchecked")
public class HasBench {
  interface Count { Std.State<Integer, Count> state = Std.State.of(Count.class); }
  interface Log { Emit<String, Log> emit = Emit.of(Log.class); }

  static <R, P, M extends P, X, A, B> Has<R, M, ? extends Count, X, B> count(Has<R, P, M, A, B> in,
                                                                       Handler<Count, X, A, ? super M> h) {
    return (Has<R, M, ? extends Count, X, B>) Has.put(in, h);
  }

  static <R, P, M extends P, X, A, B> Has<R, M, ? extends Log, X, B> log(Has<R, P, M, A, B> in,
      Handler<Log, X, A, ? super M> h) {
    return (Has<R, M, ? extends Log, X, B>) Has.put(in, h);
  }

  static final class Kept<V extends Count & Log> extends Has.Named<V> {
    Kept(Has.Fixed<? extends V> handlers) { super(handlers); }
  }

  static <R extends Count & Log> Comp<Integer, R> program() {
    return Count.state.<R>update(n -> n + 1).flatMap(x -> Count.state.<R>get())
        .flatMap(n -> Log.emit.<R>tell("x").map(y -> n));
  }

  final Kept<?> kept = Has.top().then(p -> log(p, Log.emit.to(s -> {}))).then(p -> count(p, Count.state.local(3)))
      .then(p -> Has.as(p, Kept::new));
  /** One Has made once: its precise type is a capture, so it is held by a function that runs with it. */
  final java.util.function.Supplier<Integer> once = madeOnce();

  static java.util.function.Supplier<Integer> madeOnce() {
    var has = Has.<Integer>top().then(p -> log(p, Log.emit.to(s -> {}))).then(p -> count(p, Count.state.local(3)));
    return () -> run(has.handle(program()));
  }

  @Benchmark
  public int named() { return kept.run(program()); }

  @Benchmark
  public int hasMadeOnce() { return once.get(); }

  @Benchmark
  public int chainEachRun() {
    return run(Fx.<Integer>top().handler(Log.emit.to(s -> {})).handler(Count.state.local(3)).handle(program()));
  }
}
