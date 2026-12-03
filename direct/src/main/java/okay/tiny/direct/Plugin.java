package okay.tiny.direct;

import static okay.tiny.direct.Shapes.*;

import com.sun.source.util.JavacTask;
import com.sun.source.util.TaskEvent;
import com.sun.source.util.TaskListener;
import com.sun.source.util.Trees;
import com.sun.tools.javac.api.BasicJavacTask;
import com.sun.tools.javac.code.Flags;
import com.sun.tools.javac.code.TypeTag;
import com.sun.tools.javac.tree.JCTree;
import com.sun.tools.javac.tree.JCTree.JCAnnotation;
import com.sun.tools.javac.tree.JCTree.JCAssign;
import com.sun.tools.javac.tree.JCTree.JCAssignOp;
import com.sun.tools.javac.tree.JCTree.JCBinary;
import com.sun.tools.javac.tree.JCTree.JCBlock;
import com.sun.tools.javac.tree.JCTree.JCBreak;
import com.sun.tools.javac.tree.JCTree.JCClassDecl;
import com.sun.tools.javac.tree.JCTree.JCCompilationUnit;
import com.sun.tools.javac.tree.JCTree.JCConditional;
import com.sun.tools.javac.tree.JCTree.JCEnhancedForLoop;
import com.sun.tools.javac.tree.JCTree.JCExpression;
import com.sun.tools.javac.tree.JCTree.JCExpressionStatement;
import com.sun.tools.javac.tree.JCTree.JCFieldAccess;
import com.sun.tools.javac.tree.JCTree.JCIdent;
import com.sun.tools.javac.tree.JCTree.JCIf;
import com.sun.tools.javac.tree.JCTree.JCLambda;
import com.sun.tools.javac.tree.JCTree.JCMethodDecl;
import com.sun.tools.javac.tree.JCTree.JCMethodInvocation;
import com.sun.tools.javac.tree.JCTree.JCNewClass;
import com.sun.tools.javac.tree.JCTree.JCPrimitiveTypeTree;
import com.sun.tools.javac.tree.JCTree.JCReturn;
import com.sun.tools.javac.tree.JCTree.JCStatement;
import com.sun.tools.javac.tree.JCTree.JCSwitchExpression;
import com.sun.tools.javac.tree.JCTree.JCTry;
import com.sun.tools.javac.tree.JCTree.JCTypeApply;
import com.sun.tools.javac.tree.JCTree.JCTypeParameter;
import com.sun.tools.javac.tree.JCTree.JCWildcard;
import com.sun.tools.javac.tree.JCTree.JCTypeUnion;
import com.sun.tools.javac.tree.JCTree.JCYield;
import com.sun.tools.javac.tree.JCTree.JCUnary;
import com.sun.tools.javac.tree.JCTree.JCVariableDecl;
import com.sun.tools.javac.tree.TreeCopier;
import com.sun.tools.javac.tree.TreeMaker;
import com.sun.tools.javac.tree.TreeScanner;
import com.sun.tools.javac.tree.TreeTranslator;
import com.sun.tools.javac.util.Context;
import com.sun.tools.javac.util.List;
import com.sun.tools.javac.util.ListBuffer;
import com.sun.tools.javac.util.Name;
import com.sun.tools.javac.util.Names;
import com.sun.source.tree.CaseTree;
import com.sun.tools.javac.tree.JCTree.JCCase;
import com.sun.tools.javac.tree.JCTree.JCCatch;
import com.sun.tools.javac.tree.JCTree.JCDefaultCaseLabel;
import com.sun.tools.javac.tree.JCTree.JCDoWhileLoop;
import com.sun.tools.javac.tree.JCTree.JCForLoop;
import com.sun.tools.javac.tree.JCTree.JCLabeledStatement;
import com.sun.tools.javac.tree.JCTree.JCLiteral;
import com.sun.tools.javac.tree.JCTree.JCSwitch;
import com.sun.tools.javac.tree.JCTree.JCWhileLoop;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import javax.tools.Diagnostic;

/**
 * -Xplugin:OkayDirect. After a file is parsed and before its types are checked, the body of every method marked
 * {@link Direct} is rewritten: what follows a {@code $(program)} becomes the function given to that program's
 * flatMap. The whole body is put off (defer), so nothing of it is run when the program is made.
 *
 * <p>What it rewrites: {@code $} in a declaration, a statement, a return, the condition of an if; an if whose
 * branches have {@code $}; a switch statement whose cases have; every loop — while, do, for, for-each — with its
 * break and continue; a block; try-finally. A local may change across a {@code $}, as in Java: each function made
 * begins with a copy of its own, and a loop, or what follows an if or a switch, is a method of a class made here,
 * of those locals as parameters. A lambda whose body has a {@code $} is a body of its own, rewritten as a method's.
 * Anywhere else a {@code $} is an error said at its place — it is never left to
 * fail when the program runs.
 */
public final class Plugin implements com.sun.source.util.Plugin {
  @Override public String getName() { return "OkayDirect"; }

  @Override public void init(JavacTask task, String... args) {
    Context context = ((BasicJavacTask) task).getContext();
    // Each file is rewritten once all are parsed, as they are entered: first they are compiled once more, as
    // written (Typing), so that what is rewritten says its types.
    java.util.List<JCCompilationUnit> parsed = new ArrayList<>();
    Rows rows = new Rows();                         // a handler put with its type arguments written: refused
    Answers answers = new Answers();                // javac's words of answer types, said plainly first
    answers.install(context, Trees.instance(task));
    task.addTaskListener(new TaskListener() {
      @Override public void finished(TaskEvent event) {
        if (event.getKind() == TaskEvent.Kind.PARSE) parsed.add((JCCompilationUnit) event.getCompilationUnit());
        rows.check(event, Trees.instance(task));
      }

      @Override public void started(TaskEvent event) {
        if (event.getKind() != TaskEvent.Kind.ENTER || parsed.isEmpty()) return;
        java.util.List<JCCompilationUnit> units = new ArrayList<>(parsed);
        parsed.clear();
        java.util.List<javax.tools.JavaFileObject> files = new ArrayList<>();
        boolean any = false;
        for (JCCompilationUnit unit : units) {
          files.add(unit.getSourceFile());
          any |= hasDirect(unit);
        }
        if (!any) return;
        Typing typing;
        try {
          typing = Typing.of(files, context.get(javax.tools.JavaFileManager.class));
        } catch (IllegalStateException failed) {      // no types: nothing is rewritten, and that is said once
          for (JCCompilationUnit unit : units) {
            if (hasDirect(unit)) {
              Trees.instance(task).printMessage(Diagnostic.Kind.ERROR, "@Direct: the types of the methods could not"
                  + " be known, so none is rewritten (" + failed.getMessage() + ")", unit, unit);
              return;
            }
          }
          return;
        }
        // What javac said of checked exceptions in a @Direct method as written: the rewritten one cannot say it
        for (JCCompilationUnit unit : units) {
          String file = unit.getSourceFile().toUri().toString();
          for (Typing.Said said : typing.said()) {
            if (said.file().equals(file)) {
              Trees.instance(task).printMessage(Diagnostic.Kind.ERROR, said.message(), at(unit, said.pos()), unit);
            }
          }
        }
        for (JCCompilationUnit unit : units) rewrite(unit, typing);
      }

      private void rewrite(JCCompilationUnit unit, Typing typing) {
        Rewrite rewrite = new Rewrite(answers, TreeMaker.instance(context), Names.instance(context),
            Trees.instance(task), unit,
            typing);
        new TreeScanner() {
          private Name owner;                             // the class the method is in; none: it has no name
          @Override public void visitClassDef(JCClassDecl type) {
            Name outer = owner;
            owner = type.name.isEmpty() ? null : type.name;
            super.visitClassDef(type);
            owner = outer;
          }
          @Override public void visitMethodDef(JCMethodDecl method) {
            Name in = owner;
            super.visitMethodDef(method);                 // the methods of classes inside it first: their $ are theirs
            JCAnnotation direct = method.body == null ? null : direct(method);
            if (direct != null) {
              rewrite.instance = (method.mods.flags & Flags.STATIC) == 0;
              rewrite.owner = rewrite.instance ? in : null;
              rewrite.method(method, direct);
            }
          }
        }.scan(unit);
      }
    });
  }

  private static JCAnnotation direct(JCMethodDecl method) {
    for (JCAnnotation annotation : method.mods.annotations) {
      String type = annotation.annotationType.toString();
      if (type.equals("Direct") || type.endsWith(".Direct")) return annotation;
    }
    return null;
  }

  /** One of these annotations is @Direct. */
  static boolean isDirect(java.util.List<? extends com.sun.source.tree.AnnotationTree> annotations) {
    for (com.sun.source.tree.AnnotationTree annotation : annotations) {
      String type = annotation.getAnnotationType().toString();
      if (type.equals("Direct") || type.endsWith(".Direct")) return true;
    }
    return false;
  }

  /** The file has a @Direct method. */
  private static boolean hasDirect(JCCompilationUnit unit) {
    boolean[] found = {false};
    new TreeScanner() {
      @Override public void visitMethodDef(JCMethodDecl method) {
        found[0] |= method.body != null && direct(method) != null;
        super.visitMethodDef(method);
      }
    }.scan(unit);
    return found[0];
  }

  /** A call of $. */
  /** The tree javac would say an error of this place at: the first whose place it is. */
  private static JCTree at(JCCompilationUnit unit, int pos) {
    JCTree[] found = {unit};
    new TreeScanner() {
      @Override public void scan(JCTree tree) {
        if (tree == null || found[0] != unit) return;
        if (tree.getPreferredPosition() == pos) {
          found[0] = tree;
          return;
        }
        super.scan(tree);
      }
    }.scan(unit);
    return found[0];
  }

  static boolean isAsk(JCMethodInvocation call) {
    return call.meth instanceof JCIdent name ? name.name.contentEquals("$")
        : call.meth instanceof JCFieldAccess select && select.name.contentEquals("$");
  }

  /** A program asked with $, and the name its value has in what follows. */
  private record Bound(JCVariableDecl as, JCExpression program, int word, int paren) {}

  private static final class Rewrite {
    private final TreeMaker make;
    private final Names names;
    private final Trees trees;
    private final JCCompilationUnit unit;
    private int fresh;
    private JCMethodDecl method;               // the one being rewritten
    private Name base;                         // the method's monad, where it gives one: each $ a reflect of it
    private boolean throwing;                  // the method may throw a checked exception: let them through
    private JCExpression restype;              // what the body gives; none: not known (Typing)
    private Name row;                          // the variable that has its row for a type; none: the row is not said
    private Name owner;                        // the class of an instance method; none: static, or no name
    private boolean instance;                  // the method is of an object, not static
    private Name label;                        // the label of the statement about to be rewritten, if any
    // The method's locals that change after they are declared — assigned, or ++, --: those that a function made
    // here may not capture. Each function that uses one is given a copy of its own (see closure), and a loop or a
    // join takes them as parameters: so a rest gone on with twice runs each time with its own.
    private Set<Name> changing = new HashSet<>();
    private Map<Name, List<JCVariableDecl>> declared = new HashMap<>();  // the locals of each name
    private Set<Name> counters = new HashSet<>();                  // the indexes made here: of int
    private Map<JCTree, Set<Name>> visible = new IdentityHashMap<>();   // the locals in scope before a statement
    private final ArrayDeque<Set<Name>> made = new ArrayDeque<>();      // in scope where a statement is one made here
    private ListBuffer<JCStatement> pending = new ListBuffer<>();       // copies, to go before the statement made
    // A method that gives a Control: a chain of Control.bind that javac infers, so it checks the answer types. No
    // type is written of a part (the plugin does not know the answer types): what follows an if is written in each
    // branch, and a loop, a try, a switch with a $ are refused.
    private boolean control;
    // A method of a loop in a method of Control: <$X> Control<Object[], $X, $X, R> — it keeps the answer type, and
    // gives what the loop changed when it ends
    private JCExpression loopGives;
    private Name loopX;
    // The answer type here, where it is known as written: the method's own, until a $ of a Control (which may change
    // it); in a loop, the loop's. None where it is not known: a loop there is generic in it.
    private JCExpression answer;

    private final Typing types;                // the types of the file as written; none where they are not known
    private final String file;

    /**
     * A place for a tree made here that no other has: javac knows an argument by its place. It is a character
     * near `near` that begins no tree — a space, a bracket that closes, `? : ; ,`, the second of `&&` — and was not
     * given before.
     */
    private int place(int near) {
      for (int at = near; at < source.length(); at++) {
        if (FREE.indexOf(source.charAt(at)) >= 0 && placed.add(at)) return at;
      }
      throw new IllegalStateException("no place left after " + near);
    }

    /**
     * Every tree javac may meet as an argument — a call, a `new`, a lambda, a method reference, a conditional, a
     * bracket, a switch expression — at a place no other has: javac keeps what it found of an argument by its
     * place, and two trees of one place are one to it (and of two kinds, a crash of javac). The first keeps its
     * place; one that comes again is given a free one, a place no tree of the method has.
     */
    private void unique(JCTree body) {
      java.util.List<JCTree> trees = new ArrayList<>();
      new TreeScanner() {
        @Override public void scan(JCTree tree) {
          if (tree instanceof JCMethodInvocation || tree instanceof JCNewClass || tree instanceof JCLambda
              || tree instanceof JCTree.JCMemberReference || tree instanceof JCConditional
              || tree instanceof JCTree.JCParens || tree instanceof JCSwitchExpression) {
            trees.add(tree);
          }
          super.scan(tree);
        }
      }.scan(body);
      Set<Integer> seen = new HashSet<>();
      for (JCTree tree : trees) placed.add(tree.pos);                    // no free place is one of theirs
      // A lambda keeps its place where it can: javac takes a variable for a lambda's own by where it is declared,
      // after the lambda begins. One that must move takes the variables declared in it along.
      for (JCTree tree : trees) {
        if (tree instanceof JCLambda lambda && !seen.add(lambda.pos)) {
          int at = place(lambda.pos);
          lambda.pos = at;
          new TreeScanner() {
            @Override public void visitVarDef(JCVariableDecl local) {
              if (local.pos < at) local.pos = at;
              super.visitVarDef(local);
            }
          }.scan(lambda);
        }
      }
      for (JCTree tree : trees) {
        if (!(tree instanceof JCLambda) && !seen.add(tree.pos)) tree.pos = place(tree.pos);
      }
    }

    private static final String FREE = " \t\r\n?:)]};,&|=<>";
    private final Set<Integer> placed = new HashSet<>();
    private final CharSequence source;

    private final Answers answers;
    private int methodEnd;                     // where the method being rewritten ends, in its source

    Rewrite(Answers answers, TreeMaker make, Names names, Trees trees, JCCompilationUnit unit, Typing typing) {
      this.answers = answers;
      this.make = make; this.names = names; this.trees = trees; this.unit = unit; this.types = typing;
      this.file = unit.getSourceFile().toUri().toString();
      try {
        this.source = unit.getSourceFile().getCharContent(true);
      } catch (java.io.IOException unread) {
        throw new java.io.UncheckedIOException(unread);
      }
    }

    void method(JCMethodDecl method, JCAnnotation direct) {
      this.method = method;
      // a resource's close may throw a checked exception: let them through, as the method as written says
      throwing = types.throwing(file, method.pos) || withResources(method.body);
      restype = null;
      row = null;
      // A condition that is a constant — if ((-2) < 0) return .. — is not one in what is made of the method: javac
      // takes what a constant if leaves out for dead, and makes no class of it — not one of a loop or a join in it,
      // which a lambda it did make refers to (a class javac then never writes). Do.is(cond) is the same value.
      // A constant if is the branch it takes, where that leaves nothing (as javac makes it); else, and where a constant
      // only decides it (false && e), its condition is Do.is(cond) — for definite assignment the same if
      method.body = new com.sun.tools.javac.tree.TreeTranslator() {
        @Override public void visitIf(JCIf branch) {
          super.visitIf(branch);
          result = branch;
          String decided = types.constant(file, branch.cond.pos);
          if (decided == null) return;
          JCStatement taken = decided.equals("true") ? branch.thenpart
              : decided.equals("false") ? branch.elsepart : null;
          if (!decided.equals("partly") && (taken == null || !leaves(taken))) {
            result = taken != null ? taken : make.at(branch.pos).Block(0, List.nil());
          } else {
            branch.cond = call(branch.cond.pos, "okay.tiny.direct.Do.is", branch.cond);
          }
        }
        @Override public void visitClassDef(JCClassDecl inner) { result = inner; }
      }.translate(method.body);
      String monad = types.monad(file, method.pos);
      // a monad of one's own is the base of its reflects; the JDK's are their effects, as in a program's $
      if (monad != null && monad.contains(".") && !monad.startsWith("effect:")) base = names.fromString("$monad");
      lambdas(method.body);                       // a lambda of the method that has a $: a body of its own, first
      restype = method.restype;
      if ("control".equals(monad)) {
        control = true;
        answer = ((JCTypeApply) method.restype).arguments.get(2);
        methodEnd = com.sun.tools.javac.tree.TreeInfo.endPos(method.body);
        answers.add(file, com.sun.tools.javac.tree.TreeInfo.getStartPos(method), methodEnd, "@Direct: the answer"
            + " types are not those the method says: each $ of a Control changes the answer as its type says"
            + " (Control<A, I, O, R>: what follows it answers I, it gives O), from the method's O at the first $ to its"
            + " I at the return", method, unit);
        int before = refusals;
        try {
          locals(method.params, method.body.stats);
          method.body.stats = block(method.body.stats, false);
        } finally {
          control = false;
        }
        // a statement refused is as written, and the answer types of what follows it are then not those said: the
        // refusal is the one error — the body is not compiled until it is rewritten
        if (refusals > before) {
          make.at(method.body.pos);
          method.body.stats = List.of(make.Throw(make.NewClass(null, List.nil(),
              name("java.lang.IllegalStateException"), List.nil(), null)));
        }
      } else if (monad != null && (!monad.contains(".") || monad.startsWith("effect:"))) {
        // A method of a JDK monad: its body a program of the monad's effect — each $ and each return Monads.from of
        // the monad, Optional a failure, a list or a stream a choice, a future a wait — run into the monad by the
        // effect's handler (Monads.optional, ..): no run within a run, so a loop of a million $ takes no stack
        int at = direct.annotationType.pos;
        // a monad that is an effect of its own (effect:C|F): its effect F, and C.handle made of the program
        boolean own = monad.startsWith("effect:");
        String effect = own ? monad.substring(monad.indexOf('|') + 1) : switch (monad) {
          case "optional" -> "okay.tiny.Monads.Maybe";
          case "future" -> "okay.tiny.Async";
          default -> "okay.tiny.Std.Choice";
        };
        String runs = own ? monad.substring("effect:".length(), monad.indexOf('|')) + ".handle"
            : "okay.tiny.Monads." + monad;
        make.at(at);
        // of what the monad holds, as the method says it (Optional<Integer>: Comp<Integer, Maybe>): a return of it
        // is a program of that, and Comp is of its value exactly
        JCExpression holds = method.restype instanceof JCTypeApply said && said.arguments.size() == 1
            ? new TreeCopier<Void>(make).copy(said.arguments.head) : name("java.lang.Object");
        restype = make.TypeApply(name("okay.tiny.Fx.Comp"), List.of(holds, name(effect)));
        new TreeScanner() {
          @Override public void visitReturn(JCReturn returned) {
            if (returned.expr != null) returned.expr = call(returned.pos, "okay.tiny.Monads.from", returned.expr);
          }
          @Override public void visitLambda(JCLambda lambda) {}
          @Override public void visitClassDef(JCClassDecl inner) {}
        }.scan(method.body);
        locals(method.params, method.body.stats);
        JCExpression whole = deferred(method.body.stats, method.body.pos, direct.pos, at);
        method.body.stats = List.of(make.at(method.body.pos).Return(
            call(method.body.pos, runs, whole)));
      } else if (monad != null) {
        // A method of a monad of one's own: its body a program whose one effect is the monad — each $ a reflect of
        // its value, each return a reflect of what it gives — run in the monad by reify (Monads)
        int at = direct.annotationType.pos;
        make.at(at);
        restype = make.TypeApply(name("okay.tiny.Fx.Comp"),
            List.of(name("java.lang.Object"), name("okay.tiny.Monads.Reflected")));
        new TreeScanner() {
          @Override public void visitReturn(JCReturn returned) {
            if (returned.expr != null) returned.expr = reflected(returned.expr, returned.pos);
          }
          @Override public void visitLambda(JCLambda lambda) {}
          @Override public void visitClassDef(JCClassDecl inner) {}
        }.scan(method.body);
        JCExpression made = monad.contains("|")      // the monad|its adapter, or a class that is both
            ? protocol(monad.substring(0, monad.indexOf('|')), monad.substring(monad.indexOf('|') + 1), at)
            : protocol(monad, monad, at);
        locals(method.params, method.body.stats);
        JCExpression whole = deferred(method.body.stats, method.body.pos, direct.pos, at);
        make.at(method.body.pos);
        method.body.stats = List.of(
            make.VarDef(make.Modifiers(Flags.FINAL), base, make.TypeApply(name("okay.tiny.Monads.Monad"),
                List.of(make.Wildcard(make.TypeBoundKind(com.sun.tools.javac.code.BoundKind.UNBOUND), null))), made),
            make.Return(call(method.body.pos, "okay.tiny.Monads.reified", make.Ident(base), whole)));
        base = null;
      } else {
        locals(method.params, method.body.stats);
        JCExpression whole = deferred(method.body.stats, method.body.pos, direct.pos, direct.annotationType.pos);
        method.body.stats = List.of(make.at(method.body.pos).Return(whole));
      }
      unique(method.body);
      if (System.getenv("OKAY_DIRECT_SHOW") != null) System.err.println(method);
    }

    // Every tree made here that javac may meet as an argument — a call, a lambda with its types said or with no
    // parameter — is given a place in the source that no other such tree has: javac remembers arguments by place.
    // The places are those of what is taken out or is never an argument: the $ and its bracket, the word of the
    // statement (if, for, try), a block's braces, the annotation.

    // ---- statements: what follows a $ goes into the function of its flatMap

    /** The statements as the body of a function that gives a program. unit: one that ends with no return gives null. */
    // the body being rewritten is one whose value is not used — of an if put off, of a for-each, of a try — and
    // its binds say no type of what it gives
    private boolean unitBody;

    private List<JCStatement> block(List<JCStatement> statements, boolean unit) {
      boolean outerBody = unitBody;
      unitBody = unit;
      try {
        return body(statements, unit);
      } finally {
        unitBody = outerBody;
      }
    }

    private List<JCStatement> body(List<JCStatement> statements, boolean unit) {
      ListBuffer<JCStatement> out = new ListBuffer<>();
      for (List<JCStatement> at = statements; at.nonEmpty(); at = at.tail) {
        JCStatement statement = at.head;
        List<JCStatement> rest = at.tail;
        if (!asks(statement)) {
          out.add(statement);
          continue;
        }
        make.at(statement.pos);
        // as written: a statement refused is put back so, not half rewritten — the refusal its only error
        JCStatement written = new TreeCopier<Void>(make).copy(statement);
        ListBuffer<JCStatement> outer = pending, copies = new ListBuffer<>();
        pending = copies;                                 // the copies the functions of this statement take
        List<JCStatement> rewritten;
        JCExpression known = answer;                      // what a statement does to it is of what follows it
        try {
          rewritten = statement(statement, rest, unit);
        } finally {
          pending = outer;
          answer = known;
        }
        if (rewritten == null) {                          // refused, and said: go on, to find the others
          out.add(written);
          continue;
        }
        out.addAll(copies);                               // made just before it
        out.addAll(rewritten);
        return out.toList();
      }
      if (unit && completes(statements)) out.add(make.Return(pureNull()));
      if (!unit && (statements.isEmpty() || ends(statements.last()))) {
        refuse(statements.isEmpty() ? method : statements.last(),
            "the method ends here with no program: return one, as in return pure(value)");
        out.add(make.Return(pureNull()));              // so that javac says nothing more of it
      }
      return out.toList();
    }

    /** A statement that has a $, with what follows it; or null where it is refused. */
    private List<JCStatement> statement(JCStatement statement, List<JCStatement> rest, boolean unit) {
      Name named = label;                           // a label of this statement, said by the one around it
      label = null;
      if (control && (statement instanceof JCTry || statement instanceof JCSwitch
          || statement instanceof JCLabeledStatement)) {
        return refuse(statement, "in a method of Control a $ is not rewritten in a try, a switch or a labelled"
            + " statement — the plugin would have to write the answer types of a part: a method of its own");
      }
      if (statement instanceof JCVariableDecl declared) {
        Hoist hoist = new Hoist(statement);
        JCExpression init = hoist.translate(declared.init);
        if (hoist.refused) return null;
        Bound last = hoist.found.get(hoist.found.size() - 1);
        ListBuffer<JCStatement> then = new ListBuffer<>();
        if (init instanceof JCIdent value && value.name == last.as.name) {     // T x = $(program): x is its value
          hoist.found.set(hoist.found.size() - 1,
              new Bound(parameter(declared, then, last), last.program, last.word, last.paren));
        } else {
          declared.init = init;
          then.add(declared);
        }
        then.addAll(block(rest, unit));
        return chain(statement, hoist, then.toList());
      }
      if (statement instanceof JCExpressionStatement executed) {
        Hoist hoist = new Hoist(statement);
        JCExpression expression = hoist.translate(executed.expr);
        if (hoist.refused) return null;
        ListBuffer<JCStatement> then = new ListBuffer<>();
        if (!(expression instanceof JCIdent)) {                                 // not $(program); alone
          executed.expr = expression;
          then.add(executed);
        }
        then.addAll(block(rest, unit));
        return chain(statement, hoist, then.toList());
      }
      if (statement instanceof JCReturn returned) {
        Hoist hoist = new Hoist(statement);
        returned.expr = hoist.translate(returned.expr);
        if (hoist.refused) return null;
        return chain(statement, hoist, List.of(returned));
      }
      if (statement instanceof JCIf branch) {
        Hoist hoist = new Hoist(statement);
        branch.cond = hoist.translate(branch.cond);
        if (hoist.refused) return null;
        List<JCStatement> yes = statements(branch.thenpart), no = statements(branch.elsepart);
        if (!asks(branch.thenpart) && (branch.elsepart == null || !asks(branch.elsepart))) {
          return chain(statement, hoist, block(rest.prepend(branch), unit));   // only its condition asked
        }
        List<Name> state = state(statement, List.from(rest));
        // A pattern's variable that the if leaves in scope after it — if (!(o instanceof String s)) return ..; s ..
        Set<Name> bound = new HashSet<>();
        new OfTheMethod() {
          @Override public void visitBindingPattern(JCTree.JCBindingPattern pattern) { bound.add(pattern.var.name); }
        }.scan(branch.cond);
        bound.retainAll(used(rest));
        if (!bound.isEmpty()) {
          bound.addAll(state);
          state = sorted(bound);
        }
        // What follows the if goes on from one branch alone — the other ends the method, as a guard does: it is put
        // at that branch's end, where a name of the branch is not one that follows.
        // From both: it is a method of its own, of what changes, and each branch ends by calling it — so it is not
        // there twice, a name a branch declares is not in force in it, and it is given what the branch made of the
        // variables that change.
        if (control && rest.nonEmpty() && keepsAnswer(branch)) {
          List<JCStatement> made = controlIf(branch, yes, no, rest, unit);
          return made == null ? null : chain(statement, hoist, made);
        }
        ListBuffer<JCStatement> out = new ListBuffer<>();
        if (control && (completes(yes) || completes(no))) {
          if (rest.nonEmpty()) {
            answers.add(file, com.sun.tools.javac.tree.TreeInfo.getStartPos(rest.head), methodEnd,
                "@Direct: the answer type is not one after this if: its branches change it unalike — what follows"
                    + " is written in each branch, and must be of one answer type after both", branch, this.unit);
          }
          // what follows, in each branch that goes on to it: no join, whose type would say the answer types
          for (List<JCStatement> goes : completes(yes) && completes(no) ? List.of(yes, no)
              : List.of(completes(yes) ? yes : no)) {
            Name met = meets(goes, rest);
            if (met != null) return refuse(statement, "a branch of this if declares " + met + ", a name used after"
                + " the if: in a method of Control what follows is written in the branch, so rename it");
          }
          boolean first = true;
          if (completes(yes)) {
            yes = yes.appendList(rest);
            first = false;
          }
          if (completes(no)) no = no.appendList(first ? rest : copied(rest));
        } else if (completes(yes) != completes(no) && meets(completes(yes) ? yes : no, rest) == null) {
          if (completes(yes)) yes = yes.appendList(rest);
          else no = no.appendList(rest);
        } else if (completes(yes) || completes(no)) {
          java.util.function.Supplier<JCStatement> goes = joined(statement, state, rest, unit, out);
          if (completes(yes)) yes = yes.append(goes.get());
          if (completes(no)) no = no.append(goes.get());
        }
        branch.thenpart = make.at(branch.pos).Block(0, block(yes, unit));
        branch.elsepart = make.at(branch.pos).Block(0, block(no, unit));
        out.add(branch);
        return chain(statement, hoist, out.toList());
      }
      if (statement instanceof JCEnhancedForLoop loop) {
        Hoist hoist = new Hoist(statement);
        loop.expr = hoist.translate(loop.expr);
        if (hoist.refused) return null;
        // A loop of its own, over a copy of the items taken when it begins, by index: so an array is a for-each as an
        // Iterable is, and it may leave the loop or change what was declared before it.
        List<JCStatement> loops = each(loop, rest, unit, named);
        return loops == null ? null : chain(statement, hoist, loops);
      }
      if (statement instanceof JCWhileLoop loop) {
        return loop(statement, List.nil(), loop.cond, statements(loop.body), List.nil(), false, rest, unit, named);
      }
      if (statement instanceof JCDoWhileLoop loop) {
        return loop(statement, List.nil(), loop.cond, statements(loop.body), List.nil(), true, rest, unit, named);
      }
      if (statement instanceof JCForLoop loop) {
        return loop(statement, loop.init, loop.cond, statements(loop.body), List.from(loop.step), false, rest, unit,
            named);
      }
      if (statement instanceof JCSwitch chosen) return choice(chosen, rest, unit);
      if (statement instanceof JCBlock inner) {            // what follows the block is run inside it
        Name met = meets(inner.stats, rest);
        if (met != null) return refuse(inner, "a block that has a $ declares " + met + ", a name used after the block:"
            + " there it would be the block's. Give one of them another name");
        return block(inner.stats.appendList(rest), unit);
      }
      if (statement instanceof JCTry attempt) {
        if (attempt.resources.nonEmpty()) {
          // As the language says it (JLS 14.20.3): the resources, each closed in a finally, the last first; a
          // catch or a finally of the try around them. What closing throws under an exception is added to it.
          JCStatement basic = resourced(attempt);
          if (attempt.catchers.isEmpty() && attempt.finalizer == null) return statement(basic, rest, unit);
          attempt.resources = List.nil();
          attempt.body = make.at(attempt.body.pos).Block(0, List.of(basic));
          visible.put(basic, new HashSet<>(scope(attempt)));
        }
        if (attempt.finalizer != null && asks(attempt.finalizer)) {
          return refuse(attempt.finalizer, "a $ in a finally: what closes asks nothing");
        }
        ListBuffer<JCTree> parts = new ListBuffer<>();
        parts.add(attempt.body);
        for (JCCatch caught : attempt.catchers) {
          if (caught.param.vartype instanceof JCTypeUnion && typed(types.local(file, caught.param.pos),
              caught.pos) == null) {
            return refuse(caught, "a catch of several types whose common type cannot be written, in a try that"
                + " has a $: a catch for each");
          }
          parts.add(caught.body);
        }
        // A try whose body and every catch end with a return is the end of the method: its program is what the
        // method gives. One that may also go on is refused where it returns.
        boolean last = !completes(attempt.body.stats);
        for (JCCatch caught : attempt.catchers) last &= !completes(caught.body.stats);
        if (attempt.finalizer != null && returns(attempt.finalizer)) {
          return refuse(attempt.finalizer, "a return in a finally that has a $");
        }
        if (!last || unit) {                      // in a part whose value nobody reads, a return is not the method's
          for (JCTree part : parts) {
            if (returns(part)) {
              return refuse(attempt, "a return in a try that has a $, where it may also go on after the try: end"
                  + " the body and every catch with a return, or none");
            }
          }
        }
        List<Name> after = state(statement, List.from(rest));
        if (attempt.finalizer != null) {
          Set<Name> closed = assigned(List.of(attempt.finalizer));
          closed.retainAll(after);
          if (!closed.isEmpty()) {
            return refuse(attempt.finalizer, "a finally that changes " + closed.iterator().next() + ", which is used"
                + " after the try that has a $: a finally is a function of its own, and its changes stay in it");
          }
        }
        // What the try changes and what follows uses is given on, kept, as the value of the try's program. A catch
        // that goes on gives it from before the try, with its own changes — not what the body had changed when it
        // threw: so one the body changes, a catch that goes on gives a value of its own.
        Set<Name> kept = assigned(parts.toList());
        kept.retainAll(after);
        Set<Name> byBody = assigned(List.of(attempt.body));
        for (JCCatch caught : attempt.catchers) {
          if (!completes(caught.body.stats)) continue;
          for (Name changed : sorted(kept)) {
            if (byBody.contains(changed) && !givesAtTop(caught.body.stats, changed)) {
              return refuse(caught, "a catch that goes on, after a try that has a $ and changes " + changed
                  + ", used after it: what the try had made of it when it threw is not known here — give "
                  + changed + " a value in the catch");
            }
          }
        }
        if (attempt.finalizer != null) parts.add(attempt.finalizer);
        // A catch or finally is given what was from before the try: one that reads what the body changes would not
        // see the change — unless a catch gives it a value of its own first
        Set<Name> read = assigned(List.of(attempt.body));
        read.retainAll(changing);
        Set<Name> before = new HashSet<>();
        for (JCCatch caught : attempt.catchers) {
          for (Name local : read) if (readFirst(caught.body.stats, local)) before.add(local);
        }
        if (attempt.finalizer != null) before.addAll(reads(List.of(attempt.finalizer)));
        read.retainAll(before);
        if (!read.isEmpty()) {
          return refuse(attempt, "a try that has a $ changes " + read.iterator().next() + ", which its catch or"
              + " finally reads: each is a function of its own, given the value from before the try");
        }
        JCBlock tried = attempt.body;
        boolean gives = last && !unit;             // what the method gives, not a value nobody reads
        List<Name> keep = gives ? List.nil() : sorted(kept);
        List<JCExpression> types = List.nil();
        for (Name local : keep) {
          JCExpression type = boxed(type(local, attempt));
          if (type == null) return null;            // said
          types = types.append(type);
        }
        List<JCStatement> body = keep.isEmpty() ? tried.stats : kept(tried.stats, keep, types, tried.pos);
        if (!keep.isEmpty()) {
          for (JCCatch caught : attempt.catchers) caught.body.stats = kept(caught.body.stats, keep, types, caught.pos);
        }
        // The body and the catches give the try's own program — of what it keeps, or of nothing read — not the
        // method's: the methods made in them (a loop, a join) say that type
        JCExpression outer = restype;
        if (!gives && restype instanceof JCTypeApply method && method.arguments.size() == 2) {
          make.at(attempt.pos);
          restype = make.TypeApply(name("okay.tiny.Fx.Comp"), List.of(
              keep.isEmpty() ? name("java.lang.Object") : keptType(types, attempt.pos),
              new TreeCopier<Void>(make).copy(method.arguments.last())));
        }
        JCExpression part;
        try {
          part = call(tried.pos, "okay.tiny.Fx.defer",
              closure(statement, com.sun.tools.javac.tree.TreeInfo.endPos(tried), List.nil(),
                  block(body, !gives)));
          if (attempt.catchers.nonEmpty()) part = caught(statement, attempt.catchers, part, !gives);
        } finally {
          restype = outer;
        }
        if (attempt.finalizer != null) {
          part = call(attempt.pos + 1, "okay.tiny.Fx.ensuring", part,
              closure(statement, attempt.pos + 2, List.nil(), attempt.finalizer.stats));
        }
        if (gives) return List.of(make.at(attempt.pos).Return(part));          // nothing after it is reached
        if (keep.isEmpty()) return List.of(then(statement, attempt.pos, part, rest, unit));
        // what follows begins by taking back what the try kept: x = $k.value(); y = $k.more().value(); ..
        Name given = fresh();
        ListBuffer<JCStatement> back = new ListBuffer<>();
        JCExpression at = make.at(attempt.pos).Ident(given);
        for (Name local : keep) {
          make.at(attempt.pos);
          back.add(make.Exec(make.Assign(make.Ident(local),
              make.Apply(List.nil(), make.Select(at, names.fromString("value")), List.nil()))));
          at = make.Apply(List.nil(), make.Select(new TreeCopier<Void>(make).copy(at), names.fromString("more")),
              List.nil());
        }
        List<JCStatement> follows = within(statement, keep, () -> block(back.toList().appendList(rest), unit));
        return List.of(make.at(attempt.pos).Return(
            bind(statement, attempt.pos, attempt.pos, part, implicit(given), follows)));
      }
      if (statement instanceof JCLabeledStatement labelled && (labelled.body instanceof JCWhileLoop
          || labelled.body instanceof JCDoWhileLoop || labelled.body instanceof JCForLoop
          || labelled.body instanceof JCEnhancedForLoop)) {
        label = labelled.label;                     // the loop's, for a break or continue of it by name
        try {
          return statement(labelled.body, rest, unit);
        } finally {
          label = null;
        }
      }
      if (statement instanceof JCLabeledStatement) {
        return refuse(statement, "a labelled statement that has a $ is not rewritten: a method of its own");
      }
      return refuse(statement, "a $ in this statement is not rewritten: use a method of its own");
    }

    /** return bind(first, ignored -> { what follows }); */
    private JCStatement then(JCStatement at, int pos, JCExpression first, List<JCStatement> rest, boolean unit) {
      return make.at(pos).Return(bind(at, pos, pos, first, implicit(fresh()), block(rest, unit)));
    }

    /** The programs asked, each bound around those after it, and around the statements. */
    private List<JCStatement> chain(JCStatement at, Hoist hoist, List<JCStatement> statements) {
      for (int i = hoist.found.size() - 1; i >= 0; i--) {
        Bound bound = hoist.found.get(i);
        statements = List.of(make.at(bound.word).Return(
            bind(at, bound.word, bound.paren, bound.program, bound.as, statements)));
      }
      return statements;
    }

    /**
     * The program, then the function of its value: Comp.bind. Where the body says its row (a method, a lambda),
     * through Do.bindIn, told it: so what javac refuses of a program is said at its $, and javac does not infer the
     * row of each bind from the binds around it — a search that, for binds one in another, grows fast with the depth
     * (the test programs, written with Comp.bind alone, did not compile in ten minutes). Where the type of the value
     * is known (Typing), in a body that gives its own program, every type is said —
     * Do.<X, B, R>bindIn(row, first, (X x) -> ..) — and javac infers none of it.
     */
    private JCExpression bind(JCStatement at, int pos, int lambdaPos, JCExpression first, JCVariableDecl as,
                              List<JCStatement> then) {
      boolean said = as.vartype != null && row != null && !unitBody
          && restype instanceof JCTypeApply gives && gives.arguments.size() == 2;
      List<JCExpression> arguments = List.nil();
      if (said) {
        TreeCopier<Void> copier = new TreeCopier<>(make);
        JCTypeApply gives = (JCTypeApply) restype;
        arguments = List.of(copier.copy(as.vartype), copier.copy(gives.arguments.head),
            copier.copy(gives.arguments.last()));
        for (JCExpression argument : arguments) placed(argument, pos);
      }
      JCExpression next = closure(at, lambdaPos, List.of(as), then);
      if (control) return call(pos, "okay.tiny.Control.bind", first, next);
      if (said) {
        make.at(pos);
        return make.Apply(arguments, name("okay.tiny.direct.Do.bindIn"),
            List.of(make.at(pos).Ident(row), first, next));
      }
      if (row == null) return call(pos, "okay.tiny.Fx.Comp.bind", first, next);
      return call(pos, "okay.tiny.direct.Do.bindIn", make.at(pos).Ident(row), first, next);
    }

    /** A type as Typing wrote it, as a tree at this place; none where there is none. */
    private JCExpression typed(String source, int pos) {
      if (source == null) return null;
      make.at(pos);
      int[] at = {0};
      JCExpression type = typeTree(source, at);
      return type != null && at[0] == source.length() ? type : null;
    }

    private JCExpression typeTree(String text, int[] at) {
      skip(text, at);
      if (text.startsWith("?", at[0])) {
        at[0]++;
        skip(text, at);
        for (String bound : new String[] {"extends", "super"}) {
          if (text.startsWith(bound + " ", at[0])) {
            at[0] += bound.length() + 1;
            JCExpression of = typeTree(text, at);
            if (of == null) return null;
            return make.Wildcard(make.TypeBoundKind(bound.equals("extends")
                ? com.sun.tools.javac.code.BoundKind.EXTENDS : com.sun.tools.javac.code.BoundKind.SUPER), of);
          }
        }
        return make.Wildcard(make.TypeBoundKind(com.sun.tools.javac.code.BoundKind.UNBOUND), null);
      }
      int start = at[0];
      while (at[0] < text.length()
          && (Character.isJavaIdentifierPart(text.charAt(at[0])) || text.charAt(at[0]) == '.')) {
        at[0]++;
      }
      String named = text.substring(start, at[0]);
      if (named.isEmpty()) return null;
      JCExpression type = switch (named) {
        case "boolean" -> make.TypeIdent(TypeTag.BOOLEAN);
        case "byte" -> make.TypeIdent(TypeTag.BYTE);
        case "short" -> make.TypeIdent(TypeTag.SHORT);
        case "char" -> make.TypeIdent(TypeTag.CHAR);
        case "int" -> make.TypeIdent(TypeTag.INT);
        case "long" -> make.TypeIdent(TypeTag.LONG);
        case "float" -> make.TypeIdent(TypeTag.FLOAT);
        case "double" -> make.TypeIdent(TypeTag.DOUBLE);
        default -> name(named);
      };
      if (text.startsWith("<", at[0])) {
        at[0]++;
        ListBuffer<JCExpression> arguments = new ListBuffer<>();
        while (true) {
          JCExpression argument = typeTree(text, at);
          if (argument == null) return null;
          arguments.add(argument);
          skip(text, at);
          if (text.startsWith(",", at[0])) {
            at[0]++;
          } else if (text.startsWith(">", at[0])) {
            at[0]++;
            break;
          } else {
            return null;
          }
        }
        type = make.TypeApply(type, arguments.toList());
      }
      while (text.startsWith("[]", at[0])) {
        at[0] += 2;
        type = make.TypeArray(type);
      }
      return type;
    }

    private static void skip(String text, int[] at) {
      while (at[0] < text.length() && text.charAt(at[0]) == ' ') at[0]++;
    }

    // ---- what changes: copies for functions, parameters for loops and joins

    /**
     * A function of what follows, made at `at`. A variable that changes, declared before it and used in it, is not
     * captured: a copy is made just before the statement (pending), and the function begins with a variable of its
     * own of that copy, which it may change. So each time the function is applied — a rest gone on with twice — its
     * variables are its own.
     */
    private JCExpression closure(JCStatement at, int pos, List<JCVariableDecl> parameters, List<JCStatement> body) {
      Set<Name> taken = new HashSet<>();
      for (JCVariableDecl parameter : parameters) taken.add(parameter.name);
      Set<Name> free = used(body);
      free.retainAll(changing);
      free.retainAll(scope(at));
      free.removeAll(declared(body));
      free.removeAll(taken);
      if (free.isEmpty()) return lambda(pos, parameters, body);
      Map<Name, Name> own = new HashMap<>();
      ListBuffer<JCStatement> start = new ListBuffer<>();
      Set<Name> assignedHere = assigned(body);
      for (Name local : sorted(free)) {
        // Declared as var: javac gives each the type of what it is initialised with, the local's own — so a local
        // declared with var, or two locals of one name and other types, need no type said here. One the function
        // only reads is read from the copy; one it changes is a variable of its own, of the copy.
        Name copy = fresh();
        make.at(at.pos);
        pending.add(make.VarDef(make.Modifiers(Flags.FINAL), copy, null, make.Ident(local)));
        if (assignedHere.contains(local)) {
          Name mine = fresh();
          start.add(make.VarDef(make.Modifiers(0), mine, null, make.Ident(copy)));
          own.put(local, mine);
        } else {
          own.put(local, copy);
        }
      }
      rename(body, own);
      return lambda(pos, parameters, start.toList().appendList(body));
    }

    /** The variables that change, declared before `at`, that these use: in the order of their names. */
    private List<Name> state(JCStatement at, List<? extends JCTree> trees) {
      Set<Name> state = new HashSet<>();
      for (JCTree tree : trees) state.addAll(used(tree));
      state.retainAll(changing);
      state.retainAll(scope(at));
      return sorted(state);
    }

    /** What is made inside it is in a scope of these, too: the parameters of a method made here. */
    private List<JCStatement> within(JCStatement at, List<Name> parameters,
                                     java.util.function.Supplier<List<JCStatement>> made) {
      Set<Name> scope = new HashSet<>(scope(at));
      scope.addAll(parameters);
      this.made.push(scope);
      try {
        return made.get();
      } finally {
        this.made.pop();
      }
    }

    /**
     * What follows an if or a switch, written once, put in `out`; and how a branch goes on to it. Of no variable that
     * changes, a Supplier — `final Supplier<Comp<A, R>> $after = () -> { .. };`, gone on to with `$after.get()` —
     * where `this` is the method's own. Else a class of one method, of those variables: a lambda could not declare
     * them again, and Java has no function of any number of them.
     */
    private java.util.function.Supplier<JCStatement> joined(JCStatement at, List<Name> state, List<JCStatement> rest,
                                                            boolean unit, ListBuffer<JCStatement> out) {
      Name after = names.fromString("$after" + ++fresh);
      if (state.isEmpty() && restype != null) {
        List<JCStatement> follows = within(at, state, () -> block(rest, unit));
        make.at(at.pos);
        JCExpression type = make.TypeApply(name("java.util.function.Supplier"),
            List.of(placed(new TreeCopier<Void>(make).copy(restype), at.pos)));
        out.add(make.VarDef(make.Modifiers(Flags.FINAL), after, type, lambda(at.pos, List.nil(), follows)));
        Name get = names.fromString("get");
        return () -> goes(after, get, List.nil(), at.pos);
      }
      List<JCStatement> follows = within(at, state, () -> block(outer(rest, at), unit));
      Name join = join(at, List.of(method(at, after, state, follows)), out);
      return () -> goes(join, after, state, at.pos);
    }

    /** A class of these methods, made here, and its one object: the name of that. */
    private Name join(JCStatement at, List<JCTree> methods, ListBuffer<JCStatement> out) {
      make.at(at.pos);
      Name type = names.fromString("$Join" + ++fresh), object = fresh();
      out.add(make.ClassDef(make.Modifiers(Flags.FINAL), type, List.nil(), null, List.nil(), methods));
      out.add(make.VarDef(make.Modifiers(Flags.FINAL), object, make.Ident(type),
          make.NewClass(null, List.nil(), make.Ident(type), List.nil(), null)));
      return object;
    }

    /** A method that gives what the method being rewritten gives, of these variables, as parameters. */
    private JCMethodDecl method(JCStatement at, Name name, List<Name> parameters, List<JCStatement> body) {
      ListBuffer<JCVariableDecl> declared = new ListBuffer<>();
      for (Name parameter : parameters) {
        JCExpression type = type(parameter, at);
        make.at(at.pos);
        declared.add(make.VarDef(make.Modifiers(Flags.PARAMETER), parameter,
            type != null ? type : name("java.lang.Object"), null));
      }
      JCExpression gives;
      List<JCTypeParameter> generic = List.nil();
      if (loopGives != null) {
        gives = new TreeCopier<Void>(make).copy(loopGives);
        make.at(at.pos);
        if (loopX != null) generic = List.of(make.TypeParameter(loopX, List.nil()));
      } else if (restype != null) {
        gives = new TreeCopier<Void>(make).copy(restype);
      } else if (rowOf != null) {                  // of a row of its own: <$V extends Count & Gen> Comp<A, $V>
        TreeCopier<Void> copier = new TreeCopier<>(make);
        make.at(at.pos);
        generic = List.of(make.TypeParameter(rowOf, copier.copy(rowBounds)));
        gives = make.TypeApply(name("okay.tiny.Fx.Comp"), List.of(copier.copy(valueOf), make.Ident(rowOf)));
      } else {                                     // in a lambda whose result type Typing did not say
        if (saidOnce.add(at)) refuse(at, "a loop, a switch, or an if, with a $, in a lambda whose program's type"
            + " cannot be written: give it a @Direct method of its own");
        gives = name("okay.tiny.Fx.Comp");
      }
      make.at(at.pos);
      return make.MethodDef(make.Modifiers(0), name, gives, generic,
          declared.toList(), List.nil(), make.Block(0, through(body, at.pos)), null);
    }

    private final Set<JCTree> saidOnce = java.util.Collections.newSetFromMap(new IdentityHashMap<>());

    /** return object.method(variables); — or, inside the class, method(variables). */
    private JCStatement goes(Name object, Name method, List<Name> variables, int pos) {
      make.at(pos);
      ListBuffer<JCExpression> arguments = new ListBuffer<>();
      for (Name variable : variables) arguments.add(make.Ident(variable));
      JCExpression called = object == null ? make.Ident(method) : make.Select(make.Ident(object), method);
      return make.Return(make.Apply(List.nil(), called, arguments.toList()));
    }

    /**
     * A loop that has a $ — while, do, for — as a class of four methods, each of every variable the loop changes or
     * uses that changes: go (the condition, then the body), next (the step, then later), later (go, put off: a turn
     * takes no stack), after (what follows the loop). A break is a call of after, a continue of next.
     */
    private List<JCStatement> loop(JCStatement loop, List<JCStatement> init, JCExpression cond, List<JCStatement> body,
                                   List<JCStatement> step, boolean first, List<JCStatement> rest, boolean unit,
                                   Name named) {
      if (foreign(body, named)) {
        return refuse(loop, "a break or continue, in a loop that has a $, to a label of no loop rewritten here");
      }
      if (control) return controlLoop(loop, init, cond, body, step, first, rest, unit, named);
      if (guarded(body, named, true)) {
        return refuse(loop, "a break or continue of a loop that has a $, inside a try or a synchronized: it is made a"
            + " call of what follows, which would run inside them. Leave the try first");
      }
      Set<Name> inner = declared(init);
      ListBuffer<JCTree> parts = new ListBuffer<>();
      parts.addAll(init);
      if (cond != null) parts.add(cond);
      parts.addAll(body);
      parts.addAll(step);
      parts.addAll(rest);
      Set<Name> outside = new HashSet<>(scope(loop));
      Set<Name> both = new HashSet<>(outside);
      both.addAll(inner);
      Set<Name> carried = new HashSet<>();
      for (JCTree part : parts) carried.addAll(used(part));
      carried.retainAll(changing);
      carried.retainAll(both);
      List<Name> turn = sorted(carried);                                // what go, next and later take
      List<Name> after = state(loop, List.from(rest));                  // what after takes
      JCExpression bare = cond == null ? null : com.sun.tools.javac.tree.TreeInfo.skipParens(cond);
      boolean forever = bare == null || bare instanceof JCLiteral literal && Boolean.TRUE.equals(literal.getValue());
      boolean leaves = !forever || breaks(body, named);
      if (!leaves && rest.nonEmpty()) return refuse(rest.head, "this follows a loop that never ends");
      // A turn whose first statement asks a $ goes back to the machine there, so the next turn may be called at once.
      // Else a turn could pass with nothing asked, and a call of the next would grow the stack: it is put off (later).
      boolean asksFirst = body.nonEmpty() && runsAsk(body.head);
      int n = ++fresh;
      Name go = names.fromString("$go" + n);
      Name later = names.fromString("$later" + n), done = names.fromString("$after" + n);
      // With no step to make, and no condition after the body (do), next would only call go or later: they are
      // called instead, and there is no next
      boolean stepless = step.isEmpty() && !(first && !forever);
      Name next = stepless ? (asksFirst ? go : later) : names.fromString("$next" + n);
      body = jumps(body, () -> goes(null, done, after, loop.pos), () -> goes(null, next, turn, loop.pos),
          named);
      ListBuffer<JCStatement> going = new ListBuffer<>();
      if (!first && !forever) going.add(unless(cond, goes(null, done, after, loop.pos), loop.pos));
      going.addAll(body);
      if (completes(body)) going.add(goes(null, next, turn, loop.pos));
      ListBuffer<JCStatement> stepping = new ListBuffer<>();
      stepping.addAll(step);
      if (first && !forever) stepping.add(unless(cond, goes(null, done, after, loop.pos), loop.pos));
      stepping.add(goes(null, asksFirst ? go : later, turn, loop.pos));
      List<JCStatement> goBody = within(loop, turn, () -> block(outer(going.toList(), loop), false));
      List<JCStatement> nextBody = stepless ? List.nil()
          : within(loop, turn, () -> block(outer(stepping.toList(), loop), false));
      make.at(loop.pos);
      JCStatement put = make.Return(call(loop.pos, "okay.tiny.Fx.defer",
          lambda(loop.pos + 1, List.nil(), List.of(goes(null, go, turn, loop.pos)))));
      ListBuffer<JCTree> methods = new ListBuffer<>();
      methods.add(method(loop, go, turn, goBody));
      if (!stepless) methods.add(method(loop, next, turn, nextBody));
      if (!asksFirst) methods.add(method(loop, later, turn, List.of(put)));
      if (leaves) methods.add(method(loop, done, after, within(loop, after, () -> block(outer(rest, loop), unit))));
      ListBuffer<JCStatement> out = new ListBuffer<>();
      out.addAll(init);
      Name object = join(loop, methods.toList(), out);
      out.add(goes(object, go, turn, loop.pos));
      return List.of(make.at(loop.pos).Block(0, block(out.toList(), unit)));
    }

    /**
     * A loop with a $ in a method of Control. Its methods are {@code Control<Object[], X, X, R>}: a turn keeps the
     * answer type X — the method's own, as written, where no $ of a Control is before the loop; else generic,
     * {@code <$X>}, and javac infers it where the loop is — and the loop ends by giving what it changed that follows
     * it. What follows is bound after it, in the chain, so its answer types are
     * inferred as ever: {@code Control.bind(loop.go(..), (Object[] s) -> { T a = (T) s[0]; .. })}.
     */
    private List<JCStatement> controlLoop(JCStatement loop, List<JCStatement> init, JCExpression cond,
                                          List<JCStatement> body, List<JCStatement> step, boolean first,
                                          List<JCStatement> rest, boolean unit, Name named) {
      JCReturn[] returns = {null};
      new OfTheMethod() {
        @Override public void visitReturn(JCReturn returned) { if (returns[0] == null) returns[0] = returned; }
      }.scan(body);
      if (returns[0] != null) {
        return refuse(returns[0], "a return in a loop with a $, in a method of Control: the loop gives what it changed,"
            + " and what follows it gives the method's — break, and return after the loop");
      }
      Set<Name> inner = declared(init);
      ListBuffer<JCTree> parts = new ListBuffer<>();
      parts.addAll(init);
      if (cond != null) parts.add(cond);
      parts.addAll(body);
      parts.addAll(step);
      parts.addAll(rest);
      Set<Name> both = new HashSet<>(scope(loop));
      both.addAll(inner);
      Set<Name> carried = new HashSet<>();
      for (JCTree part : parts) carried.addAll(used(part));
      carried.retainAll(changing);
      carried.retainAll(both);
      List<Name> turn = sorted(carried);
      List<Name> after = state(loop, List.from(rest));
      JCExpression bare = cond == null ? null : com.sun.tools.javac.tree.TreeInfo.skipParens(cond);
      boolean forever = bare == null || bare instanceof JCLiteral literal && Boolean.TRUE.equals(literal.getValue());
      if (forever && !breaks(body, named)) {
        return refuse(loop, "a loop with a $ that never ends, in a method of Control");
      }
      answers.add(file, com.sun.tools.javac.tree.TreeInfo.getStartPos(loop),
          rest.nonEmpty() ? com.sun.tools.javac.tree.TreeInfo.getStartPos(rest.head) - 1 : methodEnd,
          "@Direct: the answer type is not kept by a turn of this loop: a $ in it changes it — a turn gives the"
              + " answer it was given, and a hole in a loop has no type (their number is known only when it runs)",
          loop, this.unit);
      boolean asksFirst = body.nonEmpty() && runsAsk(body.head);
      int n = ++fresh;
      Name go = names.fromString("$go" + n), later = names.fromString("$later" + n);
      boolean stepless = step.isEmpty() && !(first && !forever);
      Name next = stepless ? (asksFirst ? go : later) : names.fromString("$next" + n);
      int pos = loop.pos;
      java.util.function.Supplier<JCStatement> ends = () -> {        // return Control.pure(new Object[] {a, b})
        make.at(pos);
        ListBuffer<JCExpression> values = new ListBuffer<>();
        for (Name value : after) values.add(make.Ident(value));
        return make.Return(call(pos, "okay.tiny.Control.pure",
            make.NewArray(name("java.lang.Object"), List.nil(), values.toList())));
      };
      body = jumps(body, ends, () -> goes(null, next, turn, pos), named);
      JCExpression known = answer;
      Name x = known == null ? names.fromString("$X" + n) : null;
      JCExpression at = known != null ? known : make.at(pos).Ident(x);     // the answer type a turn keeps
      answer = at;
      ListBuffer<JCStatement> going = new ListBuffer<>();
      if (!first && !forever) going.add(unless(cond, ends.get(), pos));
      going.addAll(body);
      if (completes(body)) going.add(goes(null, next, turn, pos));
      ListBuffer<JCStatement> stepping = new ListBuffer<>();
      stepping.addAll(step);
      if (first && !forever) stepping.add(unless(cond, ends.get(), pos));
      stepping.add(goes(null, asksFirst ? go : later, turn, pos));
      List<JCStatement> goBody = within(loop, turn, () -> block(outer(going.toList(), loop), false));
      List<JCStatement> nextBody = stepless ? List.nil()
          : within(loop, turn, () -> block(outer(stepping.toList(), loop), false));
      answer = known;
      make.at(pos);
      JCStatement put = make.Return(call(pos, "okay.tiny.Control.defer",
          lambda(pos + 1, List.nil(), List.of(goes(null, go, turn, pos)))));
      JCExpression outerGives = loopGives;
      Name outerX = loopX;
      ListBuffer<JCTree> methods = new ListBuffer<>();
      try {
        loopX = x;
        loopGives = partType(at, pos);
        methods.add(method(loop, go, turn, goBody));
        if (!stepless) methods.add(method(loop, next, turn, nextBody));
        if (!asksFirst) methods.add(method(loop, later, turn, List.of(put)));
      } finally {
        loopGives = outerGives;
        loopX = outerX;
      }
      return boundAfter(loop, init, methods.toList(), go, turn, after, rest, unit);
    }

    /** Control<Object[], at, at, R>: a part that keeps the answer type `at`, and gives what it changed. */
    private JCExpression partType(JCExpression at, int pos) {
      make.at(pos);
      TreeCopier<Void> copier = new TreeCopier<>(make);
      JCExpression row = copier.copy(((JCTypeApply) method.restype).arguments.last());
      return make.TypeApply(name("okay.tiny.Control"),
          List.of(make.TypeArray(name("java.lang.Object")), copier.copy(at), copier.copy(at), row));
    }

    /**
     * The part — `go` of a class of these methods, given `turn` — and what follows it, bound after it: given what
     * the part changed (`after`), under names of its own (a lambda declares no local again).
     */
    private List<JCStatement> boundAfter(JCStatement loop, List<JCStatement> init, List<JCTree> methods, Name go,
                                         List<Name> turn, List<Name> after, List<JCStatement> rest, boolean unit) {
      int pos = loop.pos;
      Name given = fresh();
      ListBuffer<JCStatement> then = new ListBuffer<>();
      Map<Name, Name> renamed = new HashMap<>();
      int index = 0;
      for (Name value : after) {
        JCExpression type = type(value, loop);
        if (type == null) return null;
        Name mine = fresh();
        make.at(pos);
        then.add(make.VarDef(make.Modifiers(0), mine, type, make.TypeCast(new TreeCopier<Void>(make).copy(type),
            make.Indexed(make.Ident(given), make.Literal(TypeTag.INT, index++)))));
        renamed.put(value, mine);
        if (changing.contains(value)) changing.add(mine);
        declared.put(mine, declared.getOrDefault(value, List.nil()));
      }
      rename(rest, renamed);
      new TreeScanner() {                           // in scope in what follows: the names it now has
        @Override public void scan(JCTree tree) {
          if (tree != null && visible.get(tree) instanceof Set<Name> scope) {
            for (Map.Entry<Name, Name> one : renamed.entrySet()) {
              if (scope.contains(one.getKey())) scope.add(one.getValue());
            }
          }
          super.scan(tree);
        }
      }.scan(rest);
      then.addAll(block(rest, unit));
      ListBuffer<JCStatement> out = new ListBuffer<>();
      out.addAll(init);
      Name object = join(loop, methods, out);
      make.at(pos);
      ListBuffer<JCExpression> arguments = new ListBuffer<>();
      for (Name variable : turn) arguments.add(make.Ident(variable));
      JCExpression started = make.Apply(List.nil(), make.Select(make.Ident(object), go), arguments.toList());
      JCVariableDecl as = make.VarDef(make.Modifiers(Flags.PARAMETER), given,
          make.TypeArray(name("java.lang.Object")), null);
      out.add(make.at(pos).Return(bind(loop, pos, pos, started, as, then.toList())));
      return List.of(make.at(pos).Block(0, block(out.toList(), unit)));
    }

    /**
     * An if in a method of Control whose branches ask only programs of the row (a $ lifted) and do not return: they
     * keep the answer type, so the if is a part as a loop is — a method that gives what it changed — and what
     * follows it is written once, bound after it. (Else what follows is written in each branch: a branch with a $
     * of a Control may change the answer type, and the two ways are checked apart.)
     */
    private List<JCStatement> controlIf(JCIf branch, List<JCStatement> yes, List<JCStatement> no,
                                        List<JCStatement> rest, boolean unit) {
      int pos = branch.pos;
      Set<Name> carried = new HashSet<>();
      carried.addAll(used(branch.cond));
      for (JCStatement statement : yes.appendList(no).appendList(rest)) carried.addAll(used(statement));
      carried.retainAll(changing);
      carried.retainAll(scope(branch));
      List<Name> turn = sorted(carried);
      List<Name> after = state(branch, List.from(rest));
      java.util.function.Supplier<JCStatement> ends = () -> {        // return Control.pure(new Object[] {a, b})
        make.at(pos);
        ListBuffer<JCExpression> values = new ListBuffer<>();
        for (Name value : after) values.add(make.Ident(value));
        return make.Return(call(pos, "okay.tiny.Control.pure",
            make.NewArray(name("java.lang.Object"), List.nil(), values.toList())));
      };
      int n = ++fresh;
      Name go = names.fromString("$if" + n);
      JCExpression known = answer;
      Name x = known == null ? names.fromString("$X" + n) : null;
      JCExpression at = known != null ? known : make.at(pos).Ident(x);
      List<JCStatement> yesEnds = yes.append(ends.get()), noEnds = no.append(ends.get());
      answer = at;
      List<JCStatement> body;
      try {
        body = within(branch, turn, () -> {
          JCStatement then = make.at(pos).Block(0, block(outer(yesEnds, branch), false));
          JCStatement otherwise = make.at(pos).Block(0, block(outer(noEnds, branch), false));
          return List.of(make.at(pos).If(branch.cond, then, otherwise));
        });
      } finally {
        answer = known;
      }
      JCExpression outerGives = loopGives;
      Name outerX = loopX;
      List<JCTree> methods;
      try {
        loopX = x;
        loopGives = partType(at, pos);
        methods = List.of(method(branch, go, turn, body));
      } finally {
        loopGives = outerGives;
        loopX = outerX;
      }
      return boundAfter(branch, List.nil(), methods, go, turn, after, rest, unit);
    }

    /** Its branches ask only programs of the row, lifted, and none returns: they keep the answer type. */
    private boolean keepsAnswer(JCIf branch) {
      boolean[] keeps = {true};
      TreeScanner scanner = new OfTheMethod() {
        @Override public void visitReturn(JCReturn returned) { keeps[0] = false; }
        @Override public void visitApply(JCMethodInvocation call) {
          if (isAsk(call) && !types.lifted(file, call.pos)) keeps[0] = false;
          super.visitApply(call);
        }
      };
      scanner.scan(branch.thenpart);
      scanner.scan(branch.elsepart);
      return keeps[0];
    }

    /** { final R r = init; try { .. } finally { if (r != null) r.close(); } }, each resource; the first outermost */
    private JCStatement resourced(JCTry attempt) {
      Set<Name> scope = new HashSet<>(scope(attempt));
      JCBlock inner = attempt.body;
      List<JCTree> resources = attempt.resources;
      ListBuffer<JCVariableDecl> made = new ListBuffer<>();
      for (JCTree resource : resources) {
        JCVariableDecl local;
        if (resource instanceof JCVariableDecl variable) {
          variable.mods.flags |= Flags.FINAL;
          local = variable;
        } else {                                    // try (existing): a variable of it
          local = make.at(resource.pos).VarDef(make.Modifiers(Flags.FINAL), fresh(), null, (JCExpression) resource);
        }
        made.add(local);
      }
      List<JCVariableDecl> declared = made.toList();
      for (JCVariableDecl local : declared.reverse()) {
        make.at(local.pos);
        JCExpression open = make.Binary(JCTree.Tag.NE, make.Ident(local.name), make.Literal(TypeTag.BOT, null));
        JCStatement close = make.If(open,
            make.Exec(make.Apply(List.nil(), make.Select(make.Ident(local.name), names.fromString("close")),
                List.nil())), null);
        JCTry closing = make.Try(inner, List.nil(), make.Block(0, List.of(close)));
        inner = make.Block(0, List.of(local, closing));
      }
      new TreeScanner() {                           // what is made here: in the scope of the try and the resources
        @Override public void visitBlock(JCBlock block) {
          if (!visible.containsKey(block)) visible.put(block, new HashSet<>(scope));
          for (JCStatement statement : block.stats) {
            if (!visible.containsKey(statement)) visible.put(statement, new HashSet<>(scope));
            if (statement instanceof JCVariableDecl local && declared.contains(local)) scope.add(local.name);
          }
          super.visitBlock(block);
        }
        @Override public void visitClassDef(JCClassDecl inner) {}
        @Override public void visitLambda(JCLambda lambda) {}
      }.scan(inner);
      return inner;
    }

    private static boolean withResources(JCTree body) {
      boolean[] found = {false};
      new TreeScanner() {
        @Override public void visitTry(JCTry attempt) {
          found[0] |= attempt.resources.nonEmpty() && asks(attempt);
          super.visitTry(attempt);
        }
      }.scan(body);
      return found[0];
    }

    /** The statements, and — where they go on — the program of what they kept: pure(new Do.Kept<..>(x, ..)). */
    private List<JCStatement> kept(List<JCStatement> statements, List<Name> keep, List<JCExpression> types, int pos) {
      if (!completes(statements)) return statements;
      return statements.append(make.at(pos).Return(call(pos, "okay.tiny.Fx.pure", keptOf(keep, types, pos))));
    }

    /** new Do.Kept<X, Do.Kept<Y, Void>>(x, new Do.Kept<Y, Void>(y, null)) */
    private JCExpression keptOf(List<Name> keep, List<JCExpression> types, int pos) {
      if (keep.isEmpty()) return make.at(pos).Literal(TypeTag.BOT, null);
      make.at(pos);
      JCExpression type = make.TypeApply(name("okay.tiny.direct.Do.Kept"),
          List.of(new TreeCopier<Void>(make).copy(types.head), keptType(types.tail, pos)));
      return make.at(pos).NewClass(null, List.nil(), type,
          List.of(make.at(pos).Ident(keep.head), keptOf(keep.tail, types.tail, pos)), null);
    }

    private JCExpression keptType(List<JCExpression> types, int pos) {
      make.at(pos);
      if (types.isEmpty()) return name("java.lang.Void");
      return make.TypeApply(name("okay.tiny.direct.Do.Kept"),
          List.of(new TreeCopier<Void>(make).copy(types.head), keptType(types.tail, pos)));
    }

    /** A statement of these, not inside another, gives the local a value: local = .. */
    private static boolean givesAtTop(List<JCStatement> statements, Name local) {
      for (JCStatement statement : statements) {
        if (statement instanceof JCExpressionStatement executed && executed.expr instanceof JCAssign given
            && given.lhs instanceof JCIdent name && name.name == local) {
          return true;
        }
      }
      return false;
    }

    /** The local is read in these before a statement of them, not inside another, gives it a value. */
    private static boolean readFirst(List<JCStatement> statements, Name local) {
      for (JCStatement statement : statements) {
        if (reads(List.of(statement)).contains(local)) return true;
        if (givesAtTop(List.of(statement), local)) return false;
      }
      return false;
    }

    /** The names these read: used, but not only given a value (x = ..). */
    private static Set<Name> reads(List<? extends JCTree> trees) {
      Set<Name> read = new HashSet<>();
      new TreeScanner() {
        @Override public void visitIdent(JCIdent name) { read.add(name.name); }
        @Override public void visitAssign(JCAssign given) {
          if (!(given.lhs instanceof JCIdent)) scan(given.lhs);
          scan(given.rhs);
        }
        @Override public void visitApply(JCMethodInvocation call) {
          if (!(call.meth instanceof JCIdent)) scan(call.meth);
          scan(call.args);
        }
        @Override public void visitClassDef(JCClassDecl inner) {}
      }.scan(List.from(trees));
      return read;
    }

    /**
     * The catches of a try, around its part: catching(part, Throwable.class, $t -> { if ($t instanceof E1 e) { .. }
     * else if .. ; return Do.rethrow($t); }) — the first catch whose type the exception is takes it, as in Java; an
     * exception none takes, or one a catch throws, goes on out, past the others.
     */
    private JCExpression caught(JCStatement at, List<JCCatch> catchers, JCExpression part, boolean unit) {
      int pos = catchers.head.pos;
      Name thrown = fresh();
      make.at(pos);
      JCStatement chosen = make.Return(call(pos, "okay.tiny.direct.Do.rethrow", make.Ident(thrown)));
      for (JCCatch caught : catchers.reverse()) {
        make.at(caught.pos);
        List<JCStatement> handler = caught.body.stats;
        JCExpression is;
        if (caught.param.vartype instanceof JCTypeUnion union) {
          // catch (A | B e): t instanceof A || t instanceof B, and e the type both are, as javac said it
          is = null;
          for (JCExpression alternative : union.alternatives) {
            JCExpression one = make.at(caught.pos).TypeTest(make.Ident(thrown), alternative);
            is = is == null ? one : make.at(caught.pos).Binary(JCTree.Tag.OR, is, one);
          }
          JCExpression both = typed(types.local(file, caught.param.pos), caught.pos);
          caught.param.vartype = both;
          caught.param.init = make.at(caught.pos).TypeCast(new TreeCopier<Void>(make).copy(both),
              make.Ident(thrown));
          handler = handler.prepend(caught.param);
        } else {
          is = make.TypeTest(make.Ident(thrown), make.BindingPattern(caught.param));
        }
        chosen = make.If(is, make.Block(0, block(handler, unit)), chosen);
      }
      JCExpression any = make.at(pos).Select(name("java.lang.Throwable"), names._class);
      return call(pos + 1, "okay.tiny.Fx.catching", part, any,
          closure(at, pos + 2, List.of(implicit(thrown)), List.of(chosen)));
    }

    /** Has a break, a continue, a return or a throw: what follows a constant if of it is not dead to Java. */
    private static boolean leaves(JCTree tree) {
      boolean[] found = {false};
      new TreeScanner() {
        @Override public void visitBreak(JCBreak left) { found[0] = true; }
        @Override public void visitContinue(JCTree.JCContinue left) { found[0] = true; }
        @Override public void visitReturn(JCReturn returned) { found[0] = true; }
        @Override public void visitThrow(JCTree.JCThrow thrown) { found[0] = true; }
        @Override public void visitLambda(JCLambda lambda) {}
        @Override public void visitClassDef(JCClassDecl inner) {}
      }.scan(tree);
      return found[0];
    }

    /** Monads.reflect($monad, value): a value of the method's monad, asked. */
    private JCExpression reflected(JCExpression monadic, int pos) {
      return call(pos, "okay.tiny.Monads.reflect", make.at(pos).Ident(base), monadic);
    }

    /** The monad C by its protocol P, C or an adapter: Monad.<C<Object>>of(x -> P.pure(x), (m, f) -> P.bind(..)) */
    private JCExpression protocol(String type, String by, int pos) {
      make.at(pos);
      Name x = fresh(), m = fresh(), f = fresh(), y = fresh();
      JCExpression monad = make.TypeApply(name(type), List.of(name("java.lang.Object")));
      JCExpression pure = make.Lambda(List.of(implicit(x)), make.Apply(List.nil(),
          make.Select(name(by), names.fromString("pure")), List.of(make.Ident(x))));
      JCExpression next = make.Lambda(List.of(implicit(y)), make.Apply(List.nil(),
          make.Select(make.Ident(f), names.fromString("apply")), List.of(make.Ident(y))));
      JCExpression bind = make.Lambda(List.of(implicit(m), implicit(f)), make.Apply(List.nil(),
          make.Select(name(by), names.fromString("bind")), List.of(make.Ident(m), next)));
      return make.Apply(List.of(monad), make.Select(name("okay.tiny.Monads.Monad"), names.fromString("of")),
          List.of(pure, bind));
    }

    /** if (!(cond)) then */
    private JCStatement unless(JCExpression cond, JCStatement then, int pos) {
      make.at(pos);
      return make.If(make.Unary(JCTree.Tag.NOT, make.Parens(cond)), then, null);
    }

    /**
     * A for-each: `final var all = Do.items(items);` and a loop over it by index — an array as it is, an Iterable
     * copied once: a rest gone on with twice goes on from where it was, each time, not from where an iterator shared
     * by both has got to. The item is declared as written, given all.get(index).
     */
    private List<JCStatement> each(JCEnhancedForLoop loop, List<JCStatement> rest, boolean unit, Name named) {
      JCVariableDecl item = loop.var;
      Name all = fresh(), index = fresh();
      changing.add(index);
      counters.add(index);
      make.at(loop.pos);
      List<JCStatement> init = List.of(
          make.VarDef(make.Modifiers(Flags.FINAL), all, null, call(loop.pos, "okay.tiny.direct.Do.items", loop.expr)),
          make.VarDef(make.Modifiers(0), index, make.TypeIdent(TypeTag.INT), make.Literal(TypeTag.INT, 0)));
      JCExpression cond = make.Binary(JCTree.Tag.LT, make.Ident(index),
          make.Apply(List.nil(), make.Select(make.Ident(all), names.fromString("size")), List.nil()));
      item.init = make.Apply(List.nil(), make.Select(make.Ident(all), names.fromString("get")),
          List.of(make.Ident(index)));
      List<JCStatement> body = statements(loop.body).prepend(item);
      List<JCStatement> step = List.of(make.Exec(make.Unary(JCTree.Tag.POSTINC, make.Ident(index))));
      Set<Name> scope = new HashSet<>(scope(loop));
      scope.add(all);
      visible.put(item, scope);
      return loop(loop, init, cond, body, step, false, rest, unit, named);
    }

    /**
     * A switch that has a $ in a case: as an if, each case a branch, and what follows it a method of what changes,
     * which each case that does not end the method calls; a break is that call. A case may not fall into the next.
     */
    private List<JCStatement> choice(JCSwitch chosen, List<JCStatement> rest, boolean unit) {
      Hoist hoist = new Hoist(chosen);
      chosen.selector = hoist.translate(chosen.selector);
      if (hoist.refused) return null;
      boolean any = false;
      for (JCCase each : chosen.cases) any |= asks(each);
      if (!any) return chain(chosen, hoist, block(rest.prepend(chosen), unit));   // only what it chooses by
      boolean defaulted = false, goesOn = false;
      for (List<JCCase> at = chosen.cases; at.nonEmpty(); at = at.tail) {
        JCCase each = at.head;
        for (JCTree label : each.labels) defaulted |= label instanceof JCDefaultCaseLabel;
        List<JCStatement> stats = each.caseKind == CaseTree.CaseKind.RULE ? statements((JCStatement) each.body)
            : each.stats;
        if (foreign(stats, null)) return refuse(each, "a labelled break or continue in a switch that has a $");
        if (guarded(stats, null, false)) {
          return refuse(each, "a break of a switch that has a $, inside a try or a synchronized: it is made a call of"
              + " what follows, which would run inside them. Leave the try first");
        }
        if (each.caseKind == CaseTree.CaseKind.STATEMENT) {
          Set<Name> later = new HashSet<>();
          for (JCCase next : at.tail) later.addAll(used(next.stats));
          later.retainAll(declared(stats));
          if (!later.isEmpty()) {
            return refuse(each, "a local declared in one case and used in a later one, in a switch that has a $: each"
                + " case is a branch of its own. Declare " + later.iterator().next() + " before the switch");
          }
        }
        boolean falls = stats.nonEmpty() && !(stats.last() instanceof JCBreak) && completes(stats);
        if (each.caseKind == CaseTree.CaseKind.STATEMENT && falls && at.tail.nonEmpty()) {
          return refuse(each, "a case that falls into the next, in a switch that has a $: end it with a break");
        }
        goesOn |= completes(stats) || breaks(stats);
      }
      goesOn |= !defaulted;
      List<Name> after = state(chosen, List.from(rest));
      ListBuffer<JCStatement> out = new ListBuffer<>();
      java.util.function.Supplier<JCStatement> goes = goesOn ? joined(chosen, after, rest, unit, out) : null;
      ListBuffer<JCCase> cases = new ListBuffer<>();
      for (JCCase each : chosen.cases) {
        List<JCStatement> stats = each.caseKind == CaseTree.CaseKind.RULE ? statements((JCStatement) each.body)
            : each.stats;
        stats = jumps(stats, goes, null);
        if (completes(stats) && (each.caseKind == CaseTree.CaseKind.RULE || stats.nonEmpty())) {
          stats = stats.append(goes.get());
        }
        List<JCStatement> rewritten = stats.isEmpty() ? stats : block(stats, unit);
        if (each.caseKind == CaseTree.CaseKind.RULE) {
          JCBlock body = make.at(each.pos).Block(0, rewritten);
          each.stats = List.of(body);
          each.body = body;
        } else {
          each.stats = rewritten;
        }
        cases.add(each);
      }
      if (!defaulted) {
        CaseTree.CaseKind kind = chosen.cases.head.caseKind;
        make.at(chosen.pos);
        List<JCStatement> otherwise = List.of(goes.get());
        JCBlock body = make.Block(0, otherwise);
        cases.add(kind == CaseTree.CaseKind.RULE
            ? make.Case(kind, List.of(make.DefaultCaseLabel()), null, List.of(body), body)
            : make.Case(kind, List.of(make.DefaultCaseLabel()), null, otherwise, null));
      }
      chosen.cases = cases.toList();
      out.add(chosen);
      return chain(chosen, hoist, out.toList());
    }

    /**
     * The variable as the parameter of the function that takes a program's value. One declared with var is a
     * parameter with no type; with a class, one of that class — which tells javac the program's type; with a
     * primitive, one of its box, and the variable itself is declared first in the function.
     */
    private JCVariableDecl parameter(JCVariableDecl declared, ListBuffer<JCStatement> first, Bound bound) {
      int asked = bound.paren;
      JCExpression gives = bound.as.vartype;     // the program's own type, as Typing saw it
      if (gives != null) {
        // the parameter of the program's own type, as Typing saw it; the variable declared as written, of it
        Name value = fresh();
        declared.init = make.at(declared.pos).Ident(value);
        first.add(declared);
        return make.at(asked).VarDef(make.Modifiers(Flags.PARAMETER), value, gives, null);
      }
      if (declared.vartype == null || declared.declaredUsingVar()) return implicit(declared.name);
      if (declared.vartype instanceof JCPrimitiveTypeTree primitive) {
        Name boxed = fresh();
        declared.init = make.Ident(boxed);
        first.add(declared);
        return implicit(boxed);             // what the program gives, as the declaration takes it: unboxed, widened
      }
      return make.VarDef(make.Modifiers(Flags.PARAMETER), declared.name, declared.vartype, null);
    }

    /** The class of a type: a primitive's box, any other as it is. */
    private JCExpression boxed(JCExpression type) {
      if (!(type instanceof JCPrimitiveTypeTree primitive)) return type;
      String box = switch (primitive.typetag) {
        case INT -> "Integer";
        case CHAR -> "Character";
        case BOOLEAN -> "Boolean";
        case LONG -> "Long";
        case DOUBLE -> "Double";
        case FLOAT -> "Float";
        case SHORT -> "Short";
        case BYTE -> "Byte";
        default -> null;
      };
      return box == null ? null : make.at(type.pos).Select(name("java.lang"), names.fromString(box));
    }

    private JCVariableDecl implicit(Name name) {
      return make.VarDef(make.Modifiers(Flags.PARAMETER), name, null, null);
    }

    // ---- expressions: every $ of a statement is run first, in the order written, and then the statement

    private final class Hoist extends TreeTranslator {
      final JCStatement statement;                // the statement whose $ these are
      final ArrayList<Bound> found = new ArrayList<>();

      Hoist(JCStatement statement) { this.statement = statement; }
      boolean refused;
      private JCTree acted;      // what the statement has done by here, as Java orders it: a call, a `new`, a change

      @Override public void visitApply(JCMethodInvocation call) {
        if (!isAsk(call)) {
          super.visitApply(call);
          acted(call);                                                         // after its receiver and arguments
          return;
        }
        if (call.args.size() != 1) {
          refused = refuse(call, "$ takes one program") == null;
          result = call;
          return;
        }
        if (acted != null) {
          refused = refuse(call, "this $ would be run before `" + acted + "`, which is written before it; "
              + "put that in a variable of its own first") == null;
          result = call;
          return;
        }
        JCExpression program = translate(call.args.head);                      // a $ inside it is run before it
        if (base != null) {                          // in a method of a monad: a reflect of it
          program = reflected(program, call.pos);
        } else if (types.monadic(file, call.pos)) {   // $(optional), $(list), $(stream), $(future): an effect
          program = call(call.pos, "okay.tiny.Monads.from", program);
        } else if (control && types.lifted(file, call.pos)) {   // a program of the row, in a method of Control
          program = call(call.pos, "okay.tiny.Control.lift", program);
        } else if (control) {
          answer = null;                             // a part that may change the answer type: not known after it
        }
        acted = null;                                                          // what the program did is in its place
        // What follows the $ takes copies of the locals made before this statement: a local the program's own
        // expression changes would be changed in none of them.
        Set<Name> changed = assigned(List.of(program));
        changed.retainAll(changing);
        if (!changed.isEmpty()) {
          refused = refuse(call, changed.iterator().next() + " is changed in the program of a $, and what follows it"
              + " would not see that: change it in a statement of its own, before") == null;
          result = call;
          return;
        }
        Name value = fresh();
        JCExpression gives = typed(types.value(file, call.pos), call.pos);   // the program's value, as Typing saw it
        JCVariableDecl as = gives == null ? implicit(value)
            : make.at(call.pos).VarDef(make.Modifiers(Flags.PARAMETER), value, gives, null);
        found.add(new Bound(as, program, call.meth.pos, call.pos));

        result = make.at(call.pos).Ident(value);
      }

      @Override public void visitIdent(JCIdent name) {
        // a field read here is read before every $ of the statement is run, which Java runs after it
        if (types.field(file, name.pos)) acted(name);
        result = name;
      }

      @Override public void visitNewClass(JCNewClass made) {
        super.visitNewClass(made);
        acted(made);
      }

      @Override public void visitAssign(JCAssign assigned) {
        if (assigned.lhs instanceof JCIdent) {                // a name assigned is not read: only what is given it
          assigned.rhs = translate(assigned.rhs);
          result = assigned;
        } else {
          super.visitAssign(assigned);
        }
        acted(assigned);
      }

      @Override public void visitAssignop(JCAssignOp assigned) {
        super.visitAssignop(assigned);
        acted(assigned);
      }

      @Override public void visitUnary(JCUnary unary) {
        super.visitUnary(unary);
        switch (unary.getTag()) {
          case PREINC, PREDEC, POSTINC, POSTDEC -> acted(unary);
          default -> { }
        }
      }

      private void acted(JCTree tree) { if (acted == null) acted = tree; }

      private JCExpression inControl(JCExpression whole) {
        refused = refuse(whole, "in a method of Control a $ in a branch of ?:, &&, || or a switch expression is not"
            + " rewritten — the plugin would have to write the answer types of a part: use an if") == null;
        return whole;
      }

      @Override public void visitLambda(JCLambda lambda) {
        inside(lambda, "a lambda: it is not a step of this method");
      }

      @Override public void visitClassDef(JCClassDecl inner) { inside(inner, "a class inside the method"); }

      /**
       * A switch expression with a $ in what a case gives: one program, asked as a $ is — the switch, each case
       * giving a program of its own (its value's $ bound, then pure of it), so only the case chosen is run. A $ in
       * a statement of a case, before its yield, is not rewritten: a method of its own.
       */
      @Override public void visitSwitchExpression(JCSwitchExpression chosen) {
        if (!asks(chosen)) {
          super.visitSwitchExpression(chosen);
          return;
        }
        if (control) {
          result = inControl(chosen);
          return;
        }
        if (acted != null) {
          refused = refuse(chosen, "this $ would be run before `" + acted + "`, which is written before it; "
              + "put that in a variable of its own first") == null;
          result = chosen;
          return;
        }
        chosen.selector = translate(chosen.selector);                         // a $ of the selector is run first
        acted = null;
        JCExpression gives = boxed(typed(types.value(file, chosen.pos), chosen.pos));
        for (JCCase each : chosen.cases) {
          JCTree[] stated = {null};                                           // a $ not in what is yielded
          new TreeScanner() {
            @Override public void visitYield(JCYield given) {}
            @Override public void visitApply(JCMethodInvocation call) {
              if (isAsk(call) && stated[0] == null) stated[0] = call;
              super.visitApply(call);
            }
            @Override public void visitLambda(JCLambda lambda) {}
            @Override public void visitClassDef(JCClassDecl inner) {}
          }.scan(each.stats);
          if (stated[0] != null) {
            refused = refuse(stated[0], "a $ in a statement of a case of a switch expression: only what a case"
                + " gives may have one. Use a switch statement, or a method of its own") == null;
            result = chosen;
            return;
          }
          new TreeTranslator() {                                              // the yields of this switch
            @Override public void visitYield(JCYield given) {
              given.value = branch(given.value, gives);
              result = given;
            }
            @Override public void visitSwitchExpression(JCSwitchExpression inner) { result = inner; }
            @Override public void visitLambda(JCLambda lambda) { result = lambda; }
            @Override public void visitClassDef(JCClassDecl inner) { result = inner; }
          }.translate(each.stats);
          if (each.body instanceof JCExpression && each.stats.head instanceof JCYield given) each.body = given.value;
        }
        Name value = fresh();
        JCVariableDecl as = gives == null ? implicit(value)
            : make.at(chosen.pos).VarDef(make.Modifiers(Flags.PARAMETER), value, gives, null);
        found.add(new Bound(as, chosen, chosen.pos + 2, chosen.pos + 1));     // in the word switch: the switch's
                                                                              // own place is where it begins
        result = make.at(chosen.pos).Ident(value);
      }

      @Override public void visitConditional(JCConditional chosen) {
        if (!asks(chosen.truepart) && !asks(chosen.falsepart)) {
          super.visitConditional(chosen);
          return;
        }
        if (control) {
          result = inControl(chosen);
          return;
        }
        result = either(chosen, chosen.cond, chosen.truepart, chosen.falsepart);
      }

      @Override public void visitBinary(JCBinary binary) {
        boolean and = binary.hasTag(JCTree.Tag.AND);
        if (!(and || binary.hasTag(JCTree.Tag.OR)) || !asks(binary.rhs)) {
          super.visitBinary(binary);
          return;
        }
        if (control) {
          result = inControl(binary);
          return;
        }
        make.at(binary.pos);                     // a && b: a ? b : false;  a || b: a ? true : b
        JCExpression known = make.Literal(TypeTag.BOOLEAN, and ? 0 : 1);
        result = either(binary, binary.lhs, and ? binary.rhs : known, and ? known : binary.rhs);
      }

      /**
       * cond ? yes : no, where a branch has a $: one program, asked as a $ is, its value in the place of the whole.
       * Each branch a program of its own — its $ bound, and pure of what it then gives — so only the branch the
       * condition chooses is run, as Java runs it.
       */
      private JCExpression either(JCExpression whole, JCExpression cond, JCExpression yes, JCExpression no) {
        if (acted != null) {
          refused = refuse(whole, "this $ would be run before `" + acted + "`, which is written before it; "
              + "put that in a variable of its own first") == null;
          return whole;
        }
        JCExpression decided = translate(cond);                                // a $ of the condition is run first
        acted = null;
        // Three places of their own — javac knows an argument by its place: the bind, its function, the conditional
        int word = place(whole.pos), function = place(whole.pos), own = place(whole.pos);
        JCExpression gives = boxed(typed(types.value(file, whole.pos), function));  // as Typing saw it, a class
        JCExpression program = make.at(own).Conditional(decided,
            branch(yes, gives), branch(no, gives));
        Name value = fresh();
        JCVariableDecl as = gives == null ? implicit(value)
            : make.at(function).VarDef(make.Modifiers(Flags.PARAMETER), value, gives, null);
        found.add(new Bound(as, program, word, function));
        return make.at(whole.pos).Ident(value);
      }

      /** A branch as a program: pure(it), its own $ bound first. */
      private JCExpression branch(JCExpression it, JCExpression gives) {
        Hoist inner = new Hoist(statement);
        JCExpression rest = inner.translate(it);
        refused |= inner.refused;
        List<JCExpression> types = gives != null && restype instanceof JCTypeApply said && said.arguments.size() == 2
            ? List.of(new TreeCopier<Void>(make).copy(gives), new TreeCopier<Void>(make).copy(said.arguments.last()))
            : List.nil();
        for (JCExpression type : types) placed(type, it.pos);
        make.at(it.pos);
        JCExpression pure = make.Apply(types, name("okay.tiny.Fx.pure"), List.of(rest));
        if (inner.found.isEmpty()) return pure;
        JCExpression outer = restype;             // the binds of the branch give what the branch gives
        restype = types.isEmpty() ? null : make.at(it.pos).TypeApply(name("okay.tiny.Fx.Comp"), types);
        try {
          return ((JCReturn) chain(statement, inner, List.of(make.at(it.pos).Return(pure))).head).expr;
        } finally {
          restype = outer;
        }
      }

      private void inside(JCTree tree, String where) {
        if (asks(tree)) refused = refuse(tree, "a $ in " + where) == null;
        result = tree;
      }
    }

    // ---- the method's locals: which change, their types, and which are in scope before each statement

    private void locals(List<JCVariableDecl> params, List<JCStatement> body) {
      changing = new HashSet<>();
      declared = new HashMap<>();
      counters = new HashSet<>();
      visible = new IdentityHashMap<>();
      Set<Name> parameters = new HashSet<>();
      for (JCVariableDecl parameter : params) {
        declare(parameter);
        parameters.add(parameter.name);
      }
      new OfTheMethod() {
        @Override public void visitVarDef(JCVariableDecl local) { declare(local); super.visitVarDef(local); }
      }.scan(body);
      changing = assigned(body);
      scopes(body, parameters);
      // A local declared with no value and given one later: a copy made of it before then would read it unassigned,
      // which javac refuses. It is declared with the value of its type that Java reads nothing of — a program that
      // compiles as written never reads it before it is given one — and not final, as it is given one in a copy.
      new OfTheMethod() {
        @Override public void visitVarDef(JCVariableDecl local) {
          if (local.init == null && local.vartype != null && changing.contains(local.name)) {
            local.mods.flags &= ~Flags.FINAL;
            local.init = make.at(local.pos).Literal(local.vartype instanceof JCPrimitiveTypeTree primitive
                ? switch (primitive.typetag) {
                    case BOOLEAN -> TypeTag.BOOLEAN;
                    case CHAR -> TypeTag.CHAR;
                    case LONG -> TypeTag.LONG;
                    case FLOAT -> TypeTag.FLOAT;
                    case DOUBLE -> TypeTag.DOUBLE;
                    default -> TypeTag.INT;
                  }
                : TypeTag.BOT, zero(local.vartype));
          }
          super.visitVarDef(local);
        }
        // the variables of a for-each, of a pattern, of a catch are given their value by what declares them
        @Override public void visitForeachLoop(JCEnhancedForLoop loop) { scan(loop.expr); scan(loop.body); }
        @Override public void visitBindingPattern(JCTree.JCBindingPattern pattern) {}
        @Override public void visitCatch(JCCatch caught) { scan(caught.body); }
      }.scan(body);
    }

    /** The value of a type that nothing is read of: 0, false, the char 0, null. */
    private static Object zero(JCExpression type) {
      if (!(type instanceof JCPrimitiveTypeTree primitive)) return null;
      return switch (primitive.typetag) {
        case BOOLEAN -> 0;                       // javac's literal of false
        case CHAR -> 0;
        case LONG -> 0L;
        case FLOAT -> 0f;
        case DOUBLE -> 0d;
        default -> 0;
      };
    }

    /**
     * Every lambda of the method whose body has a $, the innermost first: a body of its own, rewritten as a method's
     * is — what follows each $ the function of its bind, the whole put off. What a loop, a switch or a join in it is
     * made gives is what the lambda gives, as Typing saw it; no row is said.
     */
    private void lambdas(JCTree body) {
      new TreeScanner() {
        @Override public void visitLambda(JCLambda lambda) {
          super.visitLambda(lambda);                                      // those inside it first
          if (asks(lambda.body)) lambda(lambda);
        }
        @Override public void visitClassDef(JCClassDecl inner) {}
      }.scan(body);
    }

    /**
     * What a lambda gives, as a type its methods can say: the type javac gives it, a wildcard said by its bound —
     * `Comp<S, ? super R>`, of a lambda given to fold, is Comp<S, R>; a value that is `?` is Object. A row that is
     * `?`, or not a Comp of two: none.
     */
    private JCExpression gives(JCExpression seen) {
      if (!(seen instanceof JCTypeApply comp) || comp.arguments.size() != 2) return null;
      JCExpression value = comp.arguments.head, rowOf = comp.arguments.last();
      if (value instanceof JCWildcard wildcard) {
        value = wildcard.kind.kind == com.sun.tools.javac.code.BoundKind.EXTENDS ? (JCExpression) wildcard.inner
            : name("java.lang.Object");
      }
      if (rowOf instanceof JCWildcard wildcard) rowOf = (JCExpression) wildcard.inner;     // null for `?`
      if (rowOf == null) return null;
      make.at(seen.pos);
      return make.TypeApply(comp.clazz, List.of(placed(value, seen.pos), placed(rowOf, seen.pos)));
    }

    private void lambda(JCLambda lambda) {
      List<JCStatement> statements = lambda.body instanceof JCBlock block ? block.stats
          : List.of(make.at(lambda.body.pos).Return((JCExpression) lambda.body));
      int at = lambda.body.pos;
      restype = gives(typed(types.lambda(file, lambda.pos), lambda.pos));  // none: a loop or join in it is refused
      // A row seen of the source as written is the lambda's own where it is the method's row: what a $ asks there
      // was told that row. Anywhere else — a lambda inside another, or a row that cannot be written (R & Gen) — it
      // is not said: the lambda's binds infer it, and its methods are of a row of their own, <$V extends Count &
      // Gen>, which javac takes to be the lambda's where they are called
      if (!(restype instanceof JCTypeApply seen && seen.arguments.last() instanceof JCIdent named
          && method.typarams.stream().anyMatch(parameter -> parameter.name == named.name))) {
        restype = null;
      }
      if (restype == null) {
        JCExpression value = typed(types.lambdaValue(file, lambda.pos), lambda.pos);
        List<String> parts = types.lambdaRow(file, lambda.pos) == null ? null
            : List.from(types.lambdaRow(file, lambda.pos));
        ListBuffer<JCExpression> bounds = new ListBuffer<>();
        for (String part : parts == null ? List.<String>nil() : parts) {
          JCExpression bound = typed(part, lambda.pos);
          if (bound != null) bounds.add(bound);
        }
        if (value != null && parts != null && bounds.size() == parts.size()) {
          rowOf = names.fromString("$V" + ++fresh);
          rowBounds = bounds.toList();
          valueOf = boxed(value);
        }
      }
      try {
        locals(lambda.params, statements);
        JCExpression whole = deferred(statements, at, lambda.pos, at);
        lambda.body = make.at(at).Block(0, List.of(make.at(lambda.pos).Return(whole)));
      } finally {
        restype = null;
        row = null;
        rowOf = null;
      }
    }

    private Name rowOf;                        // a lambda's row that cannot be written: of its methods, this
    private List<JCExpression> rowBounds;      //   bounded by these
    private JCExpression valueOf;              //   and of this value

    /**
     * A body rewritten and put off: Fx.<A, R>defer(() -> { final Do.Row<R> $row = null; ... }), where restype says
     * Comp<A, R>. The row, as the type of a variable every bind is given: so a bind is told its row and does not
     * infer it — and a program whose effect the row has not is refused at its own $, not at the method. With the
     * types of defer said, what javac refuses inside it refuses there, not at the method. Not said: neither is.
     */
    private JCExpression deferred(List<JCStatement> statements, int bodyPos, int pos, int lambdaPos) {
      JCTypeApply gives = restype instanceof JCTypeApply said && said.arguments.size() == 2 ? said : null;
      row = gives == null ? null : fresh();
      List<JCStatement> body = block(statements, false);
      List<JCExpression> types = List.nil();
      if (gives != null) {
        make.at(bodyPos);
        JCExpression rowOf = make.TypeApply(name("okay.tiny.direct.Do.Row"),
            List.of(new TreeCopier<Void>(make).copy(gives.arguments.last())));
        body = body.prepend(make.VarDef(make.Modifiers(Flags.FINAL), row, rowOf, make.Literal(TypeTag.BOT, null)));
        types = new TreeCopier<Void>(make).copy(gives.arguments);
      }
      make.at(pos);
      return make.Apply(types, name("okay.tiny.Fx.defer"), List.of(lambda(lambdaPos, List.nil(), body)));
    }


    private void declare(JCVariableDecl local) {
      declared.merge(local.name, List.of(local), List::appendList);
    }

    private void scopes(List<JCStatement> statements, Set<Name> outside) {
      Set<Name> scope = new HashSet<>(outside);
      for (JCStatement statement : statements) {
        scopes(statement, scope);
        if (statement instanceof JCVariableDecl local) scope.add(local.name);
      }
    }

    private void scopes(JCStatement statement, Set<Name> scope) {
      if (statement == null) return;
      visible.put(statement, new HashSet<>(scope));
      Set<Name> inner = new HashSet<>(scope);
      switch (statement) {
        case JCBlock block -> scopes(block.stats, scope);
        case JCIf branch -> { scopes(branch.thenpart, scope); scopes(branch.elsepart, scope); }
        case JCWhileLoop loop -> scopes(loop.body, scope);
        case JCDoWhileLoop loop -> scopes(loop.body, scope);
        case JCForLoop loop -> {
          for (JCStatement first : loop.init) {
            scopes(first, inner);
            if (first instanceof JCVariableDecl local) inner.add(local.name);
          }
          scopes(loop.body, inner);
        }
        case JCEnhancedForLoop loop -> { inner.add(loop.var.name); scopes(loop.body, inner); }
        case JCLabeledStatement labelled -> scopes(labelled.body, scope);
        case JCTry attempt -> {
          scopes(attempt.body, scope);
          for (JCCatch caught : attempt.catchers) {
            Set<Name> with = new HashSet<>(scope);
            with.add(caught.param.name);
            scopes(caught.body, with);
          }
          scopes(attempt.finalizer, scope);
        }
        case JCSwitch chosen -> {
          for (JCCase each : chosen.cases) {
            if (each.caseKind == CaseTree.CaseKind.RULE) {
              if (each.body instanceof JCStatement body) scopes(body, scope);
            } else {
              for (JCStatement one : each.stats) {                      // the cases of a switch: one block
                scopes(one, inner);
                if (one instanceof JCVariableDecl local) inner.add(local.name);
              }
            }
          }
        }
        default -> { }
      }
    }

    /** The locals in scope before this statement; for one made here, those of what it was made in. */
    private Set<Name> scope(JCStatement at) {
      Set<Name> scope = visible.get(at);
      return scope != null ? scope : made.isEmpty() ? Set.of() : made.peek();
    }

    /**
     * A local's type, as javac saw it (Typing): of a use of it inside `at`, which is the local in scope there; else
     * of its declaration, where the name is of one local. None where it cannot be said, and that is said.
     */
    private JCExpression type(Name local, JCTree at) {
      if (counters.contains(local)) return make.at(at.pos).TypeIdent(TypeTag.INT);
      String[] seen = {null};
      new OfTheMethod() {
        @Override public void visitIdent(JCIdent name) {
          if (seen[0] == null && name.name == local) seen[0] = types.use(file, name.pos);
        }
      }.scan(at);
      List<JCVariableDecl> of = declared.getOrDefault(local, List.nil());
      if (seen[0] == null && of.size() == 1) seen[0] = types.local(file, of.head.pos);
      JCExpression type = typed(seen[0], at.pos);
      if (type == null) {
        refuse(of.size() == 1 ? of.head : at, of.size() > 1
            ? "two locals named " + local + " change across a $, and which is meant here is not seen: rename one"
            : "the type of " + local + ", which changes across a $, cannot be written: write it");
      }
      return type;
    }

    /** What a class made here has of its own, from Object: unqualified, a call of one would be that class's. */
    private static final Set<String> OBJECTS =
        Set.of("toString", "hashCode", "equals", "getClass", "notify", "notifyAll", "wait", "clone", "finalize");

    /**
     * Statements moved into a method of a class made here: there `this` would be that class's object, `super` its
     * superclass's, and toString() — any method of Object, unqualified — its own. So they are said of the class the
     * method being rewritten is in: Outer.this, Outer.super, Outer.this.toString(). An anonymous class has no name to
     * say: there they are refused.
     */
    private List<JCStatement> outer(List<JCStatement> statements, JCTree at) {
      if (!instance) return statements;
      if (owner == null) {
        boolean[] selfish = {false};
        new OfTheMethod() {
          @Override public void visitIdent(JCIdent name) {
            selfish[0] |= name.name == names._this || name.name == names._super;
          }
          @Override public void visitApply(JCMethodInvocation call) {
            selfish[0] |= call.meth instanceof JCIdent named && OBJECTS.contains(named.name.toString());
            super.visitApply(call);
          }
        }.scan(statements);
        if (selfish[0]) {
          refuse(at, "this, super, or a method of Object, in a loop or after a join, in a @Direct method of an"
              + " anonymous class: there it would be the object of a class made here. Give the class a name");
        }
        return statements;
      }
      return new TreeTranslator() {
        @Override public void visitIdent(JCIdent name) {
          result = name.name == names._this || name.name == names._super
              ? make.at(name.pos).Select(make.Ident(owner), name.name) : name;
        }
        @Override public void visitApply(JCMethodInvocation call) {
          super.visitApply(call);
          if (call.meth instanceof JCIdent named && OBJECTS.contains(named.name.toString())) {
            call.meth = make.at(named.pos).Select(make.at(named.pos).Select(make.Ident(owner), names._this),
                named.name);
          }
          result = call;
        }
        @Override public void visitClassDef(JCClassDecl inner) { result = inner; }
      }.translate(statements);
    }

    // ---- what a tree has


    // ---- making trees

    private JCExpression lambda(int pos, List<JCVariableDecl> parameters, List<JCStatement> body) {
      // javac takes a variable for one of the lambda's own only where it is declared after the lambda begins, by
      // place in the source: those declared first in its body — copies, a statement's own variable — are put there
      for (JCStatement statement : body) {
        if (statement instanceof JCVariableDecl local && local.pos < pos) local.pos = pos;
      }
      return make.at(pos).Lambda(parameters, make.at(pos).Block(0, through(body, pos)));
    }

    /**
     * In a method that may throw a checked exception, a body made here lets every exception through as it is:
     * try { .. } catch (Throwable t) { throw Do.sneaky(t); } — a lambda of java.util.function says none. Which ones
     * the method may throw, and where they are caught, javac checked of the method as written (Typing.said).
     */
    private List<JCStatement> through(List<JCStatement> body, int pos) {
      if (!throwing) return body;
      Name thrown = fresh();
      make.at(pos);
      JCCatch any = make.Catch(make.VarDef(make.Modifiers(Flags.FINAL), thrown, name("java.lang.Throwable"), null),
          make.Block(0, List.of(make.Throw(call(pos, "okay.tiny.direct.Do.sneaky", make.Ident(thrown))))));
      return List.of(make.at(pos).Try(make.Block(0, body), List.of(any), null));
    }

    /** return follows.get(); */
    private JCStatement call(Name follows, int pos) {
      make.at(pos);
      return make.Return(make.Apply(List.nil(), make.Select(make.Ident(follows), names.fromString("get")), List.nil()));
    }

    private JCExpression pureNull() {
      return make.Apply(List.nil(), name(control ? "okay.tiny.Control.pure" : "okay.tiny.Fx.pure"),
          List.of(make.Literal(TypeTag.BOT, null)));
    }

    private JCExpression call(int pos, String method, JCExpression... arguments) {
      make.at(pos);
      return make.Apply(List.nil(), name(method), List.from(arguments));
    }

    private JCExpression name(String dotted) {
      JCExpression name = null;
      for (String part : dotted.split("\\.")) {
        name = name == null ? make.Ident(names.fromString(part)) : make.Select(name, names.fromString(part));
      }
      return name;
    }

    private Name fresh() { return names.fromString("$" + ++fresh); }

    /** A copy of statements, in scope as they are: what follows an if, written in its second branch too. */
    private List<JCStatement> copied(List<JCStatement> statements) {
      List<JCStatement> copy = new TreeCopier<Void>(make).copy(statements);
      if (statements.nonEmpty()) scopes(copy, visible.getOrDefault(statements.head, Set.of()));
      return copy;
    }

    private int refusals;                      // said so far: a method of Control refused in part is not compiled

    private List<JCStatement> refuse(JCTree at, String what) {
      refusals++;
      trees.printMessage(Diagnostic.Kind.ERROR, "@Direct: " + what, at, unit);
      return null;
    }
  }
}
