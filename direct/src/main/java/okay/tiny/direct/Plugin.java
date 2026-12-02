package okay.tiny.direct;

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
import com.sun.tools.javac.tree.JCTree.JCContinue;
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
import com.sun.tools.javac.tree.JCTree.JCThrow;
import com.sun.tools.javac.tree.JCTree.JCTry;
import com.sun.tools.javac.tree.JCTree.JCTypeApply;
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
import java.util.LinkedHashSet;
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
    task.addTaskListener(new TaskListener() {
      @Override public void finished(TaskEvent event) {
        if (event.getKind() == TaskEvent.Kind.PARSE) parsed.add((JCCompilationUnit) event.getCompilationUnit());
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
        Typing typing = Typing.of(files, context.get(javax.tools.JavaFileManager.class));
        for (JCCompilationUnit unit : units) rewrite(unit, typing);
      }

      private void rewrite(JCCompilationUnit unit, Typing typing) {
        Rewrite rewrite = new Rewrite(TreeMaker.instance(context), Names.instance(context), Trees.instance(task), unit,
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
    private JCExpression restype;              // what the body gives; none: a lambda's, which is not known here
    private Name typing;                       // in a lambda that has methods: the witness of what it gives
    private Name row;                          // the variable that has its row for a type; none: the row is not said
    private Name owner;                        // the class of an instance method; none: static, or no name
    private boolean instance;                  // the method is of an object, not static
    private Name label;                        // the label of the statement about to be rewritten, if any
    // The method's locals that change after they are declared — assigned, or ++, --: those that a function made
    // here may not capture. Each function that uses one is given a copy of its own (see closure), and a loop or a
    // join takes them as parameters: so a rest gone on with twice runs each time with its own.
    private Set<Name> changing = new HashSet<>();
    private Map<Name, JCExpression> typeOf = new HashMap<>();      // a local's type as written; null: var
    private Set<Name> ambiguous = new HashSet<>();                 // two locals of the name, of different types
    private Map<Name, JCVariableDecl> declaredAt = new HashMap<>();  // where a local is declared
    private Map<JCTree, Set<Name>> visible = new IdentityHashMap<>();   // the locals in scope before a statement
    private final ArrayDeque<Set<Name>> made = new ArrayDeque<>();      // in scope where a statement is one made here
    private ListBuffer<JCStatement> pending = new ListBuffer<>();       // copies, to go before the statement made

    private final Typing types;                // the types of the file as written; none where they are not known
    private final String file;

    Rewrite(TreeMaker make, Names names, Trees trees, JCCompilationUnit unit, Typing typing) {
      this.make = make; this.names = names; this.trees = trees; this.unit = unit; this.types = typing;
      this.file = unit.getSourceFile().toUri().toString();
    }

    void method(JCMethodDecl method, JCAnnotation direct) {
      this.method = method;
      restype = null;
      row = null;
      lambdas(method.body);                       // a lambda of the method that has a $: a body of its own, first
      restype = method.restype;
      locals(method.params, method.body.stats);
      JCTypeApply gives = method.restype instanceof JCTypeApply said && said.arguments.size() == 2 ? said : null;
      row = gives == null ? null : names.fromString("$row");
      List<JCStatement> body = block(method.body.stats, false);
      if (row != null) {
        // The method's row, as the type of a variable every bind is given: so a bind is told its row and does not
        // infer it — and a program whose effect the row has not is refused at its own $, not at the method.
        make.at(method.body.pos);
        JCExpression rowOf = make.TypeApply(name("okay.tiny.direct.Do.Row"),
            List.of(new TreeCopier<Void>(make).copy(gives.arguments.get(1))));
        body = body.prepend(make.VarDef(make.Modifiers(Flags.FINAL), row, rowOf, make.Literal(TypeTag.BOT, null)));
      }
      // The whole body is put off. The types of that are said, as the method says them, where it says both: then
      // what javac refuses inside — an effect the row has not — it refuses at the $ that asked it, not here.
      List<JCExpression> types = method.restype instanceof JCTypeApply said && said.arguments.size() == 2
          ? new TreeCopier<Void>(make).copy(said.arguments) : List.nil();
      make.at(direct.pos);
      JCExpression whole = make.Apply(types, name("okay.tiny.Fx.defer"),
          List.of(lambda(direct.annotationType.pos, List.nil(), body)));
      method.body.stats = List.of(make.at(method.body.pos).Return(whole));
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
        ListBuffer<JCStatement> outer = pending, copies = new ListBuffer<>();
        pending = copies;                                 // the copies the functions of this statement take
        List<JCStatement> rewritten;
        try {
          rewritten = statement(statement, rest, unit);
        } finally {
          pending = outer;
        }
        if (rewritten == null) {                          // refused, and said: go on, to find the others
          out.add(statement);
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
      if (statement instanceof JCVariableDecl declared) {
        Hoist hoist = new Hoist();
        JCExpression init = hoist.translate(declared.init);
        if (hoist.refused) return null;
        Bound last = hoist.found.get(hoist.found.size() - 1);
        ListBuffer<JCStatement> then = new ListBuffer<>();
        if (init instanceof JCIdent value && value.name == last.as.name) {     // T x = $(program): x is its value
          hoist.found.set(hoist.found.size() - 1,
              new Bound(parameter(declared, then, last.paren), last.program, last.word, last.paren));
        } else {
          declared.init = init;
          then.add(declared);
        }
        then.addAll(block(rest, unit));
        return chain(statement, hoist, then.toList());
      }
      if (statement instanceof JCExpressionStatement executed) {
        Hoist hoist = new Hoist();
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
        Hoist hoist = new Hoist();
        returned.expr = hoist.translate(returned.expr);
        if (hoist.refused) return null;
        return chain(statement, hoist, List.of(returned));
      }
      if (statement instanceof JCIf branch) {
        Hoist hoist = new Hoist();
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
        Set<Name> changes = assigned(List.of(branch.cond, branch.thenpart, branch.elsepart));
        boolean flows = !java.util.Collections.disjoint(changes,
            state);
        if (flows || returns(branch.thenpart) || (branch.elsepart != null && returns(branch.elsepart))) {
          // A branch may end the method, or changes what follows the if uses: what follows is then a method of its
          // own, of what changes, and each branch that does not end the method ends by calling it — so it is not
          // there twice, a name a branch declares is not in force in it, and it is given what the branch made of
          // the variables that change.
          ListBuffer<JCStatement> out = new ListBuffer<>();
          if (completes(yes) || completes(no)) {
            Name after = names.fromString("$after" + ++fresh);
            List<JCStatement> follows = within(statement, state, () -> block(outer(rest, statement), unit));
            Name join = join(statement, List.of(method(statement, after, state, follows)), out);
            if (completes(yes)) yes = yes.append(goes(join, after, state, branch.pos));
            if (completes(no)) no = no.append(goes(join, after, state, branch.pos));
          }
          branch.thenpart = make.at(branch.pos).Block(0, block(yes, unit));
          branch.elsepart = make.at(branch.pos).Block(0, block(no, unit));
          out.add(branch);
          return chain(statement, hoist, out.toList());
        }
        branch.thenpart = make.at(branch.pos).Block(0, block(yes, true));
        branch.elsepart = make.at(branch.pos).Block(0, block(no, true));
        JCExpression either = call(branch.pos + 1, "okay.tiny.Fx.defer",
            closure(statement, branch.cond.pos, List.nil(), List.of(branch)));
        return chain(statement, hoist, List.of(then(statement, branch.pos, either, rest, unit)));
      }
      if (statement instanceof JCEnhancedForLoop loop) {
        Hoist hoist = new Hoist();
        loop.expr = hoist.translate(loop.expr);
        if (hoist.refused) return null;
        Set<Name> changed = assigned(List.of(loop.body));
        changed.retainAll(scope(statement));
        changed.retainAll(changing);
        boolean typed = loop.var.vartype != null && !loop.var.declaredUsingVar()
            && (restype != null || typing != null);
        if (leaves(loop.body) || !changed.isEmpty() || typed) {
          // A loop of its own, over a copy of the items taken when it begins, by index: so an array is a for-each as an
          // Iterable is, and it may leave the loop or change what was declared before it. With var, Std.forEach.
          List<JCStatement> loops = each(loop, rest, unit, named);
          return loops == null ? null : chain(statement, hoist, loops);
        }
        ListBuffer<JCStatement> body = new ListBuffer<>();
        JCVariableDecl item = parameter(loop.var, body, -1);
        body.addAll(block(statements(loop.body), true));
        JCExpression each = call(loop.pos + 1, "okay.tiny.Std.forEach", loop.expr,
            closure(statement, loop.pos + 2, List.of(item), body.toList()));
        return chain(statement, hoist, List.of(then(statement, loop.pos, each, rest, unit)));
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
        if (attempt.catchers.nonEmpty() || attempt.resources.nonEmpty() || attempt.finalizer == null) {
          return refuse(attempt, "a $ in a try with a catch or with resources: only try-finally is rewritten");
        }
        if (asks(attempt.finalizer)) return refuse(attempt.finalizer, "a $ in a finally: what closes asks nothing");
        if (returns(attempt.body)) return refuse(attempt, "a return in a try-finally that has a $");
        Set<Name> changed = assigned(List.of(attempt.body, attempt.finalizer));
        changed.retainAll(state(statement, List.from(rest)));
        if (!changed.isEmpty()) {
          return refuse(attempt, "a try-finally that has a $ changes " + changed.iterator().next()
              + ", which is used after it: change it after the try, or give the try a method of its own");
        }
        Set<Name> read = assigned(List.of(attempt.body));
        read.retainAll(used(attempt.finalizer));
        read.retainAll(changing);
        if (!read.isEmpty()) {
          return refuse(attempt, "a try-finally that has a $ changes " + read.iterator().next() + ", which its finally"
              + " reads: the finally is a function of its own, given the value from before the try");
        }
        JCBlock tried = attempt.body;
        JCExpression part = call(tried.pos, "okay.tiny.Fx.defer",
            closure(statement, tried.endpos, List.nil(), block(tried.stats, true)));
        JCExpression closed = call(attempt.pos + 1, "okay.tiny.Fx.ensuring", part,
            closure(statement, attempt.pos + 2, List.nil(), attempt.finalizer.stats));
        return List.of(then(statement, attempt.pos, closed, rest, unit));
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
     * The program, then the function of its value: the bind of the type the body gives (protocol), Comp.bind. Where
     * the method says its row, through Do.bindIn, told it: so what javac refuses of a program is said at its $, and
     * javac does not infer the row of each bind from the binds around it — a search that, for binds one in another,
     * grows fast with the depth (the test programs, written with Comp.bind alone, did not compile in ten minutes).
     * Where the type of the value is known (Typing), in a body that gives the method's own program, every type is
     * said — Do.<X, B, R>bindIn(row, first, (X x) -> ..) — and javac infers none of it.
     */
    private JCExpression bind(JCStatement at, int pos, int lambdaPos, JCExpression first, JCVariableDecl as,
                              List<JCStatement> then) {
      boolean said = as.vartype != null && row != null && typing == null && !unitBody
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
      if (said) {
        make.at(pos);
        return make.Apply(arguments, name("okay.tiny.direct.Do.bindIn"),
            List.of(make.at(pos).Ident(row), first, next));
      }
      if (typing != null) return call(pos, "okay.tiny.direct.Do.bindAny", first, next);
      if (row == null) {
        make.at(pos);
        return make.Apply(List.nil(), make.Select(protocol(), names.fromString("bind")), List.of(first, next));
      }
      return call(pos, "okay.tiny.direct.Do.bindIn", make.at(pos).Ident(row), first, next);
    }

    /**
     * The class whose static bind and pure a body is written with: that of the type the method gives, as written
     * there, found by its name — the protocol of a binding statement. In a lambda, whose type is javac's to infer
     * after this, okay-tiny's own.
     */
    private JCExpression protocol() {
      JCExpression type = restype instanceof JCTypeApply applied ? applied.clazz : restype;
      if (!(type instanceof JCIdent || type instanceof JCFieldAccess)) return name("okay.tiny.Fx.Comp");
      // The name as written, put here: at the place being made, not at the method's header — javac knows a call by
      // where it begins, and every bind and pure of the method would else begin at one place, and be one to it.
      JCExpression named = new TreeCopier<Void>(make).copy(type);
      placed(named, make.pos);
      return named;
    }

    /** The tree, every node of it at this place. */
    private static <T extends JCTree> T placed(T tree, int pos) {
      new TreeScanner() {
        @Override public void scan(JCTree node) {
          if (node != null) node.pos = pos;
          super.scan(node);
        }
      }.scan(tree);
      return tree;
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
      for (Name local : sorted(free)) {
        // Declared as var: javac gives each the type of what it is initialised with, the local's own — so a local
        // declared with var, or two locals of one name and other types, need no type said here.
        Name copy = fresh(), mine = fresh();
        make.at(at.pos);
        pending.add(make.VarDef(make.Modifiers(Flags.FINAL), copy, null, make.Ident(local)));
        start.add(make.VarDef(make.Modifiers(0), mine, null, make.Ident(copy)));
        own.put(local, mine);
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
      if (restype != null) {
        gives = new TreeCopier<Void>(make).copy(restype);
      } else if (typing != null) {                // in a lambda, the type checked by its witness: Comp<?, ?>
        make.at(at.pos);
        gives = make.TypeApply(name("okay.tiny.Fx.Comp"), List.of(
            make.Wildcard(make.TypeBoundKind(com.sun.tools.javac.code.BoundKind.UNBOUND), null),
            make.Wildcard(make.TypeBoundKind(com.sun.tools.javac.code.BoundKind.UNBOUND), null)));
      } else {                                     // in a lambda: what it gives is javac's to infer, after this
        if (saidOnce.add(at)) refuse(at, "a loop, a switch, or an if that changes what follows it, with a $, in a"
            + " lambda: what the lambda gives is not known here. Give it a @Direct method of its own");
        gives = name("okay.tiny.Fx.Comp");
      }
      make.at(at.pos);
      return make.MethodDef(make.Modifiers(0), name, gives, List.nil(),
          declared.toList(), List.nil(), make.Block(0, body), null);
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
      int n = ++fresh;
      Name go = names.fromString("$go" + n), next = names.fromString("$next" + n);
      Name later = names.fromString("$later" + n), done = names.fromString("$after" + n);
      body = jumps(body, () -> goes(null, done, after, loop.pos), () -> goes(null, next, turn, loop.pos),
          named);
      ListBuffer<JCStatement> going = new ListBuffer<>();
      if (!first && !forever) going.add(unless(cond, goes(null, done, after, loop.pos), loop.pos));
      going.addAll(body);
      if (completes(body)) going.add(goes(null, next, turn, loop.pos));
      ListBuffer<JCStatement> stepping = new ListBuffer<>();
      stepping.addAll(step);
      if (first && !forever) stepping.add(unless(cond, goes(null, done, after, loop.pos), loop.pos));
      stepping.add(goes(null, later, turn, loop.pos));
      List<JCStatement> goBody = within(loop, turn, () -> block(outer(going.toList(), loop), false));
      List<JCStatement> nextBody = within(loop, turn, () -> block(outer(stepping.toList(), loop), false));
      make.at(loop.pos);
      JCStatement put = make.Return(call(loop.pos, "okay.tiny.Fx.defer",
          lambda(loop.pos + 1, List.nil(), List.of(goes(null, go, turn, loop.pos)))));
      ListBuffer<JCTree> methods = new ListBuffer<>();
      methods.add(method(loop, go, turn, goBody));
      methods.add(method(loop, next, turn, nextBody));
      methods.add(method(loop, later, turn, List.of(put)));
      if (leaves) methods.add(method(loop, done, after, within(loop, after, () -> block(outer(rest, loop), unit))));
      ListBuffer<JCStatement> out = new ListBuffer<>();
      out.addAll(init);
      Name object = join(loop, methods.toList(), out);
      out.add(goes(object, go, turn, loop.pos));
      return List.of(make.at(loop.pos).Block(0, block(out.toList(), unit)));
    }

    /** if (!(cond)) then */
    private JCStatement unless(JCExpression cond, JCStatement then, int pos) {
      make.at(pos);
      return make.If(make.Unary(JCTree.Tag.NOT, make.Parens(cond)), then, null);
    }

    /**
     * A for-each that leaves the loop, or changes what was declared before it: a loop over a copy of the items, by
     * their index — a rest gone on with twice goes on from where it was, each time, not from where an iterator
     * shared by both has got to.
     */
    private List<JCStatement> each(JCEnhancedForLoop loop, List<JCStatement> rest, boolean unit, Name named) {
      JCVariableDecl item = loop.var;
      if (item.vartype == null || item.declaredUsingVar()) {
        return refuse(loop, "a for-each that has a $ and is rewritten as a loop: write the type of " + item.name);
      }
      JCExpression element = item.vartype instanceof JCPrimitiveTypeTree primitive
          ? name("java.lang." + box(primitive.typetag)) : new TreeCopier<Void>(make).copy(item.vartype);
      Name all = fresh(), index = fresh(), one = fresh();
      changing.add(index);
      typeOf.put(index, make.TypeIdent(TypeTag.INT));
      make.at(loop.pos);
      JCExpression list = make.TypeApply(name("java.util.List"), List.of(element));
      JCExpression made = make.NewClass(null, List.nil(),
          make.TypeApply(name("java.util.ArrayList"), List.nil()), List.nil(), null);
      JCStatement copy = make.ForeachLoop(make.VarDef(make.Modifiers(0), one,
              new TreeCopier<Void>(make).copy(element), null), loop.expr,
          make.Exec(make.Apply(List.nil(), make.Select(make.Ident(all), names.fromString("add")),
              List.of(make.Ident(one)))));
      List<JCStatement> init = List.of(
          make.VarDef(make.Modifiers(Flags.FINAL), all, list, made), copy,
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
      Hoist hoist = new Hoist();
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
      Name done = names.fromString("$after" + ++fresh);
      Name join = null;
      if (goesOn) {
        List<JCStatement> follows = within(chosen, after, () -> block(outer(rest, chosen), unit));
        join = join(chosen, List.of(method(chosen, done, after, follows)), out);
      }
      Name object = join;
      ListBuffer<JCCase> cases = new ListBuffer<>();
      for (JCCase each : chosen.cases) {
        List<JCStatement> stats = each.caseKind == CaseTree.CaseKind.RULE ? statements((JCStatement) each.body)
            : each.stats;
        stats = jumps(stats, () -> goes(object, done, after, chosen.pos), null);
        if (completes(stats) && (each.caseKind == CaseTree.CaseKind.RULE || stats.nonEmpty())) {
          stats = stats.append(goes(object, done, after, chosen.pos));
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
        List<JCStatement> otherwise = List.of(goes(object, done, after, chosen.pos));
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
    private JCVariableDecl parameter(JCVariableDecl declared, ListBuffer<JCStatement> first, int asked) {
      JCExpression gives = asked < 0 ? null : typed(types.value(file, asked), asked);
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

    private JCVariableDecl implicit(Name name) {
      return make.VarDef(make.Modifiers(Flags.PARAMETER), name, null, null);
    }

    private static String box(TypeTag primitive) {
      return switch (primitive) {
        case INT -> "Integer";
        case CHAR -> "Character";
        case BOOLEAN -> "Boolean";
        case LONG -> "Long";
        case DOUBLE -> "Double";
        case FLOAT -> "Float";
        case SHORT -> "Short";
        case BYTE -> "Byte";
        default -> throw new IllegalArgumentException(primitive.toString());
      };
    }

    // ---- expressions: every $ of a statement is run first, in the order written, and then the statement

    private final class Hoist extends TreeTranslator {
      final ArrayList<Bound> found = new ArrayList<>();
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

      @Override public void visitLambda(JCLambda lambda) {
        inside(lambda, "a lambda: it is not a step of this method");
      }

      @Override public void visitClassDef(JCClassDecl inner) { inside(inner, "a class inside the method"); }

      @Override public void visitSwitchExpression(JCSwitchExpression chosen) { inside(chosen, "a switch expression"); }

      @Override public void visitConditional(JCConditional chosen) {
        chosen.cond = translate(chosen.cond);
        if (asks(chosen.truepart) || asks(chosen.falsepart)) {
          refused = refuse(chosen, "a $ in a branch of ?: would be run whatever the condition; use an if") == null;
        }
        result = chosen;
      }

      @Override public void visitBinary(JCBinary binary) {
        if (binary.hasTag(JCTree.Tag.AND) || binary.hasTag(JCTree.Tag.OR)) {
          binary.lhs = translate(binary.lhs);
          if (asks(binary.rhs)) {
            refused = refuse(binary,
                "a $ on the right of && or || would be run whatever the left is; use an if") == null;
          }
          result = binary;
        } else {
          super.visitBinary(binary);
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
      typeOf = new HashMap<>();
      ambiguous = new HashSet<>();
      declaredAt = new HashMap<>();
      visible = new IdentityHashMap<>();
      Set<Name> parameters = new HashSet<>();
      for (JCVariableDecl parameter : params) {
        typed(parameter);
        parameters.add(parameter.name);
      }
      new OfTheMethod() {
        @Override public void visitVarDef(JCVariableDecl local) { typed(local); super.visitVarDef(local); }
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
     * is — what follows each $ the function of its bind, the whole put off — with no row said, and no loop, switch
     * or join that needs what the lambda gives as a type, which only javac, later, infers.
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

    private void lambda(JCLambda lambda) {
      List<JCStatement> statements = lambda.body instanceof JCBlock block ? block.stats
          : List.of(make.at(lambda.body.pos).Return((JCExpression) lambda.body));
      int at = lambda.body.pos;
      if (!methods(statements, List.nil())) {
        locals(lambda.params, statements);
        List<JCStatement> body = block(statements, false);
        JCExpression whole = call(lambda.pos, "okay.tiny.Fx.defer", lambda(at, List.nil(), body));
        lambda.body = make.at(at).Block(0, List.of(make.at(lambda.pos).Return(whole)));
        return;
      }
      // A loop, a switch or a join is made methods, which give what the lambda gives — a type javac infers after
      // this. They give Comp<?, ?>, and each return the lambda wrote is checked against that type by a witness of it,
      // typed, which takes it from where the lambda is: return Do.typed(t -> Do.deferAny(() -> { .. t.of(p) .. })).
      Name witness = fresh();
      statements = typedReturns(statements, witness);
      typing = witness;
      try {
        locals(lambda.params, statements);
        List<JCStatement> body = block(statements, false);
        JCExpression deferred = call(at + 1, "okay.tiny.direct.Do.deferAny", lambda(at, List.nil(), body));
        int place = lambda.params.isEmpty() ? lambda.pos + 1 : lambda.params.head.pos;
        JCExpression witnessed = lambda(place, List.of(implicit(witness)), List.of(make.at(at + 1).Return(deferred)));
        // what the lambda gives, as Typing saw it, said: so it is not inferred from where the lambda is alone
        JCExpression gives = typed(types.lambda(file, lambda.pos), lambda.pos);
        make.at(lambda.pos);
        JCExpression typed = make.Apply(gives == null ? List.nil() : List.of(gives), name("okay.tiny.direct.Do.typed"),
            List.of(witnessed));
        lambda.body = make.at(at).Block(0, List.of(make.at(lambda.pos).Return(typed)));
      } finally {
        typing = null;
      }
    }

    /** Each return of these — not of a lambda or a class inside — as return witness.of(what it returned). */
    private List<JCStatement> typedReturns(List<JCStatement> statements, Name witness) {
      new OfTheMethod() {
        @Override public void visitReturn(JCReturn returned) {
          if (returned.expr != null) {
            make.at(returned.expr.pos);
            returned.expr = make.Apply(List.nil(), make.Select(make.Ident(witness), names.fromString("of")),
                List.of(returned.expr));
          }
        }
      }.scan(statements);
      return statements;
    }

    /**
     * These have what is made methods: a loop or a switch with a $, an if with a $ in a branch that ends the method or
     * changes what follows it uses, a for-each with a $ that leaves the loop or changes what is declared before it.
     */
    private static boolean methods(List<JCStatement> statements, List<JCStatement> after) {
      for (List<JCStatement> at = statements; at.nonEmpty(); at = at.tail) {
        JCStatement statement = at.head;
        List<JCStatement> rest = at.tail.appendList(after);
        if (!asks(statement)) continue;
        JCStatement inner = statement instanceof JCLabeledStatement labelled ? labelled.body : statement;
        if (inner instanceof JCWhileLoop || inner instanceof JCDoWhileLoop || inner instanceof JCForLoop) return true;
        if (inner instanceof JCSwitch chosen) {
          for (JCCase each : chosen.cases) if (asks(each)) return true;
        }
        if (inner instanceof JCEnhancedForLoop loop) {
          Set<Name> changed = assigned(List.of(loop.body));
          changed.removeAll(declared(List.of(loop.body)));
          if (leaves(loop.body) || !changed.isEmpty() || methods(statements(loop.body), List.nil())) return true;
        }
        if (inner instanceof JCIf branch
            && (asks(branch.thenpart) || branch.elsepart != null && asks(branch.elsepart))) {
          if (returns(branch.thenpart) || branch.elsepart != null && returns(branch.elsepart)) return true;
          Set<Name> changed = assigned(List.of(branch.cond, branch.thenpart, branch.elsepart));
          if (!java.util.Collections.disjoint(changed, used(rest))) return true;
          if (methods(statements(branch.thenpart), rest) || methods(statements(branch.elsepart), rest)) return true;
        }
        if (inner instanceof JCBlock block && methods(block.stats, rest)) return true;
        if (inner instanceof JCTry attempt && methods(attempt.body.stats, rest)) return true;
      }
      return false;
    }

    private void typed(JCVariableDecl local) {
      declaredAt.putIfAbsent(local.name, local);
      JCExpression type = local.vartype == null || local.declaredUsingVar() ? null : local.vartype;
      if (typeOf.containsKey(local.name)) {
        JCExpression known = typeOf.get(local.name);
        if (known == null || type == null || !known.toString().equals(type.toString())) ambiguous.add(local.name);
      } else {
        typeOf.put(local.name, type);
      }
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

    /** A local's type, as written, to be put anew; none where it cannot be said, and that is said. */
    private JCExpression type(Name local, JCTree at) {
      JCExpression known = typing(local, at);
      if (known != null) return known;
      if (ambiguous.contains(local)) {
        refuse(at, "two locals named " + local + " have different types, and one changes across a $: rename one");
        return null;
      }
      JCExpression type = typeOf.get(local);
      if (type == null) {
        refuse(declaredAt.containsKey(local) ? declaredAt.get(local) : at,
            local + " changes across a $ and is declared with var: write its type");
        return null;
      }
      return new TreeCopier<Void>(make).copy(type);
    }

    /**
     * A local's type as Typing saw it: of its declaration, where the name is of one local; else of a use of it inside
     * `at`, which is the local in scope there. A var, or two locals of one name, are so typed.
     */
    private JCExpression typing(Name local, JCTree at) {
      if (!ambiguous.contains(local) && declaredAt.containsKey(local)) {
        JCExpression type = typed(types.local(file, declaredAt.get(local).pos), at.pos);
        if (type != null) return type;
      }
      String[] seen = {null};
      new OfTheMethod() {
        @Override public void visitIdent(JCIdent name) {
          if (seen[0] == null && name.name == local) seen[0] = types.use(file, name.pos);
        }
      }.scan(at);
      return typed(seen[0], at.pos);
    }

    /** The names these use, as variables: not the names of methods called, not inside a class. */
    private static Set<Name> used(JCTree tree) {
      Set<Name> used = new HashSet<>();
      new TreeScanner() {
        @Override public void visitIdent(JCIdent name) { used.add(name.name); }
        @Override public void visitApply(JCMethodInvocation call) {
          if (!(call.meth instanceof JCIdent)) scan(call.meth);
          scan(call.args);
        }
        @Override public void visitClassDef(JCClassDecl inner) {}
      }.scan(tree);
      return used;
    }

    private static Set<Name> used(List<? extends JCTree> trees) {
      Set<Name> used = new HashSet<>();
      for (JCTree tree : trees) used.addAll(used(tree));
      return used;
    }

    /** The locals these declare, not inside a class. */
    private static Set<Name> declared(List<? extends JCTree> trees) {
      Set<Name> declared = new HashSet<>();
      new TreeScanner() {
        @Override public void visitVarDef(JCVariableDecl local) { declared.add(local.name); super.visitVarDef(local); }
        @Override public void visitClassDef(JCClassDecl inner) {}
      }.scan(trees);
      return declared;
    }

    /** The variables these assign, or ++ or --: not inside a lambda or a class, whose are their own. */
    private static Set<Name> assigned(List<? extends JCTree> trees) {
      Set<Name> assigned = new HashSet<>();
      new OfTheMethod() {
        @Override public void visitAssign(JCAssign assign) {
          if (assign.lhs instanceof JCIdent target) assigned.add(target.name);
          super.visitAssign(assign);
        }
        @Override public void visitAssignop(JCAssignOp assign) {
          if (assign.lhs instanceof JCIdent target) assigned.add(target.name);
          super.visitAssignop(assign);
        }
        @Override public void visitUnary(JCUnary unary) {
          switch (unary.getTag()) {
            case PREINC, PREDEC, POSTINC, POSTDEC -> {
              if (unary.arg instanceof JCIdent target) assigned.add(target.name);
            }
            default -> { }
          }
          super.visitUnary(unary);
        }
      }.scan(trees);
      return assigned;
    }

    private static List<Name> sorted(Set<Name> names) {
      ArrayList<Name> sorted = new ArrayList<>(names);
      sorted.sort(java.util.Comparator.comparing(Name::toString));
      return List.from(sorted);
    }

    /** These variables named anew, where they are used: the trees are changed in place. */
    private static void rename(List<JCStatement> trees, Map<Name, Name> renamed) {
      new TreeScanner() {
        @Override public void visitIdent(JCIdent name) {
          Name own = renamed.get(name.name);
          if (own != null) name.name = own;
        }
        @Override public void visitApply(JCMethodInvocation call) {
          if (!(call.meth instanceof JCIdent)) scan(call.meth);
          scan(call.typeargs);
          scan(call.args);
        }
        @Override public void visitClassDef(JCClassDecl inner) {}
      }.scan(trees);
    }

    /**
     * The statements with every break of this loop or switch, and every continue of this loop, made what is said:
     * not those of a loop or a switch inside, of a lambda or of a class.
     */
    private static List<JCStatement> jumps(List<JCStatement> statements,
                                          java.util.function.Supplier<JCStatement> broken,
                                          java.util.function.Supplier<JCStatement> continued) {
      return jumps(statements, broken, continued, null);
    }

    /** And every break and continue of this label, however deep: the label is this loop's. */
    private static List<JCStatement> jumps(List<JCStatement> statements,
                                          java.util.function.Supplier<JCStatement> broken,
                                          java.util.function.Supplier<JCStatement> continued, Name named) {
      TreeTranslator translator = new TreeTranslator() {
        int loops, switches;
        @Override public void visitBreak(JCBreak left) {
          boolean ours = left.label == null ? loops + switches == 0 : left.label == named;
          result = ours ? broken.get() : left;
        }
        @Override public void visitContinue(JCContinue left) {
          boolean ours = left.label == null ? loops == 0 : left.label == named;
          result = continued != null && ours ? continued.get() : left;
        }
        @Override public void visitWhileLoop(JCWhileLoop loop) { loops++; super.visitWhileLoop(loop); loops--; }
        @Override public void visitDoLoop(JCDoWhileLoop loop) { loops++; super.visitDoLoop(loop); loops--; }
        @Override public void visitForLoop(JCForLoop loop) { loops++; super.visitForLoop(loop); loops--; }
        @Override public void visitForeachLoop(JCEnhancedForLoop loop) {
          loops++;
          super.visitForeachLoop(loop);
          loops--;
        }
        @Override public void visitSwitch(JCSwitch chosen) { switches++; super.visitSwitch(chosen); switches--; }
        @Override public void visitSwitchExpression(JCSwitchExpression chosen) {
          switches++;
          super.visitSwitchExpression(chosen);
          switches--;
        }
        @Override public void visitLambda(JCLambda lambda) { result = lambda; }
        @Override public void visitClassDef(JCClassDecl inner) { result = inner; }
      };
      return translator.translate(statements);
    }

    /** Has a break of this loop or switch: not of one inside it, of a lambda or of a class. */
    private static boolean breaks(List<JCStatement> statements) { return breaks(statements, null); }

    /** Or of this label, however deep. */
    private static boolean breaks(List<JCStatement> statements, Name named) {
      boolean[] found = {false};
      new OfTheMethod() {
        int loops, switches;
        @Override public void visitBreak(JCBreak left) {
          found[0] |= left.label == null ? loops + switches == 0 : left.label == named;
        }
        @Override public void visitWhileLoop(JCWhileLoop loop) { loops++; super.visitWhileLoop(loop); loops--; }
        @Override public void visitDoLoop(JCDoWhileLoop loop) { loops++; super.visitDoLoop(loop); loops--; }
        @Override public void visitForLoop(JCForLoop loop) { loops++; super.visitForLoop(loop); loops--; }
        @Override public void visitForeachLoop(JCEnhancedForLoop loop) {
          loops++;
          super.visitForeachLoop(loop);
          loops--;
        }
        @Override public void visitSwitch(JCSwitch chosen) { switches++; super.visitSwitch(chosen); switches--; }
        @Override public void visitSwitchExpression(JCSwitchExpression chosen) {
          switches++;
          super.visitSwitchExpression(chosen);
          switches--;
        }
      }.scan(statements);
      return found[0];
    }

    /**
     * Has a break or a continue of a label that is neither this loop's nor of a statement inside it: one of a
     * statement around, which the methods this loop is made into cannot leave by a jump.
     */
    private static boolean foreign(List<JCStatement> statements, Name named) {
      Set<Name> inside = new HashSet<>();
      if (named != null) inside.add(named);
      new OfTheMethod() {
        @Override public void visitLabelled(JCLabeledStatement labelled) {
          inside.add(labelled.label);
          super.visitLabelled(labelled);
        }
      }.scan(statements);
      boolean[] found = {false};
      new OfTheMethod() {
        @Override public void visitBreak(JCBreak left) {
          found[0] |= left.label != null && !inside.contains(left.label);
        }
        @Override public void visitContinue(JCContinue left) {
          found[0] |= left.label != null && !inside.contains(left.label);
        }
      }.scan(statements);
      return found[0];
    }

    /**
     * Has a break of this loop or switch — of a loop, a continue too — inside a try or a synchronized inside
     * it: one that, made a call of what follows, would run what follows inside them.
     */
    private static boolean guarded(List<JCStatement> statements, Name named, boolean loop) {
      boolean[] found = {false};
      new OfTheMethod() {
        int loops, switches, guards;
        @Override public void visitBreak(JCBreak left) {
          boolean ours = left.label == null ? loops + switches == 0 : left.label == named;
          found[0] |= ours && guards > 0;
        }
        @Override public void visitContinue(JCContinue left) {
          boolean ours = left.label == null ? loops == 0 : left.label == named;
          found[0] |= loop && ours && guards > 0;
        }
        @Override public void visitTry(JCTry attempt) { guards++; super.visitTry(attempt); guards--; }
        @Override public void visitSynchronized(JCTree.JCSynchronized held) {
          guards++;
          super.visitSynchronized(held);
          guards--;
        }
        @Override public void visitWhileLoop(JCWhileLoop inner) { loops++; super.visitWhileLoop(inner); loops--; }
        @Override public void visitDoLoop(JCDoWhileLoop inner) { loops++; super.visitDoLoop(inner); loops--; }
        @Override public void visitForLoop(JCForLoop inner) { loops++; super.visitForLoop(inner); loops--; }
        @Override public void visitForeachLoop(JCEnhancedForLoop inner) {
          loops++;
          super.visitForeachLoop(inner);
          loops--;
        }
        @Override public void visitSwitch(JCSwitch inner) { switches++; super.visitSwitch(inner); switches--; }
      }.scan(statements);
      return found[0];
    }

    /** Has a break or a continue with a label. */
    private static boolean labelled(List<JCStatement> statements) {
      boolean[] found = {false};
      new OfTheMethod() {
        @Override public void visitBreak(JCBreak left) { found[0] |= left.label != null; }
        @Override public void visitContinue(JCContinue left) { found[0] |= left.label != null; }
      }.scan(statements);
      return found[0];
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


    /** Has a $ anywhere. */
    private static boolean asks(JCTree tree) {
      boolean[] found = {false};
      new TreeScanner() {
        @Override public void visitApply(JCMethodInvocation call) {
          if (isAsk(call)) found[0] = true;
          super.visitApply(call);
        }
      }.scan(tree);
      return found[0];
    }

    /** Has a return of the method itself. */
    private static boolean returns(JCTree tree) {
      boolean[] found = {false};
      new OfTheMethod() {
        @Override public void visitReturn(JCReturn returned) { found[0] = true; }
      }.scan(tree);
      return found[0];
    }

    /** Has a return, or a break or a continue that is not of a loop or a switch inside it. */
    private static boolean leaves(JCTree tree) {
      boolean[] found = {false};
      new OfTheMethod() {
        int loops, switches;
        @Override public void visitReturn(JCReturn returned) { found[0] = true; }
        @Override public void visitBreak(JCBreak left) { found[0] |= left.label != null || loops + switches == 0; }
        @Override public void visitContinue(JCContinue left) { found[0] |= left.label != null || loops == 0; }
        @Override public void visitWhileLoop(JCTree.JCWhileLoop loop) { loops++; super.visitWhileLoop(loop); loops--; }
        @Override public void visitDoLoop(JCTree.JCDoWhileLoop loop) { loops++; super.visitDoLoop(loop); loops--; }
        @Override public void visitForLoop(JCTree.JCForLoop loop) { loops++; super.visitForLoop(loop); loops--; }
        @Override public void visitForeachLoop(JCEnhancedForLoop loop) {
          loops++;
          super.visitForeachLoop(loop);
          loops--;
        }
        @Override public void visitSwitch(JCTree.JCSwitch chosen) { switches++; super.visitSwitch(chosen); switches--; }
      }.scan(tree);
      return found[0];
    }

    /**
     * A name these statements declare that what follows them uses or declares. What follows is to be run inside
     * them, as the rest of a function: there such a name would be theirs — not the field, or the other variable,
     * that was meant.
     */
    private static Name meets(List<JCStatement> statements, List<JCStatement> rest) {
      java.util.Set<Name> declared = new java.util.HashSet<>();
      for (JCStatement statement : statements) if (statement instanceof JCVariableDecl local) declared.add(local.name);
      Name[] met = {null};
      if (!declared.isEmpty()) {
        new TreeScanner() {
          @Override public void visitIdent(JCIdent used) { if (declared.contains(used.name)) met[0] = used.name; }
          @Override public void visitVarDef(JCVariableDecl local) {
            if (declared.contains(local.name)) met[0] = local.name;
            super.visitVarDef(local);
          }
        }.scan(rest);
      }
      return met[0];
    }

    /** What follows these statements can be reached: by what is written, as far as a return and a throw say. */
    private static boolean completes(List<JCStatement> statements) {
      return statements.isEmpty() || completes(statements.last());
    }

    private static boolean completes(JCStatement statement) {
      if (statement instanceof JCReturn || statement instanceof JCThrow) return false;
      if (statement instanceof JCBlock block) return completes(block.stats);
      if (statement instanceof JCIf branch) {
        return branch.elsepart == null || completes(branch.thenpart) || completes(branch.elsepart);
      }
      if (statement instanceof JCTry attempt) {
        boolean somewhere = completes(attempt.body);
        for (JCTree.JCCatch caught : attempt.catchers) somewhere |= completes(caught.body);
        return somewhere && (attempt.finalizer == null || completes(attempt.finalizer));
      }
      if (statement instanceof JCSwitch chosen) {
        // whole — a default, or patterns, which javac makes whole — and no case goes on past it, nor breaks
        boolean whole = false;
        for (JCCase each : chosen.cases) {
          for (JCTree label : each.labels) {
            whole |= label instanceof JCDefaultCaseLabel || label instanceof JCTree.JCPatternCaseLabel;
          }
        }
        if (!whole) return true;
        for (JCCase each : chosen.cases) {
          List<JCStatement> stats = each.caseKind == CaseTree.CaseKind.RULE && each.body instanceof JCStatement body
              ? statements(body) : each.stats;
          if (breaks(stats)) return true;
          if (each.caseKind == CaseTree.CaseKind.RULE && completes(stats)) return true;
        }
        JCCase last = chosen.cases.last();
        return last.caseKind == CaseTree.CaseKind.STATEMENT && completes(last.stats);
      }
      if (statement instanceof JCWhileLoop loop) return !isTrue(loop.cond) || breaks(statements(loop.body));
      if (statement instanceof JCForLoop loop) {
        return loop.cond != null && !isTrue(loop.cond) || breaks(statements(loop.body));
      }
      return true;
    }

    private static boolean isTrue(JCExpression cond) {
      return com.sun.tools.javac.tree.TreeInfo.skipParens(cond) instanceof JCLiteral literal
          && Boolean.TRUE.equals(literal.getValue());
    }

    /** This statement, the last of the method, surely lets it go on past its end. */
    private static boolean ends(JCStatement statement) {
      if (statement instanceof JCVariableDecl || statement instanceof JCExpressionStatement
          || statement instanceof JCEnhancedForLoop) return true;
      if (statement instanceof JCBlock block) return block.stats.isEmpty() || ends(block.stats.last());
      if (statement instanceof JCIf branch) {
        return branch.elsepart == null || ends(branch.thenpart) || ends(branch.elsepart);
      }
      return false;
    }

    /** Not what is inside a lambda or a class: their returns are their own. */
    private static class OfTheMethod extends TreeScanner {
      @Override public void visitLambda(JCLambda lambda) {}
      @Override public void visitClassDef(JCClassDecl inner) {}
    }

    // ---- making trees

    private static List<JCStatement> statements(JCStatement statement) {
      return statement == null ? List.nil() : statement instanceof JCBlock block ? block.stats : List.of(statement);
    }

    private JCExpression lambda(int pos, List<JCVariableDecl> parameters, List<JCStatement> body) {
      // javac takes a variable for one of the lambda's own only where it is declared after the lambda begins, by
      // place in the source: those declared first in its body — copies, a statement's own variable — are put there
      for (JCStatement statement : body) {
        if (statement instanceof JCVariableDecl local && local.pos < pos) local.pos = pos;
      }
      return make.at(pos).Lambda(parameters, make.at(pos).Block(0, body));
    }

    /** return follows.get(); */
    private JCStatement call(Name follows, int pos) {
      make.at(pos);
      return make.Return(make.Apply(List.nil(), make.Select(make.Ident(follows), names.fromString("get")), List.nil()));
    }

    private JCExpression pureNull() {
      return make.Apply(List.nil(), name("okay.tiny.Fx.pure"),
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

    private List<JCStatement> refuse(JCTree at, String what) {
      trees.printMessage(Diagnostic.Kind.ERROR, "@Direct: " + what, at, unit);
      return null;
    }
  }
}
