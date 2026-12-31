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
import org.openrewrite.java.marker.JavaSourceSet;
import org.openrewrite.java.tree.JavaType;
import org.openrewrite.kotlin.KotlinParser;
import org.openrewrite.test.RecipeQualityValidation;
import org.openrewrite.test.RecipeSpec;
import org.openrewrite.test.RewriteTest;

import java.util.List;
import java.util.Map;

import static org.openrewrite.Tree.randomId;
import static org.openrewrite.java.Assertions.java;
import static org.openrewrite.kotlin.Assertions.kotlin;

class KeepParameterNamesDetectionTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec.recipe(new KeepParameterNamesDetection())
          .parser(JavaParser.fromJavaVersion().classpath(
            "jackson-annotations",
            "jackson-core",
            "jackson-databind",
            "jackson-datatype-jsr310",
            "jackson-module-parameter-names"))
          // Jackson 2 lacks the feature, so a parse of the output cannot resolve the `enable` call
          .recipeQualityValidation(RecipeQualityValidation.builder().parserTypedTrees(false).build());
    }

    @DocumentExample
    @Test
    void enableOnMapper() {
        rewriteRun(
          //language=java
          java(
            """
              import com.fasterxml.jackson.databind.ObjectMapper;
              import com.fasterxml.jackson.module.paramnames.ParameterNamesModule;

              class Test {
                  ObjectMapper create() {
                      ObjectMapper mapper = new ObjectMapper();
                      mapper.registerModule(new ParameterNamesModule());
                      return mapper;
                  }
              }
              """,
            """
              import com.fasterxml.jackson.databind.MapperFeature;
              import com.fasterxml.jackson.databind.ObjectMapper;
              import com.fasterxml.jackson.module.paramnames.ParameterNamesModule;

              class Test {
                  ObjectMapper create() {
                      ObjectMapper mapper = new ObjectMapper();
                      mapper.registerModule(new ParameterNamesModule()).enable(MapperFeature.DETECT_PARAMETER_NAMES);
                      return mapper;
                  }
              }
              """
          )
        );
    }

    @Test
    void enableOnBuilder() {
        rewriteRun(
          //language=java
          java(
            """
              import com.fasterxml.jackson.databind.json.JsonMapper;
              import com.fasterxml.jackson.module.paramnames.ParameterNamesModule;

              class Test {
                  JsonMapper mapper = JsonMapper.builder()
                          .addModule(new ParameterNamesModule())
                          .build();
              }
              """,
            """
              import com.fasterxml.jackson.databind.MapperFeature;
              import com.fasterxml.jackson.databind.json.JsonMapper;
              import com.fasterxml.jackson.module.paramnames.ParameterNamesModule;

              class Test {
                  JsonMapper mapper = JsonMapper.builder()
                          .addModule(new ParameterNamesModule())
                          .enable(MapperFeature.DETECT_PARAMETER_NAMES)
                          .build();
              }
              """
          )
        );
    }

    @Test
    void enableWhereRegisteredWithOtherModules() {
        rewriteRun(
          //language=java
          java(
            """
              import com.fasterxml.jackson.databind.ObjectMapper;
              import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
              import com.fasterxml.jackson.module.paramnames.ParameterNamesModule;

              class Test {
                  ObjectMapper mapper = new ObjectMapper().registerModules(new JavaTimeModule(), new ParameterNamesModule());
              }
              """,
            """
              import com.fasterxml.jackson.databind.MapperFeature;
              import com.fasterxml.jackson.databind.ObjectMapper;
              import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
              import com.fasterxml.jackson.module.paramnames.ParameterNamesModule;

              class Test {
                  ObjectMapper mapper = new ObjectMapper().registerModules(new JavaTimeModule(), new ParameterNamesModule()).enable(MapperFeature.DETECT_PARAMETER_NAMES);
              }
              """
          )
        );
    }

    @Test
    void enableWhereModuleIsFoundOnClasspath() {
        rewriteRun(
          //language=java
          java(
            """
              import com.fasterxml.jackson.databind.ObjectMapper;
              import com.fasterxml.jackson.databind.json.JsonMapper;

              class Test {
                  ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
                  JsonMapper built = JsonMapper.builder().findAndAddModules().build();
              }
              """,
            """
              import com.fasterxml.jackson.databind.MapperFeature;
              import com.fasterxml.jackson.databind.ObjectMapper;
              import com.fasterxml.jackson.databind.json.JsonMapper;

              class Test {
                  ObjectMapper mapper = new ObjectMapper().findAndRegisterModules().enable(MapperFeature.DETECT_PARAMETER_NAMES);
                  JsonMapper built = JsonMapper.builder().findAndAddModules().enable(MapperFeature.DETECT_PARAMETER_NAMES).build();
              }
              """,
            spec -> spec.markers(classpathWith("com.fasterxml.jackson.module.paramnames.ParameterNamesModule"))
          )
        );
    }

    private static JavaSourceSet classpathWith(String type) {
        return new JavaSourceSet(randomId(), "main", List.of(JavaType.ShallowClass.build(type)), Map.of());
    }

    @Test
    void enableOnMapperOfKotlinModule() {
        rewriteRun(
          spec -> spec.parser(KotlinParser.builder().classpathFromResources(new InMemoryExecutionContext(),
            "jackson-annotations-2",
            "jackson-core-2",
            "jackson-databind-2",
            "jackson-module-kotlin-2")),
          //language=kotlin
          kotlin(
            """
              package com.fasterxml.jackson.module.paramnames

              class ParameterNamesModule : com.fasterxml.jackson.databind.module.SimpleModule()
              """
          ),
          //language=kotlin
          kotlin(
            """
              import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
              import com.fasterxml.jackson.module.paramnames.ParameterNamesModule

              val mapper = jacksonObjectMapper().registerModule(ParameterNamesModule())
              """,
            """
              import com.fasterxml.jackson.databind.MapperFeature
              import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
              import com.fasterxml.jackson.module.paramnames.ParameterNamesModule

              val mapper = jacksonObjectMapper().registerModule(ParameterNamesModule()).enable(MapperFeature.DETECT_PARAMETER_NAMES)
              """
          )
        );
    }

    @Test
    void enableInKotlin() {
        rewriteRun(
          spec -> spec.parser(KotlinParser.builder().classpath(
            "jackson-annotations",
            "jackson-core",
            "jackson-databind",
            "jackson-module-parameter-names")),
          //language=kotlin
          kotlin(
            """
              import com.fasterxml.jackson.databind.ObjectMapper
              import com.fasterxml.jackson.module.paramnames.ParameterNamesModule

              val mapper: ObjectMapper = ObjectMapper().registerModule(ParameterNamesModule())
              """,
            """
              import com.fasterxml.jackson.databind.MapperFeature
              import com.fasterxml.jackson.databind.ObjectMapper
              import com.fasterxml.jackson.module.paramnames.ParameterNamesModule

              val mapper: ObjectMapper = ObjectMapper().registerModule(ParameterNamesModule()).enable(MapperFeature.DETECT_PARAMETER_NAMES)
              """
          )
        );
    }

    @Nested
    class NoChange {

        @Test
        void otherModule() {
            rewriteRun(
              //language=java
              java(
                """
                  import com.fasterxml.jackson.databind.ObjectMapper;
                  import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

                  class Test {
                      ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
                  }
                  """
              )
            );
        }

        @Test
        void moduleNotOnClasspath() {
            rewriteRun(
              //language=java
              java(
                """
                  import com.fasterxml.jackson.databind.ObjectMapper;

                  class Test {
                      ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
                  }
                  """,
                spec -> spec.markers(classpathWith("com.fasterxml.jackson.datatype.jsr310.JavaTimeModule"))
              )
            );
        }

        @Test
        void mapperReceivedAsParameter() {
            rewriteRun(
              //language=java
              java(
                """
                  import com.fasterxml.jackson.databind.ObjectMapper;
                  import com.fasterxml.jackson.module.paramnames.ParameterNamesModule;

                  class Test {
                      void configure(ObjectMapper mapper) {
                          mapper.registerModule(new ParameterNamesModule());
                      }
                  }
                  """
              )
            );
        }

        @Test
        void builderReceivedAsParameter() {
            rewriteRun(
              //language=java
              java(
                """
                  import com.fasterxml.jackson.databind.json.JsonMapper;
                  import com.fasterxml.jackson.module.paramnames.ParameterNamesModule;

                  class Test {
                      void configure(JsonMapper.Builder builder) {
                          builder.addModule(new ParameterNamesModule());
                      }
                  }
                  """
              )
            );
        }
    }
}
