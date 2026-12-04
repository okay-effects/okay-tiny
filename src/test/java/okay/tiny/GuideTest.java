package okay.tiny;

import static okay.tiny.Fx.*;
import static okay.tiny.Std.all;
import static okay.tiny.Std.choose;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** Every example of docs/guide.md, compiled and run: the sections are in the guide's order. */
class GuideTest {
  // ---- 1. effects
  sealed interface Stock {
    record Reserve(String sku, int qty) implements Stock, Op<Boolean, Stock> {}
  }
  sealed interface Prices {
    record Price(String sku) implements Prices, Op<Long, Prices> {}
    record Total(List<String> skus) implements Prices, Op<Long, Prices> {}
  }
  sealed interface Refusal {
    record Invalid(String field, String why) implements Refusal, Op<Void, Refusal> {}
  }
  sealed interface Ids {
    record Next() implements Ids, Op<Integer, Ids> {}
  }
  sealed interface Clock {
    record Now() implements Clock, Op<Long, Clock> {}
  }
  sealed interface Mail {
    record Send(String to, String text) implements Mail, Op<Void, Mail> {}
  }

  record Line(String sku, int qty) {}
  record Cart(String email, List<Line> lines) {}
  record Order(int id, String email, long total, long at) {}

  // ---- 2. programs
  static <R extends Stock & Refusal> Comp<Void, R> reserve(Line line) {
    return perform(new Stock.Reserve(line.sku(), line.qty())).flatMap(ok ->
        ok ? pure(null) : perform(new Refusal.Invalid(line.sku(), "out of stock")));
  }

  static <R extends Stock & Refusal> Comp<Void, R> reserveAll(List<Line> lines, int from) {
    return from == lines.size() ? pure(null)
        : reserve(lines.get(from)).flatMap(done -> reserveAll(lines, from + 1));
  }

  static <R extends Stock & Refusal & Prices & Ids & Clock> Comp<Order, R> place(Cart cart) {
    Comp<Void, R> address = cart.email().contains("@") ? pure(null)
        : perform(new Refusal.Invalid("email", "not an address"));
    return address
        .flatMap(ok -> reserveAll(cart.lines(), 0))
        .flatMap(ok -> perform(new Prices.Total(cart.lines().stream().map(Line::sku).toList())))
        .flatMap(total -> perform(new Ids.Next()).flatMap(id ->
            perform(new Clock.Now()).map(at -> new Order(id, cart.email(), total, at))));
  }

  // ---- 3. handlers that only answer
  static <B, R> Handler<Stock, B, B, R> stock(Map<String, Integer> left) {
    return handling(Stock.class, op -> switch (op) {
      case Stock.Reserve r -> answer(r, left.getOrDefault(r.sku(), 0) >= r.qty());
    });
  }

  static <B, R> Handler<Prices, B, B, R> prices(Map<String, Long> table) {
    return handling(Prices.class, op -> switch (op) {
      case Prices.Price p -> answer(p, table.get(p.sku()));
      case Prices.Total t -> answer(t, t.skus().stream().mapToLong(table::get).sum());     // one query for all
    });
  }

  static <B, R> Handler<Clock, B, B, R> clockAt(long time) {
    return handling(Clock.class, op -> switch (op) { case Clock.Now now -> answer(now, time); });
  }

  // ---- 5. a handler in full: a state
  static <B, R> Handler<Ids, B, B, R> ids(int from) {
    return folding(Ids.class, from, (last, b) -> b, op -> switch (op) {
      case Ids.Next next -> on(next, (last, k) -> k.apply(last + 1, last + 1));
    });
  }

  // ---- 6. one effect, three meanings
  static <B, R> Handler<Refusal, B, B, R> refusing() {
    return handling(Refusal.class, op -> { switch (op) {
      case Refusal.Invalid i -> throw new IllegalArgumentException(i.field() + ": " + i.why()); }
    });
  }

  static <A, R> Handler<Refusal, A, Optional<A>, R> trying() {
    return folding(Refusal.class, null, (s, a) -> Optional.of(a), op -> leave(Optional.empty()));
  }

  record Checked<A>(A value, List<String> refused) {}

  static <A, R> Handler<Refusal, A, Checked<A>, R> collecting() {
    return folding(Refusal.class, List.<String>of(), (refused, a) -> new Checked<>(a, refused), op -> switch (op) {
      case Refusal.Invalid i -> on(i, (refused, k) -> k.apply(null, plus(refused, i.field() + ": " + i.why())));
    });
  }

  static List<String> plus(List<String> items, String item) {
    var more = new ArrayList<>(items);
    more.add(item);
    return List.copyOf(more);
  }

  // ---- 4. one function an effect, apart from it, puts any handler of it
  @SuppressWarnings("unchecked")
  static <R, P, M extends P, X, A, B> Has<R, M, ? extends Stock, X, B> putStock(Has<R, P, M, A, B> in,
      Handler<Stock, X, A, M> h) {
    return (Has<R, M, ? extends Stock, X, B>) Has.put(in, h);
  }

  @SuppressWarnings("unchecked")
  static <R, P, M extends P, X, A, B> Has<R, M, ? extends Prices, X, B> putPrices(Has<R, P, M, A, B> in,
      Handler<Prices, X, A, M> h) {
    return (Has<R, M, ? extends Prices, X, B>) Has.put(in, h);
  }

  @SuppressWarnings("unchecked")
  static <R, P, M extends P, X, A, B> Has<R, M, ? extends Refusal, X, B> putRefusal(Has<R, P, M, A, B> in,
      Handler<Refusal, X, A, M> h) {
    return (Has<R, M, ? extends Refusal, X, B>) Has.put(in, h);
  }

  @SuppressWarnings("unchecked")
  static <R, P, M extends P, X, A, B> Has<R, M, ? extends Ids, X, B> putIds(Has<R, P, M, A, B> in,
      Handler<Ids, X, A, M> h) {
    return (Has<R, M, ? extends Ids, X, B>) Has.put(in, h);
  }

  @SuppressWarnings("unchecked")
  static <R, P, M extends P, X, A, B> Has<R, M, ? extends Clock, X, B> putClock(Has<R, P, M, A, B> in,
      Handler<Clock, X, A, M> h) {
    return (Has<R, M, ? extends Clock, X, B>) Has.put(in, h);
  }

  @SuppressWarnings("unchecked")
  static <R, P, M extends P, X, A, B> Has<R, M, ? extends Mail, X, B> putMail(Has<R, P, M, A, B> in,
      Handler<Mail, X, A, M> h) {
    return (Has<R, M, ? extends Mail, X, B>) Has.put(in, h);
  }

  final Map<String, Integer> left = Map.of("tea", 5, "cup", 1);
  final Map<String, Long> table = Map.of("tea", 4L, "cup", 5L, "pot", 30L);
  final Cart good = new Cart("ann@mail", List.of(new Line("tea", 2), new Line("cup", 1)));
  final Cart bad = new Cart("ann", List.of(new Line("tea", 9), new Line("pot", 1)));

  @Test
  void section4_theHandlersArePutAndTheProgramRun() {
    Order order = run(Has.<Order>top()
        .then(p -> putClock(p, clockAt(1700))).then(p -> putIds(p, ids(100))).then(p -> putRefusal(p, refusing()))
        .then(p -> putPrices(p, prices(table))).then(p -> putStock(p, stock(left)))
        .handle(place(good)));
    assertEquals(new Order(101, "ann@mail", 9, 1700), order);
  }

  @Test
  void section6_oneProgramThreeMeaningsOfARefusal() {
    // stop at the first: an exception
    IllegalArgumentException first = assertThrows(IllegalArgumentException.class,
        () -> run(Has.<Order>top().then(p -> putRefusal(p, refusing()))
            .then(p -> putClock(p, clockAt(1700))).then(p -> putIds(p, ids(100))).then(p -> putPrices(p, prices(table)))
            .then(p -> putStock(p, stock(left))).handle(place(bad))));
    assertEquals("email: not an address", first.getMessage());
    // no result
    assertEquals(Optional.empty(), run(Has.<Optional<Order>>top().then(p -> putRefusal(p, trying()))
        .then(p -> putClock(p, clockAt(1700))).then(p -> putIds(p, ids(100))).then(p -> putPrices(p, prices(table)))
        .then(p -> putStock(p, stock(left))).handle(place(bad))));
    // all of them, and the program goes on
    Checked<Order> checked = run(Has.<Checked<Order>>top().then(p -> putRefusal(p, collecting()))
        .then(p -> putClock(p, clockAt(1700))).then(p -> putIds(p, ids(100))).then(p -> putPrices(p, prices(table)))
        .then(p -> putStock(p, stock(left))).handle(place(bad)));
    assertEquals(List.of("email: not an address", "tea: out of stock", "pot: out of stock"), checked.refused());
    assertEquals(new Order(101, "ann", 34, 1700), checked.value());
  }

  // ---- 7. what a clause can do with the rest
  static <B, R> Handler<Clock, B, B, R> timed(List<String> log) {
    return handling(Clock.class, op -> switch (op) {
      case Clock.Now now -> on(now, (s, k) ->
          k.apply(1700L, s).map(result -> { log.add("the rest gave " + result); return result; }));
    });
  }

  @Test
  void section7_afterTheRest_andTwice() {
    var log = new ArrayList<String>();
    run(Has.<Order>top().then(p -> putClock(p, timed(log))).then(p -> putIds(p, ids(0)))
        .then(p -> putRefusal(p, refusing())).then(p -> putPrices(p, prices(table)))
        .then(p -> putStock(p, stock(left))).handle(place(good)));
    assertEquals(List.of("the rest gave Order[id=1, email=ann@mail, total=9, at=1700]"), log);

    // the rest gone on with for every option: Std's choice
    Comp<String, Std.Choice> outfit = Std.<String, Std.Choice>choose(List.of("tea", "cup")).flatMap(sku ->
        Std.<Integer, Std.Choice>choose(List.of(1, 2)).map(qty -> qty + " " + sku));
    assertEquals(List.of("1 tea", "2 tea", "1 cup", "2 cup"), run(Has.<List<String>>top()
        .then(p -> Std.choice(p, all()))
        .handle(outfit)));
    // the same ways, run as the stream is read
    java.util.stream.Stream<String> ways = run(outfit, Std.Choice.stream());
    assertEquals(java.util.Optional.of("1 tea"), ways.findFirst());
  }

  // ---- 8. a handler that asks, and a handler that passes on
  static <B, R extends Clock> Handler<Mail, B, B, R> stamped(List<String> outbox) {
    return handling(Mail.class, op -> switch (op) {
      case Mail.Send letter -> on(letter, (s, k) -> perform(new Clock.Now()).flatMap(at -> {
        outbox.add(at + " " + letter.to() + ": " + letter.text());
        return k.apply(null, s);
      }));
    });
  }

  static <B, R extends Stock> Handler<Stock, B, B, R> audited(List<String> audit) {
    return handling(Stock.class, op -> switch (op) {
      case Stock.Reserve r -> on(r, (s, k) -> perform(r).flatMap(ok -> {       // asked again, of the handler outside
        audit.add(r.sku() + " x" + r.qty() + " -> " + ok);
        return k.apply(ok, s);
      }));
    });
  }

  static <R extends Mail & Stock & Refusal> Comp<String, R> confirm(Cart cart) {
    return reserveAll(cart.lines(), 0).flatMap(ok -> perform(new Mail.Send(cart.email(), "reserved")))
        .map(sent -> "confirmed");
  }

  /** A handler inside a program: Mail and the audit are answered here; Stock, Refusal and Clock stay in the row. */
  static <R extends Stock & Refusal & Clock> Comp<String, R> confirmed(Cart cart, List<String> outbox,
                                                                      List<String> audit) {
    return Has.<R, String>row().then(p -> putStock(p, audited(audit))).then(p -> putMail(p, stamped(outbox)))
        .handle(confirm(cart));
  }

  @Test
  void section8_aHandlerThatAsks_aHandlerThatPassesOn_aHandlerInsideAProgram() {
    var outbox = new ArrayList<String>();
    var audit = new ArrayList<String>();
    String done = run(Has.<String>top().then(p -> putClock(p, clockAt(1700))).then(p -> putRefusal(p, refusing()))
        .then(p -> putStock(p, stock(left)))
        .handle(confirmed(good, outbox, audit)));
    assertEquals("confirmed", done);
    assertEquals(List.of("1700 ann@mail: reserved"), outbox);
    assertEquals(List.of("tea x2 -> true", "cup x1 -> true"), audit);
  }

  // ---- 9. an observer, 10. closing
  @Test
  void section9_anObserver_section10_closing() {
    var seen = new ArrayList<String>();
    var shop = Has.<Order>top().then(p -> putClock(p, clockAt(1700))).then(p -> putIds(p, ids(0)))
        .then(p -> putPrices(p, prices(table))).then(p -> putStock(p, stock(left)));
    run(shop.then(p -> putRefusal(p, refusing())).handle(place(good)), op -> seen.add(op.getClass().getSimpleName()));
    assertEquals(List.of("Reserve", "Reserve", "Total", "Next", "Now"), seen);

    var log = new ArrayList<String>();
    assertThrows(IllegalArgumentException.class,
        () -> run(shop.then(p -> putRefusal(p, refusing())).handle(ensuring(place(bad), () -> log.add("closed")))));
    assertEquals(List.of("closed"), log);

    Optional<Order> none = run(Has.<Optional<Order>>top().then(p -> putClock(p, clockAt(1700)))
        .then(p -> putIds(p, ids(0)))
        .then(p -> putPrices(p, prices(table))).then(p -> putStock(p, stock(left))).then(p -> putRefusal(p, refusing()))
        .handle(catching(place(bad).map(Optional::of), IllegalArgumentException.class, e -> pure(Optional.empty()))));
    assertEquals(Optional.empty(), none);
  }

  // ---- 12. an entry point of an application
  static final class Desk {
    private final Map<String, Integer> left;
    private final Map<String, Long> table;
    private int lastId;

    Desk(Map<String, Integer> left, Map<String, Long> table) { this.left = left; this.table = table; }

    Optional<Order> place(Cart cart) {
      return run(Has.<Optional<Order>>top()
          .then(p -> putClock(p, clockAt(System.currentTimeMillis())))
          .then(p -> putIds(p, handling(Ids.class, op -> switch (op) {
            case Ids.Next next -> answer(next, ++lastId);
          })))
          .then(p -> putRefusal(p, trying()))
          .then(p -> putPrices(p, prices(table)))
          .then(p -> putStock(p, stock(left)))
          .handle(GuideTest.place(cart)));
    }
  }

  /** The row said once, on an interface: a program of any row that has no more than these. */
  interface Priced<A> { <R extends Prices & Clock> Comp<A, R> program(); }

  static <A> A priced(Map<String, Long> table, Priced<A> in) {
    return run(Has.<A>top().then(p -> putClock(p, clockAt(7))).then(p -> putPrices(p, prices(table)))
        .handle(in.program()));
  }

  static <R extends Prices> Comp<Long, R> pen() { return perform(new Prices.Price("pen")); }

  static <R extends Prices & Clock> Comp<String, R> penAt() {
    return GuideTest.<R>pen().flatMap(price -> perform(new Clock.Now()).map(at -> price + " at " + at));
  }

  @Test
  void section12_aRowSaidOnAnInterface() {
    assertEquals(table.get("pen"), priced(table, GuideTest::pen));
    assertEquals(table.get("pen") + " at 7", priced(table, GuideTest::penAt));
  }

  @Test
  void section12_anEntryPoint() {
    Desk desk = new Desk(left, table);
    assertEquals(1, desk.place(good).orElseThrow().id());
    assertEquals(2, desk.place(good).orElseThrow().id());
    assertEquals(Optional.empty(), desk.place(bad));
  }

  // ---- 11. answer types that change: Control
  interface Count { Std.State<Integer, Count> state = Std.State.of(Count.class); }

  static <R> Control<String, String, Control.Hole<Integer, Control.Hole<String, String, R>, R>, R> format() {
    return Control.bind(Control.hole((Integer n) -> "" + n), (String n) ->
        Control.bind(Control.hole((String s) -> s), (String s) -> Control.pure(n + " is " + s)));
  }

  @Test
  void printfOfHoles() {
    assertEquals("42 is the answer",
        run(Control.reset(format()).flatMap(f -> f.fill(42)).flatMap(g -> g.fill("the answer"))));
  }

  static <R extends Count> Control<Integer, Integer, String, R> both() {
    return Control.bind(Control.<Integer, String, R>lift(Count.state.<R>get()), (Integer s) ->
        Control.bind(Control.<Integer, Integer, String, R>shift(k -> k.apply(s).flatMap(a -> k.apply(s * 10)
            .map(b -> a + "," + b))), (Integer x) -> Control.pure(x + 1)));
  }

  @Test
  void aShiftThatChangesTheAnswerType() {
    assertEquals("5,41", run(Control.reset(both()), Count.state.local(4)));
  }

  // ---- 11. the usual effects, put by functions of their own
  interface Log { Std.Emit<String, Log> emit = Std.Emit.of(Log.class); }

  @SuppressWarnings("unchecked")
  static <R, P, M extends P, X, A, B> Has<R, M, ? extends Count, X, B> count(Has<R, P, M, A, B> in,
                                                                       Handler<Count, X, A, M> h) {
    return (Has<R, M, ? extends Count, X, B>) Has.put(in, h);
  }

  @SuppressWarnings("unchecked")
  static <R, P, M extends P, X, A, B> Has<R, M, ? extends Log, X, B> log(Has<R, P, M, A, B> in,
      Handler<Log, X, A, M> h) {
    return (Has<R, M, ? extends Log, X, B>) Has.put(in, h);
  }

  static <R extends Count & Log> Comp<Integer, R> counted() {
    return Count.state.<R>get().flatMap(n -> Log.emit.<R>tell("saw " + n).map(x -> n * 10));
  }

  @Test
  void handlersPutByHas() {
    List<String> log = new ArrayList<>();
    java.util.function.Consumer<String> sink = log::add;
    int n = run(Has.<Integer>top().then(p -> log(p, Log.emit.to(sink))).then(p -> count(p, Count.state.local(3)))
        .handle(counted()));
    assertEquals(30, n);
    assertEquals(List.of("saw 3"), log);
  }
}
