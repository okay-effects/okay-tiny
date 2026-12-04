# The guide

From nothing to an application: an effect, a program, a handler, and everything a handler can do. Every example
here is compiled and run by `GuideTest`, in this order.

```java
import static okay.tiny.Fx.*;
```

1. [An effect](#1-an-effect)
2. [A program](#2-a-program)
3. [A handler that answers](#3-a-handler-that-answers)
4. [Putting the handlers, and running](#4-putting-the-handlers-and-running)
5. [A handler in full: a fold](#5-a-handler-in-full-a-fold)
6. [One effect, three meanings](#6-one-effect-three-meanings)
7. [What a clause can do with the rest](#7-what-a-clause-can-do-with-the-rest)
8. [Handlers that ask, pass on, and stand inside a program](#8-handlers-that-ask-pass-on-and-stand-inside-a-program)
9. [An observer](#9-an-observer)
10. [Closing](#10-closing)
11. [The usual effects](#11-the-usual-effects)
12. [An entry point of an application](#12-an-entry-point-of-an-application)
13. [Tests](#13-tests)
14. [When something is wrong](#14-when-something-is-wrong)

## 1. An effect

An effect is what a piece of business logic needs from outside, named — not how it is got. It is a sealed
interface, and each of its operations is a record that says two things: the type of its answer and its effect.

```java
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
```

`new Stock.Reserve("tea", 2)` reserves nothing. It is a value: it can be compared, printed, kept in a list, and
it means only "this is asked". `Op<Boolean, Stock>` reads: the answer is a `Boolean`, the effect is `Stock`.

Two things about the form:

- The operations of one effect may have answers of different types (`Reserve` could sit beside an operation
  that answers a `Long`). The type is the operation's.
- Many at once is an operation that holds a list — `Total(List<String> skus)`. Whoever answers it sees all of
  them before answering, and may ask a database once.

## 2. A program

A program is a value of type `Comp<A, R>`: `A` is what it gives, `R` is the effects it may ask — its **row**.
There are four ways to make one.

| | |
|---|---|
| `pure(value)` | a program that asks nothing and gives the value |
| `perform(op)` | a program that asks one operation and gives its answer |
| `p.flatMap(a -> q)` | `p`, then the program made of what `p` gave |
| `p.map(a -> b)` | `p`, then a value made of what it gave |

```java
static <R extends Stock & Refusal> Comp<Void, R> reserve(Line line) {
  return perform(new Stock.Reserve(line.sku(), line.qty())).flatMap(ok ->
      ok ? pure(null) : perform(new Refusal.Invalid(line.sku(), "out of stock")));
}
```

The row is written as a type variable bounded by the effects, in any order: `<R extends Stock & Refusal>`. It is
the list of everything `reserve` may reach for, and javac holds the method to it: an operation of an effect
that is not in the bound does not compile.

A loop is a method that calls itself. It takes no stack however long it is: the program is data, and the machine
that runs it is a loop.

```java
static <R extends Stock & Refusal> Comp<Void, R> reserveAll(List<Line> lines, int from) {
  return from == lines.size() ? pure(null)
      : reserve(lines.get(from)).flatMap(done -> reserveAll(lines, from + 1));
}
```

That holds for any functions that call each other, not only for one that calls itself: a call that is the last
thing the function given to `flatMap` does is a step of the machine. It leaves nothing behind — neither on
the stack nor in the heap — so such a program may go on for ever (`StdTest`: two functions, five million calls
of each other, a stack of 256k and a heap of 64m).

```java
static <R extends Steps> Comp<Boolean, R> even(long n) {
  return n == 0 ? pure(true) : Steps.state.update(count -> count + 1).flatMap(x -> odd(n - 1));
}
static <R extends Steps> Comp<Boolean, R> odd(long n) {
  return n == 0 ? pure(false) : Steps.state.update(count -> count + 1).flatMap(x -> even(n - 1));
}
```

Three things are not such a call:

- **A call with nothing asked before it** — `n == 0 ? pure(true) : odd(n - 1)` — is an ordinary call of Java,
  made while the program is being made, and takes Java's stack. Put it off: `defer(() -> odd(n - 1))`.
- **A call with something after it** — `again(n - 1).map(v -> v + 1)` — has that something to come back to.
  Deferred, it takes no stack, but the heap grows with the depth.
- **A call inside a handler put anew, or inside `ensuring`** — `row().then(p -> put(p, h)).handle(again(n - 1))` — has the
  handler's `ret`, or the closing, to come back to. Each level is a part more, kept to the end. Put the
  handler, or the `ensuring`, around the loop and not in it.

A program of fewer effects is used inside one of more as it is. `place` asks five effects and calls
`reserveAll`, which asks two; nothing is written for that.

```java
static <R extends Stock & Refusal & Prices & Ids & Clock> Comp<Order, R> place(Cart cart) {
  Comp<Void, R> address = cart.email().contains("@") ? pure(null)
      : perform(new Refusal.Invalid("email", "not an address"));
  return address
      .flatMap(ok -> reserveAll(cart.lines(), 0))
      .flatMap(ok -> perform(new Prices.Total(cart.lines().stream().map(Line::sku).toList())))
      .flatMap(total -> perform(new Ids.Next()).flatMap(id ->
          perform(new Clock.Now()).map(at -> new Order(id, cart.email(), total, at))));
}
```

Nothing has happened yet. `place(cart)` is a description; calling it twice gives two equal descriptions.

## 3. A handler that answers

A handler says what the operations of one effect mean. The usual one only answers: for each operation, a value
of that operation's type.

```java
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
```

- The `switch` is over a sealed interface and must be whole. Add an operation to `Prices`, and every handler of
  `Prices` that has no clause for it stops compiling.
- `answer(r, value)` takes a value of `r`'s own answer type. `answer(r, "yes")` does not compile.
- The code before `answer` runs when the operation is asked. A handler is where a database, a client, a clock
  are reached; a program never holds one.

The type `Handler<Stock, B, B, R>` is read in section 5. For a handler that only answers it is always this:
`<B, R> Handler<Effect, B, B, R>`.

## 4. Putting the handlers, and running

The handlers are put around a program once, at the entry point, and `run` takes the result. For each effect one
function, apart from it, puts any handler of it; its signature says the effect, with one cast, and it is the same
three lines for every effect (`okay-tiny-sugar` writes it for an effect marked `@Effect`, section 11 has the
library's own):

```java
@SuppressWarnings("unchecked")
static <R, P, M extends P, X, A, B> Has<R, M, ? extends Stock, X, B> putStock(Has<R, P, M, A, B> in,
    Handler<Stock, X, A, M> h) {
  return (Has<R, M, ? extends Stock, X, B>) Has.put(in, h);
}
// and putPrices, putRefusal, putIds, putClock, putMail: the same, of their effects

Order order = run(Has.<Order>top()
    .then(p -> putClock(p, clockAt(1700))).then(p -> putIds(p, ids(100))).then(p -> putRefusal(p, refusing()))
    .then(p -> putPrices(p, prices(table))).then(p -> putStock(p, stock(left)))
    .handle(place(good)));
// Order[id=101, email=ann@mail, total=9, at=1700]
```

- `Has.<Order>top()` starts at the top of an application: nothing is to be left unanswered. `Order` is what the
  whole gives — here what the program gives, since these handlers only answer; javac cannot infer it here, so
  it is said.
- `.then(p -> putStock(p, h))` puts a handler; the outermost first, each inside those before it, so the last is
  the nearest to the program.
- `.handle(program)` gives a program again, with nothing left to ask; `run` accepts only such a one.

Leave out the clock and it does not compile: `place` asks `Clock`, and no handler of it is put. That is the check
that replaces a container failing at start-up. javac alone holds it, with no tool: what the handlers answer is a
capture, a type of no name, and no type argument written can say more than is put. The clauses of a handler ask
what is around it, `M`: a handler generic in its row, `<B, R extends Clock> Handler<Mail, B, B, R>`, is put only
where a clock is put before it (section 8). What Java does not allow is one `put` for any effect: so it is a
function an effect.

## 5. A handler in full: a fold

`handling` and `answer` are short forms. In full, a handler is a **fold of the part of the program it is
around**, and has three things:

```java
folding(Effect.class, state, (state, a) -> b, op -> switch (op) { case X x -> on(x, (state, k) -> ..); })
```

| | |
|---|---|
| a state | a value the handler carries from one operation to the next |
| `ret` | what the handler gives where the part ends with a value: of the last state and that value |
| a clause for each operation | given the state and `k`, the rest of the part |

`k` is a function. `k.apply(answer, nextState)` goes on with the rest of the part: the operation is answered,
and the next operation of this effect will be given `nextState`.

```java
static <B, R> Handler<Ids, B, B, R> ids(int from) {
  return folding(Ids.class, from, (last, b) -> b, op -> switch (op) {
    case Ids.Next next -> on(next, (last, k) -> k.apply(last + 1, last + 1));
  });
}
```

The state is a value, not a field. Nothing in `ids` changes; each operation goes on with a new number.

Now the type. `Handler<F, A, B, R>`:

| | |
|---|---|
| `F` | the effect it answers |
| `A` | what the part it is around gives |
| `B` | what the handler gives of it |
| `R` | what the handler itself asks, of the effects that stay outside its part |

`ids` gives what its part gives, so it is `Handler<Ids, B, B, R>`. The next section has handlers where `A` and
`B` differ.

`handling(Effect.class, cases)` is `folding(Effect.class, null, (s, b) -> b, cases)`, and `answer(x, value)` is
`on(x, (s, k) -> k.apply(value, s))` — written that way because most clauses are that.

## 6. One effect, three meanings

`place` refuses by asking `Refusal.Invalid`. What a refusal *does* is not in `place`. Three handlers:

```java
// stop at the first: an exception
static <B, R> Handler<Refusal, B, B, R> refusing() {
  return handling(Refusal.class, op -> { switch (op) {
    case Refusal.Invalid i -> throw new IllegalArgumentException(i.field() + ": " + i.why()); }
  });
}

// no result: the part is left, and gives an empty Optional
static <A, R> Handler<Refusal, A, Optional<A>, R> trying() {
  return folding(Refusal.class, null, (s, a) -> Optional.of(a), op -> leave(Optional.empty()));
}

// all of them: the refusals are the state, and the program goes on
record Checked<A>(A value, List<String> refused) {}

static <A, R> Handler<Refusal, A, Checked<A>, R> collecting() {
  return folding(Refusal.class, List.<String>of(), (refused, a) -> new Checked<>(a, refused), op -> switch (op) {
    case Refusal.Invalid i -> on(i, (refused, k) -> k.apply(null, plus(refused, i.field() + ": " + i.why())));
  });
}
```

The same program, and a cart with a bad address and two lines out of stock:

```java
// stop at the first: throws "email: not an address"
run(Has.<Order>top().then(p -> putRefusal(p, refusing()))
    .then(p -> putClock(p, clockAt(1700))).then(p -> putIds(p, ids(100))).then(p -> putPrices(p, prices(table)))
    .then(p -> putStock(p, stock(left))).handle(place(bad)));

// no result: Optional.empty
run(Has.<Optional<Order>>top().then(p -> putRefusal(p, trying()))
    .then(p -> putClock(p, clockAt(1700))).then(p -> putIds(p, ids(100))).then(p -> putPrices(p, prices(table)))
    .then(p -> putStock(p, stock(left))).handle(place(bad)));

// all of them, and the program goes on:
// Checked[Order[..], [email: not an address, tea: out of stock, pot: out of stock]]
run(Has.<Checked<Order>>top().then(p -> putRefusal(p, collecting()))
    .then(p -> putClock(p, clockAt(1700))).then(p -> putIds(p, ids(100))).then(p -> putPrices(p, prices(table)))
    .then(p -> putStock(p, stock(left))).handle(place(bad)));
```

What to read here:

- `trying` is `Handler<Refusal, A, Optional<A>, R>`: the part gives an `A`, the handler an `Optional<A>`. Its
  `ret` wraps a value; its clause leaves the part. `leave(value)` is a clause for *any* operation of the effect,
  so no `switch` is needed.
- `collecting` goes on after a refusal — `k.apply(null, ..)` — which an exception cannot do. Its `ret` gives
  the last state together with the value.
- A handler's result type is its own, and what the whole gives is said first: `Has.<Optional<Order>>top()` with
  `trying`, `Has.<Checked<Order>>top()` with `collecting`. Nothing in `place` changed.

With an interface and three implementations this would be three shapes of `place`: a `throw` through it, a list
of errors carried through it, an `Optional` at every step.

## 7. What a clause can do with the rest

A clause is `(state, k) -> a program that gives what the handler gives`. With `k` in hand it can:

**Go on.** `k.apply(answer, nextState)`. The usual case.

**Not go on.** Give a value of its own: the rest of the part is left, and `ret` is not called.

```java
case Refusal.Invalid i -> on(i, (s, k) -> pure(Optional.empty()))
```

**Do something with what the rest gives.** `k.apply(..)` is a program; `map` and `flatMap` go on after it.

```java
static <B, R> Handler<Clock, B, B, R> timed(List<String> log) {
  return handling(Clock.class, op -> switch (op) {
    case Clock.Now now -> on(now, (s, k) ->
        k.apply(1700L, s).map(result -> { log.add("the rest gave " + result); return result; }));
  });
}
```

That is the shape of a transaction (commit after the rest), a timer, a retry.

**Go on more than once.** `k` is a value and is never replayed: each `k.apply` goes on from the same place.
`Std.all()` is that handler — the rest is run for every option, and the handler gives the list of what each
gave:

```java
Comp<String, Std.Choice> outfit = choose(List.of("tea", "cup")).flatMap(sku ->
    choose(List.of(1, 2)).map(qty -> qty + " " + sku));

run(Has.<List<String>>top().then(p -> Std.choice(p, all())).handle(outfit)); // [1 tea, 2 tea, 1 cup, 2 cup]
```

A state is a value on each of those ways: a rest gone on with twice goes on with two states.

`all()` runs every way before it gives the list. `Choice.stream()` gives a `Stream` and runs a way only when the
stream gets to it: `findFirst()` ends a search at its first answer, `limit(3)` of a hundred thousand options runs
three (`ChoiceStreamTest`). Each way is then run by itself, after the program's run has given the stream, so
nothing may be around this handler: it is put first, at the top, and javac refuses it anywhere else.

```java
Stream<String> ways = run(outfit, Choice.stream());   // nothing run yet
ways.findFirst();                                     // Optional[1 tea]: one way run, not four
```

## 8. Handlers that ask, pass on, and stand inside a program

**A clause is itself a program**, of the row that stays outside the handler's part. So a handler may ask. The
row is the last parameter of its type, and javac checks it like any other.

```java
static <B, R extends Clock> Handler<Mail, B, B, R> stamped(List<String> outbox) {
  return handling(Mail.class, op -> switch (op) {
    case Mail.Send letter -> on(letter, (s, k) -> perform(new Clock.Now()).flatMap(at -> {
      outbox.add(at + " " + letter.to() + ": " + letter.text());
      return k.apply(null, s);
    }));
  });
}
```

`<R extends Clock>`: this handler of `Mail` needs a handler of `Clock` around it.

**A handler that passes on** asks the operation again, of the handler outside, and goes on with what that
answers. It is what a decorator or an aspect is elsewhere — and it is ordinary code:

```java
static <B, R extends Stock> Handler<Stock, B, B, R> audited(List<String> audit) {
  return handling(Stock.class, op -> switch (op) {
    case Stock.Reserve r -> on(r, (s, k) -> perform(r).flatMap(ok -> {       // asked again, of the handler outside
      audit.add(r.sku() + " x" + r.qty() + " -> " + ok);
      return k.apply(ok, s);
    }));
  });
}
```

`<R extends Stock>` says it needs another handler of `Stock` outside. Inside its own clause a handler is not in
force, so `perform(r)` reaches the next one.

**A handler inside a program.** `Has.<R, B>row()` starts where `Has.<B>top()` does, but leaves the row `R`
unanswered: the result is a program again, of that row.

```java
static <R extends Stock & Refusal & Clock> Comp<String, R> confirmed(Cart cart, List<String> outbox,
                                                                    List<String> audit) {
  return Has.<R, String>row().then(p -> putStock(p, audited(audit))).then(p -> putMail(p, stamped(outbox)))
      .handle(confirm(cart));
}
```

`confirm` asks `Mail`, `Stock` and `Refusal`. `confirmed` answers `Mail` here and audits `Stock` on its way
out; `Stock`, `Refusal` and `Clock` are still in its type, for whoever is outside. The handlers put here ask
them, and javac checks that they stay: `stamped` asks `Clock`, which `R` has.

```java
run(Has.<String>top().then(p -> putClock(p, clockAt(1700))).then(p -> putRefusal(p, refusing()))
    .then(p -> putStock(p, stock(left))).handle(confirmed(good, outbox, audit)));
// outbox: [1700 ann@mail: reserved]      audit: [tea x2 -> true, cup x1 -> true]
```

**A function that is given a program handles an effect of its own.** A handler is found by its effect, the
nearest first, and the row of a program a function is given is whatever its caller says:

```java
static <A, R> Comp<Final<Integer, A>, R> withACounter(Comp<A, R> program) {
  return Has.<R, Final<Integer, A>>row().then(p -> putCount(p, Count.state.from(0))).handle(program);
}
```

Where the caller's `R` has `Count`, the program's own `Count` is answered here — from 0, by the nearer handler —
and never reaches the caller's. The type does not say so: `R` goes in and `R` comes out. So such a function
handles an effect only it can ask — `private interface Mine { State<Integer, Mine> state = State.of(Mine.class); }`
— and the program's operations go past it (`StdTest.aHandlerInsideAFunctionAnswersTheProgramItIsGiven`). A
function that makes its part itself, as `confirmed` does, has nothing to mind: it knows what that part asks.

## 9. An observer

`run` takes a second argument: something that is given every operation asked, of every effect, as data, before
it is answered.

```java
var shop = Has.<Order>top().then(p -> putClock(p, clockAt(1700))).then(p -> putIds(p, ids(0)))
    .then(p -> putPrices(p, prices(table))).then(p -> putStock(p, stock(left)));

var seen = new ArrayList<String>();
run(shop.then(p -> putRefusal(p, refusing())).handle(place(good)), op -> seen.add(op.getClass().getSimpleName()));
// [Reserve, Reserve, Total, Next, Now]
```

A log, a metric, an audit trail, a recording for a test. If it throws, the program stops there: the operation
is not answered and nothing after it is asked — so an observer can refuse as well as see.

For one effect, a handler that passes on (section 8) sees the answers too. The observer is for all of them at
once.

## 10. Closing

```java
ensuring(part, () -> connection.close())
```

`after` is run when the part ends, however it ends: with a value, left by a clause that does not go on with
its rest, or by an exception.

```java
var log = new ArrayList<String>();
assertThrows(IllegalArgumentException.class,
    () -> run(shop.then(p -> putRefusal(p, refusing())).handle(ensuring(place(bad), () -> log.add("closed")))));
// log: [closed]
```

`after` is a `Runnable`: it closes, and asks no operation. A rest gone on with twice ends twice and is closed
twice.

```java
catching(place(bad).map(Optional::of), IllegalArgumentException.class, e -> pure(Optional.empty()))
```

An exception of the type, thrown in the part — by the part, by a handler inside it, by a handler's answer to
it, by a work it waited for — is given to the function, and the program it makes goes on in the part's place.
What the part opened is closed first, the innermost first, as when it is left. What the function throws goes on
out; so does what an observer of `run` throws: a refusal is not the program's to catch. A rest gone on with
twice is caught in each way, on its own.

## 11. The usual effects

`okay.tiny.Std` has what every application meets, written with nothing but what this guide has shown.

Four of them have a type argument — a state of `S`, a failure of `E`, a stream of `T`, something given of
`E` — and the machine finds a handler by the class of its effect, which has none: a `State<Integer>` and a
`State<String>` would be one effect to it. So these four are **templates** of effects, and an application says
an effect of its own of one — a type, in a line:

```java
interface Count { State<Integer, Count> state = State.of(Count.class); }
```

`Count` is the effect, and `Count.state` the state of `Integer` that it is: what is asked of it, and its
handler.

```java
static <R extends Count> Comp<String, R> counted() {
  return Count.state.update(n -> n + 1).flatMap(x -> Count.state.update(n -> n * 10))
      .flatMap(x -> Count.state.get()).map(n -> "at " + n);
}

run(Has.<Final<Integer, String>>top().then(p -> putCount(p, Count.state.from(0))).handle(counted()));
// Final[state=10, value=at 10]
```

`putCount` is the function of section 4, of `Count`: an effect said of a template is put as any other
(`okay-tiny-sugar` writes it for one marked `@Effect`). The library's own effects have theirs:
`Std.choice(p, all())`, `Monads.maybe(p, maybe())`, `Async.put(p, h)`, and the step `Async::blocking`.

| Template | An effect said of it asks | Its handlers | The part gives |
|---|---|---|---|
| `State<S, F>` | `.get()`, `.put(s)`, `.update(f)` | `.from(initial)`; `.local(initial)` | `Final<S, A>`; `A` |
| `Fail<E, F>` | `.with(error)` | `.option()`, `.result()`; `.orElse(error -> value)`, `.orThrow(error -> exception)` | `Optional<A>`, `Result<E, A>`; `A` |
| `Emit<T, F>` | `.tell(item)` | `.told()`; `.to(sink)` | `Told<T, A>`; `A` |
| `Env<E, F>` | `.ask()` | `.given(value)` | `A` |

`Count` is an effect: it is in a row as any other. javac wants its handler; two states of two types are two
types in one row, `<R extends Count & Note>` (`StdTest.twoStatesOfOneType`); nothing is said at the start of a
chain, since the types are the effect's; and a handler of one never sees an operation of another — a state put
by a method around a part it knows nothing of does not answer that part's own
(`StdTest.aStatePutAroundAPartDoesNotAnswerThePartsOwn`).

What tells one such effect from another is the object that was made: `Count.state` is in every operation it
asks, and its handler is found by it. So a template said twice for one class is two effects, which javac takes
for one: the handler of one does not answer the other (`StdTest.aTemplateSaidTwiceForOneClassIsTwoEffects`).
Say it once, as a constant of the effect's type.

A template of your own is written as these are: a class `P<T, F>` that implements `Template<F>` and has the
effect's class; its operations, generic records that hold the template as `of` — which is how an operation
says what it is of; the functions
that ask them; and the handlers, made with `by(this, state, ret, op -> ..)`: `folding` for a handler found by
the template, whose clauses are given the template's own operations.

Two effects have no type argument and are used as they are:

| Effect | Asked with | Handler | The part gives |
|---|---|---|---|
| `Choice` | `choose(options)` | `all()`; `Choice.stream()`, first at the top | `List<A>`; `Stream<A>`, each way run as it is read |
| `Async` | `await(work)`, `await(all(works))` | `blocking()`; or `start(program, done)` | `A`; nothing: `done` is called |

Delimited control is a template too: a delimiter is a handler, and `shift0` its one operation, whose clause is
given the rest up to the delimiter, as `k`, and runs where the delimiter was — a deep handler is `shift0`'s
`dollar`. `shift`'s body runs under a delimiter of its own. Each delimiter, a prompt, is an effect:

```java
interface Ctl { Prompt<Integer, Ctl> p = Prompt.of(Ctl.class); }

static <R extends Ctl> Comp<Integer, R> twice() {
  return Ctl.p.<Integer, R>shift(k -> k.apply(1).flatMap(a -> k.apply(2).map(b -> a + b))).map(x -> x * 10);
}
run(reset(Ctl.p, twice()));                           // 30: the rest, times ten, gone on with twice
```

`dollar(p, value -> program, part)` gives the part's value to a return clause, outside the delimiter; a body
that does not go on passes it by. `reset(p, reset(p, shift0 k1. shift0 k2. 10).map(x -> 1 + x))` is 10 — the
second `shift0` reaches the outer delimiter, and `1 + []` is left — and with `shift` it is 11
(`PromptTest`). `reset` and `dollar` take the prompt, and so the row inside: what is outside, and the prompt's
effect, which is gone outside.

A prompt's shift keeps one answer type: the part and its rest answer the prompt's `A`. Where a shift is to change
it — the answer made a function of what fills a hole, printf's way — there is `okay.tiny.Control<A, I, O, R>`, a
file beside the kernel: it gives `A` to its rest, the rest answers `I`, and it answers `O`. `Control.hole(show)`
is a hole: the answer becomes a `Hole<X, I, R>`, which `fill(x)` goes on with. Parts are joined by
`Control.bind(part, a -> part)`, and javac infers every answer type; `Control.reset(part)` is a program as any
other, handled and run as ever:

```java
static <R> Control<String, String, Hole<Integer, Hole<String, String, R>, R>, R> format() {
  return Control.bind(Control.hole((Integer n) -> "" + n), (String n) ->
      Control.bind(Control.hole((String s) -> s), (String s) -> Control.pure(n + " is " + s)));
}
run(Control.reset(format()).flatMap(f -> f.fill(42)).flatMap(g -> g.fill("the answer")));  // "42 is the answer"
```

`Control.shift(k -> program)` is the rest as `k`, an `A -> Comp<I, R>`, and a body that answers `O` — the rest's
answers made another type, here the rest gone on with twice and its numbers made a string; `Control.lift(program)`
asks the effects of the row inside, handled outside the reset:

```java
static <R extends Count> Control<Integer, Integer, String, R> both() {
  return Control.bind(Control.<Integer, String, R>lift(Count.state.<R>get()), (Integer s) ->
      Control.bind(Control.<Integer, Integer, String, R>shift(k -> k.apply(s).flatMap(a -> k.apply(s * 10)
          .map(b -> a + "," + b))), (Integer x) -> Control.pure(x + 1)));
}
run(Control.reset(both()), Count.state.local(4));                                   // "5,41"
```

A hole's type says what fills it: a string in the hole of an int is javac's error. In direct style a method that
gives a `Control` is written with `$`, its loops keeping the answer type over a turn (`docs/direct.md`).

Every monad goes into a program of effects (`okay.tiny.Monads`). One that is an effect of its own is made one by
`from`: an `Optional` a failure (`Maybe`, handled by `maybe()`), a list or a stream a choice (`all()`), a future a
wait (`Async`) — in a program of any others, each handled where its handler is put:

```java
static <R extends Maybe & Choice & Count> Comp<String, R> mixed(Optional<String> name) {
  return Monads.<String, R>from(name).flatMap(n -> Monads.<Integer, R>from(List.of(1, 2)).flatMap(i ->
      Count.state.<R>update(s -> s + i).flatMap(none -> Count.state.<R>get()).map(s -> n + i + ":" + s)));
}
run(Has.<Optional<List<Final<Integer, String>>>>top().then(p -> Monads.maybe(p, maybe()))
    .then(p -> Std.choice(p, all())).then(p -> putCount(p, Count.state.from(0)))
    .handle(mixed(Optional.of("x"))));                     // Optional[[Final[1, x1:1], Final[2, x2:2]]]
```

Any monad at all is the base of a program: `reflect(monad, m)` asks its value, `reify(monad, program)` runs the
program in it, and the monad's own `bind` is given the rest of the program as a function, so a list goes on with
it for each value, a future when it ends (Filinski, "Representing monads"; `MonadsTest`). The base is outermost:
every other effect is handled inside it.

Java has no type of a type constructor, so a monad is named by a brand `F`, and its value holding `A` is a
`Kind<F, A>` (Yallop and White, "Lightweight higher-kinded polymorphism"). `Monad<F>` is typed as a monad is:
`<A> Kind<F, A> pure(A)`, `<A, B> Kind<F, B> bind(Kind<F, A>, Function<? super A, ? extends Kind<F, B>>)`. A
monad of one's own is its own `Kind`:

```java
record Writer<A>(A value, List<String> log) implements Kind<Writer.Of, A> {
  static final class Of { private Of() {} }                                    // the brand: Writer as a constructor
  static <A> Writer<A> of(Kind<Of, A> monadic) { return (Writer<A>) monadic; }  // the way back, checked by javac
  // pure, bind, note ..
}
static final Monad<Writer.Of> WRITER = new Monad<>() {
  public <A> Kind<Writer.Of, A> pure(A value) { return Writer.pure(value); }
  public <A, B> Kind<Writer.Of, B> bind(Kind<Writer.Of, A> m, Function<? super A, ? extends Kind<Writer.Of, B>> next) {
    return Writer.bind(Writer.of(m), a -> Writer.of(next.apply(a)));
  }
};
Writer<Integer> written = Writer.of(reify(WRITER, noted()));       // reflect(WRITER, Writer.note("begin")) inside
```

The JDK's monads have brands of their own, a value in by `of` and out by name: `OPTIONAL` of `ForOptional`
(`ForOptional.of(optional)`, `ForOptional.optional(kind)`), `LIST` of `ForList`, `STREAM` of `ForStream`, `FUTURE`
of `ForFuture`.

The order of two handlers is meaning. A failure inside a state keeps the state; a state inside a failure is
lost with the part (`StdTest.theOrderOfTwoHandlersIsTheOrderOfTwoMonads`):

```java
run(Has.<Final<Integer, Result<String, String>>>top().then(p -> putCount(p, Count.state.from(0)))
    .then(p -> putOdd(p, Odd.fail.result())).handle(countThenFail()));
// Final[state=1, value=Failed[error=no]]

run(Has.<Result<String, Final<Integer, String>>>top().then(p -> putOdd(p, Odd.fail.result()))
    .then(p -> putCount(p, Count.state.from(0))).handle(countThenFail()));
// Failed[error=no]
```

`Async` has a page of its own: [Asynchrony as an effect](async.md).

`Std` also has the usual shapes of a program — what a loop and an `if` are in a chain — so that they are not
written as a recursion each time:

| | |
|---|---|
| `forEach(items, item -> program)` | the body for each item, in their order: `Comp<Void, R>` |
| `collect(items, item -> program)` | what the body gave for each: `Comp<List<Y>, R>` |
| `fold(items, initial, (state, item) -> program)` | a state carried through the items: `Comp<S, R>` |
| `iterate(initial, state -> goesOn, state -> program)` | a loop with no list: the step again while the state says so |
| `when(condition, program)` | the program where the condition holds: `Comp<Void, R>` |
| `zip(one, other, (a, b) -> c)` | one, then the other, and a value of both |

```java
static <R extends Count & Log> Comp<Integer, R> basket(List<String> items) {
  return forEach(items, StdTest::<R>take)
      .flatMap(x -> Count.state.get())
      .flatMap(sum -> when(sum > 5, Log.emit.tell("heavy")).map(x -> sum));
}

static <R extends Count & Log> Comp<Void, R> take(String item) {
  return zip(Log.emit.tell("took " + item), Count.state.update(n -> n + item.length()), (told, counted) -> null);
}
```

Each is a program: nothing of a body is run when it is made, and a long loop takes no stack. A body may ask
less than the whole does (`length` only tells; `lengths` also has a state). Under a rest gone on with twice
each way goes through the items from where it was, with what it had collected (`StdTest.aLoopInEveryWay`).
javac infers their types, where a chain begins with one too: a row inferred narrow there widens at the
`flatMap`. Only a value's type that nothing but a lambda could say is said (`Async.<Long, R>await(done -> ..)`).

## 12. An entry point of an application

In a service, the place where handlers are put is an ordinary object whose methods are the entry points. It
holds what the handlers reach — here two maps and a counter; in a real one, repositories and clients.

```java
static final class Desk {
  private final Map<String, Integer> left;
  private final Map<String, Long> table;
  private int lastId;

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
```

`Desk` is what a container would make and inject. `place(cart)`, the business logic, knows nothing of it.

**The handlers put once, named.** `Desk.place` writes its chain, and so would every other entry point. `Has`
puts the handlers once and keeps them: a class of the application names what its use cases may ask
as the bound of its type parameter, and an entry point is a line:

```java
// the effects of the application, named: the one place it says what its use cases may ask
static final class Orders<V extends Stock & Refusal & Clock> extends Has.Named<V> {
  Orders(Has.Fixed<? extends V> handlers) { super(handlers); }
}

Orders<?> orders = Has.top().then(p -> putRefusal(p, refusing())).then(p -> putClock(p, clockAt(1700)))
    .then(p -> putStock(p, stock(left))).then(p -> Has.as(p, Orders::new));

Order order = orders.run(place(cart));             // and orders.run(program, see)
```

javac alone checks both ends. Where the effects are named — `Has.as(p, Orders::new)` — every effect in the bound
must have its handler put: one forgotten is an error there. Where a program is run, it may ask what is named and no
more (`HasNamedTest`; `src/test/negative/HasNamed*.java`). No type argument can say otherwise: what the handlers
answer is a capture, a type of no name, and javac makes `V` of it.

What it takes, and its limits:

- **Each run does the steps again**, for the type of its program — the same handlers serve a program of `Order`
  and one of `Long` — so a handler with a state begins anew, and two runs share nothing. They are handlers that
  leave the part's type as it is: one that makes an `Optional` of the part stays inside the program
  (`Has.row()`), where its type is said; `Has.as` refuses it.
- **The effects get a name where Java lets an intersection be written**: the bound of a class's type variable.
  The class is held as `Orders<?>`; each `run` then takes a program of those effects, or of fewer.

A program that waits is run by one set of handlers both ways ([asynchrony](async.md)): with `.then(Async::blocking)`
among its steps, `orders.run(program)` waits on the thread, and `orders.future(program)` — or
`orders.future(program, executor)` — runs the same program under the same handlers with no thread waiting
(`HasNamedTest.bothMeaningsOfWaiting`). `orders.later(program)` is the program under the handlers with only
waiting left to say, a `Comp<A, Async>`: for `Async.start`, or for a library that waits its own way.

**The same handlers for many programs, where `Has.Named` does not fit** — handlers that change the part's type.
A method cannot take "a program of any row that has these effects" as a `Comp`: a value has one row, and the one
the chain asks for is an intersection Java has no name for. An interface with a generic method can, and a
program is given to it by a method reference:

```java
interface Priced<A> { <R extends Prices & Clock> Comp<A, R> program(); }

static <A> A priced(Map<String, Long> table, Priced<A> in) {
  return run(Has.<A>top().then(p -> putClock(p, clockAt(7))).then(p -> putPrices(p, prices(table)))
      .handle(in.program()));
}

priced(table, GuideTest::pen);      // <R extends Prices> Comp<Long, R> pen(): fewer effects is a program of it too
priced(table, GuideTest::penAt);
```

The row is written once, on the interface. A lambda cannot be one of these — Java's lambdas are not generic —
so a program with arguments is a method of an object that holds them, or an anonymous class. Where the entry
points are few, a method for each, as `Desk.place`, is shorter.
[From ports and adapters](ports-and-adapters.md) takes a service written with interfaces to this, one port at a
time.

## 13. Tests

A test puts other handlers. There is nothing to mock and no container to start:

```java
run(Has.<Order>top()
    .then(p -> putClock(p, clockAt(0))).then(p -> putIds(p, ids(0))).then(p -> putRefusal(p, refusing()))
    .then(p -> putPrices(p, prices(Map.of("tea", 4L)))).then(p -> putStock(p, stock(Map.of("tea", 5))))
    .handle(place(cart)));
```

Three things a test can check that a mock cannot easily:

- **What was asked, as values.** Records are equal by their fields: `run(program, seen::add)` and
  `assertEquals(List.of(new Stock.Reserve("tea", 2), ..), seen)`.
- **That nothing else was asked.** The row is the list; a program that reads a clock has `Clock` in its type.
- **Every meaning of an effect.** The three handlers of section 6 are three tests of one program.

## 14. When something is wrong

**javac refuses** (`src/test/negative` has a program for each, and `NegativeTest` checks the reason):

| javac says | It is |
|---|---|
| `incompatible types: inference variable R has incompatible bounds` | an operation of an effect the row does not have; or an effect left without a handler |
| `the switch expression does not cover all possible input values` | an operation of the effect without a clause |
| `incompatible types: String cannot be converted to Long` | an answer, or a next state, of another type |
| `no suitable method found for run` | an effect still in the row of what is run |
| `inference variable F has incompatible equality constraints Clock,Stock` | a record of `Clock` that says `Op<.., Stock>`: its handler's clause is of another effect |
| `method putMail in class .. cannot be applied to given types` | a handler that asks an effect not put around it (and not staying); or one put around a part of another type |
| `method as in class Has<..> cannot be applied` | a class that names an effect no handler put answers; or a handler kept that changes the type of the part |

**When it runs:**

- An exception thrown in a program, a clause or an observer is thrown on as it is. It carries one suppressed
  `Fx.Where`: the operation asked last, and the handlers in force, the nearest first. Its stack trace is where the
  program was — the places it said of itself: in direct style every `$` says its own
  ([direct style](direct.md), Debugging); by hand, `Comp.bind(first, next, "shop.Order|place|Order.java|12")`.
- `no handler for X`, of an operation whose handler is there: its clause was made for another operation —
  `on` or `answer` was given another than the one matched. Such a clause is none for `X`, and the handlers
  around are asked: where one of them is of the same effect, it answers.

**Worth knowing:**

- The type said at `Has.top()` and `Has.row()` is what the whole gives, not what the part does: with `trying` around a
  part that gives an `Order` it is `Optional<Order>`. A handler whose result does not say what its part gives —
  `Handler<Mail, A, String, R>` — has to be told: `Shop.<List<String>, Object>logging()`.
- A handler's row is exactly what is around it. One that asks an effect is written generic in its row,
  `<R extends Clock>`, and is put only where a clock is put before it; one declared with a row of its own —
  `Handler<Mail, B, B, Object>` — is put only where that is the row around it: first, at the top. That is what
  makes the rest a clause is given say all it still asks: a clause may run it by itself (`run(k.apply(x, s))`),
  and a rest that said less than it asks would fail there (`HasRestRunByItself`).
- Handlers put once and used for several programs are a `var`: the type of the chain names a row javac
  inferred, which cannot be written.
- A row of several effects cannot be written as a type argument — `Has.<Stock & Clock, A>row()` is not Java.
  Put the handlers in a method whose type variable is that row: `<R extends Stock & Clock>`.
- A handler is found by its effect's class, and a class has no type argument: an effect with one is written as
  a template, and each use of it is an effect of its own, as `Std`'s are (section 11).
- Mutable state captured by a handler is shared by every way of a rest gone on with twice. The handler's own
  state — the second argument of `folding` — is not.
- Do not keep a `k` past its clause — unless the clause is made with `keep`, which is for that
  ([Asynchrony as an effect](async.md)).
