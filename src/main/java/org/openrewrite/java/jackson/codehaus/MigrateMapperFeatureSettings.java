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
import org.openrewrite.ExecutionContext;
import org.openrewrite.Preconditions;
import org.openrewrite.Recipe;
import org.openrewrite.Tree;
import org.openrewrite.TreeVisitor;
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.JavaParser;
import org.openrewrite.java.JavaTemplate;
import org.openrewrite.java.MethodMatcher;
import org.openrewrite.java.search.UsesType;
import org.openrewrite.java.tree.Expression;
import org.openrewrite.java.tree.J;
import org.openrewrite.java.tree.JavaType;
import org.openrewrite.java.tree.TypeUtils;
import org.openrewrite.marker.SearchResult;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Jackson 2 moved some of the features of Jackson 1's {@code SerializationConfig.Feature} and
 * {@code DeserializationConfig.Feature}, such as {@code AUTO_DETECT_FIELDS}, to {@code MapperFeature}, where
 * {@code ObjectMapper.configure}, {@code enable} and {@code disable} apply them to serialization and deserialization
 * alike, and are deprecated. Where Jackson 1 set such a feature on the mapper for one direction, this sets it on that
 * direction's config alone, with {@code mapper.setSerializationConfig(mapper.getSerializationConfig().with(feature))},
 * which Jackson 2's {@code setConfig} and {@code with(MapperFeature...)} carry on. Jackson 2 has no
 * {@code WRITE_NULL_PROPERTIES}, so setting it becomes the serialization inclusion that has the same effect. Runs
 * before the types move to Jackson 2, while the calls still resolve to the Jackson 1 types.
 */
public class MigrateMapperFeatureSettings extends Recipe {

    private static final String OBJECT_MAPPER = "org.codehaus.jackson.map.ObjectMapper";
    private static final String SERIALIZATION_FEATURE = "org.codehaus.jackson.map.SerializationConfig$Feature";
    private static final String DESERIALIZATION_FEATURE = "org.codehaus.jackson.map.DeserializationConfig$Feature";
    private static final String WRITE_NULL_PROPERTIES = "WRITE_NULL_PROPERTIES";

    private static final MethodMatcher CONFIGURE = new MethodMatcher(OBJECT_MAPPER + " configure(..)", true);
    private static final MethodMatcher ENABLE = new MethodMatcher(OBJECT_MAPPER + " enable(..)", true);
    private static final MethodMatcher DISABLE = new MethodMatcher(OBJECT_MAPPER + " disable(..)", true);

    /**
     * The features of Jackson 1's {@code SerializationConfig.Feature} and {@code DeserializationConfig.Feature} that
     * Jackson 2's {@code MapperFeature} holds, as the type migration moves them.
     */
    static final Set<String> MAPPER_FEATURES = new HashSet<>(Arrays.asList(
            "AUTO_DETECT_CREATORS", "AUTO_DETECT_FIELDS", "AUTO_DETECT_GETTERS", "AUTO_DETECT_IS_GETTERS",
            "AUTO_DETECT_SETTERS", "CAN_OVERRIDE_ACCESS_MODIFIERS", "DEFAULT_VIEW_INCLUSION",
            "REQUIRE_SETTERS_FOR_GETTERS", "SORT_PROPERTIES_ALPHABETICALLY", "USE_ANNOTATIONS",
            "USE_GETTERS_AS_SETTERS", "USE_STATIC_TYPING"));

    @Getter
    final String displayName = "Keep Jackson Codehaus (legacy) mapper features to the direction they were set for";

    @Getter
    final String description = "Jackson 2 moved features such as `AUTO_DETECT_FIELDS` from `SerializationConfig.Feature` " +
                               "and `DeserializationConfig.Feature` to `MapperFeature`, which `ObjectMapper.configure`, " +
                               "`enable` and `disable` apply to serialization and deserialization alike. Rewrites " +
                               "`mapper.configure(DeserializationConfig.Feature.AUTO_DETECT_FIELDS, false)` to " +
                               "`mapper.setDeserializationConfig(mapper.getDeserializationConfig().without(...))`, which " +
                               "becomes `mapper.setConfig(mapper.getDeserializationConfig().without(MapperFeature.AUTO_DETECT_FIELDS))`, " +
                               "and `WRITE_NULL_PROPERTIES`, which Jackson 2 doesn't have, to `setSerializationInclusion`. " +
                               "Marks what it can't rewrite.";

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return Preconditions.check(
                Preconditions.or(new UsesType<>(SERIALIZATION_FEATURE, false), new UsesType<>(DESERIALIZATION_FEATURE, false)),
                new JavaIsoVisitor<ExecutionContext>() {
                    @Override
                    public J.MethodInvocation visitMethodInvocation(J.MethodInvocation method, ExecutionContext ctx) {
                        J.MethodInvocation m = super.visitMethodInvocation(method, ctx);
                        if (!isFeatureSetting(m)) {
                            return m;
                        }
                        boolean serialization = TypeUtils.isOfClassType(m.getArguments().get(0).getType(), SERIALIZATION_FEATURE);
                        List<Expression> features = CONFIGURE.matches(m) ?
                                m.getArguments().subList(0, 1) : m.getArguments();
                        int mapperFeatures = 0;
                        boolean writeNullProperties = false;
                        for (Expression feature : features) {
                            String name = constantName(feature);
                            if (name == null) {
                                return m;
                            }
                            if (MAPPER_FEATURES.contains(name)) {
                                mapperFeatures++;
                            } else if (serialization && WRITE_NULL_PROPERTIES.equals(name)) {
                                writeNullProperties = true;
                            }
                        }
                        Boolean state = CONFIGURE.matches(m) ? booleanLiteral(m.getArguments().get(1)) :
                                Boolean.valueOf(ENABLE.matches(m));
                        Expression mapper = m.getSelect();
                        boolean stable = mapper == null || isStable(mapper);
                        if (writeNullProperties) {
                            if (features.size() == 1) {
                                return setSerializationInclusion(m, state, ctx);
                            }
                            return SearchResult.found(m, "Jackson 2 has no WRITE_NULL_PROPERTIES: call " +
                                                         "ObjectMapper.setSerializationInclusion(JsonInclude.Include.NON_NULL) " +
                                                         "to leave out null properties, or JsonInclude.Include.ALWAYS to write them");
                        }
                        if (mapperFeatures == 0) {
                            return m;
                        }
                        String config = serialization ? "SerializationConfig" : "DeserializationConfig";
                        if (mapperFeatures == features.size() && stable && (state != null || CONFIGURE.matches(m))) {
                            return onOneConfig(m, config, features, state, ctx);
                        }
                        return SearchResult.found(m, "In Jackson 2 this is a MapperFeature, which ObjectMapper applies to " +
                                                     "serialization and deserialization alike: to keep it to " +
                                                     (serialization ? "serialization" : "deserialization") +
                                                     ", call mapper.setConfig(mapper.get" + config +
                                                     "().with(MapperFeature...)) or without(MapperFeature...)");
                    }

                    /**
                     * The mapper is evaluated once either way, so it needn't be stable. A state known only when it
                     * runs picks the inclusion with a conditional.
                     */
                    private J.MethodInvocation setSerializationInclusion(J.MethodInvocation m, @Nullable Boolean state, ExecutionContext ctx) {
                        String inclusion = state == null ?
                                "#{any(boolean)} ? JsonSerialize.Inclusion.ALWAYS : JsonSerialize.Inclusion.NON_NULL" :
                                "JsonSerialize.Inclusion." + (state ? "ALWAYS" : "NON_NULL");
                        String call = "setSerializationInclusion(" + inclusion + ")";
                        JavaTemplate.Builder template = m.getSelect() == null ?
                                JavaTemplate.builder(call).contextSensitive() :
                                JavaTemplate.builder("#{any(" + OBJECT_MAPPER + ")}." + call);
                        List<Object> arguments = new ArrayList<>();
                        if (m.getSelect() != null) {
                            arguments.add(m.getSelect());
                        }
                        if (state == null) {
                            arguments.add(m.getArguments().get(1));
                        }
                        maybeAddImport("org.codehaus.jackson.map.annotate.JsonSerialize");
                        maybeRemoveImport("org.codehaus.jackson.map.SerializationConfig");
                        maybeRemoveImport("org.codehaus.jackson.map.SerializationConfig.Feature");
                        J.MethodInvocation set = template
                                .imports("org.codehaus.jackson.map.annotate.JsonSerialize")
                                .javaParser(jackson1(ctx))
                                .build()
                                .apply(getCursor(), m.getCoordinates().replace(), arguments.toArray());
                        return set.withPrefix(m.getPrefix());
                    }

                    private J.MethodInvocation onOneConfig(J.MethodInvocation m, String config, List<Expression> features,
                                                           @Nullable Boolean state, ExecutionContext ctx) {
                        String featureType = "org.codehaus.jackson.map." + config + ".Feature";
                        StringBuilder placeholders = new StringBuilder();
                        for (int i = 0; i < features.size(); i++) {
                            placeholders.append(i == 0 ? "" : ", ").append("#{any(").append(featureType).append(")}");
                        }
                        String receiver = m.getSelect() == null ? "" : "#{any(" + OBJECT_MAPPER + ")}.";
                        String change;
                        List<Object> arguments = new ArrayList<>();
                        if (m.getSelect() != null) {
                            arguments.add(m.getSelect());
                        }
                        if (state != null) {
                            change = receiver + "get" + config + "()." + (state ? "with" : "without") + "(" + placeholders + ")";
                            if (m.getSelect() != null) {
                                arguments.add(m.getSelect().withId(Tree.randomId()));
                            }
                            arguments.addAll(features);
                        } else {
                            // configure(feature, enabled) with a state known only when it runs
                            change = "#{any(boolean)} ? " + receiver + "get" + config + "().with(" + placeholders + ") : " +
                                     receiver + "get" + config + "().without(" + placeholders + ")";
                            arguments.add(m.getArguments().get(1));
                            if (m.getSelect() != null) {
                                arguments.add(m.getSelect().withId(Tree.randomId()));
                            }
                            arguments.addAll(features);
                            if (m.getSelect() != null) {
                                arguments.add(m.getSelect().withId(Tree.randomId()));
                            }
                            for (Expression feature : features) {
                                arguments.add(feature.withId(Tree.randomId()));
                            }
                        }
                        JavaTemplate.Builder template = JavaTemplate.builder(receiver + "set" + config + "(" + change + ")");
                        if (m.getSelect() == null) {
                            template = template.contextSensitive();
                        }
                        J.MethodInvocation set = template
                                .javaParser(jackson1(ctx))
                                .build()
                                .apply(getCursor(), m.getCoordinates().replace(), arguments.toArray());
                        return set.withPrefix(m.getPrefix());
                    }

                    @Override
                    public J.FieldAccess visitFieldAccess(J.FieldAccess fieldAccess, ExecutionContext ctx) {
                        J.FieldAccess f = super.visitFieldAccess(fieldAccess, ctx);
                        return isWriteNullProperties(f, f.getSimpleName()) ? markWriteNullProperties(f) : f;
                    }

                    @Override
                    public J.Identifier visitIdentifier(J.Identifier identifier, ExecutionContext ctx) {
                        J.Identifier i = super.visitIdentifier(identifier, ctx);
                        if (getCursor().getParentTreeCursor().getValue() instanceof J.FieldAccess &&
                            ((J.FieldAccess) getCursor().getParentTreeCursor().getValue()).getName() == identifier) {
                            return i;
                        }
                        return isWriteNullProperties(i, i.getSimpleName()) ? markWriteNullProperties(i) : i;
                    }

                    /**
                     * Whether the tree refers to {@code WRITE_NULL_PROPERTIES} other than as the feature that a
                     * {@code configure}, {@code enable} or {@code disable} of the mapper sets, which
                     * {@link #visitMethodInvocation} rewrites or marks.
                     */
                    private boolean isWriteNullProperties(Expression expression, String name) {
                        if (!WRITE_NULL_PROPERTIES.equals(name) || !TypeUtils.isOfClassType(expression.getType(), SERIALIZATION_FEATURE)) {
                            return false;
                        }
                        Object parent = getCursor().getParentTreeCursor().getValue();
                        return !(parent instanceof J.MethodInvocation && isFeatureSetting((J.MethodInvocation) parent));
                    }

                    private <T extends J> T markWriteNullProperties(T tree) {
                        return SearchResult.found(tree, "Jackson 2 has no WRITE_NULL_PROPERTIES: leave out null properties " +
                                                        "with ObjectMapper.setSerializationInclusion(JsonInclude.Include.NON_NULL)");
                    }
                });
    }

    private static boolean isFeatureSetting(J.MethodInvocation m) {
        if (!(CONFIGURE.matches(m) || ENABLE.matches(m) || DISABLE.matches(m)) || m.getArguments().isEmpty()) {
            return false;
        }
        JavaType first = m.getArguments().get(0).getType();
        return TypeUtils.isOfClassType(first, SERIALIZATION_FEATURE) || TypeUtils.isOfClassType(first, DESERIALIZATION_FEATURE);
    }

    /**
     * The name of the enum constant the expression refers to, or null where it isn't a constant.
     */
    private static @Nullable String constantName(Expression expression) {
        JavaType.Variable field = null;
        if (expression instanceof J.FieldAccess) {
            field = ((J.FieldAccess) expression).getName().getFieldType();
        } else if (expression instanceof J.Identifier) {
            field = ((J.Identifier) expression).getFieldType();
        }
        if (field == null || !(TypeUtils.isOfClassType(field.getOwner(), SERIALIZATION_FEATURE) ||
                               TypeUtils.isOfClassType(field.getOwner(), DESERIALIZATION_FEATURE))) {
            return null;
        }
        return field.getName();
    }

    private static @Nullable Boolean booleanLiteral(Expression expression) {
        if (expression instanceof J.Literal && ((J.Literal) expression).getValue() instanceof Boolean) {
            return (Boolean) ((J.Literal) expression).getValue();
        }
        return null;
    }

    /**
     * Whether evaluating the expression again gives the same object: a variable, a field, or a field of either.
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

    private static JavaParser.Builder<?, ?> jackson1(ExecutionContext ctx) {
        return JavaParser.fromJavaVersion().classpathFromResources(ctx, "jackson-core-asl", "jackson-mapper-asl");
    }
}
