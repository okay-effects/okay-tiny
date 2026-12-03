package okay.tiny.direct;

import static okay.tiny.Fx.*;
import static okay.tiny.Std.*;
import static okay.tiny.direct.Do.$;
import static okay.tiny.direct.Programs.TallyDo.$;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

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

  /** A local that changes after a $, as in any Java method. */
  @Direct
  static <R extends Count> Comp<Integer, R> summed() {
    int sum = 0;
    Integer now = $(Count.state.get());
    sum += now;
    $(Count.state.put(now + 1));
    sum += $(Count.state.get());
    return pure(sum);
  }

  /** A while over what changes: a turn takes no stack. */
  @Direct
  static <R extends Steps> Comp<Long, R> counting(long n) {
    long i = 0, total = 0;
    while (i < n) {
      $(Programs.<R>bump());
      total += i;
      i++;
    }
    return pure(total);
  }

  /** A loop whose turns mostly ask nothing: each is put off, so a million take no stack. */
  @Direct
  static <R extends Steps> Comp<Long, R> countingSome(long n) {
    long i = 0, total = 0;
    while (i < n) {
      if (i % 1000 == 0) $(Programs.<R>bump());
      total += i;
      i++;
    }
    return pure(total);
  }

  /** ?:, && and || with a $ on a side: only the side Java would run is run. */
  @Direct
  static <R extends Count & Log> Comp<String, R> sided(int n) {
    int got = n > 0 ? $(Count.state.get()) + n : -1;
    boolean big = n > 5 && $(Log.emit.tell("asked big")) == null;
    boolean small = n > 5 || $(Count.state.get()) < 100;
    String said = n % 2 == 0 ? "even" : $(Log.emit.tell("odd")) + " odd";
    return pure(got + " " + big + " " + small + " " + said);
  }

  /** A switch expression with a $ in what its cases give: only the case chosen is run. */
  @Direct
  static <R extends Count & Log> Comp<String, R> switched(int n) {
    int got = switch (n) {
      case 0 -> -1;
      case 1 -> $(Count.state.get()) + 10;
      default -> {
        int twice = n * 2;
        yield twice + $(Count.state.get());
      }
    };
    String said = switch (n % 2) {
      case 0: yield "even";
      default: yield $(Log.emit.tell("odd")) + " odd";
    };
    return pure(got + " " + said);
  }

  /** Throws after a $, in a loop, in a branch: a stack trace names these lines. */
  @Direct
  static <R extends Count> Comp<Integer, R> failing(int n) {
    int i = 0;
    while (i < 3) {
      int got = $(Count.state.get());
      if (i == n) throw new IllegalStateException("line of the throw");   // FAILING-THROW
      i += got;
    }
    return pure(i);
  }

  /** try, catch, finally: the first catch that takes it; what a catch throws goes out past the others. */
  @Direct
  static <R extends Count & Log> Comp<String, R> attempted(int n, List<String> closed) {
    try {
      int got = $(Count.state.get());
      if (n == 1) throw new IllegalStateException("one");
      if (n == 2) throw new ArithmeticException("two");
      $(Log.emit.tell("body " + got));
    } catch (IllegalStateException e) {
      $(Log.emit.tell("caught " + e.getMessage()));
    } catch (RuntimeException e) {
      $(Log.emit.tell("runtime " + e.getMessage()));
      throw new UnsupportedOperationException("from the catch");
    } finally {
      closed.add("finally " + n);
    }
    $(Log.emit.tell("after"));
    return pure("done " + n);
  }

  /** A try whose body and catch both return: its program is the method's. */
  @Direct
  static <R extends Count> Comp<Integer, R> parsed(String text) {
    try {
      int base = $(Count.state.get());
      return pure(base + Integer.parseInt(text));
    } catch (NumberFormatException e) {
      $(Count.state.put(-1));
      return pure(-1);
    }
  }

  static String parse(String text, int got) throws java.io.IOException {
    if (text.isEmpty()) throw new java.io.IOException("empty");
    return text + got;
  }

  /** A checked exception, caught: javac checks it as in Java, of the method as written. */
  @Direct
  static <R extends Count> Comp<String, R> readCaught(String text) {
    try {
      int got = $(Count.state.get());
      return pure(parse(text, got));
    } catch (java.io.IOException e) {
      $(Count.state.put(0));
      return pure("unreadable: " + e.getMessage());
    }
  }

  /** A checked exception the method says it throws: it is thrown where the program is run. */
  @Direct
  static <R extends Count> Comp<String, R> readThrown(String text) throws java.io.IOException {
    int got = $(Count.state.get());
    for (int i = 0; i < 2; i++) {
      $(Count.state.put(got + i));
    }
    return pure(parse(text, got));
  }

  /** Found by RandomProgramsTest: && with a $ on both sides, in a catch. */
  @Direct
  static <R extends Count & Log & Choice> Comp<Integer, R> bothSides() {
    try {
    } catch (IllegalStateException e) {
      $(Log.emit.tell("c" + e.getMessage()));
      if ((0 < $(choose(List.of(2, 6)))) && ($(choose(List.of(2, 4))) < 1)) {
      } else {
      }
    }
    return pure(2);
  }

  /** Found by RandomProgramsTest: a local changed after a try with a catch. */
  @Direct
  static <R extends Log> Comp<Integer, R> changedAfterACatch() {
    int x = 2;
    try {
    } catch (IllegalStateException e) {
      $(Log.emit.tell("c" + e.getMessage()));
    }
    x = -1;
    return pure(x);
  }

  /** What a try changes and what follows uses: kept, and given on — from the body, or from a catch. */
  @Direct
  static <R extends Count & Log> Comp<String, R> keptByATry(int n, List<String> closed) {
    int got = 0;
    String said = "none";
    try {
      got = $(Count.state.get());
      if (n == 1) throw new IllegalStateException("one");
      said = "read " + got;
    } catch (IllegalStateException e) {
      got = -1;
      said = "caught " + e.getMessage();
    } finally {
      closed.add("closed " + n);
    }
    $(Log.emit.tell(said));
    return pure(got + " " + said);
  }

  /** A catch of several types: e is what both are. */
  @Direct
  static <R extends Count & Log> Comp<String, R> caughtOfTwo(int n) {
    String said = "none";
    try {
      int got = $(Count.state.get());
      if (n == 1) throw new IllegalStateException("state " + got);
      if (n == 2) throw new ArithmeticException("sum " + got);
    } catch (IllegalStateException | ArithmeticException e) {
      said = e.getClass().getSimpleName() + ": " + e.getMessage();
      $(Log.emit.tell(said));
    }
    return pure(said);
  }

  /** A resource closed as Java closes it: the last first, after the body, under an exception too. */
  record Opened(String name, List<String> log) implements AutoCloseable {
    Opened { log.add("open " + name); }
    @Override public void close() throws java.io.IOException {
      log.add("close " + name);
      if (name.equals("bad")) throw new java.io.IOException("close " + name);
    }
  }

  /** try with resources, a $ in it: closed the last first; a catch and a finally around them. */
  @Direct
  static <R extends Count> Comp<String, R> withResources(int n, List<String> log) {
    String said = "none";
    try (Opened first = new Opened("first", log); Opened second = new Opened(n == 2 ? "bad" : "second", log)) {
      int got = $(Count.state.get());
      if (n == 1) throw new IllegalStateException("one " + got);
      said = first.name() + " " + second.name() + " " + got;
    } catch (IllegalStateException | java.io.IOException e) {
      said = "caught " + e.getMessage() + " " + e.getSuppressed().length;
    } finally {
      log.add("finally");
    }
    return pure(said);
  }

  interface Ctl { Prompt<Integer, Ctl> p = Prompt.of(Ctl.class); }

  /** shift and reset in direct style: the rest up to the reset, as k, gone on with twice. */
  @Direct
  static <R extends Count> Comp<Integer, R> shifted() {
    int base = $(Count.state.get());
    int r = $(reset(Ctl.p, () -> {
      int x = $(Ctl.p.shift(k -> {
        int a = $(k.apply(1));
        int b = $(k.apply(2));
        return pure(a + b);
      }));
      return pure(x * 10 + base);
    }));
    return pure(r);
  }

  /** shift0 and dollar: a body that does not go on leaves past the return clause; one that does, through it. */
  @Direct
  static <R extends Count> Comp<String, R> dollared(boolean leave) {
    int got = $(dollar(Ctl.p, (Integer x) -> pure(x * 2), () -> {
      int y = $(Ctl.p.shift0(k -> leave ? pure(-1) : k.apply(5)));
      return pure(y + 1);
    }));
    return pure("got " + got);
  }

  interface Gen { Prompt<List<Integer>, Gen> p = Prompt.of(Gen.class); }

  /**
   * A generator: each shift0 gives a value out — the body, run where the delimiter was, puts it before what the rest
   * gives — and the loop goes on in k. The part gives Void; the delimiter, a list: dollar's return clause makes one
   * of the end.
   */
  @Direct
  static <R extends Count> Comp<List<Integer>, R> evens(int n) {
    return dollar(Gen.p, (Void end) -> pure(List.of()), () -> {
      for (int i = 0; i < n; i++) {
        int step = $(Count.state.get());
        if (i % step == 0) {
          int given = i;
          $(Gen.p.shift0(k -> {
            List<Integer> rest = $(k.apply(null));
            return pure(Stream.concat(Stream.of(given), rest.stream()).toList());
          }));
        }
      }
      return pure(null);
    });
  }

  /** Monads in direct style: an optional, a list, a stream, a future — each its effect, with a state between. */
  @Direct
  static <R extends okay.tiny.Monads.Maybe & Choice & Count> Comp<String, R> monadsDirect(Optional<String> name) {
    String n = $(name);
    int i = $(List.of(1, 2));
    String letter = $(java.util.stream.Stream.of("a", "b"));
    $(Count.state.update(s -> s + i));
    int s = $(Count.state.get());
    return pure(n + i + letter + ":" + s);
  }

  /** A future in direct style, in a loop: each wait its own. */
  @Direct
  static <R extends okay.tiny.Async> Comp<Integer, R> futuresDirect(
      List<java.util.concurrent.CompletableFuture<Integer>> each) {
    int total = 0;
    for (java.util.concurrent.CompletableFuture<Integer> one : each) total += $(one);
    return pure(total);
  }

  /** A method of Optional: each $ its value; empty, the method gives empty. */
  @Direct
  static Optional<Integer> halfOf(Optional<Integer> given, int times) {
    int x = $(given);
    int total = 0;
    for (int i = 0; i < times; i++) total += x;
    if (total > 100) return Optional.empty();
    return Optional.of(total / 2);
  }

  /** A method of List: the rest gone on with for each. */
  @Direct
  static List<String> pairsOf() {
    int n = $(List.of(1, 2));
    String s = $(List.of("a", "b"));
    return List.of(n + s);
  }

  /** A method of CompletableFuture: each $ a wait, the rest gone on with when it ends. */
  @Direct
  static java.util.concurrent.CompletableFuture<Integer> sumLater(java.util.concurrent.CompletableFuture<Integer> a,
                                                                 java.util.concurrent.CompletableFuture<Integer> b) {
    int x = $(a);
    int y = $(b);
    return java.util.concurrent.CompletableFuture.completedFuture(x + y);
  }

  /** A monad of one's own: a value and a log; static pure and bind. */
  record Writer<A>(A value, List<String> log) implements okay.tiny.Monads.Monadic<A> {
    static <A> Writer<A> pure(A value) { return new Writer<>(value, List.of()); }

    static <A, B> Writer<B> bind(Writer<A> first, java.util.function.Function<A, Writer<B>> next) {
      Writer<B> then = next.apply(first.value());
      List<String> both = new ArrayList<>(first.log());
      both.addAll(then.log());
      return new Writer<>(then.value(), both);
    }

    static Writer<Void> note(String line) { return new Writer<>(null, List.of(line)); }
  }

  /** A method of a monad of one's own, with a loop. */
  @Direct
  static Writer<Integer> written(int n) {
    $(Writer.note("begin"));
    int total = 0;
    for (int i = 1; i <= n; i++) {
      $(Writer.note("add " + i));
      total += i;
    }
    return Writer.pure(total);
  }

  /** A loop of many $ in a method of Optional: no stack. */
  @Direct
  static Optional<Long> sumOf(long n) {
    long total = 0;
    for (long i = 0; i < n; i++) total += $(Optional.of(i));
    return Optional.of(total);
  }

  /** A monad of a library: it knows nothing of okay-tiny, and cannot be made to. A value, and the steps it took. */
  static final class Tally<A> {
    final A value;
    final int steps;
    private Tally(A value, int steps) { this.value = value; this.steps = steps; }
    static <A> Tally<A> of(A value) { return new Tally<>(value, 0); }
    static <A> Tally<A> step(A value) { return new Tally<>(value, 1); }
    <B> Tally<B> then(java.util.function.Function<A, Tally<B>> next) {
      Tally<B> after = next.apply(value);
      return new Tally<>(after.value, steps + after.steps);
    }
    @Override public String toString() { return value + " in " + steps; }
  }

  /** Its adapter for direct style: pure, bind, and its typed $. */
  static final class TallyDo {
    static <A> Tally<A> pure(A value) { return Tally.of(value); }
    static <A, B> Tally<B> bind(Tally<A> first, java.util.function.Function<A, Tally<B>> next) {
      return first.then(next);
    }
    static <A> A $(Tally<A> tally) { throw new IllegalStateException("compiled without the plugin"); }
  }

  /** A method of a monad of a library, by its adapter. */
  @Direct(by = TallyDo.class)
  static Tally<Integer> tallied(int n) {
    int total = 0;
    for (int i = 1; i <= n; i++) {
      if (i % 2 == 0) total += $(Tally.step(i));
      else total += i;
    }
    return Tally.of(total);
  }

  interface Notes { Emit<String, Notes> emit = Emit.of(Notes.class); }

  /** A monad of one's own that is an effect of its own, Notes: a value and the lines noted on the way to it. */
  record Logged<A>(A value, List<String> log) implements okay.tiny.Monads.Effectful<A, Notes> {
    static <A> Logged<A> of(A value) { return new Logged<>(value, List.of()); }

    static Logged<Void> note(String line) { return new Logged<>(null, List.of(line)); }

    @Override public <R extends Notes> Comp<A, R> perform() {
      return forEach(log, line -> Notes.emit.<R>tell(line)).map(done -> value);
    }

    static <A> Logged<A> handle(Comp<A, Notes> program) {
      Told<String, A> told = run(okay.tiny.Has.<Told<String, A>>top().then(at -> Puts.notes(at, Notes.emit.told()))
          .handle(program));
      return new Logged<>(told.value(), told.items());
    }
  }

  /** A method of it: its body a program of Notes, so a long loop of $ takes no stack. */
  @Direct
  static Logged<Integer> noted(int n) {
    int total = 0;
    for (int i = 0; i < n; i++) {
      $(Logged.note(i % 50_000 == 0 ? "at " + i : ""));
      total += 1;
    }
    return Logged.of(total);
  }

  /** In a program of other effects, $ of it is its effect. */
  @Direct
  static <R extends Notes & Count> Comp<Integer, R> notedAndCounted() {
    int got = $(Count.state.get());
    $(Logged.note("got " + got));
    int twice = $(new Logged<>(got * 2, List.of("twice")));
    return pure(twice);
  }

  /** A for(;;) with a continue and a break; a do-while. */
  @Direct
  static <R extends Count & Log> Comp<String, R> jumping(int limit) {
    String seen = "";
    for (int i = 0; ; i++) {
      if (i % 2 == 0) continue;
      $(Log.emit.tell("odd " + i));
      if (i > limit) break;
      seen += i;
    }
    int n = 0;
    do {
      n += $(Count.state.get());
    } while (n < 10);
    return pure(seen + " " + n);
  }

  /** A for-each that leaves the method from inside, and adds up what it is given. */
  @Direct
  static <R extends Count> Comp<Integer, R> firstOver(List<Integer> items) {
    int total = 0;
    for (Integer item : items) {
      Integer now = $(Count.state.get());
      if (item > now) return pure(item);
      total += item;
    }
    return pure(-total);
  }

  /** Switches: rules, and cases that end with a break or a return. */
  @Direct
  static <R extends Log> Comp<Integer, R> chosen(int n) {
    int score = 0;
    switch (n % 3) {
      case 0 -> {
        $(Log.emit.tell("zero"));
        score += 10;
      }
      case 1 -> score += 1;
      default -> $(Log.emit.tell("other"));
    }
    switch (n) {
      case 4:
        $(Log.emit.tell("four"));
        score += 4;
        break;
      case 5:
        $(Log.emit.tell("five"));
        return pure(-5);
      default:
        break;
    }
    return pure(score);
  }

  /**
   * Guards: an if whose other branch ends the method. What follows goes on from one branch, and is put there — unless
   * that branch declares a name what follows declares too.
   */
  @Direct
  static <R extends Log> Comp<Integer, R> guarded(int n) {
    int total = n;
    if (n < 0) {
      $(Log.emit.tell("negative"));
      return pure(0);
    }
    total *= 2;
    if (n > 10) {
      String said = "big";
      $(Log.emit.tell(said));
      total += 1;
    } else {
      return pure(total);
    }
    String said = "after";
    $(Log.emit.tell(said));
    return pure(total);
  }

  /** Every way through a loop: a handler goes on twice from inside it, each way with its own variables. */
  @Direct
  static <R extends Choice> Comp<String, R> walks(int steps) {
    String path = "";
    int i = 0;
    while (i < steps) {
      String step = $(choose(List.of("L", "R")));
      path += step;
      i++;
    }
    return pure(path);
  }

  /** A $ in a while's condition; loops one in another; what an if changes, used after it. */
  @Direct
  static <R extends Count & Log> Comp<String, R> nested(int rows) {
    int cells = 0;
    while ($(Count.state.get()) < rows) {
      Integer row = $(Count.state.get());
      for (int column = 0; column <= row; column++) {
        $(Log.emit.tell(row + ":" + column));
        cells++;
      }
      $(Count.state.put(row + 1));
    }
    String size = "small";
    if (cells > 3) {
      $(Log.emit.tell("big"));
      size = "big";
    }
    int last = $(Count.state.get());
    last++;
    return pure(size + " " + cells + " " + last);
  }

  sealed interface Shape {
    record Circle(int r) implements Shape {}
    record Square(int side) implements Shape {}
  }

  /** A switch over a sealed interface, by patterns; an if that changes a total, inside a for-each. */
  @Direct
  static <R extends Log> Comp<Integer, R> areas(List<Shape> shapes) {
    int total = 0;
    for (Shape shape : shapes) {
      switch (shape) {
        case Shape.Circle circle -> {
          $(Log.emit.tell("circle"));
          total += 3 * circle.r() * circle.r();
        }
        case Shape.Square square -> total += square.side() * square.side();
      }
      if (total > 20) {
        $(Log.emit.tell("over"));
        total = 20;
      }
    }
    return pure(total);
  }

  /** Every way through a for-each that adds up: each way its own total. */
  @Direct
  static <R extends Choice> Comp<Integer, R> signed(List<Integer> items) {
    int total = 0;
    for (Integer item : items) {
      Integer sign = $(choose(List.of(1, -1)));
      total += sign * item;
    }
    return pure(total);
  }

  /** A lambda with a $ is a body of its own, as a method's: a block, or one expression. */
  @Direct
  static <R extends Stock> Comp<Integer, R> priced(List<Line> lines) {
    List<Integer> each = $(collect(lines, line -> {
      Integer price = $(perform(new Stock.Price(line.sku())));
      return pure(price * line.qty());
    }));
    List<Integer> once = $(collect(lines, line -> pure($(perform(new Stock.Price(line.sku()))))));
    int sum = 0;
    for (int i = 0; i < each.size(); i++) sum += each.get(i) + once.get(i);
    return pure(sum);
  }

  /** In a lambda: an if, a local that changes after a $; the method itself has no $ of its own. */
  @Direct
  static <R extends Count & Log> Comp<List<String>, R> labels(List<Integer> items) {
    return collect(items, item -> {
      String label = "item " + item;
      Integer now = $(Count.state.get());
      if (item > now) $(Log.emit.tell("over " + item));
      label += " at " + now;
      return pure(label);
    });
  }

  /** A local declared with var that changes across a $. */
  @Direct
  static <R extends Count> Comp<Integer, R> varied() {
    var sum = 0;
    Integer now = $(Count.state.get());
    sum += now;
    sum += $(Count.state.get());
    return pure(sum);
  }

  /** A local declared with var that a loop with a $ changes: its type is javac's, as written. */
  @Direct
  static <R extends Count> Comp<String, R> varInALoop() {
    var sum = 0;
    var seen = "";
    while (sum < 10) {
      sum += $(Count.state.get());
      seen += sum + " ";
    }
    return pure(seen.trim());
  }

  /** A continue and a break of the outer loop, from a loop inside it, both with a $. */
  @Direct
  static <R extends Count> Comp<String, R> labelled(int n) {
    String seen = "";
    outer:
    for (int i = 0; i < n; i++) {
      for (int j = 0; j < n; j++) {
        int got = $(Count.state.get());
        if (j > i) continue outer;
        if (got + i + j > 6) break outer;
        seen += i + "" + j + " ";
      }
    }
    return pure(seen.trim());
  }

  /** Loops and a switch in lambdas: what each returns is checked against what the lambda gives. */
  @Direct
  static <R extends Count & Log> Comp<Integer, R> inLambdas(List<Integer> items) {
    int total = $(fold(items, 0, (sum, item) -> {
      int s = sum;
      int i = 0;
      while (i < item) {
        s += $(Count.state.get());
        i++;
      }
      return pure(s);
    }));
    $(forEach(items, item -> {
      switch (item % 2) {
        case 0 -> $(Log.emit.tell("even " + item));
        default -> $(Log.emit.tell("odd " + item));
      }
      return pure(null);
    }));
    List<Integer> lengths = $(collect(items, item -> {
      int n = 0;
      for (int k = 0; k < item; k++) n += $(Count.state.get());
      return pure(n);
    }));
    return pure(total + lengths.get(0));
  }

  /** Every way through a loop in a lambda: each its own count. */
  @Direct
  static <R extends Choice> Comp<List<Integer>, R> picks(List<Integer> items) {
    return collect(items, item -> {
      int s = 0;
      int i = 0;
      while (i < item) {
        Integer c = $(choose(List.of(0, 1)));
        s += c;
        i++;
      }
      return pure(s);
    });
  }

  // ---- what an independent review found, each a program that compiled and computed something else, or was refused

  /** A local an if's condition changes, used after the if. */
  @Direct
  static <R extends Count> Comp<Integer, R> changedInACondition() {
    int n = 0;
    if ((n = $(Count.state.get())) > 5) {
      $(Count.state.put(0));
    }
    return pure(n);
  }

  /** Locals declared with no value, given one across a $, in a branch, in a while's condition. */
  @Direct
  static <R extends Count> Comp<String, R> givenLater(boolean high, List<String> lines) {
    int x;
    x = $(Count.state.get());
    String said;
    if (high) said = "high " + $(Count.state.get());
    else said = "low";
    String line;
    String all = "";
    java.util.Iterator<String> each = lines.iterator();
    while ((line = each.hasNext() ? each.next() : null) != null) {
      $(Count.state.put(x + line.length()));
      all += line;
    }
    return pure(x + " " + said + " " + all);
  }

  /** A program of an Integer, its value a long and a double: unboxed, then widened. */
  @Direct
  static <R extends Count> Comp<Double, R> widened() {
    long x = $(Count.state.get());
    double d = $(Count.state.get());
    return pure(x + d);
  }

  /** A for-each over an array; a finally that reads a local changed before the try. */
  @Direct
  static <R extends Count> Comp<Integer, R> overAnArray(int[] items, List<String> log) {
    for (int item : items) {
      $(Count.state.update(s -> s + item));
    }
    int x = 0;
    x = 5;
    try {
      $(Count.state.put($(Count.state.get()) + x));
    } finally {
      log.add("closing with " + x);
    }
    return Count.state.get();
  }

  /** A for-each with var over an array of objects, that changes what was declared before it. */
  @Direct
  static <R extends Count> Comp<String, R> overWords(String[] words) {
    String said = "";
    for (var word : words) {
      int n = $(Count.state.get());
      $(Count.state.put(n + word.length()));
      said += word.charAt(0);
    }
    return pure(said);
  }

  /** A pattern's variable the if leaves in scope after it; a switch whose cases all return, ending a branch. */
  @Direct
  static <R extends Count> Comp<String, R> patterned(Object o) {
    if (!(o instanceof String s)) {
      $(Count.state.put(-1));
      return pure("not a string");
    }
    if (s.length() > 3) {
      $(Count.state.put(s.length()));
      switch (s.length() % 2) {
        case 0 -> {
          return pure("even " + s);
        }
        default -> {
          return pure("odd " + s);
        }
      }
    }
    return pure("short " + s);
  }

  /** A labelled continue wholly inside a loop with no $, inside a loop with one; a while(true) that returns. */
  @Direct
  static <R extends Count> Comp<Integer, R> innerLabels(int n) {
    int found = 0;
    for (int i = 0; i < n; i++) {
      $(Count.state.update(s -> s + 1));
      rows:
      for (int a = 0; a < n; a++) {
        for (int b = 0; b < n; b++) {
          if (b > a) continue rows;
          found++;
        }
      }
    }
    while (true) {
      Integer now = $(Count.state.get());
      if (now > 10) return pure(found + now);
      $(Count.state.put(now + 5));
    }
  }

  /** In what is moved into a method of its own: this, toString(), super, of the object of the method. */
  static final class Named {
    @Override public String toString() { return "named"; }

    @Direct
    <R extends Count> Comp<String, R> said(int times) {
      String seen = "";
      for (int i = 0; i < times; i++) {
        Integer n = $(Count.state.get());
        seen += toString() + "/" + getClass().getSimpleName() + "/" + equals(this) + "/"
            + super.toString().startsWith("okay.tiny.direct.Programs$Named@") + n + " ";
      }
      return pure(seen.trim());
    }

    /** A local class whose own method is @Direct, inside a @Direct method. */
    @Direct
    <R extends Count> Comp<Integer, R> inner() {
      class Twice {
        @Direct
        <Q extends Count> Comp<Integer, Q> twice() {
          Integer n = $(Count.state.get());
          return pure(2 * n);
        }
      }
      Integer twice = $(new Twice().<R>twice());
      return pure(twice + 1);
    }
  }

  /** this, in what is moved into a method of its own, is still the object of the method. */
  static final class Counter {
    final int base = 100;

    @Direct
    <R extends Count> Comp<Integer, R> added(int times) {
      int sum = 0;
      for (int i = 0; i < times; i++) sum += this.base + $(Count.state.get());
      return pure(sum);
    }
  }

  /** Nothing is run when the program is made. */
  @Direct
  static <R> Comp<Integer, R> lazy(List<String> log) {
    log.add("run");
    return pure(1);
  }
}
