/*
 * Copyright 2026 the original author or authors.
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
package org.openrewrite.java.jackson;

import org.jspecify.annotations.Nullable;
import org.openrewrite.Cursor;
import org.openrewrite.ExecutionContext;
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.JavaParser;
import org.openrewrite.java.MethodMatcher;
import org.openrewrite.java.tree.*;

import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

import static java.util.Collections.emptyList;

// Where a Jackson 2 mapper comes from and which modules it registers, shared by the recipes that configure mappers
final class JacksonMappers {

    static final String OBJECT_MAPPER = "com.fasterxml.jackson.databind.ObjectMapper";
    static final String MAPPER_BUILDER = "com.fasterxml.jackson.databind.cfg.MapperBuilder";
    static final String JSON_MAPPER = "com.fasterxml.jackson.databind.json.JsonMapper";
    private static final String DATAFORMAT_PACKAGE = "com.fasterxml.jackson.dataformat.";

    // The format-aligned mappers, which all support the builder pattern
    static final List<String> ALL_MAPPERS = Arrays.asList(
            JSON_MAPPER,
            "com.fasterxml.jackson.dataformat.avro.AvroMapper",
            "com.fasterxml.jackson.dataformat.cbor.databind.CBORMapper",
            "com.fasterxml.jackson.dataformat.csv.CsvMapper",
            "com.fasterxml.jackson.dataformat.ion.IonObjectMapper",
            "com.fasterxml.jackson.dataformat.smile.databind.SmileMapper",
            "com.fasterxml.jackson.dataformat.xml.XmlMapper",
            "com.fasterxml.jackson.dataformat.yaml.YAMLMapper"
    );

    static final MethodMatcher MAPPER_BUILDER_FACTORY = new MethodMatcher("com.fasterxml.jackson..*Mapper builder()");

    static final MethodMatcher ENABLE = new MethodMatcher(OBJECT_MAPPER + " enable(..)");
    static final MethodMatcher DISABLE = new MethodMatcher(OBJECT_MAPPER + " disable(..)");
    static final MethodMatcher CONFIGURE = new MethodMatcher(OBJECT_MAPPER + " configure(..)");
    static final MethodMatcher BUILDER_ENABLE = new MethodMatcher(MAPPER_BUILDER + " enable(..)");
    static final MethodMatcher BUILDER_DISABLE = new MethodMatcher(MAPPER_BUILDER + " disable(..)");
    static final MethodMatcher BUILDER_CONFIGURE = new MethodMatcher(MAPPER_BUILDER + " configure(..)");
    private static final MethodMatcher COPY = new MethodMatcher(OBJECT_MAPPER + " copy()", true);
    private static final MethodMatcher REBUILD = new MethodMatcher("com.fasterxml.jackson..* rebuild()");

    static final MethodMatcher REGISTER_MODULE = new MethodMatcher(OBJECT_MAPPER + " registerModule*(..)");
    static final MethodMatcher ADD_MODULE = new MethodMatcher(MAPPER_BUILDER + " addModule*(..)");
    static final MethodMatcher FIND_AND_REGISTER_MODULES = new MethodMatcher(OBJECT_MAPPER + " findAndRegisterModules()");
    static final MethodMatcher FIND_AND_ADD_MODULES = new MethodMatcher(MAPPER_BUILDER + " findAndAddModules()");

    static final String PARAMETER_NAMES_MODULE = "com.fasterxml.jackson.module.paramnames.ParameterNamesModule";
    private static final String JAVA_TIME_MODULE = "com.fasterxml.jackson.datatype.jsr310.JavaTimeModule";
    private static final String JSR310_MODULE = "com.fasterxml.jackson.datatype.jsr310.JSR310Module";

    // Modules whose support Jackson 3 builds into databind, and whose classes it removes
    static final Set<String> BUILT_IN_MODULES = new HashSet<>(Arrays.asList(
            PARAMETER_NAMES_MODULE,
            "com.fasterxml.jackson.datatype.jdk8.Jdk8Module",
            JAVA_TIME_MODULE,
            JSR310_MODULE
    ));

    private JacksonMappers() {
    }

    // `findAndRegisterModules` finds `JavaTimeModule` when it is on the classpath; either way, keeping Jackson 2's
    // date defaults keeps the output the same
    static boolean registersTimeModule(J.MethodInvocation method) {
        return FIND_AND_REGISTER_MODULES.matches(method) || FIND_AND_ADD_MODULES.matches(method) ||
               (REGISTER_MODULE.matches(method) || ADD_MODULE.matches(method)) &&
               method.getArguments().stream().anyMatch(arg -> TypeUtils.isAssignableTo(JAVA_TIME_MODULE, arg.getType()) ||
                                                         TypeUtils.isOfClassType(arg.getType(), JSR310_MODULE));
    }

    // A mapper that comes from elsewhere, such as Spring Boot's, may already be configured differently
    static boolean isCreatedHere(Expression root, Cursor cursor) {
        return root instanceof J.MethodInvocation && MAPPER_BUILDER_FACTORY.matches((J.MethodInvocation) root) ||
               createsJacksonMapper(root) ||
               holdsJacksonMapper(root, cursor);
    }

    // The mapper or builder a call chain starts from
    static Expression rootOf(Expression select) {
        Expression root = select;
        while (root instanceof J.MethodInvocation && ((J.MethodInvocation) root).getSelect() != null &&
               !MAPPER_BUILDER_FACTORY.matches((J.MethodInvocation) root)) {
            root = ((J.MethodInvocation) root).getSelect();
        }
        return root;
    }

    static boolean createsJacksonMapper(Expression value) {
        return value instanceof J.NewClass && ((J.NewClass) value).getBody() == null &&
               (TypeUtils.isOfClassType(value.getType(), OBJECT_MAPPER) ||
                ALL_MAPPERS.stream().anyMatch(m -> TypeUtils.isOfClassType(value.getType(), m)));
    }

    // A mapper or factory constructed without arguments carries no settings to keep
    static boolean isBareConstruction(Expression value) {
        return value instanceof J.NewClass && ((J.NewClass) value).getBody() == null &&
               ((J.NewClass) value).getArguments().stream().allMatch(J.Empty.class::isInstance);
    }

    // Whether every assignment in this file gives the variable a Jackson mapper it creates or its own rebuild
    static boolean holdsJacksonMapper(Expression select, Cursor cursor) {
        J.Identifier name = variableName(select);
        JavaType.Variable variable = name == null ? null : name.getFieldType();
        JavaSourceFile sourceFile = cursor.firstEnclosing(JavaSourceFile.class);
        if (variable == null || sourceFile == null) {
            return false;
        }
        AtomicBoolean created = new AtomicBoolean();
        AtomicBoolean unknown = new AtomicBoolean();
        new JavaIsoVisitor<Integer>() {
            @Override
            public J.VariableDeclarations.NamedVariable visitVariable(J.VariableDeclarations.NamedVariable v, Integer p) {
                if (variable.equals(v.getVariableType())) {
                    // injection or Lombok can assign an annotated field, or one of an annotated class, out of sight
                    J.VariableDeclarations declaration = getCursor().firstEnclosing(J.VariableDeclarations.class);
                    J.ClassDeclaration owner = getCursor().firstEnclosing(J.ClassDeclaration.class);
                    if (declaration != null && !declaration.getLeadingAnnotations().isEmpty() ||
                            variable.getOwner() instanceof JavaType.FullyQualified && owner != null &&
                            owner.getLeadingAnnotations().stream().anyMatch(a -> a.getType() == null ||
                                    TypeUtils.asFullyQualified(a.getType()) == null ||
                                    TypeUtils.asFullyQualified(a.getType()).getPackageName().startsWith("lombok"))) {
                        unknown.set(true);
                    } else if (v.getInitializer() != null) {
                        given(v.getInitializer());
                    }
                }
                return super.visitVariable(v, p);
            }

            @Override
            public J.Assignment visitAssignment(J.Assignment a, Integer p) {
                J.Identifier assigned = variableName(a.getVariable());
                if (assigned != null && variable.equals(assigned.getFieldType())) {
                    given(a.getAssignment());
                }
                return super.visitAssignment(a, p);
            }

            private void given(Expression value) {
                if (createsJacksonMapper(value)) {
                    created.set(true);
                } else if (!isOwnRebuild(value)) {
                    unknown.set(true);
                }
            }

            private boolean isOwnRebuild(Expression value) {
                boolean rebuilds = false;
                Expression e = value;
                while (e instanceof J.MethodInvocation) {
                    rebuilds |= "rebuild".equals(((J.MethodInvocation) e).getSimpleName());
                    e = ((J.MethodInvocation) e).getSelect();
                }
                J.Identifier root = e == null ? null : variableName(e);
                return rebuilds && root != null && variable.equals(root.getFieldType());
            }
        }.visit(sourceFile, 0);
        return created.get() && !unknown.get();
    }

    // A mapper or builder received as a parameter, or a copy of one, may already be configured by the caller
    static boolean isCalledOnParameter(J.MethodInvocation method, Cursor cursor) {
        Expression receiver = Expression.unwrap(method.getSelect());
        while (receiver instanceof J.MethodInvocation && keepsConfiguration((J.MethodInvocation) receiver)) {
            receiver = Expression.unwrap(((J.MethodInvocation) receiver).getSelect());
        }
        if (!(receiver instanceof J.Identifier) || ((J.Identifier) receiver).getFieldType() == null) {
            return false;
        }
        JavaType.Variable variable = ((J.Identifier) receiver).getFieldType();
        return cursor.getPathAsStream().anyMatch(tree -> declaresParameter(tree, variable));
    }

    private static boolean setsFeature(J.MethodInvocation method) {
        return ENABLE.matches(method) || BUILDER_ENABLE.matches(method) ||
               DISABLE.matches(method) || BUILDER_DISABLE.matches(method) ||
               CONFIGURE.matches(method) || BUILDER_CONFIGURE.matches(method);
    }

    private static boolean keepsConfiguration(J.MethodInvocation method) {
        return setsFeature(method) || COPY.matches(method) || REBUILD.matches(method);
    }

    private static boolean declaresParameter(Object tree, JavaType.Variable variable) {
        List<?> parameters = emptyList();
        if (tree instanceof J.MethodDeclaration) {
            parameters = ((J.MethodDeclaration) tree).getParameters();
        } else if (tree instanceof J.Lambda) {
            parameters = ((J.Lambda) tree).getParameters().getParameters();
        }
        return parameters.stream()
                .filter(J.VariableDeclarations.class::isInstance)
                .flatMap(parameter -> ((J.VariableDeclarations) parameter).getVariables().stream())
                .anyMatch(parameter -> variable.equals(parameter.getVariableType()));
    }

    static J.@Nullable Identifier variableName(Expression reference) {
        return reference instanceof J.FieldAccess ? ((J.FieldAccess) reference).getName() :
                reference instanceof J.Identifier ? (J.Identifier) reference : null;
    }

    // Kotlin sources can pass Kotlin module types, such as `kotlinModule()`, which the template has to resolve
    static JavaParser.Builder<?, ?> templateParser(String mapperFqn, boolean kotlin, ExecutionContext ctx) {
        List<String> classpath = new ArrayList<>(
                Arrays.asList("jackson-annotations-2", "jackson-core-2", "jackson-databind-2"));
        if (mapperFqn.startsWith(DATAFORMAT_PACKAGE)) {
            int start = DATAFORMAT_PACKAGE.length();
            classpath.add("jackson-dataformat-" + mapperFqn.substring(start, mapperFqn.indexOf('.', start)) + "-2");
        }
        if (kotlin) {
            classpath.add("jackson-module-kotlin-2");
        }
        return JavaParser.fromJavaVersion().classpathFromResources(ctx, classpath.toArray(new String[0]));
    }

    // Keep the select a template appended a call to as it was, with the given space before the appended call
    static J.MethodInvocation withOriginalSelect(J.MethodInvocation appended, J.MethodInvocation select, Space beforeCall) {
        return appended.getPadding().withSelect(appended.getPadding().getSelect()
                .withElement(select.withPrefix(Space.EMPTY))
                .withAfter(beforeCall));
    }

    // The template parser only bundles the jars of these formats, and fails for others such as `JavaPropsMapper`
    static boolean hasTemplateClasspath(String builderFqn) {
        return ALL_MAPPERS.stream().anyMatch(mapper -> builderFqn.startsWith(mapper + "."));
    }
}
