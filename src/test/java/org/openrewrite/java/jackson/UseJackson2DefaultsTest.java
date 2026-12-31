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

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.openrewrite.DocumentExample;
import org.openrewrite.InMemoryExecutionContext;
import org.openrewrite.java.JavaParser;
import org.openrewrite.kotlin.KotlinParser;
import org.openrewrite.test.RecipeSpec;
import org.openrewrite.test.RewriteTest;

import static org.openrewrite.java.Assertions.java;
import static org.openrewrite.kotlin.Assertions.kotlin;

class UseJackson2DefaultsTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec.recipe(new UseJackson2Defaults(null))
          .parser(JavaParser.fromJavaVersion().classpathFromResources(new InMemoryExecutionContext(),
            "jackson-annotations-2",
            "jackson-core-3",
            "jackson-databind-3",
            "jackson-dataformat-cbor-3"));
    }

    @DocumentExample
    @Test
    void configureBuilderBeforeExplicitFeatures() {
        rewriteRun(
          //language=java
          java(
            """
              import tools.jackson.databind.SerializationFeature;
              import tools.jackson.databind.json.JsonMapper;

              class Test {
                  JsonMapper create() {
                      return JsonMapper.builder()
                              .disable(SerializationFeature.INDENT_OUTPUT)
                              .build();
                  }
              }
              """,
            """
              import tools.jackson.databind.SerializationFeature;
              import tools.jackson.databind.json.JsonMapper;

              class Test {
                  JsonMapper create() {
                      return JsonMapper.builderWithJackson2Defaults()
                              .disable(SerializationFeature.INDENT_OUTPUT)
                              .build();
                  }
              }
              """
          )
        );
    }

    @Test
    void replaceStaticImportOfBuilder() {
        rewriteRun(
          //language=java
          java(
            """
              import tools.jackson.databind.ObjectMapper;

              import static tools.jackson.databind.json.JsonMapper.builder;

              class Test {
                  ObjectMapper mapper = builder().build();
              }
              """,
            """
              import tools.jackson.databind.ObjectMapper;

              import static tools.jackson.databind.json.JsonMapper.builderWithJackson2Defaults;

              class Test {
                  ObjectMapper mapper = builderWithJackson2Defaults().build();
              }
              """
          )
        );
    }

    @Test
    void configureBuilderHeldInVariable() {
        rewriteRun(
          //language=java
          java(
            """
              import tools.jackson.databind.json.JsonMapper;

              class Test {
                  JsonMapper create() {
                      JsonMapper.Builder builder = JsonMapper.builder();
                      return builder.build();
                  }
              }
              """,
            """
              import tools.jackson.databind.json.JsonMapper;

              class Test {
                  JsonMapper create() {
                      JsonMapper.Builder builder = JsonMapper.builderWithJackson2Defaults();
                      return builder.build();
                  }
              }
              """
          )
        );
    }

    @Test
    void configureBuilderOfOtherFormat() {
        rewriteRun(
          //language=java
          java(
            """
              import tools.jackson.dataformat.cbor.CBORMapper;

              class Test {
                  CBORMapper mapper = CBORMapper.builder().build();
              }
              """,
            """
              import tools.jackson.dataformat.cbor.CBORMapper;

              class Test {
                  CBORMapper mapper = CBORMapper.builder().configureForJackson2().build();
              }
              """
          )
        );
    }

    @Test
    void buildObjectMapperWithJsonMapperBuilder() {
        rewriteRun(
          //language=java
          java(
            """
              import tools.jackson.databind.ObjectMapper;

              class Test {
                  private static final ObjectMapper MAPPER = new ObjectMapper();
              }
              """,
            """
              import tools.jackson.databind.ObjectMapper;
              import tools.jackson.databind.json.JsonMapper;

              class Test {
                  private static final ObjectMapper MAPPER = JsonMapper.builderWithJackson2Defaults().build();
              }
              """
          )
        );
    }

    @Test
    void removeObjectMapperImportNoLongerUsed() {
        rewriteRun(
          //language=java
          java(
            """
              import tools.jackson.databind.ObjectMapper;

              class Test {
                  String write(Object value) {
                      return new ObjectMapper().writeValueAsString(value);
                  }
              }
              """,
            """
              import tools.jackson.databind.json.JsonMapper;

              class Test {
                  String write(Object value) {
                      return JsonMapper.builderWithJackson2Defaults().build().writeValueAsString(value);
                  }
              }
              """
          )
        );
    }

    @Test
    void buildJsonMapper() {
        rewriteRun(
          //language=java
          java(
            """
              import tools.jackson.databind.json.JsonMapper;

              class Test {
                  JsonMapper mapper = new JsonMapper();
              }
              """,
            """
              import tools.jackson.databind.json.JsonMapper;

              class Test {
                  JsonMapper mapper = JsonMapper.builderWithJackson2Defaults().build();
              }
              """
          )
        );
    }

    @Test
    void buildMapperOfOtherFormat() {
        rewriteRun(
          //language=java
          java(
            """
              import tools.jackson.dataformat.cbor.CBORMapper;

              class Test {
                  CBORMapper mapper = new CBORMapper();
              }
              """,
            """
              import tools.jackson.dataformat.cbor.CBORMapper;

              class Test {
                  CBORMapper mapper = CBORMapper.builder().configureForJackson2().build();
              }
              """
          )
        );
    }

    @Test
    void buildFullyQualifiedMapperOfOtherFormat() {
        rewriteRun(
          //language=java
          java(
            """
              class Test {
                  Object mapper = new tools.jackson.dataformat.cbor.CBORMapper();
              }
              """,
            """
              class Test {
                  Object mapper = tools.jackson.dataformat.cbor.CBORMapper.builder().configureForJackson2().build();
              }
              """
          )
        );
    }

    @Test
    void keepCommentBetweenCallsOnce() {
        rewriteRun(
          //language=java
          java(
            """
              import tools.jackson.databind.SerializationFeature;
              import tools.jackson.dataformat.cbor.CBORMapper;

              class Test {
                  CBORMapper mapper = CBORMapper.builder()
                          // Readable while debugging
                          .enable(SerializationFeature.INDENT_OUTPUT)
                          .build();
              }
              """,
            """
              import tools.jackson.databind.SerializationFeature;
              import tools.jackson.dataformat.cbor.CBORMapper;

              class Test {
                  CBORMapper mapper = CBORMapper.builder()
                          .configureForJackson2()
                          // Readable while debugging
                          .enable(SerializationFeature.INDENT_OUTPUT)
                          .build();
              }
              """
          )
        );
    }

    @Test
    void configureBuilderWithFactory() {
        rewriteRun(
          //language=java
          java(
            """
              import tools.jackson.core.json.JsonFactory;
              import tools.jackson.databind.json.JsonMapper;

              class Test {
                  JsonMapper create(JsonFactory factory) {
                      return JsonMapper.builder(factory).build();
                  }
              }
              """,
            """
              import tools.jackson.core.json.JsonFactory;
              import tools.jackson.databind.json.JsonMapper;

              class Test {
                  JsonMapper create(JsonFactory factory) {
                      return JsonMapper.builder(factory).configureForJackson2().build();
                  }
              }
              """
          )
        );
    }

    @Test
    void buildMapperWithFactory() {
        rewriteRun(
          //language=java
          java(
            """
              import tools.jackson.core.json.JsonFactory;
              import tools.jackson.databind.ObjectMapper;
              import tools.jackson.dataformat.cbor.CBORFactory;
              import tools.jackson.dataformat.cbor.CBORMapper;

              class Test {
                  CBORMapper cbor = new CBORMapper(new CBORFactory());

                  ObjectMapper create(JsonFactory factory) {
                      return new ObjectMapper(factory);
                  }
              }
              """,
            """
              import tools.jackson.core.json.JsonFactory;
              import tools.jackson.databind.ObjectMapper;
              import tools.jackson.databind.json.JsonMapper;
              import tools.jackson.dataformat.cbor.CBORFactory;
              import tools.jackson.dataformat.cbor.CBORMapper;

              class Test {
                  CBORMapper cbor = CBORMapper.builder(new CBORFactory()).configureForJackson2().build();

                  ObjectMapper create(JsonFactory factory) {
                      return JsonMapper.builder(factory).configureForJackson2().build();
                  }
              }
              """
          )
        );
    }

    @Test
    void buildMapperOfConstructorReference() {
        rewriteRun(
          //language=java
          java(
            """
              import tools.jackson.databind.ObjectMapper;
              import tools.jackson.dataformat.cbor.CBORMapper;

              import java.util.function.Supplier;

              class Test {
                  ThreadLocal<ObjectMapper> json = ThreadLocal.withInitial(ObjectMapper::new);
                  Supplier<CBORMapper> cbor = CBORMapper::new;
              }
              """,
            """
              import tools.jackson.databind.ObjectMapper;
              import tools.jackson.databind.json.JsonMapper;
              import tools.jackson.dataformat.cbor.CBORMapper;

              import java.util.function.Supplier;

              class Test {
                  ThreadLocal<ObjectMapper> json = ThreadLocal.withInitial(() -> JsonMapper.builderWithJackson2Defaults().build());
                  Supplier<CBORMapper> cbor = () -> CBORMapper.builder().configureForJackson2().build();
              }
              """
          )
        );
    }

    @Test
    void configureKotlinMappers() {
        rewriteRun(
          spec -> spec.parser(KotlinParser.builder().classpathFromResources(new InMemoryExecutionContext(),
            "jackson-annotations-2", "jackson-core-3", "jackson-databind-3", "jackson-dataformat-cbor-3")),
          //language=kotlin
          kotlin(
            """
              import tools.jackson.databind.ObjectMapper
              import tools.jackson.databind.json.JsonMapper
              import tools.jackson.dataformat.cbor.CBORMapper

              val created: ObjectMapper = ObjectMapper()
              val built = JsonMapper.builder()
                  .build()
              val cbor = CBORMapper()
              val cborBuilt = CBORMapper.builder()
                  .build()
              """,
            """
              import tools.jackson.databind.ObjectMapper
              import tools.jackson.databind.json.JsonMapper
              import tools.jackson.dataformat.cbor.CBORMapper

              val created: ObjectMapper = JsonMapper.builderWithJackson2Defaults().build()
              val built = JsonMapper.builderWithJackson2Defaults()
                  .build()
              val cbor = CBORMapper.builder().configureForJackson2().build()
              val cborBuilt = CBORMapper.builder()
                  .configureForJackson2()
                  .build()
              """
          )
        );
    }

    @Nested
    class NoChange {

        @Test
        void keepBuilderAlreadyConfiguredForJackson2() {
            rewriteRun(
              //language=java
              java(
                """
                  import tools.jackson.databind.json.JsonMapper;

                  class Test {
                      JsonMapper first = JsonMapper.builder().configureForJackson2().build();
                      JsonMapper second = JsonMapper.builderWithJackson2Defaults().build();
                  }
                  """
              )
            );
        }

        @Test
        void keepBuilderConfiguredForJackson2LaterInChain() {
            rewriteRun(
              //language=java
              java(
                """
                  import tools.jackson.databind.SerializationFeature;
                  import tools.jackson.databind.json.JsonMapper;

                  class Test {
                      JsonMapper mapper = JsonMapper.builder()
                              .enable(SerializationFeature.INDENT_OUTPUT)
                              .configureForJackson2()
                              .build();
                  }
                  """
              )
            );
        }

        @Test
        void keepMapperWrittenForJackson3() {
            rewriteRun(
              spec -> spec.recipe(new UseJackson2Defaults(true)),
              //language=java
              java(
                """
                  import tools.jackson.databind.json.JsonMapper;

                  class Test {
                      JsonMapper mapper = JsonMapper.builder().build();
                  }
                  """
              )
            );
        }

        @Test
        void keepMappersNotCreatedFromScratch() {
            rewriteRun(
              //language=java
              java(
                """
                  import tools.jackson.databind.ObjectMapper;
                  import tools.jackson.databind.json.JsonMapper;

                  class Test {
                      ObjectMapper anonymous = new ObjectMapper() {
                      };

                      JsonMapper rebuilt(JsonMapper mapper) {
                          return mapper.rebuild().build();
                      }

                      JsonMapper customized(JsonMapper.Builder builder) {
                          return builder.build();
                      }
                  }
                  """
              )
            );
        }

        @Test
        void keepMapperSubclass() {
            rewriteRun(
              //language=java
              java(
                """
                  import tools.jackson.databind.json.JsonMapper;

                  class CustomMapper extends JsonMapper {
                      CustomMapper() {
                          super();
                      }
                  }
                  """
              )
            );
        }

        @Test
        void keepJackson2Mappers() {
            rewriteRun(
              spec -> spec.parser(JavaParser.fromJavaVersion().classpath("jackson-core", "jackson-databind")),
              //language=java
              java(
                """
                  import com.fasterxml.jackson.databind.ObjectMapper;
                  import com.fasterxml.jackson.databind.json.JsonMapper;

                  class Test {
                      ObjectMapper first = new ObjectMapper();
                      JsonMapper second = JsonMapper.builder().build();
                  }
                  """
              )
            );
        }
    }
}
