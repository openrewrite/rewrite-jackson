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
import org.openrewrite.Issue;
import org.openrewrite.java.JavaParser;
import org.openrewrite.kotlin.KotlinParser;
import org.openrewrite.test.RecipeSpec;
import org.openrewrite.test.RewriteTest;

import static org.openrewrite.java.Assertions.java;
import static org.openrewrite.kotlin.Assertions.kotlin;

@Issue("https://github.com/openrewrite/rewrite-spring/issues/1395")
class RemoveUnusedBuiltInModuleImportsTest implements RewriteTest {

    private static final String[] CLASSPATH = {
      "jackson-annotations",
      "jackson-core",
      "jackson-databind",
      "jackson-datatype-jsr310",
      "jackson-datatype-jdk8",
      "jackson-module-parameter-names"};

    @Override
    public void defaults(RecipeSpec spec) {
        spec.recipe(new RemoveUnusedBuiltInModuleImports())
          .parser(JavaParser.fromJavaVersion().classpath(CLASSPATH));
    }

    @DocumentExample
    @Test
    void seeTagBetweenOtherTags() {
        rewriteRun(
          //language=java
          java(
            """
              import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

              /**
               * Json utilities.
               *
               * @author guqing
               * @see JavaTimeModule
               * @since 2.0.0
               */
              class JsonUtils {
              }
              """,
            """
              /**
               * Json utilities.
               *
               * @author guqing
               * @since 2.0.0
               */
              class JsonUtils {
              }
              """
          )
        );
    }

    @Test
    void seeTagsAtEndOfComment() {
        rewriteRun(
          //language=java
          java(
            """
              import com.fasterxml.jackson.datatype.jdk8.Jdk8Module;
              import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

              class JsonUtils {
                  /**
                   * Only separated from the description.
                   *
                   * @see JavaTimeModule
                   * @see Jdk8Module the module for `Optional`
                   */
                  int description;

                  /**
                   * @see String
                   * @see JavaTimeModule
                   */
                  int otherTag;
              }
              """,
            """
              class JsonUtils {
                  /**
                   * Only separated from the description.
                   */
                  int description;

                  /**
                   * @see String
                   */
                  int otherTag;
              }
              """
          )
        );
    }

    @Test
    void seeTagAfterTagWithoutDescription() {
        rewriteRun(
          //language=java
          java(
            """
              import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

              class JsonUtils {
                  /**
                   * @param json
                   * @see JavaTimeModule
                   * @since 2
                   */
                  void parameter(String json) {
                  }

                  /**
                   * @throws IllegalStateException
                   * @see JavaTimeModule
                   */
                  void exception() {
                  }

                  /**
                   * @deprecated
                   * @see JavaTimeModule the module
                   */
                  void deprecated() {
                  }
              }
              """,
            """
              class JsonUtils {
                  /**
                   * @param json
                   * @since 2
                   */
                  void parameter(String json) {
                  }

                  /**
                   * @throws IllegalStateException
                   */
                  void exception() {
                  }

                  /**
                   * @deprecated
                   */
                  void deprecated() {
                  }
              }
              """
          )
        );
    }

    @Test
    void commentWithNothingElse() {
        rewriteRun(
          //language=java
          java(
            """
              import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

              class JsonUtils {
                  /** @see JavaTimeModule */
                  int singleLine;

                  /**
                   * @see JavaTimeModule
                   */
                  int multiLine;
              }
              """,
            """
              class JsonUtils {
                  int singleLine;

                  int multiLine;
              }
              """
          )
        );
    }

    @Test
    void linksBecomeCode() {
        rewriteRun(
          //language=java
          java(
            """
              import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

              /**
               * Registers {@link JavaTimeModule}, or {@linkplain JavaTimeModule the time module},
               * by its {@link JavaTimeModule#getTypeId()} as a {@link String}.
               */
              class JsonUtils {
              }
              """,
            """
              /**
               * Registers {@code JavaTimeModule}, or {@code the time module},
               * by its {@code JavaTimeModule#getTypeId()} as a {@link String}.
               */
              class JsonUtils {
              }
              """
          )
        );
    }

    @Test
    void importWithoutAnyReference() {
        rewriteRun(
          spec -> spec.parser(KotlinParser.builder().classpath(CLASSPATH)),
          //language=java
          java(
            """
              import com.fasterxml.jackson.module.paramnames.ParameterNamesModule;

              class JsonUtils {
              }
              """,
            """
              class JsonUtils {
              }
              """
          ),
          //language=kotlin
          kotlin(
            """
              import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule

              class KotlinJsonUtils
              """,
            """
              class KotlinJsonUtils
              """
          )
        );
    }

    @Test
    void onlyTheModuleThatCodeDoesNotUse() {
        rewriteRun(
          //language=java
          java(
            """
              import com.fasterxml.jackson.datatype.jdk8.Jdk8Module;
              import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

              /**
               * @see Jdk8Module
               * @see JavaTimeModule
               */
              class CustomTimeModule extends JavaTimeModule {
              }
              """,
            """
              import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

              /**
               * @see JavaTimeModule
               */
              class CustomTimeModule extends JavaTimeModule {
              }
              """
          )
        );
    }

    @Nested
    class NoChange {
        @Test
        void otherTypesOfTheSamePackages() {
            rewriteRun(
              //language=java
              java(
                """
                  import com.fasterxml.jackson.datatype.jsr310.ser.LocalDateSerializer;

                  /**
                   * @see LocalDateSerializer
                   */
                  class JsonUtils {
                  }
                  """
              )
            );
        }

        @Test
        void moduleUsedInCode() {
            rewriteRun(
              //language=java
              java(
                """
                  import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

                  /**
                   * Customizes the {@link JavaTimeModule}.
                   */
                  class JsonUtils {
                      void customize(JavaTimeModule module) {
                      }
                  }
                  """
              )
            );
        }
    }
}
