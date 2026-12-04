package okay.tiny;

import static okay.tiny.Fx.*;
import static okay.tiny.Std.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** Choice.stream(): every way, as all() gives them, run only as the stream is read. */
class ChoiceStreamTest {
  interface Count { State<Integer, Count> state = State.of(Count.class); }

  @SuppressWarnings("unchecked")
  static <R, P, M extends P, X, A, B> Has<R, M, ? extends Count, X, B> count(Has<R, P, M, A, B> in,
      Handler<Count, X, A, M> h) {
    return (Has<R, M, ? extends Count, X, B>) Has.put(in, h);
  }

  static Comp<String, Choice> pairs(AtomicInteger ran) {
    return Std.<String, Choice>choose(List.of("a", "b", "c")).flatMap(letter ->
        Std.<Integer, Choice>choose(List.of(1, 2)).map(digit -> {
          ran.incrementAndGet();
          return letter + digit;
        }));
  }

  @Test
  void theSameWaysAsAllInTheSameOrder() {
    List<String> all = run(pairs(new AtomicInteger()), Std.all());
    assertEquals(List.of("a1", "a2", "b1", "b2", "c1", "c2"), all);
    assertEquals(all, run(pairs(new AtomicInteger()), Choice.<String>stream()).toList());
  }

  @Test
  void aWayIsRunOnlyWhenTheStreamGetsToIt() {
    AtomicInteger ran = new AtomicInteger();
    Stream<String> ways = run(pairs(ran), Choice.stream());
    assertEquals(0, ran.get());                        // nothing yet: the program's run has given the stream
    assertEquals(Optional.of("a1"), ways.findFirst());
    assertEquals(1, ran.get());                        // one way, not six
  }

  @Test
  void aHundredThousandOptionsLimitedToThree() {
    AtomicInteger ran = new AtomicInteger();
    List<Integer> options = IntStream.range(0, 100_000).boxed().toList();
    Comp<Integer, Choice> doubled = Std.<Integer, Choice>choose(options).map(n -> {
      ran.incrementAndGet();
      return n * 2;
    });
    assertEquals(List.of(0, 2, 4), run(doubled, Choice.<Integer>stream()).limit(3).toList());
    assertEquals(3, ran.get());
  }

  /** A search: the first answer ends it, where all() would have run every way. */
  static Comp<List<Integer>, Choice> triple(List<Integer> sides, AtomicInteger tried) {
    return Std.<Integer, Choice>choose(sides).flatMap(a -> Std.<Integer, Choice>choose(sides).flatMap(b ->
        Std.<Integer, Choice>choose(sides).flatMap(c -> {
          tried.incrementAndGet();
          return a < b && a * a + b * b == c * c ? pure(List.of(a, b, c))
              : Std.<List<Integer>, Choice>choose(List.of());
        })));
  }

  @Test
  void aSearchEndsAtItsFirstAnswer() {
    List<Integer> sides = IntStream.rangeClosed(1, 20).boxed().toList();
    AtomicInteger lazily = new AtomicInteger();
    assertEquals(Optional.of(List.of(3, 4, 5)), run(triple(sides, lazily), Choice.<List<Integer>>stream()).findFirst());
    AtomicInteger every = new AtomicInteger();
    run(triple(sides, every), Std.all());
    assertEquals(8000, every.get());
    // the ways up to (3, 4, 5) in their order, 2 * 400 + 3 * 20 + 5; the JDK's flatMap may read the rest of the
    // innermost choice it is in (880 on JDK 21), not more
    assertTrue(lazily.get() >= 865 && lazily.get() <= 885, "tried " + lazily.get());
  }

  @Test
  void aStateInsideIsEachWaysOwn() {
    Comp<Stream<String>, Object> ways = Has.<Stream<String>>top().then(p -> choice(p, Choice.stream()))
        .then(p -> count(p, Count.state.local(10)))
        .handle(Count.state.update(n -> n + 1).flatMap(x -> choose(List.of("a", "b")))
            .flatMap(letter -> Count.state.update(n -> n * 2).flatMap(x -> Count.state.get())
                .map(n -> letter + n)));
    assertEquals(List.of("a22", "b22"), run(ways).toList());
  }

  @Test
  void aWayReadToItsEndClosesWhatItOpenedAndOneNotReadOpensNothing() {
    List<String> seen = new ArrayList<>();
    Comp<String, Choice> ways = Std.<String, Choice>choose(List.of("a", "b", "c")).flatMap(letter ->
        ensuring(Fx.<String, Choice>pure(letter).map(x -> {
          seen.add("open " + x);
          return x;
        }), () -> seen.add("close " + letter)));
    assertEquals(List.of("a", "b"), run(ways, Choice.<String>stream()).limit(2).toList());
    assertEquals(List.of("open a", "close a", "open b", "close b"), seen);
  }
}
