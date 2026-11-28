package okay.tiny.direct;

import static okay.tiny.Fx.*;
import static okay.tiny.Std.*;
import static okay.tiny.direct.Do.$;

import java.util.ArrayList;
import java.util.List;

/** Programs in direct style: each is compiled by the plugin, and DirectTest runs it. */
final class Programs {
  private Programs() {}

  interface Count { State<Integer, Count> state = State.of(Count.class); }

  interface Steps { State<Long, Steps> state = State.of(Steps.class); }

  interface Log { Emit<String, Log> emit = Emit.of(Log.class); }

  sealed interface Stock {
    record Reserve(String sku, int qty) implements Stock, Op<Boolean, Stock> {}
    record Price(String sku) implements Stock, Op<Integer, Stock> {}
  }

  sealed interface Refusal {
    record Invalid(String what) implements Refusal, Op<Void, Refusal> {}
  }

  record Line(String sku, int qty) {}

  record Order(List<String> skus, int total) {}

  /** A declaration, a for-each with an if in it, a return of a value. */
  @Direct
  static <R extends Stock & Refusal> Comp<Order, R> place(List<Line> lines) {
    if (lines.isEmpty()) $(perform(new Refusal.Invalid("an empty cart")));
    for (Line line : lines) {
      boolean reserved = $(perform(new Stock.Reserve(line.sku(), line.qty())));
      if (!reserved) $(perform(new Refusal.Invalid(line.sku())));
    }
    List<Integer> prices = $(collect(lines, line -> perform(new Stock.Price(line.sku()))));
    int total = 0;                              // what follows the last $ is plain Java: a variable may change
    for (int i = 0; i < lines.size(); i++) total += prices.get(i) * lines.get(i).qty();
    return pure(new Order(lines.stream().map(Line::sku).toList(), total));
  }

  /** Two $ in one expression, in the order written; a state with no types said. */
  @Direct
  static <R extends Count & Log> Comp<Integer, R> counted(String word) {
    $(Log.emit.tell("counting " + word));
    Integer before = $(Count.state.get());
    $(Count.state.put(before + word.length()));
    int twice = $(Count.state.get()) + $(Count.state.get());
    return pure(twice);
  }

  /** A break and a continue of a loop inside a for-each are that loop's, and a break of a switch its own. */
  @Direct
  static <R extends Log> Comp<Integer, R> loopsInside(List<Integer> items) {
    int[] sum = {0};
    for (Integer item : items) {
      for (int i = 0; i < 10; i++) {
        if (i % 2 == 0) continue;
        if (i > item) break;
        sum[0] += i;
      }
      switch (item) {
        case 1:
          sum[0] += 100;
          break;
        default:
          sum[0] += 1000;
      }
      $(Log.emit.tell("item " + item));
    }
    return pure(sum[0]);
  }

  static final int now = 100;

  /**
   * Branches that may end the method, one after another: what follows each is there once, and a name a branch
   * declares — now — is not in force in it: there it is the field.
   */
  @Direct
  static <R extends Count> Comp<Integer, R> early(int limit) {
    if (limit > 0) {
      Integer now = $(Count.state.get());
      if (now > limit) return pure(-1);
    }
    if (limit > 1) {
      Integer now = $(Count.state.get());
      if (now > limit * 2) return pure(-2);
      $(Count.state.put(now + 1));
    }
    Integer state = $(Count.state.get());
    return pure(now + state);
  }

  /** A branch that ends the method, and one that goes on. */
  @Direct
  static <R extends Count & Log> Comp<String, R> branches(int n) {
    if (n < 0) {
      $(Log.emit.tell("negative"));
      return pure("refused");
    } else if (n == 0) {
      $(Log.emit.tell("zero"));
    } else {
      $(Count.state.put(n));
    }
    Integer now = $(Count.state.get());
    return pure("state " + now);
  }

  /** Calls in the tail, between two methods: no stack, no heap. */
  @Direct
  static <R extends Steps> Comp<Boolean, R> even(long n) {
    if (n == 0) return pure(true);
    $(Programs.<R>bump());
    return odd(n - 1);
  }

  @Direct
  static <R extends Steps> Comp<Boolean, R> odd(long n) {
    if (n == 0) return pure(false);
    $(Programs.<R>bump());
    return even(n - 1);
  }

  static <R extends Steps> Comp<Void, R> bump() { return Steps.state.update(count -> count + 1); }

  /** try-finally is ensuring; a block; a value that is not used. */
  @Direct
  static <R extends Refusal> Comp<String, R> closing(List<String> log, boolean refuse) {
    try {
      log.add("opened");
      {
        if (refuse) $(perform(new Refusal.Invalid("no")));
      }
      log.add("used");
    } finally {
      log.add("closed");
    }
    return pure("done");
  }

  /** Every way: a $ under a handler that goes on with the rest twice. */
  @Direct
  static <R extends Choice> Comp<String, R> pairs() {
    String letter = $(choose(List.of("a", "b")));
    int digit = $(choose(List.of(1, 2)));
    return pure(letter + digit);
  }

  /** Nothing is run when the program is made. */
  @Direct
  static <R> Comp<Integer, R> lazy(List<String> log) {
    log.add("run");
    return pure(1);
  }
}
