package okay.tiny;

import static okay.tiny.Fx.*;

import java.util.concurrent.TimeUnit;
import org.openjdk.jmh.annotations.*;

/**
 * Where a run of HasBench's program goes: making it, the machine alone, two handlers around nothing, one operation of
 * each, the whole. ns a run; with -prof gc, bytes a run (./gradlew jmh -Pbench="PartsBench -prof gc").
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations = 3, time = 1)
@Measurement(iterations = 4, time = 1)
@Fork(1)
@State(Scope.Benchmark)
public class PartsBench {
  interface Count { Std.State<Integer, Count> state = Std.State.of(Count.class); }
  interface Log { Std.Emit<String, Log> emit = Std.Emit.of(Log.class); }

  static <R extends Count & Log> Comp<Integer, R> program() {
    return Count.state.<R>update(n -> n + 1).flatMap(x -> Count.state.<R>get())
        .flatMap(n -> Log.emit.<R>tell("x").map(y -> n));
  }



  @Benchmark public Object make() { return program(); }
  @Benchmark public int pureNoHandler() { return run(pure(1)); }
  @Benchmark public int pureUnderTwo() {
    return run(Fx.<Integer>top().handler(Log.emit.to(s -> {})).handler(Count.state.local(3)).handle(pure(1)));
  }
  @Benchmark public int getOnly() { return run(Count.state.<Count>get(), Count.state.local(3)); }
  @Benchmark public int tellOnly() {
    return run(Log.emit.<Log>tell("x").map(x -> 1), Log.emit.<Integer, Object>to(s -> {}));
  }
  @Benchmark public int full() {
    return run(Fx.<Integer>top().handler(Log.emit.to(s -> {})).handler(Count.state.local(3)).handle(program()));
  }
}
