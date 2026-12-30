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

import lombok.Getter;
import org.jspecify.annotations.Nullable;
import org.openrewrite.*;
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.JavaParser;
import org.openrewrite.java.JavaTemplate;
import org.openrewrite.java.JavaVisitor;
import org.openrewrite.java.search.UsesType;
import org.openrewrite.java.tree.*;
import org.openrewrite.marker.Markers;

import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static java.util.Collections.emptyList;
import static java.util.Collections.singleton;
import static java.util.Collections.singletonList;

public class UseJackson2Defaults extends Recipe {

    private static final String OBJECT_MAPPER = "tools.jackson.databind.ObjectMapper";
    private static final String JSON_MAPPER = "tools.jackson.databind.json.JsonMapper";
    private static final String XML_MAPPER = "tools.jackson.dataformat.xml.XmlMapper";
    private static final String MAPPER_BUILDER = "tools.jackson.databind.cfg.MapperBuilder";
    private static final String CONFIGURE_FOR_JACKSON_2 = "configureForJackson2";
    private static final String BUILDER_WITH_JACKSON_2_DEFAULTS = "builderWithJackson2Defaults";

    @Getter
    final String displayName = "Keep the Jackson 2 defaults on Jackson 3 mappers";

    @Getter
    final String description = "Jackson 3 changed the defaults of many features, such as sorting properties " +
            "alphabetically, writing enums with `toString()`, writing dates as ISO-8601 strings and no longer failing " +
            "on unknown properties. This recipe creates JSON and XML mappers with `builderWithJackson2Defaults()`, which " +
            "also keeps the defaults of their streams, and calls `configureForJackson2()` on other builders created in " +
            "the source, such as `CBORMapper.builder()`. Features the code configures explicitly still take precedence. " +
            "A mapper created with `new ObjectMapper()` or `new JsonMapper()`, or another mapper's no-argument " +
            "constructor, is built with such a builder instead. Mappers created with " +
            "arguments, subclasses of mappers, `rebuild()`, and builders received from elsewhere, such as the one Spring " +
            "Boot customizes, are left alone. Only Java sources are changed.";

    @Getter
    final Set<String> tags = singleton("jackson-3");

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return Preconditions.check(new UsesType<>("tools.jackson..*", false), new JavaVisitor<ExecutionContext>() {

            private JavaType.@Nullable Method configureForJackson2;

            @Override
            public boolean isAcceptable(SourceFile sourceFile, ExecutionContext ctx) {
                // The builder chains are written in Java syntax
                return sourceFile instanceof J.CompilationUnit;
            }

            @Override
            public J visitMethodInvocation(J.MethodInvocation method, ExecutionContext ctx) {
                J j = super.visitMethodInvocation(method, ctx);
                if (!(j instanceof J.MethodInvocation)) {
                    return j;
                }
                J.MethodInvocation m = (J.MethodInvocation) j;
                JavaType.FullyQualified builder = mapperBuilderCreatedBy(m);
                if (builder == null || isConfiguredForJackson2(getCursor())) {
                    return m;
                }
                JavaType.Method factory = m.getMethodType();
                if (factory != null && "builder".equals(factory.getName()) && factory.getParameterTypes().isEmpty() &&
                    hasBuilderWithJackson2Defaults(factory.getDeclaringType())) {
                    JavaType.Method withDefaults = factory.withName(BUILDER_WITH_JACKSON_2_DEFAULTS);
                    return m.withName(m.getName().withSimpleName(BUILDER_WITH_JACKSON_2_DEFAULTS).withType(withDefaults))
                            .withMethodType(withDefaults);
                }
                // In a chain spread over several lines, put the new call on a line of its own
                Object parent = getCursor().getParentTreeCursor().getValue();
                Space after = parent instanceof J.MethodInvocation && ((J.MethodInvocation) parent).getSelect() == method ?
                        Space.build(((J.MethodInvocation) parent).getPadding().getSelect().getAfter().getLastWhitespace(), emptyList()) :
                        Space.EMPTY;
                return configureForJackson2(m, after, builder, ctx);
            }

            @Override
            public J visitNewClass(J.NewClass newClass, ExecutionContext ctx) {
                J j = super.visitNewClass(newClass, ctx);
                if (!(j instanceof J.NewClass)) {
                    return j;
                }
                J.NewClass nc = (J.NewClass) j;
                JavaType.FullyQualified mapper = TypeUtils.asFullyQualified(nc.getType());
                if (mapper == null || nc.getBody() != null || nc.getEnclosing() != null || !isMapper(mapper) ||
                    nc.getArguments().stream().anyMatch(arg -> !(arg instanceof J.Empty))) {
                    return nc;
                }
                String fqn = mapper.getFullyQualifiedName();
                if (OBJECT_MAPPER.equals(fqn) || JSON_MAPPER.equals(fqn)) {
                    maybeRemoveImport(OBJECT_MAPPER);
                    maybeAddImport(JSON_MAPPER);
                    return JavaTemplate.builder("JsonMapper." + BUILDER_WITH_JACKSON_2_DEFAULTS + "().build()")
                            .imports(JSON_MAPPER)
                            .javaParser(JavaParser.fromJavaVersion().classpathFromResources(ctx, "jackson-core-3", "jackson-databind-3"))
                            .build()
                            .apply(getCursor(), nc.getCoordinates().replace());
                }
                // The template parser has no Jackson 3 jars of other formats, so build the chain from the mapper's own types
                if (!(nc.getClazz() instanceof J.Identifier || nc.getClazz() instanceof J.FieldAccess)) {
                    return nc;
                }
                boolean withDefaults = hasBuilderWithJackson2Defaults(mapper);
                JavaType.Method factory = builderFactory(withDefaults ? BUILDER_WITH_JACKSON_2_DEFAULTS : "builder", mapper);
                JavaType.FullyQualified builder = (JavaType.FullyQualified) factory.getReturnType();
                J.MethodInvocation create = invocation(Space.EMPTY, ((Expression) nc.getClazz()).withPrefix(Space.EMPTY),
                        Space.EMPTY, factory);
                return invocation(nc.getPrefix(), withDefaults ? create : configureForJackson2(create, Space.EMPTY, builder, ctx),
                        Space.EMPTY, builderMethod("build", builder, mapper, ctx));
            }

            private J.MethodInvocation configureForJackson2(J.MethodInvocation create, Space after,
                                                            JavaType.FullyQualified builder, ExecutionContext ctx) {
                return invocation(create.getPrefix(), create.withPrefix(Space.EMPTY), after,
                        builderMethod(CONFIGURE_FOR_JACKSON_2, builder, builder, ctx));
            }

            // A no-argument method of the builder as the parser types it: as the builder's own class declares it, such
            // as `build()`, or else, for `configureForJackson2()`, as `MapperBuilder` declares it, which differs only in
            // its return type from one builder to another. Builders whose types are those of Jackson 2, renamed by the
            // migration, have no `configureForJackson2()`, so that type comes from Jackson 3 itself.
            private JavaType.Method builderMethod(String name, JavaType.FullyQualified builder, JavaType returnType,
                                                  ExecutionContext ctx) {
                for (JavaType.FullyQualified type = builder;
                     type != null && !MAPPER_BUILDER.equals(type.getFullyQualifiedName());
                     type = type.getSupertype()) {
                    for (JavaType.Method m : type.getMethods()) {
                        if (name.equals(m.getName()) && m.getParameterTypes().isEmpty() && !m.hasFlags(Flag.Static)) {
                            return m.withReturnType(returnType);
                        }
                    }
                }
                if (CONFIGURE_FOR_JACKSON_2.equals(name)) {
                    if (configureForJackson2 == null) {
                        configureForJackson2 = parseConfigureForJackson2(ctx);
                    }
                    if (configureForJackson2 != null) {
                        return configureForJackson2.withReturnType(returnType);
                    }
                }
                return new JavaType.Method(null, Flag.Public.getBitMask(), builder, name, returnType,
                        emptyList(), emptyList(), emptyList(), emptyList(), null, null);
            }
        });
    }

    // The builder a static factory of a Jackson 3 mapper, such as `JsonMapper.builder()`, creates
    private static JavaType.@Nullable FullyQualified mapperBuilderCreatedBy(J.MethodInvocation method) {
        JavaType.Method type = method.getMethodType();
        if (type == null || !type.hasFlags(Flag.Static) || BUILDER_WITH_JACKSON_2_DEFAULTS.equals(type.getName()) ||
            !isMapper(type.getDeclaringType())) {
            return null;
        }
        JavaType.FullyQualified builder = TypeUtils.asFullyQualified(type.getReturnType());
        return builder != null && isBuilderOf(builder, type.getDeclaringType()) ? builder : null;
    }

    // The types the migration renames from Jackson 2 have no supertypes, so their names tell what they are
    private static boolean isMapper(JavaType.FullyQualified type) {
        String fqn = type.getFullyQualifiedName();
        return fqn.startsWith("tools.jackson.") &&
               (TypeUtils.isAssignableTo(OBJECT_MAPPER, type) || JSON_MAPPER.equals(fqn) ||
                fqn.startsWith("tools.jackson.dataformat.") && fqn.endsWith("Mapper"));
    }

    private static boolean isBuilderOf(JavaType.FullyQualified builder, JavaType.FullyQualified mapper) {
        return TypeUtils.isAssignableTo(MAPPER_BUILDER, builder) ||
               builder.getFullyQualifiedName().replace('$', '.').equals(mapper.getFullyQualifiedName().replace('$', '.') + ".Builder");
    }

    // Only `JsonMapper` and `XmlMapper` have this factory, which also resets the defaults of the stream they write
    private static boolean hasBuilderWithJackson2Defaults(JavaType.FullyQualified mapper) {
        return JSON_MAPPER.equals(mapper.getFullyQualifiedName()) || XML_MAPPER.equals(mapper.getFullyQualifiedName());
    }

    private static boolean isConfiguredForJackson2(Cursor cursor) {
        Cursor call = cursor;
        Cursor parent = call.getParentTreeCursor();
        while (parent.getValue() instanceof J.MethodInvocation &&
               ((J.MethodInvocation) parent.getValue()).getSelect() == call.getValue()) {
            if (CONFIGURE_FOR_JACKSON_2.equals(((J.MethodInvocation) parent.getValue()).getSimpleName())) {
                return true;
            }
            call = parent;
            parent = call.getParentTreeCursor();
        }
        return false;
    }

    // The types the migration renames from Jackson 2 have no methods either, but every mapper has this factory
    private static JavaType.Method builderFactory(String name, JavaType.FullyQualified mapper) {
        for (JavaType.Method m : mapper.getMethods()) {
            JavaType.FullyQualified builder = TypeUtils.asFullyQualified(m.getReturnType());
            if (name.equals(m.getName()) && m.hasFlags(Flag.Static) && m.getParameterTypes().isEmpty() &&
                builder != null && isBuilderOf(builder, mapper)) {
                return m;
            }
        }
        return new JavaType.Method(null, Flag.Public.getBitMask() | Flag.Static.getBitMask(), mapper, name,
                JavaType.ShallowClass.build(mapper.getFullyQualifiedName() + "$Builder"),
                emptyList(), emptyList(), emptyList(), emptyList(), null, null);
    }

    private static J.MethodInvocation invocation(Space prefix, Expression select, Space after, JavaType.Method type) {
        return new J.MethodInvocation(
                Tree.randomId(),
                prefix,
                Markers.EMPTY,
                JRightPadded.build(select).withAfter(after),
                null,
                new J.Identifier(Tree.randomId(), Space.EMPTY, Markers.EMPTY, emptyList(), type.getName(), type, null),
                JContainer.build(singletonList(JRightPadded.build(new J.Empty(Tree.randomId(), Space.EMPTY, Markers.EMPTY)))),
                type);
    }

    private static JavaType.@Nullable Method parseConfigureForJackson2(ExecutionContext ctx) {
        AtomicReference<JavaType.Method> found = new AtomicReference<>();
        JavaParser.fromJavaVersion().classpathFromResources(ctx, "jackson-core-3", "jackson-databind-3").build()
                .parse(ctx, "class A { Object o = " + JSON_MAPPER + ".builder()." + CONFIGURE_FOR_JACKSON_2 + "(); }")
                .forEach(cu -> new JavaIsoVisitor<AtomicReference<JavaType.Method>>() {
                    @Override
                    public J.MethodInvocation visitMethodInvocation(J.MethodInvocation method, AtomicReference<JavaType.Method> ref) {
                        if (CONFIGURE_FOR_JACKSON_2.equals(method.getSimpleName())) {
                            ref.set(method.getMethodType());
                        }
                        return super.visitMethodInvocation(method, ref);
                    }
                }.visit(cu, found));
        return found.get();
    }
}
