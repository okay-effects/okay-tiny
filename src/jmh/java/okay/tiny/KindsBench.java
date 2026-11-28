package okay.tiny;

import static okay.tiny.Fx.*;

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
 * A program of many kinds of operation. StateBench asks one kind in a loop, and whatever the machine calls on an
 * operation is then a call of one class, which the JIT makes none; here it is a call of eight. ns an operation.
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@OperationsPerInvocation(KindsBench.N)
@Warmup(iterations = 4, time = 1)
@Measurement(iterations = 6, time = 1)
@Fork(1)
public class KindsBench {
  static final int N = 10_000;

  sealed interface Kinds {
    record A(long n) implements Kinds, Op<Long, Kinds> {}
    record B(long n) implements Kinds, Op<Long, Kinds> {}
    record C(long n) implements Kinds, Op<Long, Kinds> {}
    record D(long n) implements Kinds, Op<Long, Kinds> {}
    record E(long n) implements Kinds, Op<Long, Kinds> {}
    record F(long n) implements Kinds, Op<Long, Kinds> {}
    record G(long n) implements Kinds, Op<Long, Kinds> {}
    record H(long n) implements Kinds, Op<Long, Kinds> {}
  }

  static Op<Long, Kinds> kind(int i) {
    return switch (i & 7) {
      case 0 -> new Kinds.A(1);
      case 1 -> new Kinds.B(1);
      case 2 -> new Kinds.C(1);
      case 3 -> new Kinds.D(1);
      case 4 -> new Kinds.E(1);
      case 5 -> new Kinds.F(1);
      case 6 -> new Kinds.G(1);
      default -> new Kinds.H(1);
    };
  }

  static <R extends Kinds> Comp<Long, R> asks(int left, long sum, int kinds) {
    return left == 0 ? pure(sum)
        : Fx.<Long, Kinds, R>perform(kind(left % kinds)).flatMap(n -> asks(left - 1, sum + n, kinds));
  }

  static <B, R> Handler<Kinds, B, B, R> answering() {
    return handling(Kinds.class, op -> switch (op) {
      case Kinds.A a -> answer(a, a.n());
      case Kinds.B b -> answer(b, b.n());
      case Kinds.C c -> answer(c, c.n());
      case Kinds.D d -> answer(d, d.n());
      case Kinds.E e -> answer(e, e.n());
      case Kinds.F f -> answer(f, f.n());
      case Kinds.G g -> answer(g, g.n());
      case Kinds.H h -> answer(h, h.n());
    });
  }

  @Benchmark public Object oneKind() { return run(Fx.<Long>top().handler(answering()).handle(asks(N, 0, 1))); }

  @Benchmark public Object twoKinds() { return run(Fx.<Long>top().handler(answering()).handle(asks(N, 0, 2))); }

  @Benchmark public Object eightKinds() { return run(Fx.<Long>top().handler(answering()).handle(asks(N, 0, 8))); }

  /** The same eight kinds, their handler the outermost of seven: it is looked for past six others. */
  @Benchmark public Object eightKindsOutermostOfSeven() {
    return run(Fx.<Long>top().handler(answering()).handler(Shop.clockAt(2)).handler(Shop.first())
        .handler(Shop.stock(java.util.Map.of())).handler(Shop.priced()).handler(Shop.clockAt(1))
        .handler(Shop.counting())
        .handle(asks(N, 0, 8)));
  }

  static <R extends Kinds & Shop.Clock & Shop.Counter> Comp<Long, R> three(int left, long sum) {
    if (left == 0) return pure(sum);
    return switch (left % 3) {
      case 0 -> Fx.<Long, Kinds, R>perform(new Kinds.A(1)).flatMap(n -> three(left - 1, sum + n));
      case 1 -> Fx.<Long, Shop.Clock, R>perform(new Shop.Clock.Now()).flatMap(n -> three(left - 1, sum + n));
      default -> Fx.<Integer, Shop.Counter, R>perform(new Shop.Counter.Next()).flatMap(n -> three(left - 1, sum + 1));
    };
  }

  /** Three effects asked in turn, their handlers seven, five and three deep: each is looked for past others. */
  @Benchmark public Object threeEffectsDeep() {
    return run(Fx.<Long>top().handler(answering()).handler(Shop.first()).handler(Shop.clockAt(1))
        .handler(Shop.stock(java.util.Map.of())).handler(Shop.counting()).handler(Shop.priced()).handler(Shop.first())
        .handle(three(N, 0)));
  }

  // ---- many kinds of NODE: what the machine does for each is chosen by a switch over nine of them

  static Comp<Long, Object> putOff(int left, long sum) {
    return left == 0 ? pure(sum) : defer(() -> putOff(left - 1, sum + 1));
  }

  /** A call put off and nothing else: the last of the nine. */
  @Benchmark public Object callsPutOff() { return run(putOff(N, 0)); }

  static <R extends Kinds> Comp<Long, R> nodes(int left, long sum) {
    if (left == 0) return pure(sum);
    return switch (left & 3) {
      case 0 -> Fx.<Long, Kinds, R>perform(new Kinds.A(1)).flatMap(n -> nodes(left - 1, sum + n));
      case 1 -> Fx.<Long, R>pure(1L).map(n -> n + sum).flatMap(n -> nodes(left - 1, n));
      case 2 -> defer(() -> nodes(left - 1, sum + 1));
      default -> Fx.<Long, Kinds, R>perform(new Kinds.B(1)).map(n -> n + sum).flatMap(n -> nodes(left - 1, n));
    };
  }

  /** An operation, a value, a call put off, an operation with a map, in turn: nodes of every usual kind. */
  @Benchmark public Object nodesOfManyKinds() { return run(Fx.<Long>top().handler(answering()).handle(nodes(N, 0))); }

  // ---- a handler put around a small part again and again, as a try around every item is

  interface Miss { Std.Fail<String, Miss> fail = Std.Fail.of(Miss.class); }

  static <R extends Kinds & Miss> Comp<Long, R> item(int i) {
    return (i & 15) == 0 ? Miss.fail.with("none") : perform(new Kinds.A(1));
  }

  static <R extends Kinds> Comp<Long, R> tried(int left, long sum) {
    return left == 0 ? pure(sum)
        : Fx.<R, java.util.Optional<Long>>row().handler(Miss.fail.option()).handle(KindsBench.item(left))
            .flatMap(got -> tried(left - 1, sum + got.orElse(0L)));
  }

  /** Each item under a handler of its own, which one in sixteen leaves: a part more a turn. */
  @Benchmark public Object aHandlerAroundEveryItem() {
    return run(Fx.<Long>top().handler(answering()).handle(tried(N, 0)));
  }
}
