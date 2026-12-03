package okay.tiny.sugar;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * On an effect, written as ever — a sealed interface, a record for each operation:
 *
 * <pre>{@code
 * @Effect
 * sealed interface Bank {
 *   record Balance(String account) implements Bank, Op<Long, Bank> {}
 *   record Move(String from, String to, long amount) implements Bank, Op<Void, Bank> {}
 * }
 * }</pre>
 *
 * The effect stays what it is: its records are data, and the names a handler's switch is over. Beside it the
 * processor generates {@code BankOps}:
 * <ul>
 * <li>a function for each operation — {@code balance(account)} is {@code perform(new Bank.Balance(account))}, a
 * program of any row that has the effect;
 * <li>the port, {@code BankOps.Port}: a plain interface with a method for each operation, its value the answer
 * ({@code long balance(String account)}, {@code void move(..)});
 * <li>{@code BankOps.answeredBy(port)}: the handler that only answers, each operation by the port's method;
 * <li>{@code BankOps.put(has, handler)}: any handler of it among those of an {@code okay.tiny.Has}, so that javac
 * alone checks that a program's effects are answered.
 * </ul>
 *
 * An effect said of a template of {@code Std} — {@code interface Count { State<Integer, Count> state = ..; }}, no
 * method — may be marked too, and is given {@code put} alone.
 *
 * It is optional, effect by effect: an effect that is not marked is used as it always was, and a marked one may
 * still be asked with {@code perform} and handled with {@code handling} or {@code folding}. Nothing of it is there
 * at run time.
 *
 * <p>Refused: an effect with type parameters (a template of effects is said as {@code Std}'s are).
 */
@Retention(RetentionPolicy.SOURCE)
@Target(ElementType.TYPE)
public @interface Effect {}
