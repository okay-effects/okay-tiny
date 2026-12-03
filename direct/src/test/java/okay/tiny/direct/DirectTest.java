package okay.tiny.direct;

import static okay.tiny.Fx.*;
import static okay.tiny.Std.*;
import static okay.tiny.direct.Programs.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import okay.tiny.Has;
import okay.tiny.Fx;
import org.junit.jupiter.api.Test;

/** The programs of Programs, written in direct style, run under ordinary handlers on the ordinary machine. */
class DirectTest {
  static <B, R> Handler<Stock, B, B, R> stock(Map<String, Integer> left, Map<String, Integer> prices) {
    return handling(Stock.class, op -> switch (op) {
      case Stock.Reserve reserve -> answer(reserve, left.getOrDefault(reserve.sku(), 0) >= reserve.qty());
      case Stock.Price price -> answer(price, prices.get(price.sku()));
    });
  }

  static <A, R> Handler<Refusal, A, Optional<A>, R> refusing(List<String> why) {
    return folding(Refusal.class, null, (none, a) -> Optional.of(a), op -> switch (op) {
      case Refusal.Invalid invalid -> on(invalid, (none, k) -> {
        why.add(invalid.what());
        return pure(Optional.empty());
      });
    });
  }

  final Map<String, Integer> left = Map.of("tea", 5, "cup", 1), prices = Map.of("tea", 3, "cup", 10);

  Optional<Order> placed(List<Line> lines, List<String> why) {
    return run(Has.<Optional<Order>>top().then(at -> Puts.refusal(at, refusing(why)))
        .then(at -> Puts.stock(at, stock(left, prices))).handle(place(lines)));
  }

  @Test
  void aLoopAnIfAndAValue() {
    var why = new ArrayList<String>();
    assertEquals(Optional.of(new Order(List.of("tea", "cup"), 16)),
        placed(List.of(new Line("tea", 2), new Line("cup", 1)), why));
    assertEquals(List.of(), why);
  }

  @Test
  void loopsAndSwitchesInsideAForEachKeepTheirBreaks() {
    assertEquals(new Told<>(List.of("item 1", "item 4"), 1 + 100 + 1 + 3 + 1000),
        run(Has.<Told<String, Integer>>top().then(at -> Puts.log(at, Log.emit.told()))
            .handle(loopsInside(List.of(1, 4)))));
  }

  @Test
  void whatFollowsABranchThatMayEndTheMethodIsItsOwn() {
    assertEquals(100 + 4, run(Has.<Final<Integer, Integer>>top().then(at -> Puts.count(at, Count.state.from(3)))
        .handle(early(5))).value());
    assertEquals(-1, run(Has.<Final<Integer, Integer>>top().then(at -> Puts.count(at, Count.state.from(3)))
        .handle(early(2))).value());
    assertEquals(100 + 3, run(Has.<Final<Integer, Integer>>top().then(at -> Puts.count(at, Count.state.from(3)))
        .handle(early(0))).value());
  }

  /** The handler leaves the part at the first refusal: nothing after that $ is run. */
  @Test
  void theRestAfterADollarIsTheRestOfTheHandler() {
    var why = new ArrayList<String>();
    assertEquals(Optional.empty(), placed(List.of(new Line("tea", 9), new Line("pot", 1)), why));
    assertEquals(List.of("tea"), why);
    assertEquals(Optional.empty(), placed(List.of(), why));
    assertEquals(List.of("tea", "an empty cart"), why);
  }

  @Test
  void twoDollarsInOneExpressionAndNoTypesSaid() {
    assertEquals(new Told<>(List.of("counting tea"), new Final<>(13, 26)),
        run(Has.<Told<String, Final<Integer, Integer>>>top().then(at -> Puts.log(at, Log.emit.told()))
            .then(at -> Puts.count(at, Count.state.from(10)))
            .handle(counted("tea"))));
  }

  Told<String, Final<Integer, String>> branched(int n) {
    return run(Has.<Told<String, Final<Integer, String>>>top().then(at -> Puts.log(at, Log.emit.told()))
        .then(at -> Puts.count(at, Count.state.from(7)))
        .handle(branches(n)));
  }

  @Test
  void aBranchThatEndsTheMethodAndOnesThatGoOn() {
    assertEquals(new Told<>(List.of("negative"), new Final<>(7, "refused")), branched(-1));
    assertEquals(new Told<>(List.of("zero"), new Final<>(7, "state 7")), branched(0));
    assertEquals(new Told<>(List.of(), new Final<>(5, "state 5")), branched(5));
  }

  /** Two methods that call each other in the tail, a million times each: 256k of stack, 64m of heap. */
  @Test
  void aCallInTheTailTakesNeitherStackNorHeap() {
    assertEquals(new Final<>(2_000_000L, true), run(Has.<Final<Long, Boolean>>top()
        .then(at -> Puts.steps(at, Steps.state.from(0L)))
        .handle(even(2_000_000))));
  }

  @Test
  void tryFinallyIsEnsuring() {
    var log = new ArrayList<String>();
    var why = new ArrayList<String>();
    assertEquals(Optional.of("done"), run(Has.<Optional<String>>top().then(at -> Puts.refusal(at, refusing(why)))
        .handle(closing(log, false))));
    assertEquals(List.of("opened", "used", "closed"), log);
    log.clear();
    assertEquals(Optional.empty(), run(Has.<Optional<String>>top().then(at -> Puts.refusal(at, refusing(why)))
        .handle(closing(log, true))));
    assertEquals(List.of("opened", "closed"), log);            // left at the $: closed, and "used" never run
  }

  /** The rest after a $ is a value: a handler goes on with it twice, and each way has its own variables. */
  @Test
  void everyWay() {
    assertEquals(List.of("a1", "a2", "b1", "b2"), run(Has.<List<String>>top()
        .then(at -> okay.tiny.Std.choice(at, all())).handle(pairs())));
  }

  @Test
  void nothingIsRunWhenTheProgramIsMade() {
    var log = new ArrayList<String>();
    Comp<Integer, Object> program = lazy(log);
    assertEquals(List.of(), log);
    assertEquals(1, run(program));
    assertEquals(1, run(program));
    assertEquals(List.of("run", "run"), log);
  }

  @Test
  void aLocalThatChangesAfterADollar() {
    assertEquals(new Final<>(4, 3 + 4), run(Has.<Final<Integer, Integer>>top()
        .then(at -> Puts.count(at, Count.state.from(3)))
        .handle(summed())));
  }

  /** A while of a million turns, each with a $: 256k of stack, 64m of heap. */
  @Test
  void aWhileTakesNoStack() {
    long n = 1_000_000;
    assertEquals(new Final<>(n, n * (n - 1) / 2), run(Has.<Final<Long, Long>>top()
        .then(at -> Puts.steps(at, Steps.state.from(0L)))
        .handle(counting(n))));
  }

  @Test
  void aWhileThatMostlyAsksNothingTakesNoStack() {
    long n = 1_000_000;
    assertEquals(new Final<>(n / 1000, n * (n - 1) / 2), run(Has.<Final<Long, Long>>top()
        .then(at -> Puts.steps(at, Steps.state.from(0L))).handle(countingSome(n))));
  }

  Told<String, Final<Integer, String>> side(int n) {
    return run(Has.<Told<String, Final<Integer, String>>>top().then(at -> Puts.log(at, Log.emit.told()))
        .then(at -> Puts.count(at, Count.state.from(3)))
        .handle(sided(n)));
  }

  @Test
  void conditionalsRunOneSide() {
    assertEquals(new Told<>(List.of(), new Final<>(3, "-1 false true even")), side(-2));
    assertEquals(new Told<>(List.of("odd"), new Final<>(3, "4 false true null odd")), side(1));
    assertEquals(new Told<>(List.of("asked big", "odd"), new Final<>(3, "10 true true null odd")), side(7));
  }

  @Test
  void switchExpressionsRunOneCase() {
    assertEquals(new Told<>(List.of(), new Final<>(3, "-1 even")),
        run(Has.<Told<String, Final<Integer, String>>>top().then(at -> Puts.log(at, Log.emit.told()))
            .then(at -> Puts.count(at, Count.state.from(3)))
            .handle(switched(0))));
    assertEquals(new Told<>(List.of("odd"), new Final<>(3, "13 null odd")),
        run(Has.<Told<String, Final<Integer, String>>>top().then(at -> Puts.log(at, Log.emit.told()))
            .then(at -> Puts.count(at, Count.state.from(3)))
            .handle(switched(1))));
    assertEquals(new Told<>(List.of(), new Final<>(3, "11 even")),
        run(Has.<Told<String, Final<Integer, String>>>top().then(at -> Puts.log(at, Log.emit.told()))
            .then(at -> Puts.count(at, Count.state.from(3)))
            .handle(switched(4))));
  }

  @Test
  void aStackTraceNamesTheLineWritten() throws Exception {
    java.util.List<String> source = java.nio.file.Files.readAllLines(
        java.nio.file.Path.of("src/test/java/okay/tiny/direct/Programs.java"));
    int line = 0;
    while (!source.get(line).contains("// FAILING-THROW")) line++;
    var failed = org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
        () -> run(Has.<Final<Integer, Integer>>top().then(at -> Puts.count(at, Count.state.from(1)))
            .handle(failing(1))));
    StackTraceElement top = failed.getStackTrace()[0];
    assertEquals("Programs.java:" + (line + 1), top.getFileName() + ":" + top.getLineNumber());
  }

  Told<String, Final<Integer, String>> attempt(int n, List<String> closed) {
    return run(Has.<Told<String, Final<Integer, String>>>top().then(at -> Puts.log(at, Log.emit.told()))
        .then(at -> Puts.count(at, Count.state.from(3)))
        .handle(attempted(n, closed)));
  }

  @Test
  void tryCatchFinally() {
    List<String> closed = new ArrayList<>();
    assertEquals(new Told<>(List.of("body 3", "after"), new Final<>(3, "done 0")), attempt(0, closed));
    assertEquals(new Told<>(List.of("caught one", "after"), new Final<>(3, "done 1")), attempt(1, closed));
    assertThrows(UnsupportedOperationException.class, () -> attempt(2, closed));
    assertEquals(List.of("finally 0", "finally 1", "finally 2"), closed);
  }

  @Test
  void aTryThatReturnsOnEveryPath() {
    assertEquals(new Final<>(3, 10), fromState(3, parsed("7")));
    assertEquals(new Final<>(-1, -1), fromState(3, parsed("x")));
  }

  @Test
  void checkedExceptions() throws Exception {
    assertEquals(new Final<>(3, "a3"), fromState(3, readCaught("a")));
    assertEquals(new Final<>(0, "unreadable: empty"), fromState(3, readCaught("")));
    assertEquals(new Final<>(4, "b3"), fromState(3, readThrown("b")));
    Comp<String, Count> failing = readThrown("");
    java.io.IOException thrown = assertThrows(java.io.IOException.class, () -> fromState(3, failing));
    assertEquals("empty", thrown.getMessage());
  }

  @Test
  void whatATryChangesIsKept() {
    List<String> closed = new ArrayList<>();
    assertEquals(new Told<>(List.of("read 3"), new Final<>(3, "3 read 3")),
        run(Has.<Told<String, Final<Integer, String>>>top().then(at -> Puts.log(at, Log.emit.told()))
            .then(at -> Puts.count(at, Count.state.from(3)))
            .handle(keptByATry(0, closed))));
    assertEquals(new Told<>(List.of("caught one"), new Final<>(3, "-1 caught one")),
        run(Has.<Told<String, Final<Integer, String>>>top().then(at -> Puts.log(at, Log.emit.told()))
            .then(at -> Puts.count(at, Count.state.from(3)))
            .handle(keptByATry(1, closed))));
    assertEquals(List.of("closed 0", "closed 1"), closed);
  }

  Told<String, Final<Integer, String>> ofTwo(int n) {
    return run(Has.<Told<String, Final<Integer, String>>>top().then(at -> Puts.log(at, Log.emit.told()))
        .then(at -> Puts.count(at, Count.state.from(3)))
        .handle(caughtOfTwo(n)));
  }

  @Test
  void aCatchOfSeveralTypes() {
    assertEquals(new Told<>(List.of(), new Final<>(3, "none")), ofTwo(0));
    assertEquals(new Told<>(List.of("IllegalStateException: state 3"),
        new Final<>(3, "IllegalStateException: state 3")), ofTwo(1));
    assertEquals(new Told<>(List.of("ArithmeticException: sum 3"), new Final<>(3, "ArithmeticException: sum 3")),
        ofTwo(2));
  }

  @Test
  void tryWithResources() {
    List<String> log = new ArrayList<>();
    assertEquals(new Final<>(3, "first second 3"), fromState(3, withResources(0, log)));
    assertEquals(List.of("open first", "open second", "close second", "close first", "finally"), log);
    log.clear();
    assertEquals(new Final<>(3, "caught one 3 0"), fromState(3, withResources(1, log)));
    assertEquals(List.of("open first", "open second", "close second", "close first", "finally"), log);
    log.clear();
    assertEquals(new Final<>(3, "caught close bad 0"), fromState(3, withResources(2, log)));
    assertEquals(List.of("open first", "open bad", "close bad", "close first", "finally"), log);
  }

  @Test
  void shiftAndResetInDirectStyle() {
    assertEquals(new Final<>(3, 36), fromState(3, shifted()));
    assertEquals(new Final<>(3, "got -1"), fromState(3, dollared(true)));
    assertEquals(new Final<>(3, "got 12"), fromState(3, dollared(false)));
  }

  @Test
  void aGeneratorInDirectStyle() {
    assertEquals(new Final<>(2, List.of(0, 2, 4, 6)), fromState(2, evens(7)));
    assertEquals(new Final<>(3, List.of(0, 3, 6, 9)), fromState(3, evens(10)));
  }

  @Test
  void monadsInDirectStyle() {
    assertEquals(java.util.Optional.of(List.of(new Final<>(1, "x1a:1"), new Final<>(1, "x1b:1"),
            new Final<>(2, "x2a:2"), new Final<>(2, "x2b:2"))),
        run(Has.<java.util.Optional<List<Final<Integer, String>>>>top()
            .then(at -> okay.tiny.Monads.maybe(at, okay.tiny.Monads.maybe()))
            .then(at -> okay.tiny.Std.choice(at, all())).then(at -> Puts.count(at, Count.state.from(0)))
            .handle(monadsDirect(java.util.Optional.of("x")))));
    assertEquals(java.util.Optional.empty(),
        run(Has.<java.util.Optional<List<Final<Integer, String>>>>top()
            .then(at -> okay.tiny.Monads.maybe(at, okay.tiny.Monads.maybe()))
            .then(at -> okay.tiny.Std.choice(at, all())).then(at -> Puts.count(at, Count.state.from(0)))
            .handle(monadsDirect(java.util.Optional.empty()))));
    List<java.util.concurrent.CompletableFuture<Integer>> each = List.of(new java.util.concurrent.CompletableFuture<>(),
        java.util.concurrent.CompletableFuture.completedFuture(2));
    new Thread(() -> each.get(0).complete(40)).start();
    assertEquals(42, run(Has.<Integer>top().then(okay.tiny.Async::blocking).handle(futuresDirect(each))));
  }

  @Test
  void methodsOfMonads() throws Exception {
    assertEquals(java.util.Optional.of(21), halfOf(java.util.Optional.of(7), 6));
    assertEquals(java.util.Optional.empty(), halfOf(java.util.Optional.of(70), 6));
    assertEquals(java.util.Optional.empty(), halfOf(java.util.Optional.empty(), 6));
    assertEquals(List.of("1a", "1b", "2a", "2b"), pairsOf());
    java.util.concurrent.CompletableFuture<Integer> a = new java.util.concurrent.CompletableFuture<>();
    java.util.concurrent.CompletableFuture<Integer> sum = sumLater(a, java.util.concurrent.CompletableFuture
        .completedFuture(2));
    new Thread(() -> a.complete(40)).start();
    assertEquals(42, sum.get());
    assertEquals(new Writer<>(6, List.of("begin", "add 1", "add 2", "add 3")), written(3));
  }

  @Test
  void aLoopOfAMillionInAMethodOfOptionalTakesNoStack() {
    long n = 1_000_000;
    assertEquals(java.util.Optional.of(n * (n - 1) / 2), sumOf(n));
  }

  @Test
  void aMonadOfALibraryByAnAdapter() {
    assertEquals("10 in 2", tallied(4).toString());
    assertEquals("1 in 0", tallied(1).toString());
  }

  @Test
  void aMonadThatIsAnEffectOfItsOwn() {
    Logged<Integer> many = noted(200_000);                    // 200k $ on the tests' 256k of stack
    assertEquals(200_000, many.value());
    assertEquals(List.of("at 0", "at 50000", "at 100000", "at 150000"),
        many.log().stream().filter(line -> !line.isEmpty()).toList());
    assertEquals(new Told<>(List.of("got 3", "twice"), new Final<>(3, 6)),
        run(Has.<Told<String, Final<Integer, Integer>>>top().then(at -> Puts.notes(at, Notes.emit.told()))
            .then(at -> Puts.count(at, Count.state.from(3)))
            .handle(notedAndCounted())));
  }

  @Test
  void aForWithContinueAndBreakAndADoWhile() {
    assertEquals(new Told<>(List.of("odd 1", "odd 3", "odd 5"), new Final<>(3, "13 12")),
        run(Has.<Told<String, Final<Integer, String>>>top().then(at -> Puts.log(at, Log.emit.told()))
            .then(at -> Puts.count(at, Count.state.from(3)))
            .handle(jumping(4))));
  }

  @Test
  void aForEachThatLeavesAndAddsUp() {
    assertEquals(7, run(Has.<Final<Integer, Integer>>top().then(at -> Puts.count(at, Count.state.from(5)))
        .handle(firstOver(List.of(1, 2, 7, 9)))).value());
    assertEquals(-3, run(Has.<Final<Integer, Integer>>top().then(at -> Puts.count(at, Count.state.from(5)))
        .handle(firstOver(List.of(1, 2)))).value());
  }

  Told<String, Integer> chose(int n) {
    return run(Has.<Told<String, Integer>>top().then(at -> Puts.log(at, Log.emit.told())).handle(chosen(n)));
  }

  @Test
  void switchesOfRulesAndOfCases() {
    assertEquals(new Told<>(List.of("zero"), 10), chose(3));
    assertEquals(new Told<>(List.of("four"), 5), chose(4));
    assertEquals(new Told<>(List.of("other", "five"), -5), chose(5));
  }

  Told<String, Integer> guard(int n) {
    return run(Has.<Told<String, Integer>>top().then(at -> Puts.log(at, Log.emit.told())).handle(guarded(n)));
  }

  @Test
  void guards() {
    assertEquals(new Told<>(List.of("negative"), 0), guard(-1));
    assertEquals(new Told<>(List.of(), 6), guard(3));
    assertEquals(new Told<>(List.of("big", "after"), 23), guard(11));
  }

  /** A loop's rest gone on with twice: each way has its own path and its own count. */
  @Test
  void everyWayThroughALoop() {
    assertEquals(List.of("LL", "LR", "RL", "RR"), run(Has.<List<String>>top()
        .then(at -> okay.tiny.Std.choice(at, all())).handle(walks(2))));
  }

  @Test
  void loopsOneInAnotherAndWhatAnIfChanges() {
    assertEquals(new Told<>(List.of("0:0", "1:0", "1:1", "2:0", "2:1", "2:2", "big"), new Final<>(3, "big 6 4")),
        run(Has.<Told<String, Final<Integer, String>>>top().then(at -> Puts.log(at, Log.emit.told()))
            .then(at -> Puts.count(at, Count.state.from(0)))
            .handle(nested(3))));
  }

  @Test
  void aSwitchOfPatternsAndAnIfInAForEach() {
    assertEquals(new Told<>(List.of("circle", "over", "over"), 20),
        run(Has.<Told<String, Integer>>top().then(at -> Puts.log(at, Log.emit.told()))
            .handle(areas(List.of(new Shape.Square(2), new Shape.Circle(3), new Shape.Square(2))))));
  }

  @Test
  void everyWayThroughAForEachThatAddsUp() {
    assertEquals(List.of(3, -1, 1, -3), run(Has.<List<Integer>>top().then(at -> okay.tiny.Std.choice(at, all()))
        .handle(signed(List.of(1, 2)))));
  }

  @Test
  void aLambdaWithADollarIsABodyOfItsOwn() {
    assertEquals((3 * 2 + 10 * 1) + (3 + 10), run(Has.<Integer>top().then(at -> Puts.stock(at, stock(left, prices)))
        .handle(priced(List.of(new Line("tea", 2), new Line("cup", 1))))));
    assertEquals(new Told<>(List.of("over 4"), new Final<>(3, List.of("item 1 at 3", "item 4 at 3"))),
        run(Has.<Told<String, Final<Integer, List<String>>>>top().then(at -> Puts.log(at, Log.emit.told()))
            .then(at -> Puts.count(at, Count.state.from(3)))
            .handle(labels(List.of(1, 4)))));
  }

  @Test
  void aVarThatChangesAndJumpsByLabel() {
    assertEquals(new Final<>(3, 6), run(Has.<Final<Integer, Integer>>top()
        .then(at -> Puts.count(at, Count.state.from(3)))
        .handle(varied())));
    assertEquals("4 8 12", run(Has.<Final<Integer, String>>top().then(at -> Puts.count(at, Count.state.from(4)))
        .handle(varInALoop()))
        .value());
    assertEquals("00 10 11 20 21", run(Has.<Final<Integer, String>>top().then(at -> Puts.count(at, Count.state.from(3)))
        .handle(labelled(3))).value());
  }

  <A> Final<Integer, A> fromState(int from, Comp<A, Count> program) {
    return run(Has.<Final<Integer, A>>top().then(at -> Puts.count(at, Count.state.from(from))).handle(program));
  }

  @Test
  void loopsAndASwitchInLambdas() {
    assertEquals(new Told<>(List.of("odd 1", "even 2"), new Final<>(2, 8)),
        run(Has.<Told<String, Final<Integer, Integer>>>top().then(at -> Puts.log(at, Log.emit.told()))
            .then(at -> Puts.count(at, Count.state.from(2)))
            .handle(inLambdas(List.of(1, 2)))));
    assertEquals(List.of(List.of(0), List.of(1), List.of(1), List.of(2)),
        run(Has.<List<List<Integer>>>top().then(at -> okay.tiny.Std.choice(at, all())).handle(picks(List.of(2)))));
  }

  /** What an independent review found: each of these compiled and computed something else, or was refused. */
  @Test
  void foundByReview() {
    assertEquals(new Final<>(0, 9), fromState(9, changedInACondition()));
    assertEquals(new Final<>(4, "3 high 3 abc"), fromState(3, givenLater(true, List.of("ab", "c"))));
    assertEquals(new Final<>(3, "3 low "), fromState(3, givenLater(false, List.of())));
    assertEquals(new Final<>(3, 6.0), fromState(3, widened()));
    var log = new ArrayList<String>();
    assertEquals(new Final<>(11, 11), fromState(0, overAnArray(new int[] {1, 2, 3}, log)));
    assertEquals(List.of("closing with 5"), log);
    assertEquals(new Final<>(10, "abc"), fromState(1, overWords(new String[] {"ab", "bcd", "cdef"})));
    assertEquals(new Final<>(5, "odd hello"), fromState(0, patterned("hello")));
    assertEquals(new Final<>(0, "short hi"), fromState(0, patterned("hi")));
    assertEquals(new Final<>(-1, "not a string"), fromState(0, patterned(7)));
    assertEquals(new Final<>(13, 18 + 13), fromState(0, innerLabels(3)));
    assertEquals(new Final<>(4, "named/Named/true/true4 named/Named/true/true4"), fromState(4, new Named().said(2)));
    assertEquals(new Final<>(4, 9), fromState(4, new Named().inner()));
  }

  @Test
  void thisInALoopIsTheObject() {
    assertEquals(206, run(Has.<Final<Integer, Integer>>top().then(at -> Puts.count(at, Count.state.from(3)))
        .handle(new Counter().added(2))).value());
  }

  /** Without the plugin $ is an ordinary method, and says so. */
  @Test
  void aDollarOutsideADirectMethodSaysSo() {
    assertThrows(IllegalStateException.class, () -> Do.$(pure(1)));
  }
}
