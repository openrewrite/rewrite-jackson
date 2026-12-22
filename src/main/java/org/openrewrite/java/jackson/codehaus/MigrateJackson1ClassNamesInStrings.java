/*
 * Copyright 2025 the original author or authors.
 * <p>
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 * <p>
 * https://www.apache.org/licenses/LICENSE-2.0
 * <p>
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.openrewrite.java.jackson.codehaus;

import lombok.EqualsAndHashCode;
import lombok.Value;
import org.jspecify.annotations.Nullable;
import org.openrewrite.ExecutionContext;
import org.openrewrite.ScanningRecipe;
import org.openrewrite.Tree;
import org.openrewrite.SourceFile;
import org.openrewrite.TreeVisitor;
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.tree.Expression;
import org.openrewrite.java.tree.J;
import org.openrewrite.java.tree.JavaType;
import org.openrewrite.marker.SearchResult;

import java.util.List;
import java.util.regex.Pattern;

@Value
@EqualsAndHashCode(callSuper = false)
public class MigrateJackson1ClassNamesInStrings extends ScanningRecipe<WithoutOptionalJackson1.Accumulator> {

    /**
     * A Jackson 1 package or class name, with {@code $} or {@code .} before a nested class.
     */
    private static final Pattern JACKSON1_NAME = Pattern.compile("org\\.codehaus\\.jackson(\\.[\\w$]+)*");

    /**
     * Jackson 1's Maven groupId, which is also the name of its root package.
     */
    private static final String JACKSON1_GROUP_ID = "org.codehaus.jackson";

    String displayName = "Migrate Jackson Codehaus (legacy) class names in strings";

    String description = "The migration takes Jackson 1 off the classpath, so a class that a string names, such as " +
                         "`Class.forName(\"org.codehaus.jackson.map.ObjectMapper\")`, no longer loads. Where a string in Java " +
                         "code names a class the migration moves, or a class nested in one, names its Jackson 2 counterpart " +
                         "instead, since the code that names it is on Jackson 2 too once the migration has run. Marks the " +
                         "other strings that name a Jackson 1 class or package, but not Jackson 1's Maven groupId where " +
                         "the code passes it as a Maven coordinate, and leaves build scripts alone. In a Maven module " +
                         "that declares Jackson 1 `<optional>` or depends on one that does, which the migration leaves on " +
                         "Jackson 1, marks each such string and leaves it as it is.";

    @Override
    public WithoutOptionalJackson1.Accumulator getInitialValue(ExecutionContext ctx) {
        return new WithoutOptionalJackson1.Accumulator();
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getScanner(WithoutOptionalJackson1.Accumulator optionalJackson1) {
        return new TreeVisitor<Tree, ExecutionContext>() {
            @Override
            public @Nullable Tree visit(@Nullable Tree tree, ExecutionContext ctx) {
                WithoutOptionalJackson1.scan(tree, optionalJackson1);
                return tree;
            }
        };
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor(WithoutOptionalJackson1.Accumulator optionalJackson1) {
        return new JavaIsoVisitor<ExecutionContext>() {
            @Override
            public boolean isAcceptable(SourceFile sourceFile, ExecutionContext ctx) {
                // Java sources only: Groovy and Kotlin build scripts name Jackson 1's groupId in dependency declarations,
                // which the dependency recipes migrate.
                return sourceFile instanceof J.CompilationUnit;
            }

            @Override
            public J.Literal visitLiteral(J.Literal literal, ExecutionContext ctx) {
                if (literal.getType() != JavaType.Primitive.String || !(literal.getValue() instanceof String) ||
                    !JACKSON1_NAME.matcher((String) literal.getValue()).matches()) {
                    return literal;
                }
                String name = (String) literal.getValue();
                if (JACKSON1_GROUP_ID.equals(name) && isMavenCoordinate(literal)) {
                    return literal;
                }
                if (WithoutOptionalJackson1.in(getCursor().firstEnclosingOrThrow(SourceFile.class), optionalJackson1)) {
                    return SearchResult.found(literal, "Jackson 1 is optional in this module or one it depends on, " +
                                                       "most likely one of several JSON libraries, so the migration " +
                                                       "leaves the Jackson 1 adapter this loads in place: drop it, or keep it");
                }
                String jackson2 = counterpart(name);
                if (jackson2 != null) {
                    String binaryName = name.indexOf('$') < 0 ? jackson2.replace('$', '.') : jackson2;
                    return literal.withValue(binaryName).withValueSource("\"" + binaryName + "\"");
                }
                String jackson2Package = jackson2 == null ? Jackson2Counterparts.packageOfTree(name) : null;
                String counterpart = jackson2 != null ? "its Jackson 2 counterpart " + jackson2 :
                        jackson2Package != null ? "the Jackson 2 package " + jackson2Package :
                                "the Jackson 2 class or package the code needs";
                return SearchResult.found(literal, name + " names Jackson 1, which the migration takes off the classpath: " +
                                                   "name " + counterpart + " here");
            }

            /**
             * Whether the literal is passed as a Maven groupId: the argument of a method named for the groupId, such as
             * {@code groupId("org.codehaus.jackson")}, or followed by a Jackson 1 artifactId, as in
             * {@code mavenBundle("org.codehaus.jackson", "jackson-core-asl")} or {@code put("group", ...)}.
             */
            private boolean isMavenCoordinate(J.Literal literal) {
                Object parent = getCursor().getParentTreeCursor().getValue();
                if (!(parent instanceof J.MethodInvocation)) {
                    return false;
                }
                J.MethodInvocation method = (J.MethodInvocation) parent;
                String methodName = method.getSimpleName().toLowerCase();
                if (methodName.endsWith("groupid") || methodName.endsWith("group")) {
                    return true;
                }
                List<Expression> arguments = method.getArguments();
                int index = arguments.indexOf(literal);
                if (index > 0 && isLiteral(arguments.get(index - 1), "group", "groupId")) {
                    return true;
                }
                return index >= 0 && index + 1 < arguments.size() &&
                       arguments.get(index + 1) instanceof J.Literal &&
                       ((J.Literal) arguments.get(index + 1)).getValue() instanceof String &&
                       ((String) ((J.Literal) arguments.get(index + 1)).getValue()).startsWith("jackson-");
            }

            private boolean isLiteral(Expression expression, String... values) {
                if (expression instanceof J.Literal) {
                    Object value = ((J.Literal) expression).getValue();
                    for (String v : values) {
                        if (v.equals(value)) {
                            return true;
                        }
                    }
                }
                return false;
            }
        };
    }

    /**
     * The Jackson 2 counterpart of a Jackson 1 class the migration moves, or of a class nested in one, which moves with
     * the class that holds it. Null for a class with no counterpart and for a package.
     */
    static @Nullable String counterpart(String jackson1) {
        String jackson2 = Jackson2Counterparts.type(jackson1);
        if (jackson2 != null) {
            return jackson2;
        }
        for (int i = jackson1.length() - 1; i > 0; i--) {
            char c = jackson1.charAt(i);
            if ((c == '$' || c == '.') && i + 1 < jackson1.length() && Character.isUpperCase(jackson1.charAt(i + 1))) {
                String outer = Jackson2Counterparts.type(jackson1.substring(0, i));
                if (outer != null) {
                    return outer + jackson1.substring(i);
                }
            }
        }
        return null;
    }
}
