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

import org.junit.jupiter.api.Test;
import org.openrewrite.DocumentExample;
import org.openrewrite.InMemoryExecutionContext;
import org.openrewrite.java.JavaParser;
import org.openrewrite.kotlin.KotlinParser;
import org.openrewrite.test.RecipeSpec;
import org.openrewrite.test.RewriteTest;

import static org.openrewrite.java.Assertions.java;
import static org.openrewrite.kotlin.Assertions.kotlin;

class BeanDescriptionToSupplierInModifiersTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec.recipeFromResources("org.openrewrite.java.jackson.UpgradeJackson_2_3")
          .parser(JavaParser.fromJavaVersion().classpathFromResources(
            new InMemoryExecutionContext(),
            "jackson-annotations-2",
            "jackson-core-2",
            "jackson-databind-2"));
    }

    @DocumentExample
    @Test
    void serializerModifier() {
        rewriteRun(
          //language=java
          java(
            """
              import com.fasterxml.jackson.databind.BeanDescription;
              import com.fasterxml.jackson.databind.SerializationConfig;
              import com.fasterxml.jackson.databind.ser.BeanPropertyWriter;
              import com.fasterxml.jackson.databind.ser.BeanSerializerModifier;

              import java.util.List;

              class Modifier extends BeanSerializerModifier {
                  @Override
                  public List<BeanPropertyWriter> changeProperties(SerializationConfig config, BeanDescription beanDesc, List<BeanPropertyWriter> properties) {
                      if (beanDesc.getBeanClass() == String.class || beanDesc.hasKnownClassAnnotations()) {
                          return properties;
                      }
                      return super.changeProperties(config, beanDesc, properties);
                  }
              }
              """,
            """
              import tools.jackson.databind.BeanDescription;
              import tools.jackson.databind.SerializationConfig;
              import tools.jackson.databind.ser.BeanPropertyWriter;
              import tools.jackson.databind.ser.ValueSerializerModifier;

              import java.util.List;

              class Modifier extends ValueSerializerModifier {
                  @Override
                  public List<BeanPropertyWriter> changeProperties(SerializationConfig config, BeanDescription.Supplier beanDesc, List<BeanPropertyWriter> properties) {
                      if (beanDesc.getBeanClass() == String.class || beanDesc.get().hasKnownClassAnnotations()) {
                          return properties;
                      }
                      return super.changeProperties(config, beanDesc, properties);
                  }
              }
              """
          )
        );
    }

    @Test
    void anonymousDeserializerModifier() {
        rewriteRun(
          //language=java
          java(
            """
              import com.fasterxml.jackson.databind.BeanDescription;
              import com.fasterxml.jackson.databind.DeserializationConfig;
              import com.fasterxml.jackson.databind.JsonDeserializer;
              import com.fasterxml.jackson.databind.deser.BeanDeserializerModifier;
              import com.fasterxml.jackson.databind.module.SimpleModule;

              class Modules {
                  SimpleModule module() {
                      return new SimpleModule().setDeserializerModifier(new BeanDeserializerModifier() {
                          @Override
                          public JsonDeserializer<?> modifyDeserializer(DeserializationConfig config, BeanDescription beanDesc, JsonDeserializer<?> deserializer) {
                              log(beanDesc);
                              return deserializer;
                          }
                      });
                  }

                  static void log(BeanDescription beanDesc) {
                      beanDesc.findProperties();
                  }
              }
              """,
            """
              import tools.jackson.databind.BeanDescription;
              import tools.jackson.databind.DeserializationConfig;
              import tools.jackson.databind.module.SimpleModule;
              import tools.jackson.databind.ValueDeserializer;
              import tools.jackson.databind.deser.ValueDeserializerModifier;

              class Modules {
                  SimpleModule module() {
                      return new SimpleModule().setDeserializerModifier(new ValueDeserializerModifier() {
                          @Override
                          public ValueDeserializer<?> modifyDeserializer(DeserializationConfig config, BeanDescription.Supplier beanDesc, ValueDeserializer<?> deserializer) {
                              log(beanDesc.get());
                              return deserializer;
                          }
                      });
                  }

                  static void log(BeanDescription beanDesc) {
                      beanDesc.findProperties();
                  }
              }
              """
          )
        );
    }

    @Test
    void delegatingModifier() {
        rewriteRun(
          //language=java
          java(
            """
              import com.fasterxml.jackson.databind.BeanDescription;
              import com.fasterxml.jackson.databind.JsonSerializer;
              import com.fasterxml.jackson.databind.SerializationConfig;
              import com.fasterxml.jackson.databind.ser.BeanSerializerModifier;

              import java.util.function.Supplier;

              class Modifier extends BeanSerializerModifier {
                  private final BeanSerializerModifier delegate;
                  private BeanDescription last;

                  Modifier(BeanSerializerModifier delegate) {
                      this.delegate = delegate;
                  }

                  @Override
                  public JsonSerializer<?> modifySerializer(SerializationConfig config, final BeanDescription last, JsonSerializer<?> serializer) {
                      this.last = last;
                      Supplier<String> name = () -> last.getType().toCanonical();
                      return name.get().isEmpty() ? serializer : delegate.modifySerializer(config, last, serializer);
                  }
              }
              """,
            """
              import tools.jackson.databind.BeanDescription;
              import tools.jackson.databind.SerializationConfig;
              import tools.jackson.databind.ValueSerializer;
              import tools.jackson.databind.ser.ValueSerializerModifier;

              import java.util.function.Supplier;

              class Modifier extends ValueSerializerModifier {
                  private final ValueSerializerModifier delegate;
                  private BeanDescription last;

                  Modifier(ValueSerializerModifier delegate) {
                      this.delegate = delegate;
                  }

                  @Override
                  public ValueSerializer<?> modifySerializer(SerializationConfig config, final BeanDescription.Supplier last, ValueSerializer<?> serializer) {
                      this.last = last.get();
                      Supplier<String> name = () -> last.getType().toCanonical();
                      return name.get().isEmpty() ? serializer : delegate.modifySerializer(config, last, serializer);
                  }
              }
              """
          )
        );
    }

    @Test
    void kotlinModifier() {
        rewriteRun(
          spec -> spec.parser(KotlinParser.builder().classpathFromResources(new InMemoryExecutionContext(),
            "jackson-annotations-2", "jackson-core-2", "jackson-databind-2")),
          //language=kotlin
          kotlin(
            """
              import com.fasterxml.jackson.databind.BeanDescription
              import com.fasterxml.jackson.databind.SerializationConfig
              import com.fasterxml.jackson.databind.ser.BeanSerializerBuilder
              import com.fasterxml.jackson.databind.ser.BeanSerializerModifier

              class Modifier : BeanSerializerModifier() {
                  override fun updateBuilder(config: SerializationConfig, beanDesc: BeanDescription, builder: BeanSerializerBuilder): BeanSerializerBuilder {
                      println(beanDesc.findProperties())
                      return super.updateBuilder(config, beanDesc, builder)
                  }
              }
              """,
            """
              import tools.jackson.databind.BeanDescription
              import tools.jackson.databind.SerializationConfig
              import tools.jackson.databind.ser.BeanSerializerBuilder
              import tools.jackson.databind.ser.ValueSerializerModifier

              class Modifier : ValueSerializerModifier() {
                  override fun updateBuilder(config: SerializationConfig, beanDesc: BeanDescription.Supplier, builder: BeanSerializerBuilder): BeanSerializerBuilder {
                      println(beanDesc.get().findProperties())
                      return super.updateBuilder(config, beanDesc, builder)
                  }
              }
              """
          )
        );
    }

    @Test
    void reassignedParameterStays() {
        rewriteRun(
          spec -> spec.recipe(new BeanDescriptionToSupplierInModifiers()),
          //language=java
          java(
            """
              import com.fasterxml.jackson.databind.BeanDescription;
              import com.fasterxml.jackson.databind.SerializationConfig;
              import com.fasterxml.jackson.databind.ser.BeanSerializerBuilder;
              import com.fasterxml.jackson.databind.ser.BeanSerializerModifier;

              class Modifier extends BeanSerializerModifier {
                  @Override
                  public BeanSerializerBuilder updateBuilder(SerializationConfig config, BeanDescription beanDesc, BeanSerializerBuilder builder) {
                      beanDesc = config.introspect(beanDesc.getType());
                      return super.updateBuilder(config, beanDesc, builder);
                  }
              }
              """
          )
        );
    }
}
