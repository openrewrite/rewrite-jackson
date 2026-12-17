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

import lombok.Getter;
import org.openrewrite.Cursor;
import org.openrewrite.ExecutionContext;
import org.openrewrite.Recipe;
import org.openrewrite.TreeVisitor;
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.MethodMatcher;
import org.openrewrite.java.tree.J;
import org.openrewrite.java.tree.JavaType;
import org.openrewrite.marker.SearchResult;

import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;

public class MigrateJackson1ClassNamesInStrings extends Recipe {

    /**
     * Methods that load the class a string names, as reflection and the checks whether a library is present do.
     */
    private static final List<MethodMatcher> CLASS_LOADING = Arrays.asList(
            new MethodMatcher("java.lang.Class forName(..)"),
            new MethodMatcher("java.lang.ClassLoader loadClass(..)", true),
            new MethodMatcher("org.springframework.util.ClassUtils isPresent(..)"),
            new MethodMatcher("org.springframework.util.ClassUtils forName(..)"),
            new MethodMatcher("org.springframework.util.ClassUtils resolveClassName(..)"),
            new MethodMatcher("org.apache.commons.lang3.ClassUtils getClass(..)"),
            new MethodMatcher("org.apache.commons.lang.ClassUtils getClass(..)"));

    /**
     * A Jackson 1 package or class name, with {@code $} or {@code .} before a nested class.
     */
    private static final Pattern JACKSON1_NAME = Pattern.compile("org\\.codehaus\\.jackson(\\.[\\w$]+)*");

    @Getter
    final String displayName = "Migrate Jackson Codehaus (legacy) class names in strings";

    @Getter
    final String description = "The migration takes Jackson 1 off the classpath, so a class that a string names, such as " +
                               "`Class.forName(\"org.codehaus.jackson.map.ObjectMapper\")`, no longer loads. Where the string " +
                               "is passed to a method that loads the class, such as `Class.forName`, `ClassLoader.loadClass` " +
                               "or Spring's `ClassUtils.isPresent`, and the migration moves the class, names its Jackson 2 " +
                               "counterpart instead. Marks the other strings that name a Jackson 1 class or package.";

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return new JavaIsoVisitor<ExecutionContext>() {
            @Override
            public J.Literal visitLiteral(J.Literal literal, ExecutionContext ctx) {
                if (literal.getType() != JavaType.Primitive.String || !(literal.getValue() instanceof String) ||
                    !JACKSON1_NAME.matcher((String) literal.getValue()).matches()) {
                    return literal;
                }
                String name = (String) literal.getValue();
                String jackson2 = Jackson2Counterparts.type(name);
                if (jackson2 != null && isLoadedAsClass()) {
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
             * Whether the literal is an argument of a method that loads the class it names.
             */
            private boolean isLoadedAsClass() {
                Cursor parent = getCursor().getParentTreeCursor();
                if (!(parent.getValue() instanceof J.MethodInvocation)) {
                    return false;
                }
                J.MethodInvocation method = parent.getValue();
                if (!method.getArguments().contains(getCursor().<J.Literal>getValue())) {
                    return false;
                }
                for (MethodMatcher matcher : CLASS_LOADING) {
                    if (matcher.matches(method)) {
                        return true;
                    }
                }
                return false;
            }
        };
    }
}
