package okay.tiny;

import static okay.tiny.Fx.*;

import java.util.concurrent.TimeUnit;
import okay.tiny.Control.Hole;
import okay.tiny.Fx.Comp;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OperationsPerInvocation;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Warmup;

/**
 * Control against Comp: a chain of binds made and run, a loop that calls itself, each beside the same written on
 * Comp; and printf of two holes. ns a bind (a turn), and ns a printf.
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations = 4, time = 1)
@Measurement(iterations = 6, time = 1)
@Fork(1)
public class ControlBench {
  static final int N = 1_000;

  @Benchmark
  @OperationsPerInvocation(N)
  public int controlChain() {
    Control<Integer, Integer, Integer, Object> c = Control.pure(0);
    for (int i = 0; i < N; i++) c = c.flatMap(x -> Control.pure(x + 1));
    return run(Control.reset(c));
  }

  @Benchmark
  @OperationsPerInvocation(N)
  public int compChain() {
    Comp<Integer, Object> c = pure(0);
    for (int i = 0; i < N; i++) c = c.flatMap(x -> pure(x + 1));
    return run(c);
  }

  static Control<Integer, Integer, Integer, Object> countdown(int n, int acc) {
    return n == 0 ? Control.pure(acc)
        : Control.<Integer, Integer, Object>pure(n).flatMap(x -> countdown(x - 1, acc + 1));
  }

  static Comp<Integer, Object> countdownComp(int n, int acc) {
    return n == 0 ? pure(acc) : Fx.<Integer, Object>pure(n).flatMap(x -> countdownComp(x - 1, acc + 1));
  }

  @Benchmark
  @OperationsPerInvocation(N)
  public int controlLoop() { return run(Control.reset(countdown(N, 0))); }

  @Benchmark
  @OperationsPerInvocation(N)
  public int compLoop() { return run(countdownComp(N, 0)); }

  static <R> Control<String, String, Hole<Integer, Hole<String, String, R>, R>, R> format() {
    return Control.bind(Control.hole((Integer n) -> "" + n), (String n) ->
        Control.bind(Control.hole((String s) -> s), (String s) -> Control.pure(n + " is " + s)));
  }

  @Benchmark
  public String printf() {
    return run(Control.reset(ControlBench.<Object>format()).flatMap(f -> f.fill(42)).flatMap(g -> g.fill("x")));
  }
}
