# The design, and why

The kernel is `src/main/java/okay/tiny/Fx.java`, 450 lines of code. This page records what was decided, what in
Java forced the shape of it, what was tried and left, and what an operation costs — so that none of it has to be
found again.

## 1. The decisions

1. **A program is a free monad.** `Comp<A, R>` is data: `Pure`, `Perform(op)`, `Asking(op, next)`, `Asked(op, f)`, `FlatMap`, `Mapped`, `Part`
   (a handler around a part), `Resume` (a rest gone on with). No threads, no bytecode transformation: direct style
   is given up for that, programs are written with `flatMap` and `map`.
2. **A handler is a fold of the part it is around** — a combination of fold and `flatMap`. It always has a state,
   always has `ret` (what it gives where the part ends with a value: of the last state and that value), and a
   clause for every operation of its effect. `Handler<F, A, B, R>`: the part gives `A`, the handler `B`, and its
   clauses ask the row `R` that stays outside the part.
3. **An effect is a signature; the handler is the monad that implements it.** `ret` is the unit, a clause with
   its `k` is the bind of that operation, the state and the result type are the carrier. One effect has many
   handlers: a refusal folded to an `Optional`, to a list of refusals with the value, to an exception.
4. **The rest of the part, `k`, is a plain function**: `BiFunction<X, S, Comp<B, R>>` — of the operation's own
   answer type and the next state. No witness is passed with the answer.
5. **`k` is a value.** It may be applied once, more than once, or never, and is never replayed. So is the state:
   a rest gone on with twice goes on with two states.
6. **Sets of operations are not in the kernel.** Many at once is an ordinary operation that holds a list; its
   handler sees them all before it answers (one query, a sum, a way for each).
7. **The names**: `row`, `top`, `handler`, `handle` for where handlers are put; `folding`, `handling`, `on`,
   `answer` for making them.

## 1a. The rule of the code

Nothing is weakly typed where a type exists. What has several kinds is a sealed type of records, one for each
kind — the nodes of a program, the steps of the machine. What must hide a type from the outside hides it as an
existential: a sealed interface without that type, over private records with it — `Case` over `Answer<X, ..>`,
`On<X, ..>`, `Keep<X, ..>` and `Leave` (the answer's type), `Handler` over `Fold<.., S, ..>` (the state's), and
what the machine is at, `At<Z>`, over `Run<A, Y, Z>`, `Give<A, Y, Z>` and `Done<Z>`. Nothing in the machine is
`Object`: `docs/machine.md` has the types and the few places taken on trust.

## 2. What Java forced

- **The answer's type is on the operation's record, not on the effect.**
  `sealed interface Stock extends Op<Boolean, Stock>` would be the natural way to say it, and a row of two such
  effects, `<R extends Stock & Refusal>`, is then refused: *Op cannot be inherited with different arguments*.
  So an effect interface has no generic supertype, and each record says `Op<Answer, Effect>`.
- **A clause for each operation, made by `on(op, ..)`.** With one clause for the whole effect, `k` would have to
  take answers of different types, and Java does not refine a type in a `case`. `on(p, clause)` reads the answer
  type off `p` once, and gives a `Case<F, S, B, R>` in which that type is hidden — so the arms of the `switch`
  have one type. `Case` is sealed, over one private record that has the answer's type: a clause of another answer type cannot be put there by a cast.
- **That is as short as it gets.** The effect is named twice on a record — `implements Stock, Op<Boolean, Stock>` —
  and every way to say it once was tried and is refused for the same reason, a generic supertype that two effects
  of one row give different arguments: `Stock extends Op<A, Stock>`; an answer-indexed family,
  `Eff<T> extends Op<T, Eff<?>>`; `Stock extends Effect<Stock>` with `Op<Boolean>` on the record. A family with
  only the answer, `Eff<T> extends Op<T>`, is accepted, but then `perform` needs the family's class, rows are
  `Eff<?> & ..`, a `case` still does not refine `T`, and `Get<S> implements State<S, S>` cannot be matched. A
  record that names another effect than its own is caught where its effect's handler is written: the clause is
  of the other effect (`OperationOfAnotherFamily`).
- **An effect with a type argument is a template, and each use of it an effect of its own.** The class is all
  the machine has of an effect: `State<Integer>` and `State<String>` are one to it. javac refuses the two in one
  row — *State cannot be inherited with different arguments* — but not where a row is hidden: a method generic
  in its part's row put a `State<String>` around the part, the part asked a `State<Integer>` meant for outside,
  and it was answered with a `String`: `ClassCastException`, in a program javac had passed. And no type
  argument — of the state, or a name beside it — can tell two of them apart in a row, for the same refusal
  meets any generic supertype they share: an effect cannot be made of a template by `extends`.
  So an effect is *said of* a template: `interface Count { State<Integer, Count> state = State.of(Count.class); }`.
  The type is the application's own and has no supertype, so any two are in one row; the template's operations
  are generic records that hold what was made — `Count.state`, a `Template<Count>` — and say it (`Op.of()`),
  and the machine finds a
  handler by what an operation says it is of, where it says, and by its class where it does not. The type of
  the state is javac's from the declaration — `State<Integer, Count>` — to every use, and it is the object's:
  an operation and its handler are of one object, so of one type. `by(of, state, ret, cases)` is `folding` for
  such a handler: its clauses are given the operations as what the template made them, and the one cast that
  says so is in the kernel, beside the search that makes it true. A template said twice for one class is two
  effects, and the handler of one does not answer the other: what javac cannot see there is a missing handler,
  not a wrong type. (First the operations held the effect's class, and two sayings of two types were one
  effect to the machine; a table of the classes said, kept to refuse the second, was taken out.)
  Tried and taken back on the way: a `Key<T>` that operations and handler shared, with `pass()`, a clause by
  which a handler let an operation go on outside — a value at every use, checked when the program runs; an
  effect's own record that held a template's operation, with the answer in its type (a constructor passed as
  a method generic in the answer, each operation giving its own clause) or with an `Object` for it and a cast
  — three lines for an effect, and too much to read.
- **One effect of a class in a row.** `<R extends State<Integer> & State<String>>` is refused by javac, which is
  as well: a handler is found by the effect's class.
- **Completeness is javac's.** A handler is `op -> switch (op) { .. }` over a sealed interface, and a `switch`
  expression that leaves an operation out does not compile.
- **The row is a set, and is inferred in an earlier call.** `Has.<R, B>row().then(p -> put(p, h)).handle(part)` is
  in this order because javac must fix the set of effects — `R` and each handler's — before it sees the part. With the
  handlers and the part in one call it infers the set from what the part asks, and accepts a part that asks more.
- **`R` and `B` are written at `row()`**: the row that stays, and what the whole gives. Handlers that only answer
  are generic in the part's type, so javac has nothing to infer it from.
- **Handlers are put outermost first, each with exactly the row around it.** Only so is that row known when a
  handler is put: it is what the handlers before it have made. A handler's clauses ask it, and the rest they
  are given is typed with it — so the rest says all it still asks. Put innermost first, as they were, a
  handler's row was the one outside them all, and its rest, which still asks the effects of the handlers
  between, said less than it asks: a clause that ran its rest by itself, `Fx.run(k.apply(x, s))`, in a handler
  with an empty row inside a handler of the clock, compiled and failed with *no handler for Now*. javac refuses
  that now (`RestRunByItself`). The price: what is said at `row()` is what the whole gives; a handler whose
  result does not say what its part gives has to be told it; and a handler that asks is generic in its row.
- **The effect's class is passed** (`folding(Stock.class, ..)`). The machine needs it to route an operation.
  Reading it from an empty varargs array (`F... effect`) works and was tried; it was taken back: a hidden
  parameter, a class read at run time, and a pitfall where a handler is made generic in its effect.
- **A row of several effects cannot be written as a type argument.** `Has.<Stock & Clock, A>row()` is not Java:
  such a row is a type variable of the method that puts the handlers, `<R extends Stock & Clock>`.

## 3. The machine

A trampoline of typed moves. The rest of the program is a stack of parts — one for each handler in force — each
a stack of steps: steps are `Rest<A, Y>`, from a value of `A` to the value of their part; parts are
`Around<Y, Z>`, from what the innermost gives to what the program does. What the machine is at is a value,
`At<Z>` — a program of `A` to run, or a value of `A` to give, with steps from `A` to `Y` and parts from `Y` to
`Z` — and a move takes one and gives the next. javac checks that the three fit at every move.

- `perform(op)`: the nearest part whose handler's effect the operation is of is found. A clause made by `answer`
  is answered in place, nothing taken off. Otherwise the rest, to the end of that part, is taken off as `k`, and
  the clause runs as a program of what is around that part.
- `k.apply(answer, next)`: the parts taken off go back on top of what is run now. The states of the parts inside
  the handler's own are as they were when the operation was asked; those around it are as they are now; its own
  is `next`. They go back as parts made anew of those taken off, which the rest goes on holding.
- The end of a part: `ret` of the handler's state and the part's value.
- The state of a handler is in the record of its part, with the handler, and moves on there: a new state is
  one write, whichever part it is. A part that is run is the machine's alone — a rest taken off takes its parts
  with it, and goes on with parts made anew — so nothing is copied to keep a rest's states its own.

## 3a. Leaving, closing, failing

- `leave(value)` is a clause for any operation of its effect. It has no operation to read the answer's type
  from, so it cannot go on with the rest: it only leaves the part. No rest is made for it: what the part was
  to close is closed there and then, and the value goes on below.
- `ensuring(part, after)` puts a mark among the steps. The value passes it and `after` is run: the part has ended.
  When a clause is given the rest, a mark with that rest (`Left`) is put under the clause; when the clause ends and the
  rest was never gone on with, it was left, and the marks in it are run, the innermost first. A clause that only
  goes on takes its mark off with it. Under an exception every mark still in the stack is run, and what a closing
  throws is added to the exception.
- `catching(part, type, recover)` puts a mark too (`Catching`), which does nothing when the value passes it. Under
  an exception the machine looks out from where it stood for the nearest such mark of the exception's type; the
  marks before it are run as under any exception, and the program of the exception goes on from the mark, with
  the steps and the part it is in. One walk out serves both — closing a left rest and going out under an
  exception — stopping at a mark that catches or at none. What the observer throws is caught by no mark: it is
  not the program's.
- Monads go into the effects two ways, and neither is a node of the kernel. One that is an effect of its own
  is mapped to it — `Optional` to `Maybe`, a list or a stream to `Choice`, a future to `Async` — and is handled
  anywhere, beside any other effect. Any monad at all is a base (Filinski): `reflect` asks its value, and the
  handler of `reify` — outermost, nothing left outside — gives the monad's `bind` the rest as a function that runs
  it, by `run`: so a list goes on with it for each value, a future later, on its thread. A run within a run is a
  stack frame a reflect, which a strict monad pays in stack; a @Direct method of a JDK monad is therefore its
  effect's program, run by that effect's handler, and only a monad of one's own is reified.
- Delimited control is not a node of the kernel: a deep handler is `shift0`'s `dollar` — its clause is given the
  rest up to it, runs where it was, and the rest goes on under it put anew — so `Std.Prompt` is a template of
  one operation, `shift0`, and `shift` is `shift0` with its body under a `reset` of its own. The return clause of
  `dollar` gives a program, not a value, so the delimiter gives a program and it is run after it
  (`flatMap(c -> c)`): the return clause, and a `shift0`'s body, run where the delimiter was.
- `run(program, see)` gives an observer every operation asked, before it is answered; what it throws stops the
  program there. It is the one thing a handler cannot do alone — see the operations of every effect — and is the
  second argument of `run`, not a part of a program: an application has one.
- A rest gone on with twice ends twice, and is closed twice. A rest kept and gone on with after its clause has
  ended is closed when that clause ends, and again when it ends itself — unless the clause is made with `keep`.
- `keep(op, clause)` is `on` without the mark under the clause: the rest is not taken for left when the clause
  ends. Its keeper goes on with it later, in a run of its own — `run(k.apply(x, s))`: `k` is a value, and the
  parts taken with it go back on top of an empty stack as on any other. It is all the kernel has for
  asynchrony: `Async` (an operation that holds the work to start — a plain function given what to call when
  it has ended; `blocking()`, where the thread waits, and `start`, where the rest goes on from that call) is
  written with it and nothing else. That a kept rest asks nothing outside is not in the types for a handler put by hand; `start` takes a
  `Comp<A, Async>` and puts the handler itself, so there it is.

## 4. Tried, and left

| Tried | Why it was left |
|---|---|
| for `Has`, one `put` for any effect, `<F> Has<M, ? extends F, ..> put(Has<P, M, ..>, Handler<F, ..>)`, or the effect's own word beside the effect (`Count.handled(..)`) | the first is not Java: the capture's bound would be `F & M`, of two type variables (javac: "not within bounds"; `X extends A & B` of type variables: "may not be followed by other bounds"). The second ties the effect to its handlers, which the author would not have. So each handler says its effect in its own signature, and a handler of a template is a function of a few lines an effect; nested calls `h2(h1(top()))` are not inferred with captures, so the chain is `then` |
| `Control` as a program of a prompt of its own (`Std.Prompt`): its binds `Comp`'s, `shift` the prompt's, `reset` its delimiter, the answer types phantoms of the wrapper | binds cheaper — 11.7 ns against 16.6 (`ControlBench`, a chain of a thousand) — but a shift through the prompt's handler 2.2 times dearer: printf of two holes 189 ns against 85, and holes and shifts are what `Control` is for; an observer would see the prompt's operations, and casts unchecked more. Kept a continuation of its own |
| handlers put by a chain of the kernel's, `Fx.<B>top().handler(h).handle(part)`, public, its rows held by `okay-tiny-check` | the chain's row is a type variable bounded by the handlers' effects: written by hand, `top().<R, A>handler(h)`, it may say more than they answer, and the program compiles. An annotation processor refused that, but a check that is not javac's is one a build may leave out. The chain is the kernel's own now, in its package; outside it handlers are put by `Has`, whose set is a capture no type argument can say, and `okay-tiny-check` says only, plainly, which effect is left where javac refuses |
| `Has.top()` and `Has.row()` answering a capture too, `Has<R, R, ?, B, B>` | javac (21 and 26) refuses a step after a handler is put, in a `row()`, of an effect that stays — `type argument CAP#1 is not within bounds of type-variable Z`, though the bound holds (`RandomHasTest`'s parts). They answer `Object` and `R` themselves: nothing to forge there, what is answered is what stays |
| a put function taking a handler that asks what is around it or less, `Handler<F, X, A, ? super M>`, so that one of a row of its own (`Handler<Notes, String, String, Object>`) is put anywhere | not sound: the rest a clause is given is typed with the handler's row, so a handler of the row `Object` put inside a handler of `Count` is given a rest that says it asks nothing and asks `Count` — run by itself, `run(k.apply(x, s))`, it compiled and failed with *no handler for Get* (`HasRestRunByItself`). It was there for a day. A handler of a row of its own is put first, at the top, where `Object` is the row (`Has.top()` answers `Object`, not a capture) |
| several handlers in one call by types alone, `run(part, h1, h2)` or `run(with(part).around(h1).around(h2))`, so that javac infers what each gives and `top()` need not name it | not sound by types: the row inside the handlers is a type variable bounded by their effects, and inferred together with the program it is made as large as the program asks — a program that asks `Log` ran with a handler of `Count` alone compiles. Rows are exact where each `handler(..)` is inferred alone, as in `top().handler(..)`. One handler is sound — its effect is its own, exactly: `run(part, handler)`. Several, what each gives inferred, are put by `Has`, whose set is a capture no type argument can say; a `run(part, h1, h2, ..)` checked by `okay-tiny-check` was there for a while and went with it |
| a handler that only answers as a kind of its own, answered in place | one kind of handler; `answer` keeps the speed without a second kind |
| `leaving(..)` and an opaque `End` for the part's value, so that the part's type is inferred | a clause that does not apply `k` says the same; the price is `A` written at `row()` |
| sets of operations in the kernel (`perform(a, b)`, a function of answers, an `Iterable` of answers) | an operation that holds a list does it with no support |
| one clause for the whole effect with `k.resume(op, answer)` | `k` stops being a function; what it gave — any operation leaves the part — is `leave(value)` |
| a block of named answers asked in rounds (`plan`) | it lived on sets of operations |
| the state in the stack's records | a handler with a state outside six others cost 57 ns an operation, not 30 |
| the effect's class read from an empty varargs array | see above |
| the machine as one loop over variables of type `Object` — the program, the value, the steps, the parts — with casts where a hidden type was opened | a trampoline of typed moves over `At<Z>`. A state costs the same or less; an operation answered in place 6.0 ns, not 5.0 (section 5 says of what); 118 lines more |
| the typed moves calling each other, the three put down in fields every 32 calls | a call stack as the mechanism; the trampoline needs no fields and reads nothing on trust |
| one interface for which operations are a handler's own — `Own<O, F>`, a function from any operation to it as the clauses take it, or none — in place of `Op.of()`, `Template` and the two kinds of finding; `Op` a marker with no method, the templates an ordinary use of the kernel | a handler found by an object then asks every operation what it says, at every part it is not of: a state outside four other effects of templates cost 23 ns an operation, not 15.5 (`StateBench.templateOutermostOfFiveTemplates`), and every other lane 0.5 to 3 ns more. `of()` is asked once an operation, and a miss is one comparison |
| `Std`'s state, failure, stream and given as generic effects found by their class — `get()`, `state(0)`, `option(String.class)` | templates, and effects said of them (section 2): found by class alone, a handler of one type answered another's |
| a clause as one record for its four kinds (`answer`, `on`, `keep`, `leave`), with fields left empty and a flag | a sealed type of four records, each with what it needs: `leave` has no operation and no answer's type. An operation answered in place costs the same; one whose clause takes the rest, the same to 2 ns more |
| a step as one record with flags (`mapped`) and a mark of type `Object`; `Case` and `Handler` as classes with `Object` fields | each is a sealed type over records now, the hidden type an existential inside: fewer casts, and the step 2 to 6 ns an operation faster |
| the states of the handlers in an array by the depth of their parts, the innermost in a variable of the loop; copied before a write once a rest had it | each state is in its part's record, with its handler: no array, no depth, no copying. 22 lines less, and a state outermost of seven costs 16.4 ns, not 19.4 |
| in a rest put back, always a copy of the states with those inside copied in — without the case where nothing around has changed, which is one `clone` | a state outermost of three cost 36 ns an operation, not 30 |
| one method, `follow`, for an answer given to what was asked — by `answer`, by a clause that only goes on, by a rest put back — where each does it in its own lines | a call more on the path of every answer in place: 18–27% slower (one kind, two kinds, the innermost of seven, a state alone) |
| the methods of a loop in direct style static, generic in the row, with no object of the loop held by a lambda | 7% (`ShapeBench.staticOnes`: 6.6–6.8 ns a turn against 7.1–7.8 as written, three rounds; by hand 5.1–5.6), and a static method sees none of the method's locals, its type variables or its class's instance: each a parameter more, the row's bounds said anew, and a way back where one cannot be. Not for 7% |
| a method of Optional with no loop as a chain of `Optional.flatMap` | what a `$` of an `Optional` costs is not its handler — present, `from` is `pure` — but the program's nodes and the machine; and with no loop a method is a few `$`, tens of ns a call. The ×3.8 is a loop's, where a chain of a strict `flatMap` would grow the stack: a second way of rewriting for nothing that shows |
| a turn of a loop in direct style made cheaper by taking away `$next` (the step made where the turn ends) or `Do.bindIn` (`Comp.bind` called) | neither moved the time out of the noise (`ShapeBench`: 7.1/7.9 as written, 7.9/7.2 without `$next`, 7.1/7.0 without `bindIn`, 6.1/5.5 by hand, two rounds): what costs is the shape — a lambda that holds the loop's object, against a static method calling itself — which a loop's methods, that read the method's locals, cannot leave |
| `catching` as a node of its own, `Catch`, beside `Ensure` | an eleventh kind of node in the machine's `switch` made every program slower, those that catch nothing too: 10.3 → 12.5 ns a node of many kinds, 6.1 → 7.1 an operation, 3.2 → 3.6 a call put off (two rounds each, master and branch in turn). One node, `Marked(part, guard)`, for both — a part with a mark after it — keeps ten kinds and the old times |
| `Top` one object for every run, as `End` | a loop of `defer` 9% slower (2.94 → 3.20 ns a turn, three rounds of three), for one object a run |
| the machine's `switch` over the ten kinds of node, and over the four of steps, as chains of `instanceof`, the frequent first — a sealed `switch` is an `invokedynamic` that gives the index of a case, then a `tableswitch` on it, two dispatches where a chain does one, and in a loop over records of eight kinds mixed at random it was 1.4 times a chain | slower where it was to help: lanes of many kinds of node and operation (`eightKinds` 9.6 → 10.9 ns, `nodesOfManyKinds` 11.4 → 12.9, `threeEffectsDeep` 13.6 → 14.2; minima of five rounds in turn), faster only where one kind is asked over and over (`everyWay` 54.8 → 50.8). The machine's nodes are not a uniform mix: a chain pays for every kind before the one asked |

## 5. What it costs

JMH 1.37, Temurin 21, Apple silicon; ns an operation, each ± under 0.5 (`./gradlew jmh`):

| | ns |
|---|---|
| `answer`, the handler the innermost of seven | 5.7 |
| `answer`, the handler the outermost of seven | 6.3 |
| an answer and two `map` | 17.5 |
| a counter (a state that moves on at every operation), alone | 7.3 |
| the counter the innermost of seven | 7.6 |
| the counter the outermost of three | 9.6 |
| the counter the outermost of seven | 9.6 |
| a state said of `Std`'s template, alone | 13.0 |
| that state the outermost of seven | 12.9 |
| that state outside four other effects said of templates | 12.8 |

A free monad makes five or six small objects for an operation; that is the floor. Next to a query to a database
it is nothing. `ensuring` and the note of where a program failed cost one to two of these nanoseconds: a mark
under every clause that is given the rest, and a test for marks at every step.

**Tail calls.** A call in the tail of a function given to `flatMap` leaves nothing in the stack of steps: two
functions that call each other 10^8 times run in a stack of 256k and a heap of 64m, at 43 ns a turn with a
state read and written (two operations), 2.2 ns with nothing asked (`defer`). Not tail calls, measured too: a
call with a `map` after it, or inside `ensuring` — the heap grows by a step a level; a call inside a handler put
anew — a part a level, at the same cost each (3·10^6 levels: 0.4 s). A rest taken off through all those parts
goes back by a loop as well: the parts made anew from the outermost in, in no stack (300 000 levels, every way of a
choice under them, in a test).

`defer` is a constructor of the program, and one line of the loop. As `pure(null).flatMap(..)` it was two turns
and four objects, 5.9 ns; it is the one word a program without it cannot say cheaply — a call put off — and the
kernel's own `Part` was already such a thing for handlers. It is the last case of the loop's `switch`: put
before `Part` and `Perform` it cost a counter 3 ns an operation.

A part more costs the same however deep it is. When the states were in an array that every new part copied,
parts one in another cost the square of their depth: 10^5 levels, 0.6 s; now 0.05 s.

**How far these numbers hold.** They are of a machine with nothing else running. With another process busy, a
state outermost of seven gave 33 to 41 ns from one run to the next, for this kernel and for the one before it
alike: two kernels are compared by runs taken in turn, several of each, and by their least.

**An operation and what follows it are one node.** `perform(op).flatMap(next)` is `Asking(op, next)` — the node a
free monad is named for — not a `FlatMap` of a `Perform`. Where the operation is answered in place the machine
gives the answer to `next` at once: no step is put on the stack and taken off it, and one object less is made.
An answer cost 10.1 ns and costs 6.9 (the innermost of seven), 15.2 and 12.3 (the outermost).
`perform(op).map(f)` is a node of its own as well, `Asked(op, f)`, and what is put after it is put into it: a
`map` makes one function of the two, a `flatMap` one `Asking` whose program is of both. So an operation, the
maps after it and the `flatMap` after those are one node and one move, where they were a node and a step
each: an answer and two `map` 17 ns where it was 21, a step of `Std.fold` that maps its operation 19 where
it was 22. (`Asked` is not a third kind of asking node to the machine, which makes an `Asking` of one that
has nothing after it: with three kinds, the call of what follows an answer would be of three classes, and
no longer one the JIT sees through.)

**A clause that only goes on is answered in place.** `on(op, (s, k) -> k.apply(answer, next))` gives the machine
`k` applied, and nothing else: the machine sees that what the clause gave is its own rest gone on with, and
takes nothing off and puts nothing back — it sets the state and gives the answer. This is the general case of
which `answer(op, value)` is one; no word of its own was needed (one was tried: `answer(op, s -> x, s -> next)`).
A counter cost 18.9 ns and costs 9.0; outermost of seven, 33 and 16.4.

**What a typed move costs, measured.** The loop over `Object` variables answered in place in 5.0 ns; the
trampoline first did in 6.5, with the same 64 bytes made an operation (`-prof gc`), so the difference is code
and not objects. A third of it was the way back to the loop after every answer: the next program written to
the `Run`, a field of an object and so a store with the collector's barrier, and a call through `At`. An
answer in place now goes on within its move, up to `STEPS` times, as a value already did through steps: 6.0.
Of the nanosecond left, 0.3 is the operation kept for `Fx.Where`; the rest is not found — the `of()` asked of
every operation and the `switch` over sealed types are what is new in that path.

**An answer and two `map` gives 17 or 22 ns**, from one fork of the JVM to the next and at times within one,
under G1 and under the parallel collector alike; the kernel before the trampoline gave the same two numbers.
It makes 224 bytes an operation, ten gigabytes a second: it is the speed of making objects that is measured
there, and it is not the kernel's to settle.

**What a handler is found by is a type of two, not two fields of which one is empty.** A handler held a
class and an object, one of them none, a class of no instances for the handler found by an object, and its
clauses under a cast for both. It holds a `Cases`: `OfClass`, which gives its clauses the operation by
`Class.cast`, or `OfObject`, with the one cast a template needs; the type the clauses take is hidden in it,
as the state's is in `Fold`. The search asks each part `has(op, of)`, a call where there were two loads: an
answer from the outermost of seven costs 15.8 ns, not 13.4, and a template's state 13.4 and 15.5, not 15.3
and 17.6. With it went the other places where one type stood for several: a case's answer type is opened
once, for the operation asked, and not in each of three records; the two marks are one kind; `Top` is
made, not one object of every type; the nodes and the handlers being put say the row they hold. Thirteen
places were marked unchecked, and six are (`docs/machine.md` lists them). `End` is the one that came back: a
handler put around every item of a loop made an `End` each time, 16 bytes of 304, and it is one object of
every type again, with its cast.

**A clause that only goes on is answered as `answer` answers.** The steps of a rest — the `Then` of what
follows the operation — were made before its clause was called, and the answer was then given through them,
by the loop. No step is made for it now: a rest holds what was asked — the node, which gives the program that
follows from an answer — and the steps after that, so it is whole when its clause is called, and a clause that
only goes on gives its answer straight to what follows, within the move. (For a while the steps were put in
the rest after the clause had returned. A clause made with `keep` may run its rest inside itself — a callback
given to work already done is called there and then — and found it without steps:
`ScenariosTest.aRestKeptMayBeRunWithinItsOwnClause`. Nothing of a rest is written after it is made, but the
flag that it was gone on with.) A counter made 112 bytes an operation and makes 92; it cost
9.0 ns and costs 7.5, a template's state 12.8 and 11.9. It goes on within the move only where the part that
answers is the innermost: for a template's state the outermost of seven, going on within the move cost 19.5
ns where the way back to the loop costs 14.6 (it was 15.5) — a longer move, which the JIT no longer made one
piece of.

**A template costs what its program costs.** A state said of `Std`'s template makes 187 bytes an operation
where the counter makes 92, and that is not the template: the same program over an effect written by hand and
found by its class (`StateBench.byHandAlone`) makes 172 and takes the same time within what a run varies by.
The difference from the counter is the program's — an operation that holds a boxed value, a clause that
reads it, a handler of two operations and not one.

**A rest that is kept is always taken off.** Where a clause made with `keep` went on with its rest at once,
the machine went on in place and gave the rest copies of its parts, lest the ones being run change under it:
a second way to hold parts, with two fields and three methods of its own in `K`. A kept rest now goes the one
way every rest taken off goes, and nothing a rest holds is ever run. It costs that path 12 ns — and `Std`'s
asynchrony, the one place that went that way, does not: with nothing to wait for it answers with `answer`
(`StateBench.awaitDone`: 43 ns before and after).

**Asynchrony: a callback called as it is given.** `start` ran the rest from the callback of the work
waited for. A `CompletableFuture` that has ended calls a callback where it is given: for work that ended
between the test for it and the giving, the rest ran inside the clause, a run in a run, and with work that
ends quickly the stack only grew — measured, 27 frames at a wait became 86 to 888 over twenty thousand
waits, and a `StackOverflowError` in a stack of 256k. The clause now tells that case and goes on with the
rest as a program of its own run: 27 to 31 frames, however many waits.

**Asynchrony on plain functions.** The effect held a `Supplier<CompletionStage<X>>` and `start` gave a
`CompletableFuture`: a library's type in the effect, and a chain of `thenCompose` that grew by a link at every
wait — measured, a loop of real waits kept about 60 bytes a wait to its end (62 MB at 10^6), and cost 750 to
1300 ns a wait. It is a function now: `Work<X>` is given `Done<X>` to call, the one operation holds one work, and
the program's own end is a call of `done`. Many at once is a function of works (`all`), a program is a work
(`work(program)`), a stage is a work at the edge (`stage`), and the future is a `done` (`future`). Each stretch
between two waits is a run that ends: a loop of 10^6 waits holds 1 MB at its last as at its first, at about 130
ns a wait. Who goes on with the rest — the one that started the work, if it had ended by then, or the one that
ends it — is settled by one atomic step, whatever the threads; the test of the thread that the callback of a
`CompletableFuture` needed is gone.

**Cancelling, on the same functions.** `start` gives back a `Runnable`. A work says how it is stopped as it
starts — `done.whenCancelled(stop)`, a default method that does nothing for a `done` nobody cancels — rather
than `start` returning what stops it: a work that cannot be stopped stays `done -> ..`, with nothing to give
back. Cancelled, the wait ENDS, with a `CancellationException`, by the same atomic step that ends it with a
value: so a cancelling is thrown where the program waited, what was open is closed by the machine as under any
failure, and the kernel knows nothing of it. A program between two waits is cancelled at the next, which is not
started; `all` stops each of its works that has not ended; a program as a work is cancelled with its waiter;
under `blocking()` the cancelling is the thread's interruption. What a wait costs with it, 10^6 waits, two runs
on a machine busy with other work: 132 and 147 ns where the work ends as it is started (75 without — a wait now
makes what stops it and what cancels it), 117 and 145 ns where another thread ends it (123 without).

**One object hears a started work.** A wait was made of a dozen: two atomics, what stops the work, three
functions over them and a `done` of three more. And "heard once", "the first of three" and "how it is stopped"
were said four times — under `start`, under `blocking()`, in `all`, in `first` — each its own way. It is one
class now, `Heard`: a single reference that holds what stops the work until it holds how it ended, a value, a
failure and a cancelling settled by the one step. A wait under `start` is a `Heard` that keeps the rest. Measured
against the code before it, three runs of each in turn, 10^6 waits: 86 to 92 ns where the work ends as it is
started (105 to 109 before), 118 to 124 where another thread ends it (141 to 147).

**The first of several, and a limit, are functions of works.** `first(works)`: each started, the first to end
is what it ended with, the others stopped before `done` is called. `within(work, limit)` is `first` of the work
and of the limit turned into a failure, so nothing new was needed for it; the limit is ANY work, which is what
lets a test end it by hand, and `after(time)` is the one place the clock comes in — the JDK's delay, at the
edge. Its failure is a type of its own, `Async.TimedOut`, unchecked: the JDK's `TimeoutException` is checked, and
would reach the program wrapped in a `CompletionException` where a cancelling reaches it as it is. Neither the
handlers nor the kernel know of any of the three.

**Every closing is done, whatever another throws.** Where a part was left — by `leave`, or by a clause that
did not go on with its rest — the first closing that threw stopped the others of that rest: an `ensuring`
around one that failed was never run (`ScenariosTest.aClosingThatFailsKeepsNoOtherFromClosing`). Closing
goes through every mark now; what the first throws is thrown on when all are closed, the others added to it.
And it cannot go round for ever on steps that are not there, as it once did on a rest without its steps.

**A clause made for another operation is no clause.** `on(op, clause)` reads the answer's type off `op`, and
the machine opens that type for the operation asked only where the two are one object. Where a handler gives
a clause made for another — `on(new Now(), ..)` for the `now` it matched — the machine once threw, from
inside the place that opens the type. It has no clause for that operation now, and the search goes on to
the handlers around; with none of them of that effect it ends as any search does, `no handler for Now`
(`ScenariosTest.aClauseMadeForAnotherOperationIsNoClauseForThisOne`). What is given up: a handler of the
same effect further out answers, and the slip is not told.

**At a depth of seven the same code is fast or slow from one start of the JVM to the next.** A counter whose
handler is the outermost of seven costs 17 ns in seven starts of ten and 32 to 43 in three
(`StateBench.counterOutermostOfSeven`, ten forks). The JIT's own record says why (`-XX:+PrintInlining`): in a
slow start `Machine.ask` has been compiled by itself first, into much code — it has the answer, the clause
and, through the move that goes on, `run` again inside it — and is then not inlined into `run`: *already
compiled into a big method*. Which of the two is compiled first is chance. With C2 alone
(`-XX:-TieredCompilation`) the slow form comes every time, 28 ns, so it can be studied. Tried against it and
left: the move that goes on as a loop in `run` in place of a call of `run` — an answer given where it was
asked is returned as a `Run` of the same steps and parts, and `run` goes on with its program. The parameter
`more` leaves five methods and the rule of the innermost part goes; but the `Run` is then made at every
operation, and every lane is about 3 ns slower (an answer 9, not 6). `-XX:MaxInlineLevel` and
`-XX:FreqInlineSize` change nothing. What ended it is the next paragraph: the search is no longer in the way
of a program that loops, and the slow start with it.

**A handler found is not looked for again.** A search went from the innermost part outwards at every
operation — an answer from the outermost of seven cost 14 ns where the innermost cost 6. But a program asks
from the same parts again and again. So a part keeps the parts further out that operations asked from it were
found in: an operation is of one effect, so one that a part kept there has is that part's — no nearer part
has it — whatever kind of operation it is, and is not looked for. The parts around a part are never others,
so what was found among them stays found; parts made anew for a rest gone on with are other objects, with
nothing kept (`ScenariosTest.theHandlerFoundLastIsThatOfItsOwnPartsOnly`). The innermost part is asked first
and of itself. An answer from the outermost of seven costs 6.3 ns, a counter there 9.6 (it was 15.6, or 32 to
43 in three starts of ten), a template's state 12.9 (13.8); with no depth, the same as before.

What is kept went through two forms before this one, and `KindsBench` is what told them apart. One search
kept in the machine by the operation's class: eight kinds of one effect asked in turn of a handler seven deep
missed every time, 28 ns where it is 13. One search kept in the machine by the part found: three effects
asked in turn, their handlers seven, five and three deep, put each other out, 22 ns where it is 17.

**The program's functions are called only where the machine stands.** What follows an operation is the
program's function, and it may throw; what is open is then closed from where the machine is at — the move
that began. So a function is called only in a move that stands on the steps and parts it belongs to. A rest
gone on with was, for a day, the one place that broke this: it called the function while it put the parts
back, before any move stood on them, and an exception there closed nothing of them
(`ScenariosTest.whatFollowsAnOperationMayThrowAndWhatWasOpenIsClosed`; `WaysTest` throws from such
functions too). It gives the answer now, as the next move, to a step that calls the function.

**A rest taken off and put back** is what `StateBench` does not measure, where every operation is answered in
place; `RestBench` does. A clause that does something after its rest has ended — `k.apply(x, s).map(..)` —
costs 24 ns an operation and makes 290 bytes, where one that only goes on costs 7: the rest as a value, its
mark, the part made anew. Every way of ten choices of two costs 56 ns a rest gone on with, most of it
`Std.all`'s lists — a list of one for each way, made as `Collections.singletonList`, and two put together only
where neither is empty (it was 63). A rest gone on with, a mark the value passes, and a part left by `leave`
go on within the move. Where the machine
stands matters only should something be thrown — what is open is closed from there, and a mark passed is not
run again — and it is said only then, by a `catch` that costs nothing until something is thrown. As a move
of its own for each, it was 29 ns and 336 bytes.

**Where the machine calls itself, and where it could loop.** A move may go on within itself — an answer given
where it was asked, a call put off, a step down into `flatMap` — by calling `run` again, up to `STEPS` times;
then it gives the next move its turn, and the stack is bounded. A step down changes the type of what the
program gives, so it cannot be a loop over one typed variable; an answer in place does not, and could be.
It was tried as a loop twice. With the next program returned as a new `Run` of the same steps and parts, which
`run` then goes on with: the `Run` is made at every operation, 3 ns more on every lane. With the `Run` of the
move written in place and returned as it is — the loop goes on while it is given that very object back, no
cast and nothing made: an answer costs 6.5 ns where the call costs 5.9, from the outermost of seven 8.0 where
it costs 7.2 (the write of the next program into the `Run`), a template's state 12.5 where it costs 13.9. The
counter `more` would leave five methods and the rule of the innermost part would go; a field written at every
operation and a `Run` that may be none come back. Neither faster nor simpler: the call stays.

**A program of many kinds of operation.** `StateBench` asks one kind in a loop; whatever the machine calls on
an operation is then a call of one class, and the JIT makes it none. `KindsBench` asks eight kinds of one
effect in turn: 16 ns an operation where one kind costs 7.5. Part is the handler's own `switch` over eight
records. Part was the machine's: it asked every operation what it is of, `of()`, a method of the operation —
of eight classes, a call through the interface each time, for an answer that is none unless the record is a
template's. A handler found by a class looks at the class alone now, and `of()` is asked only by a
template's handler and by a search past the innermost one: eight kinds cost 12 ns. What is given up: a record
that both says `of` and is of a class effect is found by that effect's handler too, where it was not; it is
said on `Op.of()` that such a record is not to be made.

**Direct style: a `$` is a `flatMap` and nothing more.** `Do.bind(first, next)` gave `flatMap` a function of
its own that called `next` — to say `next`'s row anew. One function for every `$` of every method: an object
more at each, and a call that is of every `next` in the program, so never one the JIT can see through. A row
is a phantom: `next` is given as it is. A `$` cost 15.5 ns and costs 10.5 (two operations a turn, answered in
place).

**A handler around every item.** A handler put around a small part again and again — a failure caught at
each item of a loop — costs 31 ns and 303 bytes an item where an operation costs 8 and 86
(`KindsBench.aHandlerAroundEveryItem`): the part, its steps' end, two moves, the handlers being put. `Std`'s
handlers that take nothing — `option()`, `result()`, `told()` — are made once for a template and not at
every call: they hold no value of the part's type, so one serves every part. It was 34 ns and 351 bytes.

**`Std`'s loops.** `forEach`, `collect` and `iterate` were written with `fold`, and `fold` with a `map` of
the body at each item; an operation of the body was then not followed by a `flatMap`, and was two nodes and
more. `LoopBench`: 19, 29 and 28 ns an item where the same loop by hand costs 8. Each has a recursion of its
own now, in which the body is followed by a `flatMap` and nothing else: 11, 16 and 16.

**`update` is one operation.** `state.update(f)` was a `get` and then a `put`: two operations and the nodes
between them, 35 ns and 408 bytes a turn (`LoopBench.update`). It is an operation of its own, `Update(f)`,
whose clause goes on with the function's value of the state: 15 ns and 192 bytes. What is given up is in what
an observer sees: `Update[f=..]`, a function, where it saw `Get` and `Put[state=..]`, the new value. A program
that wants the value seen says `get` and `put` — or puts `state.seen((before, after) -> ..)` nearer the program
than the state's own handler. That is a handler like any other, and no word of the kernel: it answers no
operation itself but asks each again outside, where the state's handler answers, and is given the state
before a change and after it, of their own type. It costs nothing where it is not put, and 57 ns a change
where it is (`LoopBench.updateSeen`): an update is a get and a put outside, each with its rest taken off.

**Direct style costs a third or more a turn** (`direct/src/jmh`, `DirectBench`: ns a turn, two rounds, the same
both times; M-series Mac, JDK 21). A loop with a `$` each turn: 7.2 written in direct style, 5.5 by hand as a
chain of `flatMap` (+31%). The same with an `if` whose one branch has the `$`, a join each turn: 7.2 against 4.4
(+60%) — the branch with no `$` goes on by `defer` by hand, by a call of the join's method in direct style. What a
turn of direct style has that one by hand has not: the copies of the locals that change (two variables a local
a closure), the methods of the loop's class (`$go`, then `$next` where there is a step), and `Do.bindIn` around
`Comp.bind`. A method of `Optional` with a loop of `$` is 8.7 against 2.3 for the same loop of `Optional.flatMap`
(×3.8): its `$` are the program of `Maybe`, each an operation the machine finds the handler of — what buys that
a loop of a million takes no stack, where a chain of `flatMap` of a strict monad, written as a loop, recurses.

**Control, a part whose shift may change the answer type, costs twice a bind of a program** (`ControlBench`, ns a
bind, one round; M-series Mac, JDK 21): a chain of a thousand binds 16.6 against 8.2 written as `Comp`, a loop that
calls itself 16.7 against 8.1; printf of two holes, filled, 85 ns. A bind is two steps put off (`Fx.defer`): one
for a chain nested to the left, one for a loop that calls itself — with either alone one of them grows the stack
(`AnswerTypesTest.longChainsTakeNoStack`). On a prompt of `Std` the binds are cheaper and the shifts dearer
(section 4).

**A run of three operations under two handlers is a quarter faster than it was** (`HasBench`, `PartsBench`; ns a run,
JDK 21, a loaded machine, 3 forks, the old and the new one after the other): the chain written for each run 124 →
91, one `Has` made once 115 → 85, kept by `Has.Named` 151 → 105; bytes a run (`-prof gc`) 880 → 576 made once, 992 →
664 the chain, 1184 → 856 kept. Where it went:
the machine and its first node 88 bytes, two handlers put around nothing 290, the program made 72, an operation of
a state ~175 — its clause only went on with its rest, and for that a clause, a `k` and a `Resume` were made. Now
`Std`'s state and `told` answer by a case of the library's own, `moving(op, answer, next)` — the answer and the
next state, functions of the state, with no rest made — and `to(sink)` by `answer`; a `perform(op).map(f)` is an
`Asks` itself, not an `Asking` made each run; there is one `Top`; a state's clauses are made once, for every
handler of it (`Fx.from(clauses, state, ret)`). Elsewhere: an update of a state 17.0 → 13.3, a
rest gone on with every way with a state inside 125 → 114; the others within the noise. Tried, and left: going on
within the move after a `flatMap` and after a handler is put (deeper frames: a handler written by hand 15 → 20),
and a value given out of the move's budget, not a fresh one (more moves, more `Give`s); the answer given by a
method of the machine over the three kinds of what asks — a `switch`, or `instanceof` — not by `given`, inline:
a ns an operation of seven handlers (6.7 → 8.2), the method one more frame in the way of inlining; the handlers
being put as a list, not as functions one around another — 24 bytes a run more: escape analysis removes the
functions, and not the nodes of a list a loop walks.

**Where a program was when it failed costs nothing until it fails** (`WhereTest`, A/B against the commit before,
3 forks: every benchmark within the noise). A program is data, so a stack trace has the handler and `run`, and
none of the program between. The plugin of direct style gives each `$` its place as a string constant
(`Comp.bind(first, next, "class|method|file|line")`); the node keeps it, and the step made of it — a field in what
was padding. A failure walks the steps from where it was and gives `Fx.Where` a stack trace of those places.
Tried, and left: the machine noting the steps and parts at every operation asked, so as to know where it stood —
three stores a operation, and the steps no longer taken away by escape analysis: +17% an operation of seven
handlers, +15% a loop by hand. Now `ask` catches what is thrown below it and only then says where it stood
(`stood`), as the steps that go on within a move already did.

**Handlers kept by `Has.Named` cost about 25 ns a run more than one `Has` made once**: each run does the steps
again — the handlers made, a `Has` a step — so that a handler with a state begins anew and a program of any type
is run; the steps laid out flat once, not walked back each run, were no faster, and were left.

## 6. What is not here

- **Direct style, in the kernel.** Without threads or a transformation there is none in Java. It is beside the
  kernel, as a plugin of javac that rewrites a method into the chain it stands for before its types are checked
  (`direct/`, `docs/direct.md`): the kernel does not know of it, and what runs is `flatMap`.
- **Asynchrony beyond works.** A stream of values in time, a limit on how many works run at once, a retry with a
  pause: each is a function of works to be written with what is there (`first`, `within` and `after` are the
  pattern), and none is in `Std`.
- **Finalizers that ask.** `ensuring(part, after)` runs a `Runnable`: it closes, and asks no operation.
- **The laws.** That `ret` and the clauses of a handler make a lawful monad is their author's: a clause that
  applies `k` twice and keeps one result passes the types.
- **A handler generic in its effect that still knows its class** — it is given the class by its caller.
- **Stack traces of the program.** A failure shows the machine's loop and the function that threw. What is added
  to the exception (`Fx.Where`, suppressed; the exception itself is thrown on as it is) is the operation asked
  last and the handlers in force — not the path through the program.

## 7. Open

The family's TCK passes (`TckTest`): a thousand random programs of logs, states, failures and choices one in
another, and the digest of their outcomes is the reference's, `-8623788747993822161` — the same number as the
Scala, Java and Rust kernels of okay-effects. A handler there answers only its own identity and asks the others
again outside, which here is an ordinary clause.


It has been tried on one real flow, a booking of seven effects that was already written with effects
(`Booking`), and in a small Spring Boot service with a database, Spring's transactions and a controller
(`spring-sample`, `docs/spring.md`). That one found nothing to change in the kernel: a program runs on the
thread that called `run`, so what Spring binds to a thread is where the handlers expect it, and `ensuring` was
enough for a transaction around a part. It has not been tried on a large code base, with JPA, or by a team.
Those are the next things to learn from.
