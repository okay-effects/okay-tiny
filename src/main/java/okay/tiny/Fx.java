package okay.tiny;

import java.util.Objects;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Algebraic effects on a free monad, the least of it: one file, Java 21, no threads, no reflection, no dependency.
 *
 * <p>In this order: what a program and a handler are written with — all that is public; a program as data, its
 * nodes; a handler as data; the stack a program is run on, parts and their steps; the rest of a part, taken off,
 * put back or left; and the machine, what it is at and its moves.
 *
 * <p>The words here, and the usual ones of effect handlers:
 * <ul>
 *   <li>a program — a computation; a value of it, the answer to an operation — the same;</li>
 *   <li>a part — the scope of one handler, its delimiter (prompt); the parts — the stack of handler frames;</li>
 *   <li>its steps — the frames of the continuation inside one handler: a flatMap, a map, a mark;</li>
 *   <li>the rest, k — the delimited continuation, from the operation to its handler's part;</li>
 *   <li>taken off, put back — captured, reinstated; gone on with — resumed; left — discarded, and what it was to
 *       close is closed — unwound;</li>
 *   <li>kept — captured past its clause, to be resumed later, from a callback;</li>
 *   <li>a clause — an operation clause; ret — the return clause; a mark — a frame with a finalizer;</li>
 *   <li>a move — one step of the trampoline; what the machine is at — its configuration.</li>
 * </ul>
 */
public final class Fx {
  private Fx() {}

  // ---- what a program and a handler are written with ----------------------------------------------------------------

  /** An operation is data: a record of a sealed interface, the effect F, that says the type of its answer, A. */
  public interface Op<A, F> {
    /**
     * What this operation is of, where it is not a record of an effect's own but a generic one, of a template of
     * effects: the template as it was said for one effect — an object, the same in the operation and in the
     * handler made of it, which is how that handler is found. None: the handler is found by the operation's class.
     *
     * <p>It is asked only by the handlers of templates, and by a search past the innermost handler: a handler of
     * an effect's own records looks at the class alone. So a record that says something here is not to be a
     * record of such an effect as well.
     */
    default Template<F> of() { return null; }
  }

  /** A template of effects, as it was said for one effect, F: what its operations say they are of. */
  public interface Template<F> {}

  /** A program is data: A is what it gives, R the effects it may ask. */
  public sealed interface Comp<A, R> {
    /** Q: the row of the whole is the row of both parts; a program of fewer effects is one of more as it is. */
    default <B, Q extends R> Comp<B, Q> flatMap(Function<? super A, ? extends Comp<B, Q>> next) {
      return new FlatMap<A, B, Q>(this, next, null);
    }

    default <B, Q extends R> Comp<B, Q> map(Function<? super A, ? extends B> f) {
      return new Mapped<A, B, Q>(this, f);
    }

    /**
     * first.flatMap(next), as a function of both: the protocol of a binding statement (docs/proposals, monadic
     * statements) — a body whose result type declares static bind and pure is written with them, and the plugin of
     * direct style writes {@code $} so. Both programs are arguments, so javac infers the first's types from what the
     * second takes; and each may ask less than the whole, R.
     */
    @SuppressWarnings("unchecked")
    static <X, A, R> Comp<A, R> bind(Comp<X, ? super R> first,
                                     Function<? super X, ? extends Comp<A, ? super R>> next) {
      // the function as it is, its row said anew — a row is a phantom: nothing of it is in the value
      return ((Comp<X, R>) first).flatMap((Function<? super X, ? extends Comp<A, R>>) next);
    }

    /**
     * The same, said where it is written: {@code where} is "class|method|file|line" — the plugin of direct style
     * gives each {@code $} its own, a constant. A failure then says the places of the steps it was in, as the
     * stack trace of the {@code Fx.Where} added to it. Nothing is made for it but the string, which is a constant.
     */
    @SuppressWarnings("unchecked")
    static <X, A, R> Comp<A, R> bind(Comp<X, ? super R> first, Function<? super X, ? extends Comp<A, ? super R>> next,
                                     String where) {
      Function<? super X, ? extends Comp<A, R>> then = (Function<? super X, ? extends Comp<A, R>>) next;
      return switch ((Comp<X, R>) first) {
        case Perform<X, R> performed -> new Asking<X, A, R>(performed.op(), then, where);
        case Asked<?, X, R> asked -> asked.asking(then, where);
        default -> new FlatMap<X, A, R>((Comp<X, R>) first, then, where);
      };
    }

    /** A program of a value, which asks nothing: the other half of the protocol, as Fx.pure. */
    static <A, R> Comp<A, R> pure(A value) { return new Pure<>(value); }
  }

  public static <A, R> Comp<A, R> pure(A value) { return new Pure<>(value); }

  /**
   * The program is made when it is reached, not where this is written. So a call that asks nothing before it calls
   * again — n == 0 ? pure(true) : defer(() -> odd(n - 1)) — is a step of the machine, and takes no stack.
   */
  public static <A, R> Comp<A, R> defer(Supplier<? extends Comp<A, ? super R>> program) {
    return new Defer<>(Objects.requireNonNull(program, "a program"));
  }

  /** The row has the effect: that is the one bound, R extends F. */
  public static <A, F, R extends F> Comp<A, R> perform(Op<A, F> op) {
    return new Perform<>(Objects.requireNonNull(op, "an operation"));
  }

  /**
   * A handler of the effect F is a fold of the part it is around, with a state S. The part gives A, the handler B.
   * Where the part ends with a value, `ret` gives the handler's, of the last state and that value. Where the part
   * asks an operation of F, its clause does: it is given the state and the rest of the part, k — a function of the
   * operation's answer, X, and the next state, that gives what the handler gives of the rest. What a clause does
   * is its own: it is a program of the row R, what stays outside the part — the rest gone on with (k.apply(x, s)),
   * once or more than once, or a value of its own, the rest left.
   */
  public interface Clause<X, S, B, R> {
    Comp<B, R> on(S state, BiFunction<X, S, Comp<B, R>> k);
  }

  /**
   * A clause, and the operation it was made for. The type of that operation's answer is not in it: so the arms of
   * a handler's switch, each of an operation with an answer of its own, are of one type. Made only by on, keep,
   * answer and leave.
   */
  public sealed interface Case<F, S, B, R> {}

  /** The clause for the operation matched: the type of its answer is the operation's own. */
  public static <X, F, S, B, R> Case<F, S, B, R> on(Op<X, F> op, Clause<X, S, B, R> clause) {
    return new On<>(Objects.requireNonNull(op), clause);
  }

  /**
   * A clause that keeps the rest, to go on with it after the clause has ended: from a callback, in a run of its own
   * (run(k.apply(x, s)), where nothing is left to ask). The rest is then not closed when the clause ends: who
   * keeps it goes on with it, or what it was to close is never closed.
   */
  public static <X, F, S, B, R> Case<F, S, B, R> keep(Op<X, F> op, Clause<X, S, B, R> clause) {
    return new Keep<>(Objects.requireNonNull(op), clause);
  }

  /** The usual clause, on(op, (s, k) -> k.apply(answer, s)): answered where it is asked, nothing taken off. */
  public static <X, F, S, B, R> Case<F, S, B, R> answer(Op<X, F> op, X answer) {
    return new Answer<>(Objects.requireNonNull(op), answer);
  }

  /**
   * The library's own (Std): on(op, (s, k) -> k.apply(answer.apply(s), next.apply(s))), with nothing made for the
   * rest. Not public: a clause that only goes on is that, and on(..) says it.
   */
  static <X, F, S, B, R> Case<F, S, B, R> moving(Op<X, F> op, Function<? super S, ? extends X> answer,
                                                 Function<? super S, ? extends S> next) {
    return new Moving<>(Objects.requireNonNull(op), answer, next);
  }

  /** A clause for any operation of the effect, which can only leave the part: with this value. */
  public static <F, S, B, R> Case<F, S, B, R> leave(B value) {
    return new Leave<>(value);
  }

  /**
   * A handler of the effect F: of a part that gives A it gives B, and its clauses ask R. The type of its state is
   * not in it: what it is around does not see the state. Made only by folding and handling.
   */
  public sealed interface Handler<F, A, B, R> {}

  /**
   * folding(Effect.class, state, (s, a) -> b, op -> switch (op) { case X x -> on(x, (s, k) -> ..); .. }):
   * the switch is whole, so no operation of the effect is left out.
   */
  public static <F, S, A, B, R> Handler<F, A, B, R> folding(Class<F> effect, S state, BiFunction<S, A, B> ret,
                                                            Function<F, Case<F, S, B, R>> cases) {
    return new Fold<>(new OfClass<>(Objects.requireNonNull(effect, "the effect's class"),
        Objects.requireNonNull(cases, "the clauses")), state, Objects.requireNonNull(ret, "ret"));
  }

  /**
   * A handler of the operations that say they are of `of` (Op.of): those of a template of effects, said for the
   * effect F. It is found by that object, not by a class; and its clauses are given the operations as what the
   * template made them, O — the template made every operation that says `of`, which is why that is so.
   */
  public static <O, F, S, A, B, R> Handler<F, A, B, R> by(Template<F> of, S state, BiFunction<S, A, B> ret,
                                                         Function<O, Case<F, S, B, R>> cases) {
    return new Fold<>(new OfObject<>(Objects.requireNonNull(of, "of"), Objects.requireNonNull(cases, "the clauses")),
        state, Objects.requireNonNull(ret, "ret"));
  }

  /**
   * The library's own (Std): a handler of the same clauses as `made`, from `state`, giving `ret` of the part's
   * value — the clauses of a template made once, not for each handler.
   */
  @SuppressWarnings("unchecked")                    // the clauses give no B of their own: they answer and go on
  static <F, S, A, B, R> Handler<F, A, B, R> from(Handler<F, ?, ?, ?> made, S state, BiFunction<S, A, B> ret) {
    return new Fold<>(((Fold<F, S, ?, B, R>) made).cases, state, Objects.requireNonNull(ret, "ret"));
  }

  /** A handler with no state that gives what its part gives: handling(Effect.class, op -> switch (op) { .. }). */
  public static <F, B, R> Handler<F, B, B, R> handling(Class<F> effect, Function<F, Case<F, Void, B, R>> cases) {
    return folding(effect, null, (none, b) -> b, cases);
  }

  /**
   * `after` is run when the part ends: with a value; left by a clause that does not go on with its rest; or by an
   * exception. A rest gone on with twice ends twice. It is what closes: it asks nothing.
   */
  public static <A, R> Comp<A, R> ensuring(Comp<A, R> part, Runnable after) {
    return new Marked<>(part, new Closes<>(Objects.requireNonNull(after, "after")));
  }

  /**
   * The part; where it throws an exception of `type` — itself, a handler inside it, a work it waited for — the
   * program `recover` makes of the exception goes on in its place. What the part opened is closed first, the
   * innermost first, as when it is left. What an observer of `run` refuses is not caught: it stops the program.
   * A rest of the part gone on with twice is caught in each.
   */
  public static <A, R, E extends Throwable> Comp<A, R> catching(Comp<A, R> part, Class<E> type,
                                                               Function<? super E, ? extends Comp<A, R>> recover) {
    return new Marked<>(part, new Catches<A, E>(Objects.requireNonNull(type, "type"),
        Objects.requireNonNull(recover, "recover")));
  }

  /**
   * {@code Fx.<R, B>row().handler(outer).handler(inner).handle(part)}: handlers around a part of a program, the
   * outermost first. B is what the whole gives; R the effects that stay, unanswered. The kernel's own, in this
   * package: outside it handlers are put by {@code Has}, where no type argument written can say more than is put.
   */
  @SuppressWarnings("unchecked")
  static <R, B> Handlers<R, R, B, B> row() {
    return new Handlers<R, R, B, B>(part -> (Comp<B, R>) part);      // R is a phantom: nothing of it is in the value
  }

  /** The top: no effect is left. {@code run(Fx.<B>top().handler(h).handle(program))} is a whole application. */
  static <B> Handlers<Object, Object, B, B> top() { return row(); }

  /**
   * Handlers being put, the outermost first. R is the row that stays, B what the whole gives. W is the row inside
   * the handlers put so far — R and every effect handled here — and A what is to be given there: by the next
   * handler, or by the part.
   */
  static final class Handlers<R, W, A, B> {
    private final Function<Comp<A, ? super W>, Comp<B, R>> around;   // what is put inside, with the handlers around

    private Handlers(Function<Comp<A, ? super W>, Comp<B, R>> around) { this.around = around; }

    /**
     * The next handler, inside those put so far. Its clauses ask exactly what is around it, W — and so the rest
     * they are given says all it still asks: a handler whose row is less than W is refused here.
     */
    <V extends W, P> Handlers<R, V, P, B> handler(Handler<? super V, P, A, W> handler) {
      Objects.requireNonNull(handler, "a handler");
      return new Handlers<R, V, P, B>(part -> around.apply(new Part<P, A, V, W>(handler, part)));
    }

    /** javac refuses a part that asks more than W. */
    Comp<B, R> handle(Comp<A, ? super W> part) {
      return around.apply(part);
    }
  }

  /** Runs a program with nothing left to ask. */
  public static <A> A run(Comp<A, Object> program) { return run(program, (Consumer<? super Op<?, ?>>) null); }

  /**
   * {@code run(part, handler)}: the program with its one handler, what it gives inferred — no {@code top()} to name
   * it. The effect F is the handler's own, exactly, so a program that asks more is refused. Not for several: there
   * the row inside them would be inferred with the program, and javac would make it as large as the program asks
   * (DESIGN.md section 4) — several are put with {@code Has}, or with {@code top()}, each inferred alone.
   */
  public static <A, B, F> B run(Comp<A, ? super F> part, Handler<F, A, B, Object> handler) {
    return run(Fx.<B>top().handler(handler).handle(part));
  }

  /**
   * Runs it under an observer: `see` is given every operation asked, as data, before it is answered — a log, a
   * metric, an audit, a recording. What it throws stops the program there: an operation it refuses is not answered.
   */
  public static <A> A run(Comp<A, Object> program, Consumer<? super Op<?, ?>> see) {
    return new Machine<A>(see).run(program);
  }

  /** Where a program was when it failed: added to the exception, which is thrown on as it is. */
  public static final class Where extends RuntimeException {
    private static final long serialVersionUID = 1;
    private Where(String message, StackTraceElement[] places) {
      super(message, null, false, true);
      setStackTrace(places);
    }

    /** Its trace is the program's places, not the machine's frames: nothing is filled in. */
    @Override public synchronized Throwable fillInStackTrace() { return this; }

    /** "class|method|file|line", as Comp.bind is told it. */
    private static StackTraceElement place(String where) {
      String[] at = where.split("\\|", 4);
      if (at.length < 4) return new StackTraceElement("?", where, null, -1);
      int line;
      try {
        line = Integer.parseInt(at[3]);
      } catch (NumberFormatException none) {
        line = -1;
      }
      return new StackTraceElement(at[0], at[1], at[2], line);
    }
  }

  // ---- a program as data: its nodes ---------------------------------------------------------------------------------

  // What a program needs: a value; an operation asked, with the program of its answer; one program after another;
  // a part under a handler; a rest gone on with; a part with a mark after it — what closes it, what catches what
  // it throws; a program made when it is reached.

  private record Pure<A, R>(A value) implements Comp<A, R> {}
  /** An operation asked, and the program of its answer: the node a free monad is named for. */
  private record Asking<X, A, R>(Op<X, ? super R> op, Function<? super X, ? extends Comp<A, R>> next, String where)
      implements Comp<A, R>, Asks<X, A> {
    @Override public Comp<A, R> given(X answer) { return next.apply(answer); }
  }
  private record FlatMap<X, A, R>(Comp<X, ? super R> first, Function<? super X, ? extends Comp<A, R>> next,
                                  String where)
      implements Comp<A, R> {}
  /** The part gives A and asks V; the handler is of an effect V has, gives B, and asks what stays, R. */
  private record Part<A, B, V, R>(Handler<? super V, A, B, ? super R> handler, Comp<A, ? super V> part)
      implements Comp<B, R> {}
  private record Resume<X, S, B, R>(K<X, ?, ?, S, B, R> k, X value, S state) implements Comp<B, R> {}
  /** A part, and a mark put among the steps after it: what closes it, or what catches what it throws. */
  private record Marked<A, R>(Comp<A, R> part, Guard<A> guard) implements Comp<A, R> {}
  private record Defer<A, R>(Supplier<? extends Comp<A, ? super R>> program) implements Comp<A, R> {}

  // The same as one node, where those above would be two: they say nothing new, and save a move.
  // Perform(op) is Asking(op, pure); Asked(op, f) is Asking(op, x -> pure(f(x))); Mapped(first, f) is
  // FlatMap(first, x -> pure(f(x))).

  /** An operation asked, and nothing after it. With flatMap it is Asking: one node, not two. */
  private record Perform<A, R>(Op<A, ? super R> op) implements Comp<A, R>, Asks<A, A> {
    @Override public Comp<A, R> given(A answer) { return new Pure<>(answer); }
    @Override public <B, Q extends R> Comp<B, Q> flatMap(Function<? super A, ? extends Comp<B, Q>> next) {
      return new Asking<>(op, next, null);
    }
    /** And with map, Asked. */
    @Override public <B, Q extends R> Comp<B, Q> map(Function<? super A, ? extends B> f) {
      return new Asked<A, B, Q>(op, f);
    }
  }
  /**
   * An operation asked, and a value of its answer: perform(op).map(f). What is put after it is put into it — a
   * map makes one function of the two, a flatMap one Asking whose program is of both — so an operation, the maps
   * after it and the flatMap after those are one node, and one move.
   */
  private record Asked<X, A, R>(Op<X, ? super R> op, Function<? super X, ? extends A> f)
      implements Comp<A, R>, Asks<X, A> {
    @Override public Comp<A, R> given(X answer) { return new Pure<>(f.apply(answer)); }
    private <B, Q extends R> Asking<X, B, Q> asking(Function<? super A, ? extends Comp<B, Q>> next, String where) {
      return new Asking<X, B, Q>(op, answer -> next.apply(f.apply(answer)), where);
    }
    @Override public <B, Q extends R> Comp<B, Q> flatMap(Function<? super A, ? extends Comp<B, Q>> next) {
      return asking(next, null);
    }
    @Override public <B, Q extends R> Comp<B, Q> map(Function<? super A, ? extends B> g) {
      return new Asked<X, B, Q>(op, answer -> g.apply(f.apply(answer)));
    }
  }
  private record Mapped<X, A, R>(Comp<X, ? super R> first, Function<? super X, ? extends A> f) implements Comp<A, R> {}
  /** The two nodes that ask: an operation whose answer is X, and the program that follows, given the answer. */
  private sealed interface Asks<X, A> {
    Op<X, ?> op();
    Comp<A, ?> given(X answer);
  }

  // ---- a handler as data: what Case and Handler hide ----------------------------------------------------------------

  // What a Case is: one of four, each with what it needs and no more.

  /**
   * The three made for an operation: X is the type of its answer, which Case hides. It is opened in one place,
   * from the side of the operation asked: where that is the very one the case was made for, its answer is X.
   * Where it is another, the case is no clause for the operation asked: none.
   */
  private sealed interface For<X, F, S, B, R> extends Case<F, S, B, R> {
    Op<X, F> op();

    @SuppressWarnings("unchecked")
    default <A> Asks<X, A> asked(Asks<?, A> asks) { return asks.op() == op() ? (Asks<X, A>) asks : null; }
  }

  /** answer(op, value): answered where it is asked. */
  private record Answer<X, F, S, B, R>(Op<X, F> op, X answer) implements For<X, F, S, B, R> {}

  /**
   * moving(op, answer, next): answered where it is asked, of the handler's state, and the state moves on — what
   * on(op, (s, k) -> k.apply(answer(s), next(s))) does, with no rest taken: no k, no clause to run.
   */
  private record Moving<X, F, S, B, R>(Op<X, F> op, Function<? super S, ? extends X> answer,
                                       Function<? super S, ? extends S> next)
      implements For<X, F, S, B, R> {}

  /** The two with a clause, which is given the rest of the part, taken off, as k. */
  private sealed interface With<X, F, S, B, R> extends For<X, F, S, B, R> {
    Clause<X, S, B, R> clause();
  }

  /** on(op, clause): when the clause ends, a rest it did not go on with was left, and is closed. */
  private record On<X, F, S, B, R>(Op<X, F> op, Clause<X, S, B, R> clause) implements With<X, F, S, B, R> {}

  /**
   * keep(op, clause): the rest is the clause's to go on with later; nothing is closed when the clause ends. A
   * record of its own, not a flag in On: one record for both was measured a fifth slower where a clause only
   * goes on with its rest.
   */
  private record Keep<X, F, S, B, R>(Op<X, F> op, Clause<X, S, B, R> clause) implements With<X, F, S, B, R> {}

  /** leave(value): of any operation of the effect, so with no answer's type; the rest is left. */
  private record Leave<F, S, B, R>(B value) implements Case<F, S, B, R> {}

  /** What a Handler is, with the state's type S, which Handler hides. */
  private record Fold<F, S, A, B, R>(Cases<F, S, B, R> cases, S state, BiFunction<S, A, B> ret)
      implements Handler<F, A, B, R> {}

  /**
   * A handler's clauses, and what its operations are found by: a class, or an object they say. O is what the
   * clauses are given an operation as, which Cases hides.
   */
  private sealed interface Cases<F, S, B, R> {
    /** The operation is this handler's. */
    boolean has(Op<?, ?> op);

    /** The clause for an operation that is. */
    Case<F, S, B, R> of(Op<?, ?> op);
  }

  /** folding: the operations are the records of an effect's own interface, and say nothing: found by its class. */
  private record OfClass<O, F, S, B, R>(Class<O> effect, Function<O, Case<F, S, B, R>> cases)
      implements Cases<F, S, B, R> {
    @Override public boolean has(Op<?, ?> op) { return effect.isInstance(op); }
    @Override public Case<F, S, B, R> of(Op<?, ?> op) { return cases.apply(effect.cast(op)); }
    @Override public String toString() { return effect.getSimpleName(); }
  }

  /** by: the operations are a template's, found by the object they say — the template made every one that says it. */
  private record OfObject<O, F, S, B, R>(Template<F> said, Function<O, Case<F, S, B, R>> cases)
      implements Cases<F, S, B, R> {
    @Override public boolean has(Op<?, ?> op) { return op.of() == said; }
    @SuppressWarnings("unchecked")
    @Override public Case<F, S, B, R> of(Op<?, ?> op) { return cases.apply((O) op); }
    @Override public String toString() { return said.toString(); }
  }

  // ---- the stack a program is run on: parts, each a stack of steps ------------------------------------------------
  //
  // Every type here says what goes in and what comes out. Steps take a value of A and end with the value of their
  // part, Z. A part gives A, and the whole program, in the end, Z. So a program of A may be run with steps from A to
  // Y and parts from Y to Z — and nothing else fits: that is the whole of the machine's correctness, and javac's.

  /** The steps of a part: from a value of A to the value of the part, Z. */
  private sealed interface Rest<A, Z> {
    /**
     * A value these steps are given, as the value of their part. Only End has one: with no steps left the value is
     * the part's as it is — A is Z, and it is End that says so.
     */
    default Z same(A value) { throw new IllegalStateException("steps are left"); }
  }

  /** flatMap: a program of the value so far. */
  private record Then<A, X, Z>(Function<? super A, ? extends Comp<X, ?>> next, Rest<X, Z> after, String where)
      implements Rest<A, Z> {}

  /** map: a value of it. */
  private record Mapping<A, X, Z>(Function<? super A, ? extends X> f, Rest<X, Z> after) implements Rest<A, Z> {}

  /** A mark among the steps: when the value passes it, what it was put for has ended. */
  private sealed interface Mark<A, Z> extends Rest<A, Z> {
    Rest<A, Z> after();

    /** It has ended: with a value, or — `thrown` — under an exception. */
    void ended(Throwable thrown);
  }

  /** What a Marked part puts after it: a mark, once the steps after the part are known. */
  private sealed interface Guard<A> {
    <Z> Mark<A, Z> before(Rest<A, Z> after);
  }

  /** ensuring's: what closes the part. */
  private record Closes<A>(Runnable close) implements Guard<A> {
    @Override public <Z> Mark<A, Z> before(Rest<A, Z> after) { return new Closing<>(close, after); }
  }

  /** catching's: the exceptions it takes, and the program of one. */
  private record Catches<A, E extends Throwable>(Class<E> type, Function<? super E, ? extends Comp<A, ?>> recover)
      implements Guard<A> {
    @Override public <Z> Mark<A, Z> before(Rest<A, Z> after) { return new Catching<>(type, recover, after); }
  }

  /** The mark of ensuring: the part it was for has ended. */
  private record Closing<A, Z>(Runnable close, Rest<A, Z> after) implements Mark<A, Z> {
    @Override public void ended(Throwable thrown) { close.run(); }
  }

  /**
   * The mark of catching: the part it was for has ended — with a value, nothing to do; and where an exception of
   * its type is thrown inside, the machine goes on from here with the program of it.
   */
  private record Catching<A, Z, E extends Throwable>(Class<E> type, Function<? super E, ? extends Comp<A, ?>> recover,
                                                     Rest<A, Z> after) implements Mark<A, Z> {
    @Override public void ended(Throwable thrown) {}

    /** The program of the exception, with the steps after the mark, in the part it was found in. */
    @SuppressWarnings("unchecked")
    private <Y> At<Y> recovering(Throwable thrown, Around<?, Y> in) {
      E caught = type.cast(thrown);
      return new Run<A, Z, Y>(new Defer<A, Object>(() -> (Comp<A, Object>) recover.apply(caught)), after,
          (Around<Z, Y>) in);                          // the part whose steps the mark is among: they end in Z
    }
  }

  /** No steps: the value is the part's. */
  private record End<A>() implements Rest<A, A> {
    private static final End<Object> NONE = new End<>();

    @Override public A same(A value) { return value; }
  }

  /** The one End, for steps of any type: it holds nothing of that type, and a part is begun without making one. */
  @SuppressWarnings("unchecked")
  private static <A> Rest<A, A> end() { return (Rest<A, A>) (Rest<?, ?>) End.NONE; }

  /** The parts being run: the innermost gives A, the whole program Z. */
  private sealed interface Around<A, Z> {
    /**
     * The value of the innermost part, as the value of the program. Only Top has one: with no part around the
     * value is the program's as it is — A is Z, and it is Top that says so.
     */
    default Z same(A value) { throw new IllegalStateException("a part is around"); }
  }

  /**
   * A part being run: what its handler has — the clauses, and what it gives where the part ends — and the state of
   * that handler, which moves on as the part is run. The
   * part gives A, the handler B of it; the steps after the part take B and end with Y, which the part around gives.
   */
  private static final class In<F, S, A, B, R, Y, Z> implements Around<A, Z> {
    private final Cases<F, S, B, R> cases;
    private final BiFunction<S, A, B> ret;
    private S state;
    private final Rest<B, Y> rest;
    private final Around<Y, Z> outer;
    // The parts further out that operations asked from here were found in, the last found first. An operation
    // is of one effect: one that a part here has is that part's — no nearer part has it — and is not looked
    // for. The parts around a part are never others, so what was found among them stays found.
    private Found<Z> found;

    private In(Cases<F, S, B, R> cases, BiFunction<S, A, B> ret, S state, Rest<B, Y> rest, Around<Y, Z> outer) {
      this.cases = cases; this.ret = ret; this.state = state; this.rest = rest; this.outer = outer;
    }
  }

  /** A part found from another: one of those that part keeps. */
  private record Found<Z>(In<?, ?, ?, ?, ?, ?, Z> part, Found<Z> next) {}

  /** No part: the value is the program's. */
  private record Top<A>() implements Around<A, A> {
    private static final Top<Object> ONE = new Top<>();
    @Override public A same(A value) { return value; }
  }

  /** Where the machine stood when something was thrown: the steps and the parts still to be closed. */
  private record Stood<Z>(Rest<?, ?> rest, Around<?, Z> around) {}

  // ---- the rest of a part: taken off, put back, or left and closed --------------------------------------------------

  /**
   * The rest of the part, to its end, as a value: it may be gone on with once, twice or never. X is the answer it
   * takes, S the next state of its handler, B what that handler gives. It is what was asked — whose answer gives
   * a program of A — the steps of the innermost part after that, from A to that part's value, T, and the parts
   * taken with it, each with the state it had: once taken off they are run by no one, and each time the rest goes
   * on it goes on with parts made anew of them. Nothing of it changes but one flag.
   */
  private static final class K<X, A, T, S, B, R> implements BiFunction<X, S, Comp<B, R>> {
    private final Asks<X, A> asks;                   // what was asked
    private final Rest<A, T> steps;                  // the steps of the innermost part, after it
    private final Around<T, ?> top;                  // the parts taken with it, from the innermost
    private final In<?, S, ?, B, ?, ?, ?> own;       //   to the handler's own
    private boolean gone;                            // gone on with, at least once: else it was left

    private K(Asks<X, A> asks, Rest<A, T> steps, Around<T, ?> top, In<?, S, ?, B, ?, ?, ?> own) {
      this.asks = asks; this.steps = steps; this.top = top; this.own = own;
    }

    @Override public Comp<B, R> apply(X answer, S state) { return new Resume<>(this, answer, state); }

    /** What a clause gave, where that is nothing but this rest gone on with: the same object, so of its types. */
    @SuppressWarnings("unchecked")
    private Resume<X, S, B, R> only(Comp<B, R> does) {
      return does instanceof Resume<?, ?, ?, ?> on && on.k() == this ? (Resume<X, S, B, R>) on : null;
    }

    /**
     * k.apply(answer, next), reached: the parts taken off with the rest go back, anew, on top of what is run now.
     * Those inside the handler's own have the states they had when it asked; its own has `next`, and `after` after
     * it; those around it are the ones run now, as they are.
     */
    private <Y, Z> At<Z> back(Machine<Z> machine, X answer, S next, Rest<B, Y> after, Around<Y, Z> now,
                              int more) {
      gone = true;
      // the clause ends with this: its mark, put under it for this rest, is taken away
      if (after instanceof Left<B, Y> mark && mark.rest == this) after = mark.after;
      Around<T, Z> parts = anew(next, after, now);
      // What follows the answer is the program's own function, and may throw: then what is open is to be closed
      // from these parts, put back — which the machine is told only then, so nothing is made for it otherwise.
      try {
        return machine.go(asks.given(answer), steps, parts, more);
      } catch (Throwable thrown) {
        machine.stood(steps, parts);
        throw thrown;
      }
    }

    /**
     * The parts taken with the rest, anew, from the innermost out to the handler's own: each with the state it
     * had, its own with `next` and `after` after it, on top of the parts run now. They are made from the
     * outermost in, by a loop — however many there are, it takes no stack.
     */
    @SuppressWarnings("unchecked")
    private <Y, Z> Around<T, Z> anew(S next, Rest<B, Y> after, Around<Y, Z> now) {
      Around<?, Z> made = its(own, next, after, now);
      if (top == own) return (Around<T, Z>) made;            // the handler's part is the innermost: one part
      int inside = 0;
      for (Around<?, ?> at = top; at != own; inside++) {
        if (!(at instanceof In<?, ?, ?, ?, ?, ?, ?> part)) throw new IllegalStateException("a rest without its part");
        at = part.outer;
      }
      In<?, ?, ?, ?, ?, ?, ?>[] parts = new In<?, ?, ?, ?, ?, ?, ?>[inside];
      Around<?, ?> at = top;
      for (int i = 0; i < inside; i++) {
        parts[i] = (In<?, ?, ?, ?, ?, ?, ?>) at;
        at = parts[i].outer;
      }
      for (int i = inside - 1; i >= 0; i--) made = over(parts[i], made);
      return (Around<T, Z>) made;       // the innermost part made anew gives what the innermost gave: T
    }

    /**
     * A part inside the handler's own, anew: as it was, around it `outer` — the part that was around it, made
     * anew, so of the type its steps end in, V.
     */
    @SuppressWarnings("unchecked")
    private static <F, U, G, C, Q, V, Z> Around<G, Z> over(In<F, U, G, C, Q, V, ?> part, Around<?, Z> outer) {
      return new In<>(part.cases, part.ret, part.state, part.rest, (Around<V, Z>) outer);
    }

    /** Its own part anew. It is the part `from` was: so the part gives what `from` gave, A. */
    @SuppressWarnings("unchecked")
    private <F, P, Q, G, Y, Z> Around<G, Z> its(In<F, S, P, B, Q, ?, ?> own, S state, Rest<B, Y> rest,
                                                Around<Y, Z> now) {
      return (Around<G, Z>) new In<F, S, P, B, Q, Y, Z>(own.cases, own.ret, state, rest, now);
    }

    /** The rest is left: what it was to close is closed, the innermost first. */
    private void left(Throwable thrown) { close(steps, top, own, thrown, null); }
  }

  /**
   * The mark under a clause, among the steps after its handler's part — from B to W: when the clause ends, a rest
   * it did not go on with was left.
   */
  private record Left<B, W>(K<?, ?, ?, ?, B, ?> rest, Rest<B, W> after) implements Mark<B, W> {
    @Override public void ended(Throwable thrown) { if (!rest.gone) rest.left(thrown); }
  }

  /**
   * Out from these steps, and through the parts from `from` out to `until` (not it): every mark passed is ended,
   * the innermost first, whatever another throws — up to `stop`, a mark that catches, where it is one of them, and
   * then the part it is in is given. What ending throws is added to `thrown`; with none, the first is thrown on
   * when all are ended, the others added to it.
   */
  private static Around<?, ?> close(Rest<?, ?> steps, Around<?, ?> from, Around<?, ?> until, Throwable thrown,
                                    Mark<?, ?> stop) {
    Throwable first = null;
    Rest<?, ?> at = steps;
    for (Around<?, ?> in = from; ; ) {
      for (; !(at instanceof End); at = after(at)) {
        if (at == stop) return in;
        if (at instanceof Mark<?, ?> mark) {
          Throwable under = thrown != null ? thrown : first;
          try {
            mark.ended(under);
          } catch (RuntimeException | Error inClosing) {
            if (under != null) under.addSuppressed(inClosing); else first = inClosing;
          }
        }
      }
      if (in == until || !(in instanceof In<?, ?, ?, ?, ?, ?, ?> part)) break;
      at = part.rest;
      in = part.outer;
    }
    if (first instanceof Error error) throw error;
    if (first != null) throw (RuntimeException) first;      // a mark is a Runnable: it throws nothing else
    return null;
  }

  /** The nearest mark, out from these steps through every part, that catches this exception; none. */
  private static Catching<?, ?, ?> catcher(Rest<?, ?> steps, Around<?, ?> from, Throwable thrown) {
    Rest<?, ?> at = steps;
    for (Around<?, ?> in = from; ; ) {
      for (; !(at instanceof End); at = after(at)) {
        if (at instanceof Catching<?, ?, ?> catches && catches.type().isInstance(thrown)) return catches;
      }
      if (!(in instanceof In<?, ?, ?, ?, ?, ?, ?> part)) return null;
      at = part.rest;
      in = part.outer;
    }
  }

  private static Rest<?, ?> after(Rest<?, ?> step) {
    return switch (step) {
      case Then<?, ?, ?> then -> then.after;
      case Mapping<?, ?, ?> mapping -> mapping.after;
      case Mark<?, ?> mark -> mark.after();
      case End<?> end -> end;
    };
  }

  // ---- the machine: what it is at, and its moves --------------------------------------------------------------------

  /**
   * What the machine is at, at one moment — and so what it does next. It is one of four, each with the types of
   * what it holds: a program of some A to run, a value of A to give, or an answer whose program of A is yet to be
   * made, with the steps from A to some Y and the parts from Y to Z; or the program's value, Z. A and Y are hidden
   * in it, as the answer's type is in a Case.
   *
   * <p>The machine is a trampoline: a move takes one of these and gives the next, and a loop does that until the
   * next is Done. A move calls no other move, so a program takes no stack however long it runs; and what a move
   * may give is checked by javac, since the three things it holds fit only one way.
   */
  private sealed interface At<Z> {
    /** The move from here: what the machine is at next. */
    At<Z> next(Machine<Z> machine);
  }

  /** A program to run, the steps that take its value and the parts those steps end in. */
  private record Run<A, Y, Z>(Comp<A, ?> now, Rest<A, Y> rest, Around<Y, Z> around) implements At<Z> {
    @Override public At<Z> next(Machine<Z> machine) { return machine.run(now, rest, around, Machine.STEPS); }
  }

  /** A value, the steps that take it and the parts those steps end in. */
  private record Give<A, Y, Z>(A value, Rest<A, Y> rest, Around<Y, Z> around) implements At<Z> {
    @Override public At<Z> next(Machine<Z> machine) { return machine.give(value, rest, around); }
  }

  /** The program has ended, with this. */
  private record Done<Z>(Z result) implements At<Z> {
    @Override public At<Z> next(Machine<Z> machine) { return this; }
  }

  private static final class Machine<Z> {
    private static final int STEPS = 4;

    private final Consumer<? super Op<?, ?>> see;
    private Asks<?, ?> asked;                 // what asked last: its operation, and its place (Comp.bind's where)
    private Stood<Z> failed;                  // where it failed, where that is not where the last move began
    private Throwable refused;                // what the observer threw: caught by no part of the program

    private Machine(Consumer<? super Op<?, ?>> see) { this.see = see; }

    private Z run(Comp<Z, ?> program) {
      @SuppressWarnings("unchecked")                    // it holds nothing of Z
      Top<Z> top = (Top<Z>) (Top<?>) Top.ONE;
      At<Z> at = new Run<>(program, Fx.<Z>end(), top);
      while (true) {
        try {
          while (!(at instanceof Done<Z> done)) at = at.next(this);
          return done.result;
        } catch (Throwable thrown) {
          Stood<Z> stood = failed != null ? failed : stood(at);
          failed = null;
          At<Z> recovered = caught(thrown, stood);
          if (recovered == null) throw thrown;           // what was to be closed is closed, and it is thrown on
          at = recovered;
        }
      }
    }

    /**
     * Where an exception thrown there is caught — a mark of catching, out from where the machine stood — what is
     * between is closed and the program of the exception is what the machine is at next. Nowhere: where it failed
     * is added to it, and every part still open is closed. A refusal of the observer is caught nowhere.
     */
    private At<Z> caught(Throwable thrown, Stood<Z> stood) {
      Catching<?, ?, ?> catcher = thrown == refused ? null : catcher(stood.rest(), stood.around(), thrown);
      if (catcher == null) {
        closeAll(thrown, stood.rest(), stood.around());
        return null;
      }
      @SuppressWarnings("unchecked")                    // the mark is among the steps of a part of this machine
      Around<?, Z> in = (Around<?, Z>) Fx.close(stood.rest(), stood.around(), null, thrown, catcher);
      return catcher.recovering(thrown, in);
    }

    /** One node of the program is run. `more`: how many nodes this move may still go into. */
    private <A, Y> At<Z> run(Comp<A, ?> now, Rest<A, Y> rest, Around<Y, Z> around, int more) {
      return switch (now) {
        case Pure<A, ?> pure -> give(pure.value(), rest, around);
        case Perform<A, ?> asks -> ask(asks, rest, around, more);
        case Asking<?, A, ?> asks -> ask(asks, rest, around, more);
        case Asked<?, A, ?> asked -> ask(asked, rest, around, more);
        case FlatMap<?, A, ?> bound -> bind(bound, rest, around, more);
        case Mapped<?, A, ?> mapped -> map(mapped, rest, around, more);
        case Marked<A, ?> marked -> new Run<>(marked.part(), marked.guard().before(rest), around);
        case Part<?, A, ?, ?> part -> part(part, rest, around);
        case Resume<?, ?, A, ?> on -> resume(on, rest, around, more);
        case Defer<A, ?> deferred -> go(deferred.program().get(), rest, around, more);
      };
    }

    /** Another program, within this move or as the next. */
    private <A, Y> At<Z> go(Comp<A, ?> now, Rest<A, Y> rest, Around<Y, Z> around, int more) {
      return more > 0 ? run(now, rest, around, more - 1) : new Run<>(now, rest, around);
    }

    private <X, A, Y> At<Z> bind(FlatMap<X, A, ?> bound, Rest<A, Y> rest, Around<Y, Z> around, int more) {
      Rest<X, Y> then = new Then<X, A, Y>(bound.next(), rest, bound.where());
      return go(bound.first(), then, around, more);
    }

    private <X, A, Y> At<Z> map(Mapped<X, A, ?> mapped, Rest<A, Y> rest, Around<Y, Z> around, int more) {
      Rest<X, Y> then = new Mapping<X, A, Y>(mapped.f(), rest);
      return go(mapped.first(), then, around, more);
    }

    /** A handler around a part of the program: the part is run with no steps yet, in a part of its own. */
    private <P, A, Y> At<Z> part(Part<P, A, ?, ?> part, Rest<A, Y> rest, Around<Y, Z> around) {
      return switch (part.handler()) {
        case Fold<?, ?, P, A, ?> handler -> in(handler, part.part(), rest, around);
      };
    }

    private <F, S, P, A, R, Y> At<Z> in(Fold<F, S, P, A, R> handler, Comp<P, ?> part, Rest<A, Y> rest,
                                        Around<Y, Z> around) {
      return new Run<>(part, Fx.<P>end(), new In<>(handler.cases, handler.ret, handler.state, rest, around));
    }

    /** An operation is asked: the nearest part whose handler's effect it is of answers. */
    private <X, A, Y> At<Z> ask(Asks<X, A> asks, Rest<A, Y> rest, Around<Y, Z> around, int more) {
      Op<X, ?> op = asks.op();
      asked = asks;
      if (see != null) {
        try {
          see.accept(op);
        } catch (Throwable refusal) {                  // the observer's, not the program's: no catching takes it
          refused = refusal;
          throw refusal;
        }
      }
      // Where it is answered, and what follows within this move, may throw: then the machine stood here — the
      // steps of this operation, which this move may have put past where it began — so a failure says the places
      // of the program as it was when it asked. Nothing is made for it unless something is thrown.
      try {
        return answers(find(op, around), asks, rest, around, more);
      } catch (Throwable thrown) {
        stood(rest, around);
        throw thrown;
      }
    }

    /** The nearest part, from this one outwards, whose handler has the operation. */
    private In<?, ?, ?, ?, ?, ?, Z> find(Op<?, ?> op, Around<?, Z> around) {
      if (!(around instanceof In<?, ?, ?, ?, ?, ?, Z> nearest)) throw new IllegalStateException("no handler for " + op);
      return nearest.cases.has(op) ? nearest : past(op, nearest);
    }

    /** Past the innermost part: among those found from it before; and only else a search, whose find is kept. */
    private In<?, ?, ?, ?, ?, ?, Z> past(Op<?, ?> op, In<?, ?, ?, ?, ?, ?, Z> nearest) {
      for (Found<Z> at = nearest.found; at != null; at = at.next) {
        if (at.part.cases.has(op)) return at.part;
      }
      for (Around<?, Z> at = nearest.outer; at instanceof In<?, ?, ?, ?, ?, ?, Z> part; at = part.outer) {
        if (part.cases.has(op)) {
          nearest.found = new Found<>(part, nearest.found);
          return part;
        }
      }
      throw new IllegalStateException("no handler for " + op);
    }

    /** For an operation whose nearer handler gave no clause for it: the part that has it, from `from` outwards. */
    private <A, Y> At<Z> beyond(Around<?, Z> from, Asks<?, A> asks, Rest<A, Y> rest, Around<Y, Z> around, int more) {
      return answers(find(asks.op(), from), asks, rest, around, more);
    }

    /**
     * This part answers: the operation is its handler's. A clause that handler made for another operation is no
     * clause for this one: the search then goes on from the part around.
     */
    private <F, S, P, B, R, W, A, Y> At<Z> answers(In<F, S, P, B, R, W, Z> own, Asks<?, A> asks, Rest<A, Y> rest,
                                                   Around<Y, Z> around, int more) {
      return switch (own.cases.of(asks.op())) {
        case Answer<?, F, S, B, R> answer -> answered(own.outer, answer, asks, rest, around, more);
        case Moving<?, F, S, B, R> moving -> moved(own, moving, asks, rest, around, more);
        case With<?, F, S, B, R> with -> taken(own, with, asks, rest, around, more);
        case Leave<F, S, B, R> leave -> left(own, leave.value, rest, around, more);
      };
    }

    private <X, A, Y> At<Z> answered(Around<?, Z> outer, Answer<X, ?, ?, ?, ?> answer, Asks<?, A> asks,
                                     Rest<A, Y> rest, Around<Y, Z> around, int more) {
      Asks<X, A> asked = answer.asked(asks);
      if (asked == null) return beyond(outer, asks, rest, around, more);
      Comp<A, ?> now = asked.given(answer.answer);
      // a program that is a value — nothing follows the operation — is given, not run: no node is made for it
      return now instanceof Pure<A, ?> pure ? give(pure.value(), rest, around) : go(now, rest, around, more);
    }

    /** Answered of the state, which moves on where it is: as a clause that only goes on, with no rest made. */
    private <X, F, S, P, B, R, W, A, Y> At<Z> moved(In<F, S, P, B, R, W, Z> own, Moving<X, F, S, B, R> moving,
                                                    Asks<?, A> asks, Rest<A, Y> rest, Around<Y, Z> around,
                                                    int more) {
      Asks<X, A> asked = moving.asked(asks);
      if (asked == null) return beyond(own.outer, asks, rest, around, more);
      S state = own.state;
      X answer = moving.answer.apply(state);
      own.state = moving.next.apply(state);
      Comp<A, ?> now = asked.given(answer);
      if (now instanceof Pure<A, ?> pure) return give(pure.value(), rest, around);
      return go(now, rest, around, own == around ? more : 0);
    }

    /** A clause is given the rest, to the end of its handler's part. */
    private <X, F, S, P, B, R, W, A, Y> At<Z> taken(In<F, S, P, B, R, W, Z> own, With<X, F, S, B, R> with,
                                                    Asks<?, A> asks, Rest<A, Y> rest, Around<Y, Z> around,
                                                    int more) {
      Asks<X, A> asked = with.asked(asks);
      if (asked == null) return beyond(own.outer, asks, rest, around, more);
      K<X, A, Y, S, B, R> k = new K<>(asked, rest, around, own);
      Comp<B, R> does = with.clause().on(own.state, k);
      Resume<X, S, B, R> only = with instanceof Keep ? null : k.only(does);
      if (only != null) {
        // The clause only goes on with the rest: nothing was run between, so nothing is taken off or put back. The
        // state moves on where it is, and the answer is given as answer(op, value) gives one. It goes on within
        // this move only where the part that answers is the innermost: found further out, the move is long as it
        // is, and going on within it was measured slower.
        own.state = only.state();
        return go(asked.given(only.value()), rest, around, own == around ? more : 0);
      }
      // The rest is taken off, with its parts: they are the rest's now, and run by no one — so a rest that is kept
      // always is. The clause is a program of what is around that part; under it, unless the rest is kept, a mark:
      // was the rest gone on with.
      Rest<B, W> under = with instanceof Keep ? own.rest : new Left<B, W>(k, own.rest);
      return new Run<>(does, under, own.outer);
    }

    /**
     * The part is left with a value: its rest, to the end of the handler's part, is closed here and now, and the
     * value goes on below that part. No rest is made: no one could go on with it.
     */
    private <S, B, W, Y> At<Z> left(In<?, S, ?, B, ?, W, Z> own, B value, Rest<?, Y> rest, Around<Y, Z> around,
                                    int more) {
      try {
        Fx.close(rest, around, own, null, null);
        return more > 0 ? give(value, own.rest, own.outer, more - 1) : new Give<>(value, own.rest, own.outer);
      } catch (Throwable thrown) {                     // what it closed is behind the machine: not closed again
        stood(own.rest, own.outer);
        throw thrown;
      }
    }

    private <X, S, B, Y> At<Z> resume(Resume<X, S, B, ?> on, Rest<B, Y> rest, Around<Y, Z> around, int more) {
      return on.k().back(this, on.value(), on.state(), rest, around, more);
    }

    /**
     * Where the machine stands, said as something is thrown — by a step that went on within its move past what
     * the move began with: its parts put back, or a mark passed. Said by the nearest such step: one further out
     * leaves it.
     */
    private <A, Y> void stood(Rest<A, Y> rest, Around<Y, Z> around) {
      if (failed == null) failed = new Stood<>(rest, around);
    }

    /** A value is given to the steps: to the next of them, or — none left — to the part. */
    private <A, Y> At<Z> give(A value, Rest<A, Y> rest, Around<Y, Z> around) {
      return give(value, rest, around, STEPS);
    }

    /** `more`: how many steps of a value this move may still take before it gives the next move its turn. */
    private <A, Y> At<Z> give(A value, Rest<A, Y> rest, Around<Y, Z> around, int more) {
      return switch (rest) {
        case Then<A, ?, Y> step -> then(step, value, around);
        case Mapping<A, ?, Y> step -> mapped(step, value, around, more);
        case Mark<A, Y> mark -> passed(mark, value, around, more);
        case End<?> none -> ended(rest.same(value), around, more);
      };
    }

    /**
     * A mark the value passes: what it was put for has ended. Should that, or anything after it in this move, be
     * thrown, the mark is behind the machine, and is not to be run again.
     */
    private <A, Y> At<Z> passed(Mark<A, Y> mark, A value, Around<Y, Z> around, int more) {
      Rest<A, Y> after = mark.after();
      try {
        mark.ended(null);
        return more > 0 ? give(value, after, around, more - 1) : new Give<>(value, after, around);
      } catch (Throwable thrown) {
        stood(after, around);
        throw thrown;
      }
    }

    private <A, X, Y> At<Z> then(Then<A, X, Y> step, A value, Around<Y, Z> around) {
      return new Run<>(step.next.apply(value), step.after, around);
    }

    private <A, X, Y> At<Z> mapped(Mapping<A, X, Y> step, A value, Around<Y, Z> around, int more) {
      X mapped = step.f.apply(value);
      return more > 0 ? give(mapped, step.after, around, more - 1) : new Give<>(mapped, step.after, around);
    }

    /** The end of a part: what its handler gives goes on below; and the end of them all. */
    private <Y> At<Z> ended(Y value, Around<Y, Z> around, int more) {
      return switch (around) {
        case In<?, ?, Y, ?, ?, ?, Z> part -> ret(part, value, more);
        case Top<?> none -> new Done<>(around.same(value));
      };
    }

    private <F, S, A, B, R, Y> At<Z> ret(In<F, S, A, B, R, Y, Z> part, A value, int more) {
      B given = part.ret.apply(part.state, value);
      return more > 0 ? give(given, part.rest, part.outer, more - 1) : new Give<>(given, part.rest, part.outer);
    }

    /** Where the machine stood at the beginning of this move. */
    private static <Z> Stood<Z> stood(At<Z> at) {
      return switch (at) {
        case Run<?, ?, Z> run -> new Stood<>(run.rest, run.around);
        case Give<?, ?, Z> give -> new Stood<>(give.rest, give.around);
        case Done<Z> done -> throw new IllegalStateException("nothing is run at the end");
      };
    }

    /**
     * The places the program said (Comp.bind(.., where)), innermost first: of the operation asked last, then of
     * each step still to come, out through every part — what a stack trace is of a program that is data.
     */
    private StackTraceElement[] places(Rest<?, ?> steps, Around<?, Z> around) {
      java.util.ArrayList<StackTraceElement> out = new java.util.ArrayList<>();
      if (asked instanceof Asking<?, ?, ?> asking && asking.where() != null) out.add(Where.place(asking.where()));
      Rest<?, ?> at = steps;
      for (Around<?, ?> in = around; ; ) {
        for (; !(at instanceof End); at = after(at)) {
          if (at instanceof Then<?, ?, ?> then && then.where() != null) out.add(Where.place(then.where()));
        }
        if (!(in instanceof In<?, ?, ?, ?, ?, ?, ?> part)) break;
        at = part.rest;
        in = part.outer;
      }
      return out.toArray(StackTraceElement[]::new);
    }

    /** Where it failed is added to the exception, and every part still open is closed, the innermost first. */
    private void closeAll(Throwable thrown, Rest<?, ?> rest, Around<?, Z> around) {
      String in = "";
      for (Around<?, ?> at = around; at instanceof In<?, ?, ?, ?, ?, ?, ?> part; at = part.outer) {
        in += " " + part.cases;
      }
      thrown.addSuppressed(new Where("the program had last asked " + (asked == null ? null : asked.op()) + "; handlers in force, the nearest first:"
          + (in.isEmpty() ? " none" : in), places(rest, around)));
      Fx.close(rest, around, null, thrown, null);
    }
  }
}
