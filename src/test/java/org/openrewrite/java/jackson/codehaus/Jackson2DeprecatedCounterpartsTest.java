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
package org.openrewrite.java.jackson.codehaus;

import org.junit.jupiter.api.Test;
import org.openrewrite.DocumentExample;
import org.openrewrite.InMemoryExecutionContext;
import org.openrewrite.Recipe;
import org.openrewrite.java.ChangeType;
import org.openrewrite.java.JavaParser;
import org.openrewrite.test.RecipeQualityValidation;
import org.openrewrite.test.RecipeQualityValidation.ParserTypes;
import org.openrewrite.test.RecipeSpec;
import org.openrewrite.test.RewriteTest;

import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.openrewrite.java.Assertions.java;

/**
 * The Jackson 1 types and methods whose Jackson 2 counterparts are deprecated, which the migration moves to the
 * replacements or leaves in place and marks, rather than moving the code to a deprecated API.
 */
class Jackson2DeprecatedCounterpartsTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec
          .recipeFromResources("org.openrewrite.java.jackson.CodehausToFasterXML")
          .parser(JavaParser.fromJavaVersion().classpathFromResources(new InMemoryExecutionContext(),
            "jackson-core-asl",
            "jackson-mapper-asl",
            "jackson-annotations-2",
            "jackson-core-2",
            "jackson-databind-2"));
    }

    @DocumentExample
    @Test
    void iso8601UtilsFormatToJavaTime() {
        rewriteRun(
          //language=java
          java(
            """
              import org.codehaus.jackson.map.util.ISO8601Utils;

              import java.util.Date;

              class Test {
                  String seconds(Date date) {
                      return ISO8601Utils.format(date);
                  }

                  String millis(Date date) {
                      return ISO8601Utils.format(date, true);
                  }

                  String noMillis(Date date) {
                      return ISO8601Utils.format(new Date(date.getTime() + 1000), false);
                  }
              }
              """,
            """
              import java.time.ZoneOffset;
              import java.time.format.DateTimeFormatter;
              import java.time.temporal.ChronoUnit;
              import java.util.Date;

              class Test {
                  String seconds(Date date) {
                      return date.toInstant().truncatedTo(ChronoUnit.SECONDS).toString();
                  }

                  String millis(Date date) {
                      return DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC).format(date.toInstant());
                  }

                  String noMillis(Date date) {
                      return new Date(date.getTime() + 1000).toInstant().truncatedTo(ChronoUnit.SECONDS).toString();
                  }
              }
              """
          )
        );
    }

    @Test
    void iso8601UtilsParseKeptAndMarked() {
        rewriteRun(
          //language=java
          java(
            """
              import org.codehaus.jackson.map.util.ISO8601Utils;

              import java.util.Date;
              import java.util.TimeZone;

              class Test {
                  Date parse(String text) {
                      return ISO8601Utils.parse(text);
                  }

                  String inZone(Date date, boolean millis) {
                      return ISO8601Utils.format(date, millis, TimeZone.getDefault());
                  }
              }
              """,
            """
              import org.codehaus.jackson.map.util.ISO8601Utils;

              import java.util.Date;
              import java.util.TimeZone;

              class Test {
                  Date parse(String text) {
                      return /*~~(Jackson 2 deprecated ISO8601Utils: format the date with java.time, as date.toInstant().toString() does in UTC, and parse it with com.fasterxml.jackson.databind.util.StdDateFormat or java.time, which throw other exceptions than the IllegalArgumentException of ISO8601Utils.parse)~~>*/ISO8601Utils.parse(text);
                  }

                  String inZone(Date date, boolean millis) {
                      return /*~~(Jackson 2 deprecated ISO8601Utils: format the date with java.time, as date.toInstant().toString() does in UTC, and parse it with com.fasterxml.jackson.databind.util.StdDateFormat or java.time, which throw other exceptions than the IllegalArgumentException of ISO8601Utils.parse)~~>*/ISO8601Utils.format(date, millis, TimeZone.getDefault());
                  }
              }
              """
          )
        );
    }

    @Test
    void iso8601DateFormatToStdDateFormat() {
        rewriteRun(
          //language=java
          java(
            """
              import org.codehaus.jackson.map.util.ISO8601DateFormat;

              import java.text.DateFormat;

              class Test {
                  DateFormat format() {
                      ISO8601DateFormat format = new ISO8601DateFormat();
                      return format;
                  }
              }
              """,
            """
              import com.fasterxml.jackson.databind.util.StdDateFormat;

              import java.text.DateFormat;

              class Test {
                  DateFormat format() {
                      StdDateFormat format = /*~~(The migration replaces ISO8601DateFormat by StdDateFormat, which Jackson 2 deprecated it for: StdDateFormat writes milliseconds and a +00:00 offset, as in 2001-07-04T12:08:56.000+00:00, where ISO8601DateFormat wrote 2001-07-04T12:08:56Z, and parses both: check what reads the dates it writes)~~>*/new StdDateFormat();
                      return format;
                  }
              }
              """
          )
        );
    }

    @Test
    void beanPropertyFilterToPropertyFilter() {
        rewriteRun(
          // ChangeMethodName keeps the void that Jackson 1's setFilters returns, where setFilterProvider returns the mapper
          spec -> spec.recipeQualityValidation(RecipeQualityValidation.builder().parserTypedTrees(false).build()),
          //language=java
          java(
            """
              import org.codehaus.jackson.map.ObjectMapper;
              import org.codehaus.jackson.map.ser.BeanPropertyFilter;
              import org.codehaus.jackson.map.ser.FilterProvider;
              import org.codehaus.jackson.map.ser.impl.SimpleBeanPropertyFilter;
              import org.codehaus.jackson.map.ser.impl.SimpleFilterProvider;

              class Test {
                  BeanPropertyFilter filter = SimpleBeanPropertyFilter.filterOutAllExcept("id");

                  void configure(ObjectMapper mapper) {
                      SimpleFilterProvider provider = new SimpleFilterProvider().addFilter("ids", filter);
                      provider.setDefaultFilter(filter);
                      mapper.setFilters(provider);
                  }

                  Object find(FilterProvider provider) {
                      return provider.findFilter("ids");
                  }
              }
              """,
            """
              import com.fasterxml.jackson.databind.ObjectMapper;
              import com.fasterxml.jackson.databind.ser.FilterProvider;
              import com.fasterxml.jackson.databind.ser.PropertyFilter;
              import com.fasterxml.jackson.databind.ser.impl.SimpleBeanPropertyFilter;
              import com.fasterxml.jackson.databind.ser.impl.SimpleFilterProvider;

              class Test {
                  PropertyFilter filter = SimpleBeanPropertyFilter.filterOutAllExcept("id");

                  void configure(ObjectMapper mapper) {
                      SimpleFilterProvider provider = new SimpleFilterProvider().addFilter("ids", filter);
                      provider.setDefaultFilter(filter);
                      mapper.setFilterProvider(provider);
                  }

                  Object find(FilterProvider provider) {
                      return provider.findPropertyFilter("ids", null);
                  }
              }
              """
          )
        );
    }

    @Test
    void beanPropertyFilterImplementationKeptAndMarked() {
        rewriteRun(
          //language=java
          java(
            """
              import org.codehaus.jackson.JsonGenerator;
              import org.codehaus.jackson.map.SerializerProvider;
              import org.codehaus.jackson.map.ser.BeanPropertyFilter;
              import org.codehaus.jackson.map.ser.BeanPropertyWriter;

              class SkipSecrets implements BeanPropertyFilter {
                  @Override
                  public void serializeAsField(Object bean, JsonGenerator jgen, SerializerProvider provider, BeanPropertyWriter writer) throws Exception {
                      if (!writer.getName().startsWith("secret")) {
                          writer.serializeAsField(bean, jgen, provider);
                      }
                  }
              }
              """,
            """
              import com.fasterxml.jackson.core.JsonGenerator;
              import com.fasterxml.jackson.databind.SerializerProvider;
              import com.fasterxml.jackson.databind.ser.BeanPropertyWriter;
              import org.codehaus.jackson.map.ser.BeanPropertyFilter;

              class SkipSecrets implements /*~~(Jackson 2 deprecated BeanPropertyFilter: extend com.fasterxml.jackson.databind.ser.impl.SimpleBeanPropertyFilter and override its serializeAsField(Object, JsonGenerator, SerializerProvider, PropertyWriter) instead)~~>*/BeanPropertyFilter {
                  @Override
                  public void serializeAsField(Object bean, JsonGenerator jgen, SerializerProvider provider, BeanPropertyWriter writer) throws Exception {
                      if (!writer.getName().startsWith("secret")) {
                          writer.serializeAsField(bean, jgen, provider);
                      }
                  }
              }
              """
          )
        );
    }

    @Test
    void nonTypedScalarSerializerBaseToStdScalarSerializer() {
        rewriteRun(
          // ChangeType keeps the Jackson 1 exceptions that the methods of the moved types throw
          spec -> spec.recipeQualityValidation(RecipeQualityValidation.builder().parserTypedTrees(ParserTypes.Erasure).build()),
          //language=java
          java(
            """
              import org.codehaus.jackson.JsonGenerator;
              import org.codehaus.jackson.map.SerializerProvider;
              import org.codehaus.jackson.map.ser.std.NonTypedScalarSerializerBase;

              import java.io.IOException;
              import java.util.UUID;

              class UuidSerializer extends NonTypedScalarSerializerBase<UUID> {
                  UuidSerializer() {
                      super(UUID.class);
                  }

                  @Override
                  public void serialize(UUID value, JsonGenerator jgen, SerializerProvider provider) throws IOException {
                      jgen.writeString(value.toString());
                  }
              }
              """,
            """
              import com.fasterxml.jackson.core.JsonGenerator;
              import com.fasterxml.jackson.databind.SerializerProvider;
              import com.fasterxml.jackson.databind.jsontype.TypeSerializer;
              import com.fasterxml.jackson.databind.ser.std.StdScalarSerializer;

              import java.io.IOException;
              import java.util.UUID;

              class UuidSerializer extends StdScalarSerializer<UUID> {
                  UuidSerializer() {
                      super(UUID.class);
                  }

                  @Override
                  public void serialize(UUID value, JsonGenerator jgen, SerializerProvider provider) throws IOException {
                      jgen.writeString(value.toString());
                  }

                  @Override
                  public void serializeWithType(UUID value, JsonGenerator jgen, SerializerProvider provider, TypeSerializer typeSer) throws IOException {
                      serialize(value, jgen, provider);
                  }
              }
              """
          )
        );
    }

    @Test
    void stdKeySerializerKeptAndMarked() {
        rewriteRun(
          //language=java
          java(
            """
              import org.codehaus.jackson.map.JsonSerializer;
              import org.codehaus.jackson.map.ser.std.StdKeySerializer;

              class Test {
                  JsonSerializer<Object> keys = new StdKeySerializer();
              }
              """,
            """
              import com.fasterxml.jackson.databind.JsonSerializer;
              import org.codehaus.jackson.map.ser.std.StdKeySerializer;

              class Test {
                  JsonSerializer<Object> keys = new /*~~(Jackson 2 deprecated StdKeySerializer, and its counterpart writes each key with toString(), also a Date, which this one wrote in the mapper's date format: leave the key serializer to Jackson 2, which picks one for each key type, or write a com.fasterxml.jackson.databind.JsonSerializer of your own)~~>*/StdKeySerializer();
              }
              """
          )
        );
    }

    @Test
    void jsonSchemaKeptAndMarked() {
        rewriteRun(
          // The Jackson 1 JsonSchema the migration leaves is not what Jackson 2's generateJsonSchema returns, so the
          // marked code doesn't compile until it is moved to jackson-module-jsonSchema
          spec -> spec.recipeQualityValidation(RecipeQualityValidation.builder().parserTypedTrees(false).build()),
          //language=java
          java(
            """
              import org.codehaus.jackson.JsonNode;
              import org.codehaus.jackson.map.JsonMappingException;
              import org.codehaus.jackson.map.ObjectMapper;
              import org.codehaus.jackson.map.SerializerProvider;
              import org.codehaus.jackson.map.ser.std.SerializerBase;
              import org.codehaus.jackson.schema.JsonSchema;

              import java.lang.reflect.Type;

              abstract class Test {
                  JsonSchema schema(ObjectMapper mapper) throws JsonMappingException {
                      return mapper.generateJsonSchema(Test.class);
                  }

                  abstract static class Money extends SerializerBase<Long> {
                      Money() {
                          super(Long.class);
                      }

                      @Override
                      public JsonNode getSchema(SerializerProvider provider, Type typeHint) {
                          return createSchemaNode("number");
                      }
                  }
              }
              """,
            """
              import com.fasterxml.jackson.databind.JsonMappingException;
              import com.fasterxml.jackson.databind.JsonNode;
              import com.fasterxml.jackson.databind.ObjectMapper;
              import com.fasterxml.jackson.databind.SerializerProvider;
              import com.fasterxml.jackson.databind.ser.std.StdSerializer;
              import org.codehaus.jackson.schema.JsonSchema;

              import java.lang.reflect.Type;

              abstract class Test {
                  /*~~(Jackson 2 deprecated its JSON Schema support in com.fasterxml.jackson.databind.jsonschema, along with ObjectMapper.generateJsonSchema and the getSchema methods of its serializers: generate the schema with com.fasterxml.jackson.module.jsonSchema.JsonSchemaGenerator of jackson-module-jsonSchema, which reads each serializer's acceptJsonFormatVisitor, and check what reads the schema, since it writes a different one)~~>*/JsonSchema schema(ObjectMapper mapper) throws JsonMappingException {
                      return /*~~(Jackson 2 deprecated its JSON Schema support in com.fasterxml.jackson.databind.jsonschema, along with ObjectMapper.generateJsonSchema and the getSchema methods of its serializers: generate the schema with com.fasterxml.jackson.module.jsonSchema.JsonSchemaGenerator of jackson-module-jsonSchema, which reads each serializer's acceptJsonFormatVisitor, and check what reads the schema, since it writes a different one)~~>*/mapper.generateJsonSchema(Test.class);
                  }

                  abstract static class Money extends StdSerializer<Long> {
                      Money() {
                          super(Long.class);
                      }

                      @Override
                      public JsonNode /*~~(Jackson 2 deprecated its JSON Schema support in com.fasterxml.jackson.databind.jsonschema, along with ObjectMapper.generateJsonSchema and the getSchema methods of its serializers: generate the schema with com.fasterxml.jackson.module.jsonSchema.JsonSchemaGenerator of jackson-module-jsonSchema, which reads each serializer's acceptJsonFormatVisitor, and check what reads the schema, since it writes a different one)~~>*/getSchema(SerializerProvider provider, Type typeHint) {
                          return createSchemaNode("number");
                      }
                  }
              }
              """
          )
        );
    }

    @Test
    void methodsJackson2RenamedWhenItDeprecatedThem() {
        rewriteRun(
          // ChangeMethodName keeps the flags and thrown exceptions of the Jackson 1 methods
          spec -> spec.recipeQualityValidation(RecipeQualityValidation.builder().parserTypedTrees(ParserTypes.Erasure).build()),
          //language=java
          java(
            """
              import org.codehaus.jackson.JsonLocation;
              import org.codehaus.jackson.JsonParser;
              import org.codehaus.jackson.map.ObjectMapper;
              import org.codehaus.jackson.map.ObjectReader;
              import org.codehaus.jackson.map.ObjectWriter;

              import java.io.IOException;

              class Test {
                  ObjectWriter writer(ObjectMapper mapper) {
                      return mapper.writerWithType(Test.class);
                  }

                  ObjectReader reader(ObjectReader reader) {
                      return reader.withType(Test.class);
                  }

                  ObjectWriter retyped(ObjectWriter writer) {
                      return writer.withType(Test.class);
                  }

                  JsonLocation where(JsonParser parser) throws IOException {
                      String name = parser.getCurrentName();
                      JsonLocation token = parser.getTokenLocation();
                      return name == null ? token : parser.getCurrentLocation();
                  }
              }
              """,
            """
              import com.fasterxml.jackson.core.JsonLocation;
              import com.fasterxml.jackson.core.JsonParser;
              import com.fasterxml.jackson.databind.ObjectMapper;
              import com.fasterxml.jackson.databind.ObjectReader;
              import com.fasterxml.jackson.databind.ObjectWriter;

              import java.io.IOException;

              class Test {
                  ObjectWriter writer(ObjectMapper mapper) {
                      return mapper.writerFor(Test.class);
                  }

                  ObjectReader reader(ObjectReader reader) {
                      return reader.forType(Test.class);
                  }

                  ObjectWriter retyped(ObjectWriter writer) {
                      return writer.forType(Test.class);
                  }

                  JsonLocation where(JsonParser parser) throws IOException {
                      String name = parser.currentName();
                      JsonLocation token = parser.currentTokenLocation();
                      return name == null ? token : parser.currentLocation();
                  }
              }
              """
          )
        );
    }

    @Test
    void anonymousAndGenericNonTypedScalarSerializers() {
        rewriteRun(
          // ChangeType keeps the Jackson 1 exceptions that the methods of the moved types throw
          spec -> spec.recipeQualityValidation(RecipeQualityValidation.builder().parserTypedTrees(ParserTypes.Erasure).build()),
          //language=java
          java(
            """
              import org.codehaus.jackson.JsonGenerator;
              import org.codehaus.jackson.map.JsonSerializer;
              import org.codehaus.jackson.map.SerializerProvider;
              import org.codehaus.jackson.map.ser.std.NonTypedScalarSerializerBase;

              import java.io.IOException;
              import java.util.List;

              class Serializers {
                  @SuppressWarnings({"rawtypes", "unchecked"})
                  JsonSerializer<List<String>> joined = new NonTypedScalarSerializerBase<List<String>>((Class) List.class) {
                      @Override
                      public void serialize(List<String> value, JsonGenerator jgen, SerializerProvider provider) throws IOException {
                          jgen.writeString(String.join(",", value));
                      }
                  };
              }
              """,
            """
              import com.fasterxml.jackson.core.JsonGenerator;
              import com.fasterxml.jackson.databind.JsonSerializer;
              import com.fasterxml.jackson.databind.SerializerProvider;
              import com.fasterxml.jackson.databind.jsontype.TypeSerializer;
              import com.fasterxml.jackson.databind.ser.std.StdScalarSerializer;

              import java.io.IOException;
              import java.util.List;

              class Serializers {
                  @SuppressWarnings({"rawtypes", "unchecked"})
                  JsonSerializer<List<String>> joined = new StdScalarSerializer<List<String>>((Class) List.class) {
                      @Override
                      public void serialize(List<String> value, JsonGenerator jgen, SerializerProvider provider) throws IOException {
                          jgen.writeString(String.join(",", value));
                      }

                      @Override
                      public void serializeWithType(List<String> value, JsonGenerator jgen, SerializerProvider provider, TypeSerializer typeSer) throws IOException {
                          serialize(value, jgen, provider);
                      }
                  };
              }
              """
          )
        );
    }

    @Test
    void noTargetTypeIsDeprecatedInJackson2() throws Exception {
        List<String> types = targetTypes(RewriteTest.fromRuntimeClasspath("org.openrewrite.java.jackson.CodehausClassesToFasterXML"))
          .toList();
        assertThat(types).hasSizeGreaterThan(300);
        List<Path> jars = JavaParser.dependenciesFromResources(new InMemoryExecutionContext(),
          "jackson-annotations-2", "jackson-core-2", "jackson-databind-2");
        URL[] jackson2 = new URL[jars.size()];
        for (var i = 0; i < jars.size(); i++) {
            jackson2[i] = jars.get(i).toUri().toURL();
        }
        try (var loader = new URLClassLoader(jackson2, ClassLoader.getPlatformClassLoader())) {
            assertThat(types).filteredOn(type -> {
                try {
                    return Class.forName(type, false, loader).isAnnotationPresent(Deprecated.class);
                } catch (ClassNotFoundException e) {
                    // a type of a Jackson 2 module that is not on the test classpath
                    return false;
                }
            }).isEmpty();
        }
    }

    private static Stream<String> targetTypes(Recipe recipe) {
        if (recipe instanceof Recipe.DelegatingRecipe delegatingRecipe) {
            return targetTypes(delegatingRecipe.getDelegate());
        }
        return recipe instanceof ChangeType changeType ?
          Stream.of(changeType.getNewFullyQualifiedTypeName()) :
          recipe.getRecipeList().stream().flatMap(Jackson2DeprecatedCounterpartsTest::targetTypes);
    }
}
