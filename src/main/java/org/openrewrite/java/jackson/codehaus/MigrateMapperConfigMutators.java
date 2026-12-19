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
import org.jspecify.annotations.Nullable;
import org.openrewrite.Cursor;
import org.openrewrite.ExecutionContext;
import org.openrewrite.Preconditions;
import org.openrewrite.Recipe;
import org.openrewrite.SourceFile;
import org.openrewrite.Tree;
import org.openrewrite.TreeVisitor;
import org.openrewrite.internal.ListUtils;
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.JavaParser;
import org.openrewrite.java.JavaTemplate;
import org.openrewrite.java.MethodMatcher;
import org.openrewrite.java.search.SemanticallyEqual;
import org.openrewrite.java.search.UsesMethod;
import org.openrewrite.java.tree.*;
import org.openrewrite.marker.SearchResult;

import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * In Jackson 1.9, {@code ObjectMapper.getSerializationConfig()} and {@code getDeserializationConfig()} return the
 * mapper's own config, and its mutators such as {@code enable(Feature)} change the mapper in place. Jackson 2's configs
 * are immutable and have none of these mutators, so once the types move, such a call no longer compiles. Where the call
 * configures a mapper's own config, it becomes the mapper's method of the same effect, which Jackson 1 and Jackson 2
 * both have. A setting that the mapper's method would apply to both configs, such as a date format or an annotation
 * introspector, is instead set on the one config it was made on, with
 * {@code mapper.setSerializationConfig(mapper.getSerializationConfig().withDateFormat(df))}, which Jackson 2's
 * {@code setConfig} and {@code with} carry on. Runs before the types move to Jackson 2, while the calls still resolve
 * to the Jackson 1 types.
 */
public class MigrateMapperConfigMutators extends Recipe {

    private static final String OBJECT_MAPPER = "org.codehaus.jackson.map.ObjectMapper";
    private static final String SERIALIZATION_CONFIG = "org.codehaus.jackson.map.SerializationConfig";
    private static final String DESERIALIZATION_CONFIG = "org.codehaus.jackson.map.DeserializationConfig";
    /**
     * Declares the mutators that both configs share, such as the mix-in ones.
     */
    private static final String MAPPER_CONFIG = "org.codehaus.jackson.map.MapperConfig";

    private static final MethodMatcher GET_SERIALIZATION_CONFIG = new MethodMatcher(OBJECT_MAPPER + " getSerializationConfig()", true);
    private static final MethodMatcher GET_DESERIALIZATION_CONFIG = new MethodMatcher(OBJECT_MAPPER + " getDeserializationConfig()", true);
    private static final MethodMatcher SET_SERIALIZATION_CONFIG = new MethodMatcher(OBJECT_MAPPER + " setSerializationConfig(..)", true);
    private static final MethodMatcher SET_DESERIALIZATION_CONFIG = new MethodMatcher(OBJECT_MAPPER + " setDeserializationConfig(..)", true);

    /**
     * A mutator of a Jackson 1 config, and the {@code ObjectMapper} method that takes its place, which has the same
     * effect on the mapper's config.
     */
    private static final class Mutator {
        final MethodMatcher matcher;
        final String config;
        final String mapperMethod;
        /**
         * The fully qualified type the first argument must have for the rewrite, or null for no argument.
         */
        final @Nullable String firstArgument;
        final boolean rewritable;
        /**
         * Whether only Jackson 2's {@code ObjectMapper} has {@link #mapperMethod}, so that the call on the mapper is
         * written with a method type of its own rather than one Jackson 1's {@code ObjectMapper} declares.
         */
        final boolean jackson2Only;
        /**
         * What the marker tells a person to do instead, or null for the {@code ObjectMapper} method.
         */
        final @Nullable String instead;
        /**
         * The Jackson 1 config method that returns a copy of the config with the same change, where the mapper's
         * method would change both configs, so that the call becomes
         * {@code mapper.setSerializationConfig(mapper.getSerializationConfig().withX(argument))}; or null.
         */
        final @Nullable String withMethod;

        Mutator(String config, String method, String mapperMethod, @Nullable String firstArgument, boolean rewritable) {
            this(config, method, mapperMethod, firstArgument, rewritable, false, null, null);
        }

        Mutator(String config, String method, String mapperMethod, @Nullable String firstArgument, boolean rewritable,
                boolean jackson2Only, @Nullable String instead) {
            this(config, method, mapperMethod, firstArgument, rewritable, jackson2Only, instead, null);
        }

        static Mutator onOneConfig(String method, String withMethod, String firstArgument, String mapperMethod) {
            return new Mutator(MAPPER_CONFIG, method, mapperMethod, firstArgument, true, false, null, withMethod);
        }

        Mutator(String config, String method, String mapperMethod, @Nullable String firstArgument, boolean rewritable,
                boolean jackson2Only, @Nullable String instead, @Nullable String withMethod) {
            this.matcher = new MethodMatcher(config + " " + method + "(..)", true);
            this.config = config;
            this.mapperMethod = mapperMethod;
            this.firstArgument = firstArgument;
            this.rewritable = rewritable;
            this.jackson2Only = jackson2Only;
            this.instead = instead;
            this.withMethod = withMethod;
        }

        /**
         * Whether this mutator is one of a config of the given kind.
         */
        boolean isOf(String kind) {
            return config.equals(kind) || MAPPER_CONFIG.equals(config);
        }
    }

    private static final List<Mutator> MUTATORS = Arrays.asList(
            new Mutator(SERIALIZATION_CONFIG, "enable", "enable", SERIALIZATION_CONFIG + "$Feature", true),
            new Mutator(SERIALIZATION_CONFIG, "disable", "disable", SERIALIZATION_CONFIG + "$Feature", true),
            new Mutator(SERIALIZATION_CONFIG, "set", "configure", SERIALIZATION_CONFIG + "$Feature", true),
            new Mutator(SERIALIZATION_CONFIG, "setSerializationInclusion", "setSerializationInclusion",
                    "org.codehaus.jackson.map.annotate.JsonSerialize$Inclusion", true),
            new Mutator(DESERIALIZATION_CONFIG, "enable", "enable", DESERIALIZATION_CONFIG + "$Feature", true),
            new Mutator(DESERIALIZATION_CONFIG, "disable", "disable", DESERIALIZATION_CONFIG + "$Feature", true),
            new Mutator(DESERIALIZATION_CONFIG, "set", "configure", DESERIALIZATION_CONFIG + "$Feature", true),
            // ObjectMapper.setDateFormat and setAnnotationIntrospector change both configs, so these stay on the one
            // config they were made on. Only SerializationConfig overrides setDateFormat, so it is matched on MapperConfig.
            Mutator.onOneConfig("setDateFormat", "withDateFormat", "java.text.DateFormat", "setDateFormat"),
            Mutator.onOneConfig("setAnnotationIntrospector", "withAnnotationIntrospector",
                    "org.codehaus.jackson.map.AnnotationIntrospector", "setAnnotationIntrospector"),
            // Jackson 1's ObjectMapper has no addHandler or clearProblemHandlers, so these are only marked
            new Mutator(DESERIALIZATION_CONFIG, "addHandler", "addHandler", null, false),
            new Mutator(DESERIALIZATION_CONFIG, "clearHandlers", "clearProblemHandlers", null, false),
            // Jackson 1 kept the mix-ins of each config apart, where Jackson 2 applies a mapper's mix-ins to
            // serialization and deserialization alike, and has no mix-ins of one config, so these are only marked
            new Mutator(MAPPER_CONFIG, "addMixInAnnotations", "addMixIn", null, false, false,
                    "Jackson 2's mix-ins apply to serialization and deserialization alike, so where that is meant, " +
                    "call ObjectMapper.addMixIn(Class<?>, Class<?>) on the mapper"),
            new Mutator(MAPPER_CONFIG, "setMixInAnnotations", "setMixIns", null, false, false,
                    "Jackson 2's mix-ins apply to serialization and deserialization alike, so where that is meant, " +
                    "call ObjectMapper.setMixIns(Map<Class<?>, Class<?>>) on the mapper"),
            new Mutator(MAPPER_CONFIG, "fromAnnotations", "setVisibility", null, false, false,
                    "configure what the mapper detects with ObjectMapper.setVisibility, or annotate a mix-in with @JsonAutoDetect"),
            new Mutator(MAPPER_CONFIG, "insertAnnotationIntrospector", "setAnnotationIntrospector", null, false, false,
                    "call ObjectMapper.setAnnotationIntrospector(AnnotationIntrospectorPair.pair(introspector, " +
                    "mapper.getSerializationConfig().getAnnotationIntrospector())) on the mapper, or setAnnotationIntrospectors to keep the configs apart"),
            new Mutator(MAPPER_CONFIG, "appendAnnotationIntrospector", "setAnnotationIntrospector", null, false, false,
                    "call ObjectMapper.setAnnotationIntrospector(AnnotationIntrospectorPair.pair(" +
                    "mapper.getSerializationConfig().getAnnotationIntrospector(), introspector)) on the mapper, or setAnnotationIntrospectors to keep the configs apart"),
            new Mutator(SERIALIZATION_CONFIG, "setSerializationView", "setConfig", null, false, false,
                    "call ObjectMapper.setConfig(mapper.getSerializationConfig().withView(view)) on the mapper, or write with mapper.writerWithView(view)")
    );

    @Getter
    final String displayName = "Migrate Jackson Codehaus (legacy) `SerializationConfig` and `DeserializationConfig` mutators";

    @Getter
    final String description = "Jackson 2's `SerializationConfig` and `DeserializationConfig` are immutable and have no " +
                               "`enable`, `disable`, `set` or `setDateFormat`. Rewrites " +
                               "`mapper.getSerializationConfig().enable(f);` to `mapper.enable(f)`, `disable(f)` to " +
                               "`mapper.disable(f)` and `set(f, b)` to `mapper.configure(f, b)`, and the same on " +
                               "`getDeserializationConfig()`. `setDateFormat(df)` and `setAnnotationIntrospector(ai)`, " +
                               "which on the mapper would change both configs, become " +
                               "`mapper.setSerializationConfig(mapper.getSerializationConfig().withDateFormat(df))` and the " +
                               "like, which keep the change to the one config. The mix-in mutators are marked, since " +
                               "Jackson 2 applies a mapper's mix-ins to serialization and deserialization alike. Also rewrites " +
                               "them where the config is first held in a local variable, which is then only mutated and " +
                               "set back on the same mapper; the variable and the `setSerializationConfig` call go. " +
                               "Marks every other call with the `ObjectMapper` method that takes its place.";

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        List<TreeVisitor<?, ExecutionContext>> uses = new ArrayList<>();
        for (Mutator mutator : MUTATORS) {
            uses.add(new UsesMethod<>(mutator.matcher));
        }
        return Preconditions.check(Preconditions.or(uses.toArray(new TreeVisitor[0])), new JavaIsoVisitor<ExecutionContext>() {

            @Override
            public J.Block visitBlock(J.Block block, ExecutionContext ctx) {
                J.Block b = super.visitBlock(block, ctx);
                if (!isJava()) {
                    return b;
                }
                for (Statement statement : b.getStatements()) {
                    J.Block rewritten = rewriteLocalConfig(b, statement, getCursor(), ctx);
                    if (rewritten != b) {
                        maybeRemoveImport(SERIALIZATION_CONFIG);
                        maybeRemoveImport(DESERIALIZATION_CONFIG);
                        // The block changed shape, so look for another local config in what is left
                        return visitBlock(rewritten, ctx);
                    }
                }
                return b;
            }

            @Override
            public J.MethodInvocation visitMethodInvocation(J.MethodInvocation method, ExecutionContext ctx) {
                J.MethodInvocation m = super.visitMethodInvocation(method, ctx);
                Mutator mutator = mutatorOf(m);
                if (mutator == null) {
                    return m;
                }
                boolean statement = getCursor().getParentTreeCursor().getValue() instanceof J.Block;
                J.MethodInvocation config = configCall(m.getSelect(), mutator);
                if (statement && config != null && isJava()) {
                    J.MethodInvocation onMapper = onMapper(m, mutator, config.getSelect(), config.getMethodType(),
                            GET_SERIALIZATION_CONFIG.matches(config), getCursor(), ctx);
                    if (onMapper != null) {
                        return onMapper;
                    }
                }
                if (mutator.config.equals(SERIALIZATION_CONFIG) && "setSerializationInclusion".equals(m.getSimpleName())) {
                    // MigrateSerializationInclusion rewrites or marks it
                    return m;
                }
                if (isInRewritableLocalConfig(m, ctx)) {
                    // visitBlock rewrites it on the way back up
                    return m;
                }
                String configName = configName(m, mutator);
                String instead = mutator.instead != null ? mutator.instead :
                        mutator.withMethod != null ?
                                "call ObjectMapper.setConfig(mapper.get" + configName + "().with(" + mapperArguments(mutator) +
                                ")) on the mapper, which changes the " + configName + " alone" :
                                "call ObjectMapper." + mutator.mapperMethod + "(" + mapperArguments(mutator) + ") on the mapper";
                return SearchResult.found(m, "Jackson 2's " + configName + " is immutable and has no " +
                                             m.getSimpleName() + ": " + instead);
            }

            private boolean isJava() {
                SourceFile sourceFile = getCursor().firstEnclosing(SourceFile.class);
                return sourceFile instanceof J.CompilationUnit;
            }

            /**
             * Whether the call is on a local config that {@link #rewriteLocalConfig} rewrites when it visits the
             * enclosing block.
             */
            private boolean isInRewritableLocalConfig(J.MethodInvocation m, ExecutionContext ctx) {
                if (!isJava() || !(m.getSelect() instanceof J.Identifier) ||
                    !(getCursor().getParentTreeCursor().getValue() instanceof J.Block)) {
                    return false;
                }
                J.Block block = getCursor().getParentTreeCursor().getValue();
                for (Statement statement : block.getStatements()) {
                    if (statement instanceof J.VariableDeclarations && localConfig((J.VariableDeclarations) statement) != null &&
                        ((J.VariableDeclarations) statement).getVariables().get(0).getName().getSimpleName()
                                .equals(((J.Identifier) m.getSelect()).getSimpleName())) {
                        return rewriteLocalConfig(block, statement, getCursor().getParentTreeCursor(), ctx) != block;
                    }
                }
                return false;
            }

            /**
             * Rewrites {@code SerializationConfig c = mapper.getSerializationConfig(); c.enable(f);
             * mapper.setSerializationConfig(c);} to {@code mapper.enable(f);}, when the variable is used for nothing
             * else. Returns the block unchanged otherwise.
             */
            private J.Block rewriteLocalConfig(J.Block block, Statement declaration, Cursor blockCursor, ExecutionContext ctx) {
                if (!(declaration instanceof J.VariableDeclarations)) {
                    return block;
                }
                J.MethodInvocation getConfig = localConfig((J.VariableDeclarations) declaration);
                if (getConfig == null) {
                    return block;
                }
                J.VariableDeclarations.NamedVariable variable = ((J.VariableDeclarations) declaration).getVariables().get(0);
                String config = GET_SERIALIZATION_CONFIG.matches(getConfig) ? SERIALIZATION_CONFIG : DESERIALIZATION_CONFIG;
                MethodMatcher setConfig = SERIALIZATION_CONFIG.equals(config) ? SET_SERIALIZATION_CONFIG : SET_DESERIALIZATION_CONFIG;
                Expression mapper = getConfig.getSelect();
                if (mapper != null && !(mapper instanceof J.Identifier) && !(mapper instanceof J.FieldAccess)) {
                    // Evaluating it once per call may not give the same mapper
                    return block;
                }

                Map<Statement, @Nullable Statement> replacements = new IdentityHashMap<>();
                replacements.put(declaration, null);
                boolean after = false;
                int mutations = 0;
                for (Statement statement : block.getStatements()) {
                    if (statement == declaration) {
                        after = true;
                        continue;
                    }
                    if (!after) {
                        continue;
                    }
                    if (statement instanceof J.MethodInvocation && isVariable(((J.MethodInvocation) statement).getSelect(), variable)) {
                        J.MethodInvocation call = (J.MethodInvocation) statement;
                        Mutator mutator = mutatorOf(call);
                        if (mutator == null || !mutator.isOf(config) || usesVariable(call.getArguments(), variable)) {
                            return block;
                        }
                        J.MethodInvocation onMapper = onMapper(call, mutator, mapper, getConfig.getMethodType(),
                                SERIALIZATION_CONFIG.equals(config), new Cursor(blockCursor, statement), ctx);
                        if (onMapper == null) {
                            return block;
                        }
                        replacements.put(statement, onMapper);
                        mutations++;
                    } else if (statement instanceof J.MethodInvocation && setConfig.matches((J.MethodInvocation) statement) &&
                               isVariable(((J.MethodInvocation) statement).getArguments().get(0), variable) &&
                               sameMapper(((J.MethodInvocation) statement).getSelect(), mapper)) {
                        replacements.put(statement, null);
                    } else if (usesVariable(statement, variable)) {
                        return block;
                    }
                }
                if (mutations == 0) {
                    return block;
                }
                return block.withStatements(ListUtils.map(block.getStatements(),
                        s -> replacements.containsKey(s) ? replacements.get(s) : s));
            }

            /**
             * The {@code getSerializationConfig()} or {@code getDeserializationConfig()} call that initializes a single
             * local config variable, or null.
             */
            private J.@Nullable MethodInvocation localConfig(J.VariableDeclarations declarations) {
                if (declarations.getVariables().size() != 1) {
                    return null;
                }
                Expression initializer = declarations.getVariables().get(0).getInitializer();
                if (initializer instanceof J.MethodInvocation &&
                    (GET_SERIALIZATION_CONFIG.matches((J.MethodInvocation) initializer) ||
                     GET_DESERIALIZATION_CONFIG.matches((J.MethodInvocation) initializer))) {
                    return (J.MethodInvocation) initializer;
                }
                return null;
            }

            private boolean isVariable(@Nullable Expression expression, J.VariableDeclarations.NamedVariable variable) {
                return expression instanceof J.Identifier &&
                       ((J.Identifier) expression).getSimpleName().equals(variable.getSimpleName()) &&
                       (((J.Identifier) expression).getFieldType() == null || variable.getVariableType() == null ||
                        ((J.Identifier) expression).getFieldType().equals(variable.getVariableType()));
            }

            private boolean usesVariable(Object tree, J.VariableDeclarations.NamedVariable variable) {
                AtomicBoolean found = new AtomicBoolean();
                JavaIsoVisitor<AtomicBoolean> finder = new JavaIsoVisitor<AtomicBoolean>() {
                    @Override
                    public J.Identifier visitIdentifier(J.Identifier identifier, AtomicBoolean f) {
                        if (isVariable(identifier, variable)) {
                            f.set(true);
                        }
                        return identifier;
                    }
                };
                if (tree instanceof Collection) {
                    for (Object t : (Collection<?>) tree) {
                        finder.visit((Tree) t, found);
                    }
                } else {
                    finder.visit((Tree) tree, found);
                }
                return found.get();
            }

            private boolean sameMapper(@Nullable Expression a, @Nullable Expression b) {
                if (a == null || b == null) {
                    return a == b;
                }
                return SemanticallyEqual.areEqual(a, b);
            }
        });
    }

    private static @Nullable Mutator mutatorOf(J.MethodInvocation m) {
        for (Mutator mutator : MUTATORS) {
            if (mutator.matcher.matches(m)) {
                return mutator;
            }
        }
        return null;
    }

    /**
     * The {@code getSerializationConfig()} or {@code getDeserializationConfig()} call that gives the config, when it is
     * one of the given kind.
     */
    private static J.@Nullable MethodInvocation configCall(@Nullable Expression select, Mutator mutator) {
        if (select instanceof J.MethodInvocation) {
            J.MethodInvocation call = (J.MethodInvocation) select;
            if ((mutator.isOf(SERIALIZATION_CONFIG) && GET_SERIALIZATION_CONFIG.matches(call)) ||
                (mutator.isOf(DESERIALIZATION_CONFIG) && GET_DESERIALIZATION_CONFIG.matches(call))) {
                return call;
            }
        }
        return null;
    }

    /**
     * The simple name of the config the call is on, which for a mutator both configs share is the select's type.
     */
    private static String configName(J.MethodInvocation m, Mutator mutator) {
        if (MAPPER_CONFIG.equals(mutator.config) && m.getSelect() != null) {
            JavaType.FullyQualified selectType = TypeUtils.asFullyQualified(m.getSelect().getType());
            if (selectType != null && selectType.getFullyQualifiedName().startsWith("org.codehaus.jackson.map.")) {
                return selectType.getClassName();
            }
        }
        return simpleName(mutator.config);
    }

    /**
     * The call made on the mapper in place of the call on its config, or null when Jackson 1's {@code ObjectMapper} has
     * no such method for these arguments.
     */
    private static J.@Nullable MethodInvocation onMapper(J.MethodInvocation call, Mutator mutator, @Nullable Expression mapper,
                                                         JavaType.@Nullable Method configMethod, boolean serialization,
                                                         Cursor cursor, ExecutionContext ctx) {
        if (!mutator.rewritable || mutator.firstArgument == null || call.getArguments().isEmpty() ||
            !TypeUtils.isAssignableTo(mutator.firstArgument, call.getArguments().get(0).getType())) {
            return null;
        }
        JavaType.FullyQualified objectMapper = objectMapperType(configMethod);
        if (objectMapper == null) {
            return null;
        }
        if (mutator.withMethod != null) {
            return onOneConfig(call, mutator.withMethod, mutator.firstArgument, mapper, serialization, cursor, ctx);
        }
        JavaType.Method methodType = null;
        for (JavaType.Method candidate : objectMapper.getMethods()) {
            if (candidate.getName().equals(mutator.mapperMethod) &&
                candidate.getParameterTypes().size() == call.getArguments().size() &&
                acceptsFirst(candidate.getParameterTypes().get(0), mutator.firstArgument)) {
                methodType = candidate;
                break;
            }
        }
        if (methodType == null && mutator.jackson2Only && call.getMethodType() != null) {
            // Jackson 2's ObjectMapper takes the same parameters and returns the mapper; moving the types makes it Jackson 2's
            methodType = call.getMethodType()
                    .withName(mutator.mapperMethod)
                    .withFlags(Collections.singleton(Flag.Public))
                    .withDeclaringType(objectMapper)
                    .withReturnType(objectMapper);
        }
        if (methodType == null) {
            return null;
        }
        J.MethodInvocation onMapper = call.withMethodType(methodType)
                .withName(call.getName().withSimpleName(mutator.mapperMethod).withType(methodType));
        if (mapper == null) {
            return onMapper.withSelect(null);
        }
        return onMapper.withSelect(mapper.withPrefix(call.getSelect() == null ? mapper.getPrefix() : call.getSelect().getPrefix()));
    }

    /**
     * {@code mapper.setSerializationConfig(mapper.getSerializationConfig().withX(argument))}, or the same for the
     * deserialization config, which keeps the change to the config it was made on. Null where the mapper is an
     * expression that may not give the same mapper when evaluated twice.
     */
    private static J.@Nullable MethodInvocation onOneConfig(J.MethodInvocation call, String withMethod, String argumentType,
                                                            @Nullable Expression mapper, boolean serialization,
                                                            Cursor cursor, ExecutionContext ctx) {
        String config = serialization ? "SerializationConfig" : "DeserializationConfig";
        String change = "get" + config + "()." + withMethod + "(#{any(" + argumentType + ")})";
        JavaParser.Builder<?, ?> parser = JavaParser.fromJavaVersion()
                .classpathFromResources(ctx, "jackson-core-asl", "jackson-mapper-asl");
        J.MethodInvocation set;
        if (mapper == null) {
            set = JavaTemplate.builder("set" + config + "(" + change + ")")
                    .contextSensitive()
                    .javaParser(parser)
                    .build()
                    .apply(cursor, call.getCoordinates().replace(), call.getArguments().get(0));
        } else if (isStable(mapper)) {
            set = JavaTemplate.builder("#{any(" + OBJECT_MAPPER + ")}.set" + config + "(#{any(" + OBJECT_MAPPER + ")}." + change + ")")
                    .javaParser(parser)
                    .build()
                    .apply(cursor, call.getCoordinates().replace(), mapper, mapper.withId(Tree.randomId()),
                            call.getArguments().get(0));
        } else {
            return null;
        }
        return set.withPrefix(call.getPrefix());
    }

    /**
     * Whether evaluating the expression twice gives the same object: a variable, a field, or a field of either.
     */
    private static boolean isStable(Expression expression) {
        if (expression instanceof J.Identifier) {
            return true;
        }
        if (expression instanceof J.FieldAccess) {
            return isStable(((J.FieldAccess) expression).getTarget());
        }
        return false;
    }

    private static boolean acceptsFirst(JavaType parameter, @Nullable String type) {
        if (parameter instanceof JavaType.Array) {
            parameter = ((JavaType.Array) parameter).getElemType();
        }
        return TypeUtils.isOfClassType(parameter, type);
    }

    /**
     * Jackson 1's {@code ObjectMapper} type, from the type that declares the {@code getSerializationConfig()} or
     * {@code getDeserializationConfig()} call, which also covers a call on the implicit {@code this} of a subclass.
     */
    private static JavaType.@Nullable FullyQualified objectMapperType(JavaType.@Nullable Method configMethod) {
        JavaType.FullyQualified type = configMethod == null ? null : configMethod.getDeclaringType();
        while (type != null) {
            if (OBJECT_MAPPER.equals(type.getFullyQualifiedName())) {
                return type;
            }
            type = type.getSupertype();
        }
        return null;
    }

    private static String simpleName(String fullyQualifiedName) {
        return fullyQualifiedName.substring(fullyQualifiedName.lastIndexOf('.') + 1);
    }

    private static String mapperArguments(Mutator mutator) {
        switch (mutator.mapperMethod) {
            case "configure":
                return SERIALIZATION_CONFIG.equals(mutator.config) ? "SerializationFeature, boolean" : "DeserializationFeature, boolean";
            case "enable":
            case "disable":
                return SERIALIZATION_CONFIG.equals(mutator.config) ? "SerializationFeature" : "DeserializationFeature";
            case "setDateFormat":
                return "DateFormat";
            case "setSerializationInclusion":
                return "JsonInclude.Include";
            case "addHandler":
                return "DeserializationProblemHandler";
            case "addMixIn":
                return "Class<?>, Class<?>";
            case "setMixIns":
                return "Map<Class<?>, Class<?>>";
            case "setAnnotationIntrospector":
                return "AnnotationIntrospector";
            default:
                return "";
        }
    }
}
