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
import org.openrewrite.java.JavaParser;
import org.openrewrite.java.JavaTemplate;
import org.openrewrite.java.JavaVisitor;
import org.openrewrite.java.search.UsesType;
import org.openrewrite.java.tree.*;

import java.util.Set;

import static java.util.Collections.emptyList;
import static java.util.Collections.singleton;
import static org.openrewrite.java.jackson.JacksonMappers.isBareConstruction;
import static org.openrewrite.java.jackson.JacksonMappers.withOriginalSelect;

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
        return Preconditions.check(new UsesType<>("tools.jackson..*Mapper", true), new JavaVisitor<ExecutionContext>() {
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
                    if (m.getSelect() == null) {
                        String mapper = factory.getDeclaringType().getFullyQualifiedName();
                        maybeRemoveImport(mapper + ".builder");
                        maybeAddImport(mapper, BUILDER_WITH_JACKSON_2_DEFAULTS);
                    }
                    JavaType.Method withDefaults = factory.withName(BUILDER_WITH_JACKSON_2_DEFAULTS);
                    return m.withName(m.getName().withSimpleName(BUILDER_WITH_JACKSON_2_DEFAULTS).withType(withDefaults))
                            .withMethodType(withDefaults);
                }
                // In a chain spread over several lines, put the new call on a line of its own
                Object parent = getCursor().getParentTreeCursor().getValue();
                Space beforeCall = parent instanceof J.MethodInvocation && ((J.MethodInvocation) parent).getSelect() == method ?
                        Space.build(((J.MethodInvocation) parent).getPadding().getSelect().getAfter().getLastWhitespace(), emptyList()) :
                        Space.EMPTY;
                return configureForJackson2(m, beforeCall, builder, ctx);
            }

            @Override
            public J visitNewClass(J.NewClass newClass, ExecutionContext ctx) {
                J j = super.visitNewClass(newClass, ctx);
                if (!(j instanceof J.NewClass)) {
                    return j;
                }
                J.NewClass nc = (J.NewClass) j;
                JavaType.FullyQualified mapper = TypeUtils.asFullyQualified(nc.getType());
                if (mapper == null || nc.getEnclosing() != null || !isMapper(mapper) || !isBareConstruction(nc)) {
                    return nc;
                }
                String fqn = mapper.getFullyQualifiedName();
                if (OBJECT_MAPPER.equals(fqn) || JSON_MAPPER.equals(fqn)) {
                    maybeRemoveImport(OBJECT_MAPPER);
                    maybeAddImport(JSON_MAPPER);
                    return JavaTemplate.builder("JsonMapper." + BUILDER_WITH_JACKSON_2_DEFAULTS + "().build()")
                            .imports(JSON_MAPPER)
                            .javaParser(jackson3Parser(ctx))
                            .build()
                            .apply(getCursor(), nc.getCoordinates().replace());
                }
                String builder = hasBuilderWithJackson2Defaults(mapper) ?
                        BUILDER_WITH_JACKSON_2_DEFAULTS + "()" :
                        "builder()." + CONFIGURE_FOR_JACKSON_2 + "()";
                return JavaTemplate.builder(nc.getClazz().printTrimmed(getCursor()) + "." + builder + ".build()")
                        .imports(fqn)
                        .javaParser(jackson3Parser(ctx).dependsOn(formatMapperStub(mapper)))
                        .build()
                        .apply(getCursor(), nc.getCoordinates().replace());
            }

            private J.MethodInvocation configureForJackson2(J.MethodInvocation create, Space beforeCall,
                                                            JavaType.FullyQualified builder, ExecutionContext ctx) {
                J.MethodInvocation configured = JavaTemplate.builder("#{any(" + JSON_MAPPER + ".Builder)}." + CONFIGURE_FOR_JACKSON_2 + "()")
                        .javaParser(jackson3Parser(ctx))
                        .build()
                        .apply(getCursor(), create.getCoordinates().replace(), create);
                JavaType.Method type = configured.getMethodType();
                return withOriginalSelect(configured, create, beforeCall)
                        .withMethodType(type == null ? null : type.withReturnType(builder));
            }
        });
    }

    private static JavaParser.Builder<?, ?> jackson3Parser(ExecutionContext ctx) {
        return JavaParser.fromJavaVersion().classpathFromResources(ctx, "jackson-core-3", "jackson-databind-3");
    }

    // The template parser has no Jackson 3 jars of other formats, whose mappers all have the same factories
    private static String formatMapperStub(JavaType.FullyQualified mapper) {
        return String.format(
                "package %1$s;" +
                "public class %2$s extends " + OBJECT_MAPPER + " {" +
                "  public static Builder builder() { return null; }" +
                "  public static Builder " + BUILDER_WITH_JACKSON_2_DEFAULTS + "() { return null; }" +
                "  public static abstract class Builder extends " + MAPPER_BUILDER + "<%2$s, Builder> {" +
                "    protected Builder() { super((tools.jackson.databind.cfg.MapperBuilderState) null); }" +
                "    public %2$s build() { return null; }" +
                "  }" +
                "}", mapper.getPackageName(), mapper.getClassName());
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
        return OBJECT_MAPPER.equals(fqn) || JSON_MAPPER.equals(fqn) ||
               fqn.startsWith("tools.jackson.dataformat.") && fqn.endsWith("Mapper");
    }

    private static boolean isBuilderOf(JavaType.FullyQualified builder, JavaType.FullyQualified mapper) {
        return builder.getFullyQualifiedName().replace('$', '.').equals(mapper.getFullyQualifiedName() + ".Builder");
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
}
