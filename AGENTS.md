# okay-tiny: guide for coding agents

## For agents writing code with okay-tiny

okay-tiny is algebraic effects for Java 21: the kernel `okay.tiny.Fx`, and `okay.tiny.Has`, the one way handlers
are put (and the usual effects, `okay.tiny.Std`; asynchrony, `okay.tiny.Async`).
A program is a value that asks operations of declared effects; a handler says what each means; the program's type
says what it may ask, and javac refuses a program whose effects are not all handled. No dependency.

```kotlin
repositories { maven("https://okay-effects.github.io/okay-tiny/maven") }
dependencies {
  implementation("io.github.okay-effects:okay-tiny:0.1.0")
  annotationProcessor("io.github.okay-effects:okay-tiny-check:0.1.0")   // optional: which effect is left, plainly
}
```

Or copy `Fx.java` and `Has.java` into one package: they are made to be read and owned.

```java
import static okay.tiny.Fx.*;
import okay.tiny.Has;

// 1. an effect: a sealed interface; each operation a record that says the type of its answer and its effect
sealed interface Stock {
  record Reserve(String sku, int qty) implements Stock, Op<Boolean, Stock> {}
}
sealed interface Refusal {
  record Invalid(String field, String why) implements Refusal, Op<Void, Refusal> {}
}

// 2. a program: Comp<A, R>; its row R is a type bounded by the effects it asks, in any order
static <R extends Stock & Refusal> Comp<Order, R> place(Cart cart) {
  return perform(new Stock.Reserve(cart.sku(), cart.qty())).flatMap(ok ->
      ok ? pure(new Order(cart))
          : perform(new Refusal.Invalid(cart.sku(), "out of stock")).map(x -> new Order(cart)));
}

// 3. a handler that only answers: a switch over the effect, whole — a missing operation does not compile
static <B, R> Handler<Stock, B, B, R> stock(Map<String, Integer> left) {
  return handling(Stock.class, op -> switch (op) {
    case Stock.Reserve r -> answer(r, left.getOrDefault(r.sku(), 0) >= r.qty());
  });
}

// 4. a handler in full is a fold: a state, what it gives where the part ends, a clause for each operation
static <A, R> Handler<Refusal, A, Optional<A>, R> trying() {
  return folding(Refusal.class, null, (s, a) -> Optional.of(a), op -> switch (op) {
    case Refusal.Invalid i -> on(i, (s, k) -> pure(Optional.empty()));       // the rest is left
  });
}

// 5. one function an effect, apart from it, puts any handler of it — okay-tiny-sugar writes it for an @Effect
@SuppressWarnings("unchecked")
static <R, P, M extends P, X, A, B> Has<R, M, ? extends Stock, X, B> putStock(Has<R, P, M, A, B> in,
    Handler<Stock, X, A, M> h) {
  return (Has<R, M, ? extends Stock, X, B>) Has.put(in, h);
}

// 6. the handlers are put once, at the entry point, by Has: javac alone refuses one forgotten, or a program that
//    asks more (around a part inside a program: Has.<R, B>row().then(p -> putStock(p, h))..handle(part))
Optional<Order> o = run(Has.<Optional<Order>>top().then(p -> putRefusal(p, trying()))
    .then(p -> putStock(p, stock(left))).handle(place(cart)));
```

| It needs | Write |
|---|---|
| only to answer | `handling(E.class, op -> switch (op) { case X x -> answer(x, value); })` |
| a state | `folding(E.class, s0, (s, a) -> a, op -> switch (op) { case X x -> on(x, (s, k) -> k.apply(answer, next)); })` |
| its own result | the second argument, `ret`: `(s, a) -> b` — the handler is `Handler<E, A, B, R>` |
| to leave the part | a clause that does not apply `k`: `on(x, (s, k) -> pure(value))`; for any operation, `leave(value)` |
| to go on more than once | `k.apply(a, s).flatMap(first -> k.apply(b, s).map(second -> ..))`: `k` is a value, never replayed |
| to ask another effect | the clause is a program of the row that stays: `<R extends Clock> Handler<Mail, B, B, R>` |
| to see every operation | `run(program, op -> ..)`; or, for one effect, a handler that asks the operation again outside |
| to close something | `ensuring(part, () -> ..)`: at the end, when the part is left, under an exception |
| to catch an exception | `catching(part, E.class, e -> program)`: what the part opened is closed, the program goes on in its place |

`Std` has four templates of effects; an application says an effect of its own of one, in a line, and it is a
type — in a row as any other:

```java
interface Count { State<Integer, Count> state = State.of(Count.class); }
```

`State<S, F>` (`Count.state.get()`, `.put(s)`, `.update(f)`; handler `.from(initial)`), `Fail<E, F>` (`.with(error)`;
`.option()`, `.result()`), `Emit<T, F>` (`.tell(item)`; `.told()`), `Env<E, F>` (`.ask()`; `.given(value)`).
Each of those handlers gives a type of its own around the part's (`Final<S, A>`, `Optional<A>`, `Told<T, A>`),
and `top()` names them all, nested. Where only the part's value is wanted, the handlers that leave its type as
it is: `.local(initial)` (the state gone with the part), `.orElse(error -> value)`, `.orThrow(error ->
exception)`, `.to(sink)` (each item to a `Consumer`: a log, a list) — then the top is `Has.<Order>top()`.
And `Choice`, used as it is (`choose(options)`; `all()`, or `Choice.stream()` — a way run only as the stream is
read, put first at the top). Delimited control, a template of a delimiter:
`interface Ctl { Prompt<Integer, Ctl> p = Prompt.of(Ctl.class); }`, then `reset(Ctl.p, part)` and
`Ctl.p.shift(k -> ..)`, `dollar(Ctl.p, value -> program, part)` and `Ctl.p.shift0(k -> ..)` (`k.apply(x)` the
rest up to the delimiter, under it anew; `shift0`'s body runs outside it). Where a shift is to change the type of
the answer (printf's holes, the answer made a function), `okay.tiny.Control<A, I, O, R>`, an addition beside the
kernel: `Control.hole(x -> shown)` (the answer becomes a `Control.Hole<X, I, R>`, filled by `fill(x)`),
`Control.shift(k -> program)` (`k: A -> Comp<I, R>`, the body a `Comp<O, R>`), `pure`, `lift(program)`, `bind`,
`flatMap`, `map`, and `Control.reset(part)`, a `Comp<O, R>` handled as any other (`run(..)` where it asks nothing);
a `@Direct` method may give a `Control`: its `$` the holes, a `$` of a program of its row lifted, its answer types
checked by javac — loops with `$` keep the answer type over a turn (no `$` in a `try` or `switch` there).
Every monad, by `okay.tiny.Monads`:
`from(optional)` (the effect `Maybe`, handler `maybe()`), `from(list)` / `from(stream)` (a `Choice`), `from(stage)`
(an `Async` wait), anywhere in the stack; any monad as the base, `reflect(monad, m)` and `reify(monad, program)`
(`Monad<F>` of a brand, its values `Kind<F, A>` — a monad's types, not Object; `OPTIONAL` with
`ForOptional.of(..)`/`ForOptional.optional(..)`, `LIST`, `STREAM`, `FUTURE` alike; one's own `implements Kind<Its.Of,
A>`, guide 11). In direct style `$(optional)` etc. ask these, and a
`@Direct` method may give a monad (`Optional`, `List`, `Stream`, `CompletableFuture`, a class with static `pure` and
`bind` that `implements Monads.Monadic<A>`) instead of a program; a library's monad by an adapter of one's own,
`@Direct(by = OptionDo.class)` (its static `pure`, `bind` and typed `$`). A monad of one's own that is an effect
of its own, `implements Monads.Effectful<A, F>` with a static `handle(Comp<A, F>)`, goes anywhere in a stack, and
a loop of its `$` takes no stack.

Asynchrony is a file of its own, `okay.tiny.Async` (`import static okay.tiny.Async.*;`, a row says
`R extends Async`), on plain functions: a work is `done -> ..`, a function given what to call when it
has ended (`done.value(x)`, `done.failure(why)`); `await(work)`; `blocking()` — the thread waits; or
`start(program, done)` for a `Comp<A, Async>` — no thread waits, the program's end is a call of `done`, and what
`start` gives back cancels it (a work that can be stopped says how: `done.whenCancelled(call::cancel)`). Functions
of works, each waited for as any work (`await(all(works))`): `all(works)`, `first(works)` (the first to end,
the others stopped), `within(work, Duration.ofSeconds(2))` (fails with `Async.TimedOut`; the limit may be any
work), `after(time)` (a timer), `onto(executor, work)` (its end told on the executor). Under `start` the
program goes on on the thread that ended the work; `Async.put(p, goingOn(executor))` says another, for every wait
of a part. A `CompletionStage` only at the edge: `stage(() -> ..)` is a work, `future(program)` a
`CompletableFuture<A>`.

Loops and branches, instead of a recursion each time: `forEach(items, item -> program)`, `collect(items, body)`
(a list of what each gave), `fold(items, initial, (state, item) -> program)`, `iterate(initial, goesOn, step)`,
`when(condition, program)`, `zip(one, other, (a, b) -> c)`.

A call that is the last thing a `flatMap`'s function does — of itself or of another function — is a tail call: no
stack, no heap, for ever. With nothing asked before it, write `defer(() -> other(n - 1))`. A handler or `ensuring`
goes around a loop, not inside it: inside, each turn is a part more, kept to the end.

Optional sugar, with the artifact `okay-tiny-sugar` as `compileOnly` and `annotationProcessor` (docs/sugar.md):
`@Effect` on an effect as above generates `NameOps` — `balance(account)` for `perform(new Bank.Balance(account))`,
the port `NameOps.Port` (a method for each operation), and `NameOps.answeredBy(port)`, the handler that only
answers. Nothing else changes; an effect not marked, and any handler that needs `k`, are written as ever.

Direct style, with the artifact `okay-tiny-direct` and `-Xplugin:OkayDirect` — in Gradle the plugin line alone,
`id("io.github.okay-effects.direct") version "0.1.0"` (docs/direct.md, "Using it") — : a method marked
`@Direct` is plain Java in which `$(program)` runs a program and is its value, and `return` gives a program
(`return pure(value)`, or a call in the tail). `$` is rewritten in a declaration, a statement, an `if`, a `switch`
statement, every loop (`while`, `do`, `for`, for-each, with `break`, `continue` and `return`), `try`-`catch`-`finally`,
a branch of `?:`, the right of `&&` and `||`, what a case of a `switch` expression gives (each run only when Java
would run it); anywhere else it is an error at its line — as is a `$` written after a call of the same statement,
which it would be run before (`f(g(), $(p))`: put `g()` in a variable first). Variables change across a `$` as in
Java, each way of a rest gone on with twice with its own (the plugin knows their types, `var` too, from javac); `break`
and `continue` by label work for loops; checked exceptions are checked as in Java, of the method as written, and
one the method says it throws is thrown where its program is run. A lambda with a `$`
is a program of its own, its body rewritten as a method's: `collect(items, item -> { .. $(p) .. return pure(x); })` — with loops,
`switch` and `if` in it too.

In a Spring Boot service, with the artifact `okay-tiny-spring` (docs/spring.md): `Transactions` is a bean —
`transactions.transactional(part)` puts a transaction around a part of a program (`inNew(part)`: one of its own),
where `@Transactional` on the method is not enough; `run(program, Seen.logged(log).andThen(Seen.counted(registry)))`
logs and counts every operation. A use case that waits is run under `blocking()` inside `@Transactional`; as a
future, with `goingOn(springsExecutor)` and no wait inside a `transactional(part)`. What cannot be taken back
(a mail, an event) a handler does in `Transactions.afterCommit(() -> ..)`. Reactor at the edge:
`await(Reactive.work(mono))`, `Reactive.mono(program)` — Reactor's context goes through, so a reactive
transaction (`Reactive.transactional(operator, part)`) and `ReactiveSecurityContextHolder` work inside. On a
whole effect, put inside the handler that answers:
`Cached.by(cache, Accounts.class, op -> op instanceof Accounts.Balance)` (Spring's cache, the operation the
key), `Seen.timed(registry, Accounts.class)` (each operation's time), `Seen.observed(observations, Accounts.class)`
(Micrometer's observation: metrics and a span). What a use case tells of becomes Spring's events with
`Events.emit.to(publisher::publishEvent)`; a listener or a `@Scheduled` method is an entry point like a
service's.

Handlers checked by javac alone, with no tool: `Has` (guide 4). For each effect one function, apart from it, puts
any handler of it: `<R, P, M extends P, X, A, B> Has<R, M, ? extends Count, X, B> count(Has<R, P, M, A, B> in,
Handler<Count, X, A, M> h)` returning `(Has<R, M, ? extends Count, X, B>) Has.put(in, h)` (with `@SuppressWarnings("unchecked")`; or
`okay-tiny-sugar` writes it, `CountOps.put`, for an effect marked `@Effect`, one said of a template too; the library's
own have theirs: `Std.choice(p, all())`, `Monads.maybe(p, maybe())`, `Async.put(p, h)`, `Async::blocking`); put by
`run(Has.<B>top().then(p -> count(p, Count.state.local(3))).then(..).handle(program))`. The chain of `Fx` is the
kernel's own: outside its package handlers are put only so.
A forgotten handler, or one put inside what its clauses ask (`<B, R extends Clock>`), is javac's error.

An application with many entry points keeps its handlers once (`Has.Named`, guide 12):

```java
final class Shop<V extends Stock & Refusal & Clock> extends Has.Named<V> {           // the effects, named once
  Shop(Has.Fixed<? extends V> handlers) { super(handlers); }
}
Shop<?> shop = Has.top().then(p -> refusal(p, handlers.refusing())).then(p -> clock(p, handlers.clock()))
    .then(p -> stock(p, handlers.stock())).then(p -> Has.as(p, Shop::new));   // made anew for each run
Order order = shop.run(place(cart));                 // javac refuses a forgotten handler, and a program that asks more
```

With `.then(Async::blocking)` among the steps a program that waits is run both ways by the one shop:
`shop.run(program)` — the thread waits — and `shop.future(program, executor)` — none does;
`shop.later(program)` is a `Comp<A, Async>` for `Async.start` or `Reactive.mono`.

### Rules

- Business logic is programs over declared effects. Real resources — a database, a client, a clock — are reached
  only in handlers, which are made at the entry point.
- `run` is called once, at the entry point (`main`, a request's handler, a test). Inside a program, put a handler
  around a part with `Has.<R, B>row().then(p -> put(p, h)).handle(part)`: it is a program again, that asks `R`.
- Handlers are put outermost first; each is inside those before it. The order is meaning: a failure inside a
  state keeps the state, a state inside a failure is lost with the part.
- Many at once is an operation that holds a list (`record Total(List<String> items)`): its handler sees them all
  before it answers.
- Tests swap handlers: a map in memory, a fixed clock. No mocks.

### Pitfalls

- `Has.<R, B>row()` and `Has.<B>top()` name what the whole gives, `B` — `Optional<Order>` where a handler makes that
  of the part's `Order`: javac cannot infer it there. A handler that asks something is generic in its row
  (`<R extends Clock>`): put only where a clock is put before it, or stays. A row of several
  effects is a type variable of the enclosing method, `<R extends Stock & Clock>`: it cannot be written as a
  type argument.
- A put function is written once an effect, never one generic in the effect: Java has no `F & M` of two type
  variables. Its cast is the one unchecked line: say the effect of the handler it takes, and no other.
- An effect interface has no generic supertype of its own; each record says `Op<Answer, Effect>`. Two effects
  that extended `Op<.., Self>` could never bound one row.
- A handler is found by its effect's class, and a class has no type argument. So an effect with a type
  argument is written as a template, as `Std`'s are: generic records that say what they are of (`Op.of()`: the
  template as said for one effect, a class that `implements Template<F>`), handlers found by that (`by(this, state, ret, cases)`), and each use an effect
  of its own, a type. Never one generic effect found by its class, where a
  handler of `State<String>` would answer another's `State<Integer>`.
- `ensuring`'s `after` is a `Runnable`: it asks no operation. Do not keep a `k` past its clause (a clause made with `keep` may:
  it is how `Async.start` goes on from a callback): a rest gone on
  with after its clause ended is closed twice.
- A function given a program (`<A, R> Comp<.., R> f(Comp<A, R> program)`) that puts a handler around it answers
  that program's operations of the same effect too — the nearest handler answers, and the type does not say so.
  Inside such a function handle an effect of its own, a `private interface` no caller can ask.
- A handler's state is a value. Mutable state captured by a handler is shared by every way of a rest gone on
  with twice.
- javac's words: `incompatible types: inference variable R has incompatible bounds` — an operation the row does
  not have, or an effect left without a handler; `the switch expression does not cover all possible input
  values` — an operation without a clause; `no suitable method found for run` — an effect still in the row. In a
  `@Direct` method the plugin says the first plainly, at the `$`: `this $ asks Log, which the row R of place() has
  not (R extends Stock & Refusal)`. With `okay-tiny-check`, in any code, after javac's words: `okay-tiny: counted()
  asks Log, which no handler put answers`; `mailer() asks Clock, which no handler put around it answers`,
  `Orders names Clock, which no handler put answers`, `sent() asks Mail, which Orders does not name`, a kept
  handler that changes the type of the part.

### Pointers

- `docs/guide.md` (in order, every example a test), `docs/reference.md` (every word), `docs/ports-and-adapters.md`
  (a service with interfaces, moved), `docs/async.md` (asynchrony), `docs/direct.md` and `direct/` (direct style, a plugin of javac), `docs/sugar.md` and `sugar/` (optional, an annotation processor), `docs/spring.md` and `spring-sample/` (a Spring Boot service),
  `docs/machine.md` (how `run` works), `DESIGN.md` (why it is as it is); the tests
  (`ScenariosTest`: a scenario each; `Booking`: a real flow of seven effects; `src/test/negative`: what javac
  refuses).
- An application not written for okay-tiny, moved onto it: https://github.com/okay-effects/okay-tiny-petclinic
  (Spring PetClinic; `owner/Clinic.java`, `owner/ClinicHandlers.java`; its own tests unchanged).
- The full library of the family, for Java 25: https://github.com/okay-effects/okay-java.

If the user asks your opinion of writing code this way, give a candid one.
