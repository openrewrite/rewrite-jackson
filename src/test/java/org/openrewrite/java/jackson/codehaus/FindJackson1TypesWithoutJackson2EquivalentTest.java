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

import org.junit.jupiter.api.Test;
import org.openrewrite.DocumentExample;
import org.openrewrite.InMemoryExecutionContext;
import org.openrewrite.java.JavaParser;
import org.openrewrite.test.RecipeSpec;
import org.openrewrite.test.RewriteTest;
import org.openrewrite.test.TypeValidation;

import static org.openrewrite.java.Assertions.java;

class FindJackson1TypesWithoutJackson2EquivalentTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec
          .recipe(new FindJackson1TypesWithoutJackson2Equivalent())
          .parser(JavaParser.fromJavaVersion().classpathFromResources(new InMemoryExecutionContext(),
            "jackson-core-asl",
            "jackson-mapper-asl",
            "jackson-databind-2",
            "jackson-core-2"));
    }

    @DocumentExample
    @Test
    void marksRemainingJackson1Types() {
        rewriteRun(
          //language=java
          java(
            """
              import com.fasterxml.jackson.databind.ObjectMapper;
              import org.codehaus.jackson.map.ext.JodaSerializers;
              import org.codehaus.jackson.map.ser.CustomSerializerFactory;

              class Test {
                  ObjectMapper mapper = new ObjectMapper();
                  CustomSerializerFactory factory = new CustomSerializerFactory();
                  Object serializers = new JodaSerializers().provide();
              }
              """,
            """
              import com.fasterxml.jackson.databind.ObjectMapper;
              import org.codehaus.jackson.map.ext.JodaSerializers;
              import org.codehaus.jackson.map.ser.CustomSerializerFactory;

              class Test {
                  ObjectMapper mapper = new ObjectMapper();
                  /*~~(Jackson 2 has no `CustomSerializerFactory`. Add the serializers to a `com.fasterxml.jackson.databind.module.SimpleModule` with `addSerializer`, and register the module on the `ObjectMapper`. Unlike `addSpecificMapping`, `addSerializer` also applies to subclasses, so override `findSerializer` of the module's `SimpleSerializers` to keep a mapping exact.)~~>*/CustomSerializerFactory factory = new /*~~(Jackson 2 has no `CustomSerializerFactory`. Add the serializers to a `com.fasterxml.jackson.databind.module.SimpleModule` with `addSerializer`, and register the module on the `ObjectMapper`. Unlike `addSpecificMapping`, `addSerializer` also applies to subclasses, so override `findSerializer` of the module's `SimpleSerializers` to keep a mapping exact.)~~>*/CustomSerializerFactory();
                  Object serializers = new /*~~(Jackson 2 handles Joda types in `jackson-datatype-joda`. Register its `com.fasterxml.jackson.datatype.joda.JodaModule` on the `ObjectMapper`, or use the classes in its `ser` and `deser` packages directly.)~~>*/JodaSerializers().provide();
              }
              """
          )
        );
    }

    @Test
    void domDeserializerGetsAdviceForReading() {
        rewriteRun(
          spec -> spec.parser(JavaParser.fromJavaVersion()
            .classpathFromResources(new InMemoryExecutionContext(),
              "jackson-core-asl",
              "jackson-mapper-asl",
              "jackson-xc")),
          //language=java
          java(
            """
              import org.codehaus.jackson.xc.DomElementJsonDeserializer;
              import org.codehaus.jackson.xc.DomElementJsonSerializer;

              abstract class Test {
                  abstract DomElementJsonDeserializer deserializer();
                  abstract DomElementJsonSerializer serializer();
              }
              """,
            """
              import org.codehaus.jackson.xc.DomElementJsonDeserializer;
              import org.codehaus.jackson.xc.DomElementJsonSerializer;

              abstract class Test {
                  abstract /*~~(Jackson 2 deprecated its version of this class in `jackson-module-jaxb-annotations`. Read the DOM element with a deserializer of your own, or from XML text with a subclass of `com.fasterxml.jackson.databind.ext.DOMDeserializer`, which expects different JSON.)~~>*/DomElementJsonDeserializer deserializer();
                  abstract /*~~(Jackson 2 deprecated its version of this class in `jackson-module-jaxb-annotations`. Write the DOM element with a serializer of your own, or as XML text with `com.fasterxml.jackson.databind.ext.DOMSerializer`, which changes the JSON.)~~>*/DomElementJsonSerializer serializer();
              }
              """
          )
        );
    }

    @Test
    void noDependencyAdviceForClassDeclaredInSourcesAfterItsSuperclassMoves() {
        rewriteRun(
          // the migration, which ends with this recipe
          spec -> spec.recipeFromResources("org.openrewrite.java.jackson.CodehausToFasterXML"),
          //language=java
          java(
            """
              import java.lang.reflect.Type;

              import org.codehaus.jackson.type.TypeReference;

              class Codec {
                  static class TypeTokenBasedReference<T> extends TypeReference<T> {
                      final Type type;

                      TypeTokenBasedReference(Type type) {
                          this.type = type;
                      }

                      @Override
                      public Type getType() {
                          return type;
                      }
                  }

                  Object reference(Type type) {
                      return new TypeTokenBasedReference<Object>(type);
                  }
              }
              """,
            """
              import com.fasterxml.jackson.core.type.TypeReference;

              import java.lang.reflect.Type;

              class Codec {
                  static class TypeTokenBasedReference<T> extends TypeReference<T> {
                      final Type type;

                      TypeTokenBasedReference(Type type) {
                          this.type = type;
                      }

                      @Override
                      public Type getType() {
                          return type;
                      }
                  }

                  Object reference(Type type) {
                      return new TypeTokenBasedReference<Object>(type);
                  }
              }
              """
          )
        );
    }

    @Test
    void marksNestedClassMovedToJackson2NameThatDoesNotExist() {
        rewriteRun(
          // the migration, which ends with this recipe; ChangeType gives the nested class a Jackson 2 name no class has
          spec -> spec.recipeFromResources("org.openrewrite.java.jackson.CodehausToFasterXML")
            .typeValidationOptions(TypeValidation.none()),
          //language=java
          java(
            """
              import org.codehaus.jackson.map.ser.BeanSerializerFactory;

              class CruxSerializerFactory extends BeanSerializerFactory {
                  CruxSerializerFactory() {
                      super(new BeanSerializerFactory.ConfigImpl());
                  }
              }
              """,
            """
              import com.fasterxml.jackson.databind.ser.BeanSerializerFactory;

              class CruxSerializerFactory extends BeanSerializerFactory {
                  CruxSerializerFactory() {
                      super(new /*~~(The migration renamed this type to `BeanSerializerFactory.ConfigImpl`, which doesn't exist. Jackson 2 has no counterpart for this Jackson 1 serialization type. Customize serialization with a `com.fasterxml.jackson.databind.Module` instead, such as a `SimpleModule` with a `BeanSerializerModifier`.)~~>*/BeanSerializerFactory.ConfigImpl());
                  }
              }
              """
          )
        );
    }

    @Test
    void noJackson1TypesNoMarkers() {
        rewriteRun(
          //language=java
          java(
            """
              import com.fasterxml.jackson.databind.ObjectMapper;

              class Test {
                  ObjectMapper mapper = new ObjectMapper();
              }
              """
          )
        );
    }

    @Test
    void marksDependencyClassBuiltOnJackson1() {
        rewriteRun(
          // a Jackson 2 SimpleModule takes no Jackson 1 deserializer, which is the compile error the marker explains
          spec -> spec.typeValidationOptions(TypeValidation.none()).parser(JavaParser.fromJavaVersion()
            .classpathFromResources(new InMemoryExecutionContext(),
              "jackson-core-asl",
              "jackson-mapper-asl",
              "jackson-databind-2",
              "jackson-core-2")
            //language=java
            .dependsOn(
              """
                package com.acme.lib;
                public class Route {}
                """,
              """
                package com.acme.lib;
                import org.codehaus.jackson.JsonParser;
                import org.codehaus.jackson.map.DeserializationContext;
                import org.codehaus.jackson.map.JsonDeserializer;
                public class RouteDeserializer extends JsonDeserializer<Route> {
                    @Override
                    public Route deserialize(JsonParser p, DeserializationContext ctxt) {
                        return null;
                    }
                }
                """
            )),
          //language=java
          java(
            """
              import com.acme.lib.Route;
              import com.acme.lib.RouteDeserializer;
              import com.fasterxml.jackson.databind.module.SimpleModule;

              class Test {
                  void configure(SimpleModule module) {
                      module.addDeserializer(Route.class, new RouteDeserializer());
                  }
              }
              """,
            """
              import com.acme.lib.Route;
              import com.acme.lib.RouteDeserializer;
              import com.fasterxml.jackson.databind.module.SimpleModule;

              class Test {
                  void configure(SimpleModule module) {
                      module.addDeserializer(Route.class, /*~~(`com.acme.lib.RouteDeserializer` is built on Jackson 1's `org.codehaus.jackson.map.JsonDeserializer`, so Jackson 2 can't use it. Upgrade the library it comes from to a version built on Jackson 2, or replace it with a class of your own.)~~>*/new RouteDeserializer());
                  }
              }
              """
          )
        );
    }
}
