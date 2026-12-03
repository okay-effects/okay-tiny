package okay.tiny.direct;

import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.LambdaExpressionTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import com.sun.tools.javac.api.BasicJavacTask;
import com.sun.tools.javac.api.JavacTaskImpl;
import com.sun.tools.javac.code.Kinds;
import com.sun.tools.javac.code.Symbol;
import com.sun.tools.javac.code.Type;
import com.sun.tools.javac.code.TypeTag;
import com.sun.tools.javac.code.Symtab;
import com.sun.tools.javac.code.Types;
import com.sun.tools.javac.code.Flags;
import com.sun.tools.javac.tree.JCTree;
import com.sun.tools.javac.tree.TreeCopier;
import com.sun.tools.javac.tree.TreeMaker;
import com.sun.tools.javac.util.Name;
import com.sun.tools.javac.util.Names;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.lang.model.element.Element;
import javax.lang.model.element.TypeElement;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileManager;
import javax.tools.JavaFileObject;
import javax.tools.ToolProvider;

/**
 * What a @Direct method means as written, in types: the files are compiled once more, in a task of their own, where
 * $ is the ordinary method it is declared to be — a method as written is ordinary Java — and javac says the type of
 * each local, of the value of each $, of what each lambda gives, and which names read a field. The plugin then
 * writes the method out with those types said, so that javac, attributing what it wrote, infers nothing it could
 * not. A place is found by its file and its offset in it: both tasks read the same text.
 *
 * <p>A type that cannot be written in source — a capture, an intersection, an anonymous class — is not kept: there
 * the plugin writes what it would with no types at all.
 */
final class Typing {
  /** A place in a file. */
  record At(String file, int pos) {}

  private final Map<At, String> values = new HashMap<>();     // the value of a $, by the place of its call
  private final Map<At, String> locals = new HashMap<>();     // a local's type, by the place of its declaration
  private final Map<At, String> uses = new HashMap<>();       // a local's type, by the place of a name of it
  private final Map<At, String> lambdas = new HashMap<>();    // what a lambda gives, by its place
  // A lambda whose program's row cannot be written — R & Gen, the method's row and a delimiter: the value of its
  // program, and what the row is made of, each a type that can be (Count, Gen)
  private final Map<At, String> lambdaValues = new HashMap<>();
  private final Map<At, List<String>> lambdaRows = new HashMap<>();
  private final Set<At> fields = new HashSet<>();             // the names that read a field that may change
  private final Set<At> throwing = new HashSet<>();           // the @Direct methods that may throw a checked exception
  private final List<Said> said = new ArrayList<>();          // javac's words of checked exceptions, in such methods

  /** What javac said of a checked exception, at a place of a @Direct method as written. */
  record Said(String file, int pos, String message) {}

  /** The codes of javac's errors of checked exceptions: what the rewritten code does not show it. */
  private static final Set<String> CHECKED = Set.of("compiler.err.unreported.exception.need.to.catch.or.throw",
      "compiler.err.except.never.thrown.in.try", "compiler.err.unreported.exception.implicit.close",
      "compiler.err.unreported.exception.default.constructor");


  String value(String file, int pos) { return values.get(new At(file, pos)); }
  String local(String file, int pos) { return locals.get(new At(file, pos)); }
  String use(String file, int pos) { return uses.get(new At(file, pos)); }
  String lambda(String file, int pos) { return lambdas.get(new At(file, pos)); }
  String lambdaValue(String file, int pos) { return lambdaValues.get(new At(file, pos)); }
  List<String> lambdaRow(String file, int pos) { return lambdaRows.get(new At(file, pos)); }
  boolean field(String file, int pos) { return fields.contains(new At(file, pos)); }
  boolean throwing(String file, int pos) { return throwing.contains(new At(file, pos)); }
  List<Said> said() { return said; }

  /** The files compiled once more, as written; only the classes that have a @Direct method attributed. */
  static Typing of(List<JavaFileObject> files, JavaFileManager manager) {
    Typing typing = new Typing();
    try {
      JavaCompiler javac = ToolProvider.getSystemJavaCompiler();
      List<javax.tools.Diagnostic<? extends JavaFileObject>> heard = new ArrayList<>();
      JavacTaskImpl task = (JavacTaskImpl) javac.getTask(null, manager, heard::add,
          List.of("-proc:none", "-XDshould-stop.ifError=FLOW"), null, files);
      long t0 = System.nanoTime();
      Iterable<? extends CompilationUnitTree> units = task.parse();
      long t1 = System.nanoTime();
      com.sun.tools.javac.util.Context context = ((BasicJavacTask) task).getContext();
      for (CompilationUnitTree unit : units) rowed((JCTree.JCCompilationUnit) unit, context);
      List<Element> direct = new ArrayList<>();
      for (Element element : task.enter()) {
        if (element instanceof TypeElement type && hasDirect(task, type)) direct.add(element);
      }
      if (System.getenv("OKAY_DIRECT_SHOW") != null) System.err.println("Typing: classes with @Direct " + direct);
      if (direct.isEmpty()) return typing;
      long t2 = System.nanoTime();
      task.analyze(direct);
      long t3 = System.nanoTime();
      Types types = Types.instance(((BasicJavacTask) task).getContext());
      javax.lang.model.util.Elements elements = task.getElements();
      List<Symbol.ClassSymbol> monads = new ArrayList<>();
      for (String monad : MONADS) {
        if (elements.getTypeElement(monad) instanceof Symbol.ClassSymbol known) monads.add(known);
      }
      for (CompilationUnitTree unit : units) typing.read(unit, types, Symtab.instance(context), monads, elements);
      typing.heard(heard);
      long t4 = System.nanoTime();
      if (System.getenv("OKAY_DIRECT_TIME") != null) System.err.printf("TIME parse %d enter %d analyze %d read %d ms%n",
          (t1 - t0) / 1000000, (t2 - t1) / 1000000, (t3 - t2) / 1000000, (t4 - t3) / 1000000);
    } catch (RuntimeException | Error failed) {
      if (System.getenv("OKAY_DIRECT_SHOW") != null) failed.printStackTrace();
      throw new IllegalStateException("javac's own look at the files failed: " + failed, failed);
    }
    return typing;
  }

  /**
   * Each $ of a @Direct method's own body — not of a lambda in it — told the method's row, as the plugin's rewrite
   * tells it: `$($row, program)`, `final Do.Row<R> $row = null;` first in the body. So a lambda given to a call in
   * a $ (`$(fold(items, 0, (sum, item) -> ..))`) is seen to give a program of that row, as it will after the rewrite.
   */
  private static void rowed(JCTree.JCCompilationUnit unit, com.sun.tools.javac.util.Context context) {
    TreeMaker make = TreeMaker.instance(context);
    Names names = Names.instance(context);
    new com.sun.tools.javac.tree.TreeScanner() {
      @Override public void visitMethodDef(JCTree.JCMethodDecl method) {
        super.visitMethodDef(method);
        if (method.body != null && !Plugin.isDirect(method.mods.annotations) && !method.name.contentEquals("<init>")
            && !hasDirect(method.body)) {
          // A method not @Direct, with none inside: what the plugin asks of javac is not in it. Its body is not
          // attributed here — the most of the time this look takes, in a class of many such methods
          method.body.stats = com.sun.tools.javac.util.List.nil();
          return;
        }
        if (method.body == null || !Plugin.isDirect(method.mods.annotations)
            || !(method.restype instanceof JCTree.JCTypeApply gives) || gives.arguments.size() != 2) {
          return;
        }
        Name row = names.fromString("$row");
        new com.sun.tools.javac.tree.TreeScanner() {
          @Override public void visitApply(JCTree.JCMethodInvocation call) {
            super.visitApply(call);
            if (Plugin.isAsk(call) && call.args.size() == 1) {
              call.args = call.args.prepend(make.at(call.pos).Ident(row));
            }
          }
          @Override public void visitLambda(JCTree.JCLambda lambda) {}
          @Override public void visitClassDef(JCTree.JCClassDecl inner) {}
        }.scan(method.body);
        make.at(method.body.pos);
        JCTree.JCExpression type = make.TypeApply(
            make.Select(make.Select(make.Select(make.Select(make.Ident(names.fromString("okay")),
                names.fromString("tiny")), names.fromString("direct")), names.fromString("Do")),
                names.fromString("Row")),
            com.sun.tools.javac.util.List.of(new TreeCopier<Void>(make).copy(gives.arguments.last())));
        method.body.stats = method.body.stats.prepend(make.VarDef(make.Modifiers(Flags.FINAL), row, type,
            make.Literal(TypeTag.BOT, null)));
      }
    }.scan(unit);
  }

  private static boolean hasDirect(JCTree tree) {
    boolean[] found = {false};
    new com.sun.tools.javac.tree.TreeScanner() {
      @Override public void visitMethodDef(JCTree.JCMethodDecl method) {
        found[0] |= Plugin.isDirect(method.mods.annotations);
        super.visitMethodDef(method);
      }
    }.scan(tree);
    return found[0];
  }

  private static boolean hasDirect(JavacTask task, TypeElement type) {
    Tree tree = com.sun.source.util.Trees.instance(task).getTree(type);
    boolean[] found = {false};
    if (tree != null) {
      new com.sun.source.util.TreeScanner<Void, Void>() {
        @Override public Void visitMethod(MethodTree method, Void none) {
          found[0] |= Plugin.isDirect(method.getModifiers().getAnnotations());
          return super.visitMethod(method, none);
        }
      }.scan(tree, null);
    }
    return found[0];
  }

  /** Where the @Direct methods are, by file: from where each begins to the end of its body. */
  private final Map<String, List<int[]>> spans = new HashMap<>();

  /** javac's words of checked exceptions, kept where they are of a @Direct method. */
  private void heard(List<javax.tools.Diagnostic<? extends JavaFileObject>> heard) {
    for (javax.tools.Diagnostic<? extends JavaFileObject> one : heard) {
      if (one.getSource() == null) continue;
      String file = one.getSource().toUri().toString();
      int pos = (int) one.getPosition();
      // of a $ of a method that gives a monad: what javac says of it as written — its type, a monad that does not
      // say it is one — the rewritten method, a program of reflects, cannot say
      if (one.getKind() == javax.tools.Diagnostic.Kind.ERROR && monadsAsked.contains(new At(file, pos))) {
        said.add(new Said(file, pos, one.getMessage(null)));
        continue;
      }
      if (!CHECKED.contains(one.getCode())) continue;
      for (int[] span : spans.getOrDefault(file, List.of())) {
        if (span[0] <= pos && pos <= span[1]) {
          said.add(new Said(file, pos, one.getMessage(null)));
          break;
        }
      }
    }
  }

  /**
   * The method may throw a checked exception: a call or a `new` that says one, or a `throw` of one — what javac's
   * check of the method as written is about. The rewritten one then lets every exception through its lambdas.
   */
  private static boolean checks(JCTree.JCMethodDecl method, Types types, Symtab symbols) {
    boolean[] found = {false};
    new com.sun.tools.javac.tree.TreeScanner() {
      @Override public void visitApply(JCTree.JCMethodInvocation call) {
        found[0] |= thrown(com.sun.tools.javac.tree.TreeInfo.symbol(call.meth));
        super.visitApply(call);
      }
      @Override public void visitNewClass(JCTree.JCNewClass made) {
        found[0] |= thrown(made.constructor);
        super.visitNewClass(made);
      }
      @Override public void visitThrow(JCTree.JCThrow thrown) {
        found[0] |= thrown.expr.type != null && checked(thrown.expr.type);
        super.visitThrow(thrown);
      }
      private boolean thrown(Symbol symbol) {
        if (!(symbol instanceof Symbol.MethodSymbol called)) return false;
        for (Type type : called.getThrownTypes()) if (checked(type)) return true;
        return false;
      }
      private boolean checked(Type type) {
        return !types.isSubtype(type, symbols.runtimeExceptionType) && !types.isSubtype(type, symbols.errorType);
      }
    }.scan(method.body);
    return found[0];
  }

  /**
   * Of a $ that javac refused: what its program asks that the row of the method has not — said as one who wrote
   * it would, `this $ asks Log, which the row R of place() has not (R extends Stock & Refusal)` — where that is it.
   */
  private static String missing(Type asks, JCTree.JCMethodDecl method, Types types) {
    if (!(method.sym != null && method.sym.getReturnType() instanceof Type.ClassType gives)
        || gives.getTypeArguments().size() != 2) {
      return null;
    }
    Type row = gives.getTypeArguments().last();
    List<Type> effects = new ArrayList<>();
    Type bound = asks;
    if (asks.getTag() == TypeTag.TYPEVAR) {
      effects.addAll(types.getBounds((Type.TypeVar) asks));                  // as written: R extends Log & Choice
    } else if (bound.isCompound()) {
      effects.add(types.supertype(bound));
      effects.addAll(types.interfaces(bound));
    } else {
      effects.add(bound);
    }
    List<String> lacking = new ArrayList<>();
    for (Type effect : effects) {
      if (effect.getTag() == TypeTag.CLASS && !effect.tsym.getQualifiedName().contentEquals("java.lang.Object")
          && !types.isSubtype(row, effect)) {
        lacking.add(effect.tsym.getSimpleName().toString());
      }
    }
    if (lacking.isEmpty()) return null;
    String of = row.getTag() == TypeTag.TYPEVAR ? " (" + row + " extends " + bounds(row, types) + ")" : "";
    return "@Direct: this $ asks " + String.join(" & ", lacking) + ", which the row " + row + " of "
        + method.name + "() has not" + of;
  }

  private static String bounds(Type variable, Types types) {
    List<String> names = new ArrayList<>();
    for (Type bound : types.getBounds((Type.TypeVar) variable)) names.add(bound.tsym.getSimpleName().toString());
    return String.join(" & ", names);
  }

  /** The monads a $ of a program of effects may be given: each is made an effect by Monads.from. */
  static final List<String> MONADS = List.of("java.util.Optional", "java.util.List", "java.util.stream.Stream",
      "java.util.concurrent.CompletionStage");

  private final Set<At> monadic = new HashSet<>();         // a $ given one of MONADS, not a program
  private final Set<At> monadsAsked = new HashSet<>();     // the places of each $ of a method that gives a monad
  // A condition of an if that javac's code takes for decided: a constant ("true", "false"), or one a constant of it
  // decides, false && e ("partly")
  private final Map<At, String> constants = new HashMap<>();

  String constant(String file, int pos) { return constants.get(new At(file, pos)); }

  private static boolean partly(JCTree tree) {
    JCTree e = com.sun.tools.javac.tree.TreeInfo.skipParens((JCTree.JCExpression) tree);
    if (e.type != null && e.type.constValue() != null) return true;
    if (e instanceof JCTree.JCBinary binary && (binary.hasTag(JCTree.Tag.AND) || binary.hasTag(JCTree.Tag.OR))) {
      return partly(binary.lhs) || partly(binary.rhs);
    }
    return e instanceof JCTree.JCUnary not && not.hasTag(JCTree.Tag.NOT) && partly(not.arg);
  }

  boolean monadic(String file, int pos) { return monadic.contains(new At(file, pos)); }

  private final Set<At> lifted = new HashSet<>();          // a $ of a program in a method that gives a Control
  /** A $ of a program of effects in a method that gives a Control: Control.lift of it. */
  boolean lifted(String file, int pos) { return lifted.contains(new At(file, pos)); }

  // A @Direct method that gives a monad, not a program: the JDK's by its name (Optional), another by its class, which
  // has static pure and bind
  private final Map<At, String> monadOf = new HashMap<>();

  String monad(String file, int pos) { return monadOf.get(new At(file, pos)); }

  /** The JDK's monads a @Direct method may give: each made of the program of its effect (Monads.from). */
  static final Map<String, String> BASES = Map.of("java.util.Optional", "optional", "java.util.List", "list",
      "java.util.stream.Stream", "stream", "java.util.concurrent.CompletableFuture", "future");

  private static String monadOf(JCTree.JCMethodDecl method, Types types, Symbol.ClassSymbol effectful) {
    if (method.sym == null || !(method.sym.getReturnType() instanceof Type.ClassType gives)) return null;
    String name = gives.tsym.getQualifiedName().toString();
    if (name.equals("okay.tiny.Fx.Comp")) return null;
    if (name.equals("okay.tiny.Control")) return "control";    // a chain of Control.bind, its answer types javac's
    // effect:C|F — a monad that is an effect of its own, F, and makes a program of F one of it again (handle)
    if (effectful != null && types.asSuper(gives, effectful) instanceof Type.ClassType is
        && is.getTypeArguments().size() == 2 && source(is.getTypeArguments().last()) != null) {
      for (Symbol member : gives.tsym.members().getSymbols()) {
        if (member instanceof Symbol.MethodSymbol handle && handle.isStatic() && member.name.contentEquals("handle")) {
          return "effect:" + name + "|" + source(is.getTypeArguments().last());
        }
      }
    }
    String by = adapter(method);
    if (by != null) return gives.getTypeArguments().size() == 1 ? name + "|" + by : null;   // the monad, by
    if (BASES.containsKey(name)) return BASES.get(name);
    boolean pure = false, bind = false;
    for (Symbol member : gives.tsym.members().getSymbols()) {
      if (member instanceof Symbol.MethodSymbol static_ && static_.isStatic()) {
        pure |= member.name.contentEquals("pure");
        bind |= member.name.contentEquals("bind");
      }
    }
    return pure && bind && gives.getTypeArguments().size() == 1 ? name : null;
  }

  /** @Direct(by = Adapter.class): the adapter, by its name; none where it is not said. */
  private static String adapter(JCTree.JCMethodDecl method) {
    for (JCTree.JCAnnotation annotation : method.mods.annotations) {
      if (!Plugin.isDirect(List.of(annotation))) continue;
      for (JCTree.JCExpression argument : annotation.args) {
        if (argument instanceof JCTree.JCAssign said && said.lhs.toString().equals("by")
            && said.rhs instanceof JCTree.JCFieldAccess literal && literal.selected.type != null
            && literal.selected.type.tsym != null) {
          String by = literal.selected.type.tsym.getQualifiedName().toString();
          return by.equals("java.lang.Void") ? null : by;
        }
      }
    }
    return null;
  }

  private void read(CompilationUnitTree unit, Types types, Symtab symbols, List<Symbol.ClassSymbol> monads,
                    javax.lang.model.util.Elements elements) {
    Symbol.ClassSymbol effectful = elements.getTypeElement("okay.tiny.Monads.Effectful") instanceof Symbol.ClassSymbol
        known ? known : null;
    String file = unit.getSourceFile().toUri().toString();
    new TreePathScanner<Void, Void>() {
      int direct;                                  // inside a @Direct method, how deep

      @Override public Void visitMethod(MethodTree method, Void none) {
        boolean is = Plugin.isDirect(method.getModifiers().getAnnotations());
        if (is && method.getBody() != null) {
          JCTree.JCMethodDecl declared = (JCTree.JCMethodDecl) method;
          spans.computeIfAbsent(file, any -> new ArrayList<>()).add(new int[] {
              com.sun.tools.javac.tree.TreeInfo.getStartPos(declared),
              com.sun.tools.javac.tree.TreeInfo.endPos(declared.body)});     // endpos in 21, bracePos later
          if (checks(declared, types, symbols)) throwing.add(new At(file, declared.pos));
        }
        JCTree.JCMethodDecl was = current;
        if (is) current = (JCTree.JCMethodDecl) method;
        if (is && monadOf(current, types, effectful) != null) {
          monadOf.put(new At(file, current.pos), monadOf(current, types, effectful));
        }
        if (is) direct++;
        super.visitMethod(method, none);
        if (is) direct--;
        current = was;
        return null;
      }

      JCTree.JCMethodDecl current;                 // the @Direct method being read

      @Override public Void visitClass(ClassTree type, Void none) {
        int was = direct;
        super.visitClass(type, none);              // a class inside: its own methods say whether they are direct
        direct = was;
        return null;
      }

      @Override public Void visitVariable(VariableTree variable, Void none) {
        Type type = ((JCTree) variable).type;
        if (type instanceof Type.UnionClassType union) type = union.getLub();     // catch (A | B e): what e is
        if (direct > 0) put(locals, file, (JCTree) variable, type);
        return super.visitVariable(variable, none);
      }

      @Override public Void visitIdentifier(IdentifierTree name, Void none) {
        if (direct > 0 && ((JCTree.JCIdent) name).sym instanceof Symbol.VarSymbol variable) {
          if (variable.owner.kind == Kinds.Kind.MTH) {
            put(uses, file, (JCTree) name, variable.type);
          } else if (variable.getConstValue() == null && !name.getName().contentEquals("this")) {
            fields.add(new At(file, ((JCTree) name).pos));
          }
        }
        return super.visitIdentifier(name, none);
      }

      @Override public Void visitMethodInvocation(MethodInvocationTree call, Void none) {
        if (direct > 0 && Plugin.isAsk((JCTree.JCMethodInvocation) call)) {
          Type program = ((JCTree.JCMethodInvocation) call).args.last().type;
          String own = current == null ? null : monadOf.get(new At(file, current.pos));
          if (own != null) {
            monadsAsked.add(new At(file, ((JCTree) call).pos));
            monadsAsked.add(new At(file, ((JCTree.JCMethodInvocation) call).meth.pos));
            if (((JCTree) call).type == null || ((JCTree) call).type.isErroneous()) program = null;  // said, below
          }
          Type known = null;
          if (program instanceof Type.ClassType part && part.getTypeArguments().size() == 4
              && part.tsym.getQualifiedName().contentEquals("okay.tiny.Control")) {
            put(values, file, (JCTree) call, part.getTypeArguments().head);     // $ of a Control: what it gives
            return super.visitMethodInvocation(call, none);
          }
          if ("control".equals(own) && program instanceof Type.ClassType comp && comp.getTypeArguments().size() == 2
              && comp.tsym.getQualifiedName().contentEquals("okay.tiny.Fx.Comp")) {
            lifted.add(new At(file, ((JCTree) call).pos));                       // a program of the row, lifted
            put(values, file, (JCTree) call, comp.getTypeArguments().head);
            return super.visitMethodInvocation(call, none);
          }
          if (effectful != null && program != null && types.asSuper(program, effectful) instanceof Type.ClassType is
              && is.getTypeArguments().size() == 2) {
            monadic.add(new At(file, ((JCTree) call).pos));     // $ of an Effectful: its effect, what it holds
            put(values, file, (JCTree) call, is.getTypeArguments().head);
            return super.visitMethodInvocation(call, none);
          }
          for (Symbol.ClassSymbol monad : monads) {
            if (known == null && program != null) known = types.asSuper(program, monad);
          }
          if (known == null && own != null && program != null
              && elements.getTypeElement("okay.tiny.Monads.Monadic") instanceof Symbol.ClassSymbol monadic) {
            known = types.asSuper(program, monadic);   // $ of a monad of one's own: Monadic<A>, the type it holds
          }
          if (known == null && own != null && own.contains("|") && !own.startsWith("effect:")
              && program instanceof Type.ClassType library && library.getTypeArguments().size() == 1) {
            known = library;                           // $ of a monad by an adapter: what it holds, its one argument
          }
          if (known instanceof Type.ClassType one && one.getTypeArguments().size() == 1) {
            monadic.add(new At(file, ((JCTree) call).pos));     // $(optional): its value, the type it holds
            put(values, file, (JCTree) call, one.getTypeArguments().head);
          } else if (program instanceof Type.ClassType comp && comp.getTypeArguments().size() == 2) {
            put(values, file, (JCTree) call, comp.getTypeArguments().head);
            String missing = current == null || !((JCTree) call).type.isErroneous() ? null
                : missing(comp.getTypeArguments().last(), current, types);
            if (missing != null) {
              said.add(new Said(file, ((JCTree.JCMethodInvocation) call).meth.pos, missing));
            }
          }
        }
        return super.visitMethodInvocation(call, none);
      }

      @Override public Void visitIf(com.sun.source.tree.IfTree branch, Void none) {
        JCTree cond = (JCTree) branch.getCondition();
        if (direct > 0 && cond.type != null && cond.type.constValue() instanceof Integer value) {
          constants.put(new At(file, cond.pos), value != 0 ? "true" : "false");      // a boolean constant is an int
        } else if (direct > 0 && partly(cond)) {
          constants.put(new At(file, cond.pos), "partly");
        }
        return super.visitIf(branch, none);
      }

      @Override public Void visitConditionalExpression(com.sun.source.tree.ConditionalExpressionTree chosen,
                                                       Void none) {
        if (direct > 0) put(values, file, (JCTree) chosen, ((JCTree) chosen).type);       // ?: with a $: its value
        return super.visitConditionalExpression(chosen, none);
      }

      @Override public Void visitSwitchExpression(com.sun.source.tree.SwitchExpressionTree chosen, Void none) {
        if (direct > 0) put(values, file, (JCTree) chosen, ((JCTree) chosen).type);   // a switch with a $: its value
        return super.visitSwitchExpression(chosen, none);
      }

      @Override public Void visitBinary(com.sun.source.tree.BinaryTree binary, Void none) {
        if (direct > 0) put(values, file, (JCTree) binary, ((JCTree) binary).type);        // && or || with a $
        return super.visitBinary(binary, none);
      }

      @Override public Void visitLambdaExpression(LambdaExpressionTree lambda, Void none) {
        Type type = ((JCTree) lambda).type;
        if (direct > 0 && type != null && !type.isErroneous()) {
          try {
            Type gives = types.findDescriptorType(type).getReturnType();
            put(lambdas, file, (JCTree) lambda, gives);
            parts(file, (JCTree) lambda, gives, types);
          } catch (RuntimeException notAFunction) {
            // no type of a function: none kept
          }
        }
        return super.visitLambdaExpression(lambda, none);
      }
    }.scan(new TreePath(unit), null);
  }

  /** Of a program's type whose row cannot be written: the value's type, and the row as the types it is made of. */
  private void parts(String file, JCTree at, Type gives, Types types) {
    Type program = gives instanceof Type.WildcardType wild && wild.type != null ? wild.type : gives;
    if (!(program instanceof Type.ClassType comp) || comp.getTypeArguments().size() != 2) return;
    Type value = comp.getTypeArguments().head, row = comp.getTypeArguments().last();
    if (value instanceof Type.WildcardType wild) value = wild.isExtendsBound() && wild.type != null ? wild.type : null;
    if (row instanceof Type.WildcardType wild) row = wild.type;
    String said = value == null ? "java.lang.Object" : source(value);
    List<String> made = new ArrayList<>();
    if (said == null || row == null || !made(row, types, made) || made.isEmpty()) return;
    lambdaValues.put(new At(file, at.pos), said);
    lambdaRows.put(new At(file, at.pos), made);
  }

  /** The classes and interfaces the row is made of, a type variable by its bounds; false where one cannot be said. */
  private static boolean made(Type row, Types types, List<String> into) {
    if (row.isCompound()) {
      for (Type part : types.directSupertypes(row)) if (!made(part, types, into)) return false;
      return true;
    }
    if (row.getTag() == TypeTag.TYPEVAR) {
      for (Type bound : types.getBounds((Type.TypeVar) row)) if (!made(bound, types, into)) return false;
      return true;
    }
    if (row.tsym != null && row.tsym.getQualifiedName().contentEquals("java.lang.Object")) return true;
    String said = source(row);
    if (said == null) return false;
    if (!into.contains(said)) into.add(said);
    return true;
  }

  private static void put(Map<At, String> into, String file, JCTree at, Type type) {
    String source = source(type);
    if (source != null) into.put(new At(file, at.pos), source);
  }

  /** The type as it is written in source; none where it cannot be. */
  static String source(Type type) {
    if (type == null || type.isErroneous()) return null;
    if (type.isPrimitive()) return type.toString();
    return switch (type.getTag()) {
      case ARRAY -> {
        String of = source(((Type.ArrayType) type).elemtype);
        yield of == null ? null : of + "[]";
      }
      case TYPEVAR -> type instanceof Type.CapturedType ? null : type.tsym.name.toString();
      case WILDCARD -> {
        Type.WildcardType wildcard = (Type.WildcardType) type;
        if (wildcard.isUnbound()) yield "?";
        String bound = source(wildcard.type);
        yield bound == null ? null : (wildcard.isExtendsBound() ? "? extends " : "? super ") + bound;
      }
      case CLASS -> {
        Type.ClassType named = (Type.ClassType) type;
        if (named.isCompound() || named.tsym.name.isEmpty()) yield null;          // an intersection, anonymous
        Type outer = named.getEnclosingType();
        if (outer.getTag() == TypeTag.CLASS && outer.isParameterized()) yield null;    // Outer<T>.Inner: not written
        Symbol owner = named.tsym.owner;
        String name = owner.kind == Kinds.Kind.MTH || owner.kind == Kinds.Kind.VAR
            ? named.tsym.name.toString()                                           // a local class: by its name
            : ((Symbol.ClassSymbol) named.tsym).getQualifiedName().toString();
        if (named.getTypeArguments().isEmpty()) yield name;
        StringBuilder written = new StringBuilder(name).append('<');
        for (com.sun.tools.javac.util.List<Type> at = named.getTypeArguments(); at.nonEmpty(); at = at.tail) {
          String argument = source(at.head);
          if (argument == null) yield null;
          written.append(argument).append(at.tail.nonEmpty() ? ", " : ">");
        }
        yield written.toString();
      }
      default -> null;
    };
  }
}
