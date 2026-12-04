# Sprint

A queue: `[~]` in progress, `[x]` done (with its outcome). What is not started is in `BACKLOG.md`. Each entry is
written so that someone with no context can do it.

- [x] **fuzz-monads** — random programs of methods that give a monad, each against an interpreter of its own.
  - Why: the new parts of direct style for monads — returns and `$` wrapped (`Monads.from`, `reflect`), the method
    run into its monad (`Monads.optional/list/stream/future`, `reified`) — are covered by unit tests only.
  - How: in `direct/src/test/java/okay/tiny/direct/`, a test like `RandomProgramsTest` (reuse its `javac(..)` in a
    process, `source(..)`, shrinking): programs whose `$` are of `Optional` (empty or present), of `List` (several
    values), and of a `Writer` of one's own (`implements Monads.Monadic<A>`), with ifs, loops, break/continue,
    early returns; the interpreter enumerates as the monad means (Optional: first empty stops; List: every way,
    in order; Writer: the log in order).
  - Done when: 250 programs per monad pass on the fixed seed and on `-PfuzzSeed` 1..5.
  - Done (211d0e3): `RandomMonadsTest`, 150 programs a monad, seeds 1..5 pass. Found and fixed: a `return` in a
    method of a JDK monad was of `Comp<Object, ..>`, not of the element (`Optional<Integer>` -> `Comp<Integer,
    Maybe>`); javac takes a branch decided by a constant (`if ((-2) < 0)`, `false && e`) for dead and writes no
    class of a loop or a join in it, while a lambda refers to it — a constant if is the branch it takes where that
    leaves nothing, else and where a constant only decides it the condition is `Do.is(cond)`. A Writer of one's
    own is reified, a run within a run each `$`: the test runs each program on a stack of its own.

- [x] **fuzz-coverage** — the random programs cover what the plugin rewrites and they do not yet.
  - Why: every bug of the plugin found so far was found by them; what they do not write is where the next is.
  - How: extend `RandomProgramsTest.Maker`/`java(..)`/`Meaning` with: lambdas with `$` (`collect(items, x -> {..})`,
    `fold`), `switch` expressions with `$` in what a case gives, `try` with `finally` (a log in a `List` given to
    the method) and with resources (an `AutoCloseable` that logs), `do`-`while`, for-each over a `List`, labelled
    `break`/`continue` of an outer loop. The interpreter is Java's meaning of each.
  - Gotcha: keep within what the plugin accepts (see the refusal table in `docs/direct.md`), else a program is
    refused and the test fails on purpose.
  - Done when: the fixed seed and seeds 1..5 pass; what was found is fixed or written in BACKLOG.
  - Done: `RandomProgramsTest` writes `do`-`while`, for-each over `List.of(..)`, `break`/`continue` of a labelled
    outer loop, a `switch` expression with `$` in what its cases give, `fold` with a lambda whose body has an `if`
    and a loop with `$`, `try`-`finally` and `try` with a resource (a journal of what is opened and closed, in
    programs with no choice: with one, what is before a choice runs once and a finally at the end of each way).
    The fixed seed and 1..8 pass: nothing new found in the plugin. A refused statement leaves a second error
    (`cannot find symbol $9`): in BACKLOG.

- [x] **laws** — laws of `Monads.from` (a monad morphism: `from(pure x) = pure x`, `from(m.flatMap(f)) =
  from(m).flatMap(x -> from(f x))`, under the effect's handler) and of `shift`/`reset`
  (`reset(pure v) = pure v`, `reset(shift(k -> k(v))) = reset(pure v)`, ..), on random values, in `src/test`.
  - Done when: a test per law, each over a few hundred random cases.
  - Done (526d1fa): `LawsTest`, six laws, 300 cases each; all hold.

- [x] **gradle-plugin** — `plugins { id("io.github.okay-effects.direct") }` wires the javac plugin: the
  processor path, `-Xplugin:OkayDirect`, the four `--add-exports`, a forked compiler; and the same for Maven as a
  `pom.xml` fragment in `docs/direct.md`.
  - Why: today a build says ten lines by hand (see okay-tiny-petclinic `build.gradle` and `pom.xml`).
  - How: a module `gradle-plugin/` (java-gradle-plugin), published to the Pages maven with the others; test it
    with Gradle TestKit on a project that compiles one `@Direct` method; PetClinic switched to it.
  - Done when: PetClinic builds with the plugin line alone; RELEASING.md says how it is published.
  - So far (a55ac42): `gradle-plugin/`, `DirectPluginTest` (a build of its own, the plugin line alone, compiles and
    runs a `@Direct` program and a method of Optional), RELEASING.md and docs/direct.md. Released with 0.1.0
    (0070386, the marker `io.github.okay-effects.direct.gradle.plugin` on the Pages maven); PetClinic builds with
    the plugin line alone (okay-tiny-petclinic 5eec697), its tests green on Gradle and Maven.

- [x] **debugging-doc** — a page of `docs/direct.md`: what the rewritten method looks like (`OKAY_DIRECT_SHOW=1`),
  what a stack trace shows (`lambda$..`, the lines are the source's — `DirectTest.aStackTraceNamesTheLineWritten`),
  where to put a breakpoint, `OKAY_DIRECT_TIME=1`. Done (1900c25): docs/direct.md, "Debugging".

- [x] **bench-direct** — JMH: a method in direct style against the same chain of flatMap written by hand (a loop
  with a state, an if with a join, a try), and a method of Optional against `Optional.flatMap`.
  - How: `src/jmh` is the core's; the direct ones need the plugin at compile time — a `jmh` source set in
    `direct/` compiled with `-Xplugin:OkayDirect` as `compileTestJava` is. Measure as `KindsBench` does; master
    and the change in turn, two rounds (see DESIGN.md section 5 for how numbers are kept).
  - Done when: the numbers are in DESIGN.md section 5, and what is slow is in BACKLOG with its cause.
  - Done (2408ec8): `./gradlew :direct:jmh`. A loop with a `$` a turn 7.2 ns against 5.5 by hand; with a join 7.2
    against 4.4; a method of Optional 8.7 against 2.3. In DESIGN.md section 5; the causes in BACKLOG.

- [x] **one-error** — a statement the plugin refuses is left as it was written, so the refusal is its only error.
  - Why: today a refused statement is left half rewritten — its `$` already names — and javac adds `cannot find
    symbol $9` at it, after the refusal.
  - How: `Plugin.Rewrite.body(..)` keeps a copy of each statement with a `$` (`TreeCopier`) before `statement(..)`
    rewrites it; a refusal (`null`) puts the copy back. `RefusedTest`: where a program is refused by the plugin
    (`@Direct:`), no error but the plugin's.
  - Done when: `RefusedTest` holds that for every negative program.
  - Done: `body(..)` puts back a copy of the statement as written; `RefusedTest` holds it for every program the
    plugin refuses (an effect the row has not is said plainly before javac's own words, by design).

- [x] **monads by an adapter** — a monad of a library, which cannot `implements Monadic<A>` (Vavr's `Option`,
  Reactor's `Mono`), in direct style by an adapter: `@Direct(by = VavrDo.class)`, the class with static `pure`,
  `bind` and the `$` of that monad (typed: `static <A> A $(Option<A> o)`), statically imported.
  - How: `Direct` gets `Class<?> by() default Void.class`; `Typing.monadOf` takes the protocol from it where it is
    said; `Plugin.protocol(..)` calls its `pure` and `bind`; `isAsk` is any method named `$`, so the adapter's
    overload is rewritten as Do's. A test with a monad of a "library" (a class that does not know Monadic).
  - Done when: a test of such a monad passes, and a $ of a wrong type is javac's error at its line.
  - Done: `@Direct(by = ..)`; `DirectTest.aMonadOfALibraryByAnAdapter` (a `Tally` that knows nothing of okay-tiny),
    `AWrongTypeByAnAdapter` (javac's `incompatible types` at the `$`); docs/direct.md, AGENTS.md.

- [x] **the cost of direct style** — find where the +31% / +60% of a turn goes (DESIGN.md section 5) and take
  away what can be: measure variants on `DirectBench`, master and the change in turn.
  - Done: `ShapeBench`, the loop as the plugin writes it and less one thing at a time — without `$next`, without
    `Do.bindIn` — moved nothing out of the noise; the cost is the shape (DESIGN.md section 4). Nothing taken away;
    what is left to try is in BACKLOG.

- [x] **fuzz-nightly** — the random programs on a new seed every night in CI, the seed named where one fails.
  - How: `.github/workflows/fuzz.yml`, `schedule` (cron) and `workflow_dispatch`; `./gradlew :direct:test --tests
    '*Random*' -PfuzzSeed=${{ github.run_number }}`; the test's failure names its seed (add it to the message).
  - Done when: the workflow is on master and a run passes.
  - Done: `.github/workflows/fuzz.yml` (02:17 UTC, and by hand); the first run passed (3.5 min); a failure names
    its seed (`seed()` in both tests).

- [x] **optional-chain** — a method of Optional (List, CompletableFuture) with no loop is a chain of the monad's own
  flatMap, not a program of its effect run by a handler (×3.8 a `$`, DESIGN.md section 5): no stack is at risk
  without a loop. Measure on `DirectBench` (`optionalDirect` with no loop, against `Optional.flatMap` by hand).
  - Not done, on looking: a present Optional's `$` is `pure`, no handler — the cost is the machine's; a method with
    no loop is a few `$`, and the ×3.8 is a loop's, where a strict chain grows the stack (DESIGN.md section 4).

- [x] **static-loops** — a loop whose methods read none of the method's locals (but those they are given) made of
  static methods: no object of the loop held by each lambda (`ShapeBench`). Measure, keep only if it shows.
  - Measured, not kept: 7% (`ShapeBench.staticOnes`), for parameters of every local read, the row's bounds said
    anew, and a way back (DESIGN.md section 4).

- [x] **monadic-effect** — a monad of one's own maps itself to an effect (`Monadic.effect()`, as Optional is Maybe),
  so it goes anywhere in a stack and a long loop of `$` takes no stack.
  - Done: `Monads.Effectful<A, F>` (`perform()`) and the class's static `handle(Comp<A, F>)`; `Monads.from` of it;
    a @Direct method of it is a program of F run by `handle` (as Optional's is of Maybe). `DirectTest.
    aMonadThatIsAnEffectOfItsOwn`: 200k `$` on 256k of stack; `$` of it beside a state in a program.

- [x] **book-repin** — effects-book chapter 3j cites okay-tiny `8962bdf`: pin it to today's master, check that its
  examples still are as the code is (catching, Marked, Monads).
  - Done (effects-book 5282479): 3j and 5.2a cite `f874ea9` — 532 lines, `catching` beside `ensuring` (one node, a
    mark), the catching node tried and left, eight unchecked places, DESIGN.md section 5's costs, direct style as
    it is now, 183 + 73 + 32 tests and 31 negative programs.

- [x] **dispatch-post** — the LinkedIn post on dispatch said instanceof chains are faster; in the kernel they were
  slower on varied lanes: a correction (dispatch-bench, post drafts).
  - Done: the draft is `~/work/my/dispatch-bench/post-speed/correction.txt` (2.3k chars, the table of DESIGN.md
    section 4's row); publishing it is the author's.

- [x] **answer-types** — answer-type modification as an optional addition: `okay.tiny.Control<A, I, O, R>`, a part
  of a program that may change the type of the answer of its delimiter (Danvy–Filinski's typed shift/reset).
  - Why: `Prompt`'s shift keeps the answer type (`A` of the prompt). printf by shift, typed formatters, a part that
    turns its answer into a function need `I` (the answer the rest gives) and `O` (the answer given out) apart.
  - How: its own file, nothing in `Fx` changes. `Control` is an indexed continuation over `Comp`: a function from
    the rest `A -> Comp<I, R>` to `Comp<O, R>`, each application put off by `Fx.defer` (no stack grows).
    `pure`, `lift(Comp)` (effects of the row inside), `flatMap` (`Control<A,I,O>`, `A -> Control<B,J,I>` gives
    `Control<B,J,O>`), `map`, `shift(k -> Comp<O, R>)`, `reset(Control<A, A, O, R>) : Comp<O, R>`.
    Rejected: indices in `Comp` itself (`Comp<A, R, In, Out>`) — every program pays for what few use.
  - Tests `AnswerTypesTest`: printf with two holes (the answer a function of an int, then of a string); the rest
    gone on with twice; a state of the row inside, handled outside the reset; 200k binds on a small stack; the
    laws of a monad on random values. A negative program: a hole given a value of the wrong type.
  - Done when: tests pass, docs (reference.md, AGENTS.md table, README if it lists the files) say it; released
    0.1.0 again (one version), tag moved. Direct style for it is BACKLOG.
  - Done (eaa4ac4, released as 0.1.0 again, tag moved): `Control.java`, 66 lines, nothing in `Fx` changed.
    `AnswerTypesTest` (7): printf of an int then a string, the rest twice into a string, a body that leaves with a
    list, a state of the row inside handled outside, 200k binds left-nested and a 200k loop on 256k of stack, the
    monad laws on 300 random cases; `AnswerTypeHoleOfAnotherType` refused by javac. README, AGENTS.md, reference.

- [x] **control-direct** — `$` of a `Control` in a `@Direct` method (the user asked, 2026-12-03).
  - Done: a method that gives a `Control` is a chain of `Control.bind` (static, added) with no type said, so javac
    infers and checks the answer types; `Do.$(Control)`; Typing names the mode `control`. An `if` with a `$`:
    what follows written in each branch (no join — its type would say the answer types). Refused, as the only
    error: a `$` in a loop, `try`, `switch`, `?:`, `&&`, `||`. `ControlDirectTest` (printf, an if with a `$` in
    each branch, a guard and a rest gone on with twice, a changing local and a state); three negative programs,
    one javac's (branches that change the answer types unalike). docs/direct.md, AGENTS.md.

- [x] **control-ergonomics** — Control shorter to write (the user asked, 2026-12-03).
  - Done: `Control.Hole<X, I, R>` (`fill(x)`) and `Control.hole(x -> shown)` — printf's type
    `Hole<Integer, Hole<String, String, R>, R>` where it was `Function<Integer, Comp<Function<String, Comp<..>>>>`;
    in a @Direct method of Control a `$` of a program of the row is lifted by the plugin (`$(Count.state.get())`),
    and `shift`/`hole` need no type said (javac infers them from the value's type the plugin writes); tests run
    with `run(Control.reset(..))`, no `top()`. `ControlDirectTest` (5), `AnswerTypesTest.printfOfHoles`.

- [x] **control-loops** — a `$` in a loop of a @Direct method of Control (the user asked, 2026-12-03).
  - Why: refused today — the loop's methods would say the answer types, which only javac knows.
  - How: the loop is a generic method `<X> Control<S, X, X, R> loop(vars)` of a local class: it keeps the answer
    type over a turn (a loop whose turns add holes has no static type — javac's error, rightly), gives the values
    of what the loop changes (`S`) when it ends, and the rest of the method is bound after it in the chain, its
    answer types inferred as ever. `X` is inferred where the loop is called.
  - Done when: while/for/for-each/do with `$`, break/continue, a state of the row in the loop, a shift inside;
    a loop that adds a hole a turn is javac's error (negative program).
  - Done: `Plugin.controlLoop`. Where the answer type is known as written (no `$` of a Control before the loop:
    the method's `O`; in a loop, the loop's) the loop's methods are of it, not generic — a generic one would keep
    a shift in a turn from using the answer (`signs`: joins the answers). After a `$` of a Control the loop is
    generic, `<$X>`. A `return` inside is refused (at the return). `Control.defer` for a turn that asks nothing.
    `ControlDirectTest` 10 (a loop then a hole, a shift each turn, break and do-while, 200k turns on 256k of
    stack, a hole then a loop); `AControlLoop` now javac's error at the `$`, `AControlReturnInALoop`.

- [x] **run-with** — run a program with handlers that leave its type as it is, in one call:
  `run(program, Count.state.local(0), Log.emit.to(list::add))` for `Fx.<A>top().handler(..).handler(..).handle(..)`.
  - Why: `top()` names the type the whole gives because javac cannot infer it through handlers that change it;
    for those that do not (`local`, `orElse`, `orThrow`, `to`, `handling`), it can.
  - Done, in part: `run(program, handler)` (`Fx`), sound — the effect is the handler's own, exactly; `RunTest`,
    `RunWithAHandlerMissing` (javac: no suitable method). Several handlers in one call were written and taken out:
    not sound — the row inside is inferred with the program and made as large as it asks; a program asking `Log`
    with a handler of `Count` alone compiled (caught by the negative program). DESIGN.md section 4.

- [x] **explicit-row** — an explicit type argument to `handler(..)` makes the row inside larger than what the
  handlers answer: `Fx.<Integer>top().<R, Integer>handler(Count.state.local(3)).handle(counted())` with
  `R extends Count & Log` compiles and fails when Log is asked (probe 2026-12-03).
  - Why: rows are exact only where javac infers V alone; Java cannot say "exactly the meet" in a signature.
  - How: a check of source — erased in bytecode, so not okay-audit's — in the javac plugin OkayDirect, over every
    file it compiles (not only @Direct methods): a call of `Fx.Handlers.handler` or `Boundary`'s with type
    arguments written is an error at it. Pitfalls in AGENTS.md and docs say so, and that the check needs the
    plugin. A negative program in direct/src/test/negative.
  - Done: `direct/.../Rows.java`, called on each ANALYZE event; `AHandlerWithTypesWritten` (a file with no
    @Direct method). `Fx.run(part, handler)` writes `<F, A>` itself, soundly — F is the handler's own exactly — and
    the core is not compiled with the plugin. AGENTS.md pitfalls, docs/direct.md, DESIGN.md section 4.
- [x] **fuzz-control** — random methods of Control (holes, ifs with a $ in branches, loops that keep the answer
  type, shifts gone on with twice) against an interpreter, as RandomProgramsTest does for programs.
  - Done: `RandomControlTest`, two families of 100 (WAYS: shifts twice or leaving, a state of the row, ifs, loops,
    break/continue, early returns; HOLES: 1-3 holes at the top, loops and ifs of the state around them), an
    interpreter with continuations and the state threaded through every way; in the nightly fuzz (`*Random*`).
    A wrong interpreter fails and shrinks to one line. Found, seed 5: what follows an if was written in each
    branch, so ifs one after another made the method grow as 2^n — javac's places ran out (`no place left`).
    Fixed: an if whose branches ask only programs of the row and do not return keeps the answer type, so it is
    a part as a loop is (`controlIf`, `boundAfter`), what follows written once. Seeds 0-12 pass.
- [x] **control-errors** — javac's inference words of a method of Control said plainly by the plugin: a hole in a
  loop's turn, branches that change the answer type unalike.
  - Done: `Answers` — the rewrite records where a method of Control is, each loop in it, and what follows an if
    written in each branch; a `Log.DeferredDiagnosticHandler` that defers nothing sees javac's errors, and one of
    "inference variable" in such a place is said plainly first, at the innermost of them (once). Its constructor
    is (Log, Predicate) in the class file on JDK 21 (static) and 26 (inner): one reflective call serves both;
    elsewhere javac's words alone. `AControlLoop`, `AControlOfBranchesUnalike` now expect the plain words.
- [x] **guide-control** — a chapter of docs/guide.md on Control, each example a test (GuideTest).
  - Done: in section 11, after delimited control (the numbers of the sections kept): holes and printf by
    `Control.bind`, a shift that changes the answer type with a state of the row lifted and handled outside;
    `GuideTest.printfOfHoles`, `aShiftThatChangesTheAnswerType`.
- [x] **book-repin-2** — effects-book 3j to the okay-tiny of then: Control, run(program, handler), loops of Control.
  - Done (effects-book, 3j and 5.2a at `3d3d335`): 535 lines, Control in 3j.10 (an indexed continuation over
    the programs, direct style with loops that keep the answer type), in 3j.11 the set inside the handlers exact
    only where javac infers it and the plugin's check of type arguments written; 197 + 90 + 32 tests.

- [x] **check-processor** — the check of type arguments written to `handler(..)` as an annotation processor on the
  public API, so that a program with an unhandled effect cannot be run whether or not direct style is used.
  - Why: the user chose rows as intersections + a check at compile time (2026-12-03); the javac plugin needs
    --add-exports and direct style, a processor needs one `annotationProcessor` line.
  - How: module `check/`, artifact `okay-tiny-check`, `okay.tiny.check.RowsProcessor`: `@SupportedAnnotationTypes
    ("*")`, claims nothing (returns false); in `init` a TaskListener on `JavacTask.instance(env)`; on ANALYZE,
    scans the class's tree (`Trees.getPath(type)`), resolves each call with type arguments (`Trees.getElement`) and
    refuses `okay.tiny.Fx.Handlers.handler` and `okay.tiny.Boundary.handler`. Direct depends on it (the Gradle
    plugin and Maven paths bring it); `Rows.java` taken out of the javac plugin; `Fx.run(part, handler)` writes no
    type arguments, so a copied Fx.java passes it.
  - Gotcha: a processor of "*" that claims nothing makes `-Xlint:processing` warn of unclaimed annotations.
  - Done when: tests in check/ (refused with written arguments; inferred compiles; Boundary; a file with no
    annotation), the negative program moved there, PetClinic (Gradle and Maven) builds.
  - Done: `check/` (`RowsProcessor`, `RowsProcessorTest` 6: the two negative programs refused by it alone; the
    same with javac inferring, refused by javac for Log; a handled program compiles; the library's own files pass
    it), `DirectPluginTest.aHandlerWithItsTypesWrittenIsRefused` (a build with the plugin line alone). `Rows.java`
    out of the javac plugin; `okay-tiny-direct` depends on `okay-tiny-check` with scope compile (Maven resolves no
    runtime dependency onto a processor path: found by a lie that compiled under Maven). PetClinic: Gradle and Maven
    refuse a lie, build without it (okay-tiny-petclinic, annotationProcessorPaths). README and AGENTS.md
    say the `annotationProcessor` line.

- [x] **lint-processing** — no `-Xlint:processing` warning from okay-tiny-check: it supports "*" and claims nothing.
  Try a processor of one annotation of its own (none uses it): is `init` called, so the TaskListener is there?
  - Not doable, on trying (javac 21 and 26): `init` is called either way, but the warning — "No processor claimed
    any of these annotations: org.junit.jupiter.api.Test" — is javac's wherever annotations are processed at all,
    whatever a processor is said to be of; only java.lang's are spared. Only claiming every annotation would silence
    it, and that hides them from other processors. Left "*"; README and the javadoc say `-Xlint:-processing` under
    `-Werror`. Found too: a processor before it that claims "*" (returns true) keeps javac from starting it.
- [x] **run-several** — `run(program, h1, h2, ..)` back, sound with the check: the processor compares the set inside
  the handlers that javac inferred (the type of each `handler(..)` / `run` call) with the meet of what they answer.
  - Done: `Fx.run` of 2-4 handlers; `RowsProcessor.several`: from the arguments' types after inference, the
    program's row and each handler's clause row (its 4th argument) must be answered by handlers (around it).
    The two negative programs compile without the check, and are refused with it; `RunTest.severalHandlers`.
    Calls inside `okay.tiny.Fx` itself are not checked for written types (its runs write them; each run is
    checked where it is called).
- [x] **row-errors** — plain words in monadic code: "counted() asks Log, which no handler answers", from the
  processor, before javac's `inference variable R has incompatible bounds` (if it sees erroneous calls).
  - Done: `RowsProcessor.handled` — at `top()/row().handler(..)..handle(part)` and `run(part)`: what the part
    asks (its method's row, as declared) less what the chain written there answers. ANALYZE comes for a class
    whose attribution failed, but the erroneous call is of no method: known by its name, guarded (a chain of
    handlers down to top()/row(); a Comp given to run). Said after javac's words (the public API cannot go
    before them). `plainWords` (2 programs); no word where the chain is not written there.
- [x] **control-cost** — JMH of Control (a chain, a loop, printf), and defer only where a chain can be long.
  - Done: `ControlBench` (src/jmh): a bind 16.6 ns against 8.2 of Comp, a turn 16.7 against 8.1, printf 85.
    Both defers are needed (a left-nested chain, a loop: each grows the stack without its own). Tried Control
    on a prompt of Std: binds 11.7, but printf 189 (a shift through the handler) — left (DESIGN.md 4 and 5).
- [x] **fuzz-jdk26** — the nightly fuzz on JDK 26's javac too.
  - Done: `fuzz.yml` a matrix of javac 21 and 26 (fail-fast off); seed 7 on 26 passes here.
- [x] **loops-shared** — the loops of Comp and of Control in the plugin, one way of writing them.
  - Done: one `loop()`, five places where Control differs (what is refused before; how it ends; Control.defer;
    the methods' type; what follows bound after it). Plugin.java 48 lines less; 89 tests, the random programs
    of seeds 1-5 and javac 26 pass.
- [x] **prompt-test** — ControlTest (of Prompt) named PromptTest.
  - Done: `PromptTest`; guide.md and the book (3j, the classes run) say so.

- [x] **has** — handlers put so that javac alone checks the rows, with no processor: `okay.tiny.Has<P, Z, A, B>`
  (the user named it, and its start `Has.top()`), 2026-12-03.
  - Why: rows as intersections are exact only where javac infers them; a capture is a type of no name, so no
    type argument written can say it. The capture of `Has<M, ? extends Count, A, B>` is below `M & Count`.
  - How: `Has.<B>top()`, `has.then(p -> Handlers.counter(p, 3))`, `has.run(program)`; `Has.put(in, handler)` for
    the author of a handler, who says its effect in its own signature (one cast, the handler's word); a handler
    whose clauses ask another effect takes `Class<? super M>` of it (`mail(p, Clock.class, ..)`): javac then
    needs that effect among those put around. Prototype /tmp/sep: all the real mistakes refused; null compiles
    and fails when the handlers are put, before the program runs.
  - Limits: no generic `put` of `? extends F` (F & M of two type variables is not Java); a template's handler is a
    function of a few lines per effect; the chain only by `then` (nested calls are not inferred).
  - Done when: HasTest (values, Final, a handler that asks, an observer, the three nulls fail before the program
    runs), negative programs (forgotten effect, mail with no clock, the clock inside, type arguments written),
    docs (reference, AGENTS, guide 4, DESIGN), the check's library test passes with Has.java.
  - Done: `okay.tiny.Has` (top, then, run, run with an observer, put); `HasTest` 5 (each effect answered, a
    handler of a type of its own, one whose clauses ask the clock, an observer, three nulls fail before the
    program runs); negative programs `HasEffectForgotten`, `HasMailWithNoClock`, `HasClockInsideMail`,
    `HasTypesWritten`; guide 4 (`GuideTest.handlersPutByHas`), reference, AGENTS.md, DESIGN.md section 4. A
    handler's cast is unchecked: `@SuppressWarnings("unchecked")` on it, its word.

- [x] **has-put-per-effect** — one function an effect (not a handler) puts any handler of it in a Has.
  - Done: `Puts.count(p, Count.state.local(3))`, `mail(p, mailer(sent))`: the handler's clauses ask `M`, what is
    around, so `<B, R extends Clock>` is checked by its own bound — no `Class<? super M>`; template handlers as
    they are. HasTest, the four negative programs, guide, reference, AGENTS.md. A null handler does not compile.
  - okay-tiny-sugar writes it: `NameOps.put` for every `@Effect` (`putHandler` where an operation is `put`), and
    an effect said of a template (an interface with no method) may be marked, given `put` alone. `HasPutsTest`:
    runs, and a forgotten handler is javac's refusal. docs/sugar.md.

- [x] **drop-run-several** — `run(p, h1, h2, ..)` out of Fx, and the processor's check of it: `Has` does the same
  with no tool. `run(p, h)` stays (sound alone). Docs, negative programs, RunTest, the book's 3j.11 sentence.
  - Done: Fx 4 overloads less, RowsProcessor.several and its exemption of Fx out, two negative programs and
    RunTest.severalHandlers out; reference, AGENTS.md, DESIGN.md. The book at its next pin.
- [x] **has-boundary** — `Has` in place of `Boundary`, prototype first: (a) kept in a field — a class of the
  application whose type parameter is bounded by the intersection, `class Shop<V extends Stock & Clock>`, made of
  a `Has` (as Boundary.Named) — and that it cannot be forged; (b) handlers made anew for each run (the steps kept
  and done again); (c) `future(program, executor)` and `later(program)` as Boundary has. If (a)-(c) hold, Boundary
  goes (its tests moved), and the check's `Boundary.handler` with it.
  - Done: `Has.Named`/`Has.Fixed`/`Has.as` (a static of `Has<P, Z, A, A>`: handlers that keep the part's type),
    the steps kept and done again each run (fresh handlers, any program type), `future`, `later`;
    `Async.blocking(has)`, a step `future`/`later` leave out. `HasNamedTest` (6), negatives `HasNamed*` (4:
    an effect named and not put, a program that asks more, a handler of another type, V by hand). `Boundary`
    gone: its test, its six negatives, `Async.waits`, the check of `Boundary.handler`; spring-sample
    (Boundaries on Has, Puts), ReactiveTest, guide 12, spring.md, async.md, reference, README, AGENTS.md.

- [x] **lib-puts** — the library's own effects put by Has with no function to write: `Std.choice(p, all())`,
  `Monads.maybe(p, maybe())`, `Async.put(p, handler)` — their effects concrete in the library's signatures.
  - Done: the three functions; `HasTest.theLibrarysEffectsComeWithTheirFunction` (Maybe outside the choice and
    inside it, two meanings); reference, AGENTS.md.
- [x] **has-fuzz** — random sets of effects, handlers in random order, handlers whose clauses ask another effect:
  javac's verdict against what the sets say (a program runs iff each of its effects is put, and each handler's
  asked effects are put around it).
  - Done: `RandomHasTest`, 300 cases a seed (at the top and kept by `Has.Named`), one file compiled once, each
    case judged by the errors at its lines. Seeds 0-10 agree with the sets; with the rule of a handler's asked
    effects taken out of the sets, 30 cases disagree (the test can fail). javac says some errors again with no
    place: not counted. `-PfuzzSeed` reaches the core's tests now; in the nightly fuzz.
- [x] **has-words** — the check says plainly why a `Has` step or `Has.as` is refused: "mailer asks Clock, which is
  not put around it"; "Orders names Clock, and no handler of it is put".
  - Done: `RowsProcessor.has`: a step whose handler's row (its maker's type variable, as declared) is not answered
    by the capture of what is put; `Has.as` of a class whose bound names an effect not put, or of handlers that
    change the part's type; `run` of a Has or a Has.Named of a program that asks more. The run of Fx alone for
    `handled` (it had spoken of a Has's run too). `check/src/test/plain/Has*` (4).
- [x] **readme-has** — README and AGENTS.md: `Has` the way shown first; `top().handler(..)` where it is still the way
  (a handler around a part of a program).
  - Done: the first example of both ends with `putStock`/`putRefusal` and `Has.<..>top().then(..).run(..)`;
    `ReadmeTest.theExampleByHas`; `Fx.row()` named where it is still the way.
- [x] **named-cost** — JMH: a run of `Has.Named` (the steps done again) against the chain put by hand.
  - Done: `HasBench`: kept 110 ns, one Has made once 89, the chain written each run 94 — about 20 ns a run for
    the steps done again. Steps laid out flat (no walk back): 109, within the noise — left. DESIGN.md section 5.

- [x] **has-only** — `Has` the one public way to put handlers; the chain of `Fx.top()/row().handler(..)` internal
  (package-private: the kernel's tests and Std/Async/Monads/Control still use it). The user's "yes", 2026-12-03,
  with "simplify everything and optimize to the most".
  - Has gets R, what stays outside: `Has<R, P, Z extends P, A, B>`. `Has.<B>top()`: R = Object; `Has.<R, B>row()`:
    what the handlers are inside, Z starts below R. A function of an effect:
    `<R, P, M extends P, X, A, B> Has<R, M, ? extends F, X, B> f(Has<R, P, M, A, B> in, Handler<F, X, A, M> h)`.
    The end is `handle(program)`: a `Comp<B, R>` — at the top `run(has.handle(p))`, run takes only R = Object, so
    no instance `run` can be called where something stays. `Has.as` only of R = Object. Named keeps its runs.
  - Steps (each committed): (1) Has with R + its tests and negatives; (2) Fx's top/row/Handlers package-private,
    `Fx.run(part, handler)` stays; (3) okay-tiny-check: the type-argument check and the chain's words go (nothing
    public left to check), Fx.run and Has words stay, indices for R; (4) sugar's put with R; (5) outside the
    package: direct's tests, spring's tests, spring-sample, sugar's tests on Has; (6) docs: guide (4, 7, 8, 12 ..),
    reference, README, AGENTS, spring, async, sugar, direct; (7) PetClinic; (8) JMH: Has's own cost, what can go;
    (9) release, the book.
  - Done (2026-12-04; 0bdfe78 .. 6a11e0f, released as 0.1.0 again, tag moved; PetClinic f4952f1). Found on the way:
    a put takes `Handler<F, X, A, ? super M>` — a handler held in a variable, of a row of its own, could not be put
    (`TransactionsTest.both`); `Has.top()`/`row()` answer `Object`/`R`, not a capture — javac 21 and 26 refused a
    step after a handler, in a row(), of an effect that stays (`type argument CAP#1 is not within bounds`, a javac
    fault; RandomHasTest now puts around parts and with handlers of row Object). okay-tiny-check: plain words only,
    and only where javac refuses (a `run(p, handler)` was said wrongly once: the handler's effect is answered).
    HasBench unchanged: chain 94, once 89, Named 110 ns.

- [x] **runs-faster** — the user (2026-12-04): HasBench 94/89/110 ns "somehow slow". Measured where a run goes
  (`PartsBench`, `-prof gc`): an operation of a state made a clause, a `k` and a `Resume` though it only goes on.
  - Done (969c31c, b3ae142): `moving(op, answer, next)`, a case of the library's own for Std's State and told;
    `to(sink)` by `answer`; `perform(..).map(..)` asked as it is; one `Top`; a state's clauses made once. A/B under
    one load, 3 forks: HasBench 124/115/151 → 91/85/105 ns; bytes 992/880/1184 → 664/576/856; update 17.0 → 13.3;
    the rest within noise. Tried and left (DESIGN section 5): `then` and a handler going on within the move, a
    shared budget for values, the answer given by a method of the machine, handlers as a list.
  - Next, if wanted: what is left a run is the machine (88 B), two handlers put (~290 B: Part, In, Fold), the
    program (72 B); a smaller kernel would make fewer of them — a redesign, not a fix.

- [x] **where-it-failed** — the user's "yes" (2026-12-04) to: a failure says where in the PROGRAM it was, not only
  the machine's frames. Seen (/tmp/where demo): a handler throws for an operation asked in `lineD` called from
  `orderD`; the trace has the handler's lambda and `main`, nothing of `lineD`/`orderD`; `Fx.Where` names the
  operation alone.
  - How: the plugin passes each `$`'s place as a string literal (a constant: no stack walk, nothing made) —
    `Do.bindIn(row, first, next, "demo.Demo|lineD|Demo.java|33")` → public `Comp.bind(first, next, where)`. The
    node keeps it (`FlatMap`, `Asking` where a perform is fused) and the step made of it (`Then`): one field, in
    the padding with compressed oops (24 bytes as before). The machine notes the place of what it asks
    (`askedAt`). On a failure `Fx.Where` gets a stack trace of `StackTraceElement`s: the place asked, then the
    places of the steps out through every part — clickable in an IDE and a log.
  - Done when: the demo shows `at demo.Demo.lineD(Demo.java:33)` / `at demo.Demo.orderD(Demo.java:39)` under
    Where; a test in direct/ pins it; monadic code by hand `Comp.bind(.., where)` too; JMH unchanged (StateBench,
    HasBench, DirectBench A/B); docs (direct.md, guide 14, reference).
  - Backlog: monadic code with no plugin — places by a stack walk at each bind, a debug mode only (µs a bind).
  - Done (2026-12-04): as planned; the machine says where it stood only when something is thrown (a try in `ask`
    calling `stood`), not by stores at every ask (that cost +17%/+15%, DESIGN section 5). A/B 3 forks: all within
    noise. WhereTest in core (by hand, none, a place not of the form) and direct (a call, a loop).

- [x] **monad-kind** — the user (2026-12-04): `Monads.Monad<M>` is not typed (`M pure(Object)`, `bind(M,
  Function<Object, M>)`): make it a proper higher kind.
  - How: Lightweight higher-kinded polymorphism (Yallop & White): `Kind<F, A>` — a value of the monad branded F
    holding A; `Monad<F>`: `<A> Kind<F, A> pure(A)`, `<A, B> Kind<F, B> bind(Kind<F, A>, Function<? super A, ?
    extends Kind<F, B>>)`. JDK monads: brands `ForOptional`, `ForList`, `ForStream`, `ForFuture` (`of(..)` in,
    `optional(..)`/`list(..)`/.. out; a private record each, so the way out is a checked cast). `Reflect<F, X>
    (Monad<F>, Kind<F, X>)`, `reflect(Monad<F>, Kind<F, X>)`, `reify(Monad<F>, program): Kind<F, A>`. `Monad.of`
    goes (lambdas are not generic: a Monad is a class or an anonymous one).
  - The plugin's bridge (a @Direct method of a class with static pure/bind, or `by`): Java cannot say `Writer<_>`,
    so it is a brand of a class, `ForClass<C>` (C = `Writer<Object>` as the plugin writes it), made by
    `Monads.ofClass(pure, bind)`; `reflectOf(base, value)`, `reified(base, program)`. Generated code only.
  - Done when: no `Object` in `Monad`/`Kind`/`reflect`/`reify` signatures; MonadsTest, direct tests, docs (guide 11,
    reference, AGENTS, direct.md); release.
  - Done (2026-12-04): as planned. Public `Monad<F>`, `Kind<F, A>`, `reflect`, `reify` have no Object; the JDK's
    four by brands `ForOptional` .. `ForFuture`; a monad of one's own is its own Kind (`MonadsTest.Writer`). The
    plugin's bridge keeps Object where Java cannot say "this class, any element": `ofClass(pure, bind)` of
    `C<Object>` and `reflectOf(base, value)` — generated code only. A stream is read once (a test says so).

- [x] **rest-row-hole** — found 2026-12-04 while planning a lazy Choice handler: the puts' `Handler<F, X, A, ? super M>`
  (`8923285`, the same day) let a handler of the row Object be put inside others; its rest, typed as asking
  nothing, asked them — `run(k.apply(..))` in a clause compiled and failed (*no handler for Get*). Reverted to the
  exact row `M` everywhere (core, sugar's generated put, tests, spring, sample, PetClinic, docs, book 3j); negative
  `HasRestRunByItself`; RandomHasTest's model: a handler of the row Object only first at the top.

- [x] **choice-stream** — the user (2026-12-04): `all()` makes the list of every way first; a streaming handler.
  - Done: `Std.Choice.stream()`: `Handler<Choice, A, Stream<A>, Object>`, its clause `keep`s the rest and gives
    `options.stream().flatMap(x -> run(k.apply(x, s)))` — a way run when the stream gets to it. Its row is Object
    (each way is run by itself, after the program's run), so it is put first at the top; javac refuses it elsewhere
    (the exact row, see rest-row-hole). A @Direct method of Stream now gives this lazy stream (Monads.stream).
    ChoiceStreamTest: the same ways as all(), none run before reading, limit(3) of 100,000 runs 3, a search of
    8000 ways ends after ~880 (JDK flatMap reads the rest of an innermost choice), a state inside each way's own,
    ensuring of a way read closes, one not read never opens. direct StreamTest (no test of a Stream method before).
