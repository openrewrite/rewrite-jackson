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

class UpgradeJackson_2_3_KeepJackson2DefaultsTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec
          .parser(JavaParser.fromJavaVersion().classpath(
            "jackson-annotations",
            "jackson-core",
            "jackson-databind",
            "jackson-datatype-jsr310",
            "jackson-module-parameter-names"))
          .recipeFromResources("org.openrewrite.java.jackson.UpgradeJackson_2_3_KeepJackson2Defaults");
    }

    @DocumentExample
    @Test
    void keepFeaturesThatMatchJackson3Defaults() {
        rewriteRun(
          //language=java
          java(
            """
              import com.fasterxml.jackson.databind.DeserializationFeature;
              import com.fasterxml.jackson.databind.MapperFeature;
              import com.fasterxml.jackson.databind.json.JsonMapper;

              class Test {
                  JsonMapper create() {
                      return JsonMapper.builder()
                              .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
                              .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                              .build();
                  }
              }
              """,
            """
              import tools.jackson.databind.DeserializationFeature;
              import tools.jackson.databind.MapperFeature;
              import tools.jackson.databind.json.JsonMapper;

              class Test {
                  JsonMapper create() {
                      return JsonMapper.builderWithJackson2Defaults()
                              .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
                              .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                              .build();
                  }
              }
              """
          )
        );
    }

    @Test
    void configureBuilderTheSettersAreFoldedInto() {
        rewriteRun(
          //language=java
          java(
            """
              import com.fasterxml.jackson.databind.ObjectMapper;
              import com.fasterxml.jackson.databind.SerializationFeature;

              class Test {
                  ObjectMapper create() {
                      ObjectMapper mapper = new ObjectMapper();
                      mapper.disable(SerializationFeature.INDENT_OUTPUT);
                      return mapper;
                  }
              }
              """,
            """
              import tools.jackson.databind.ObjectMapper;
              import tools.jackson.databind.SerializationFeature;
              import tools.jackson.databind.json.JsonMapper;

              class Test {
                  ObjectMapper create() {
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
    void datesStayTimestampsThroughJackson2Defaults() {
        rewriteRun(
          //language=java
          java(
            """
              import com.fasterxml.jackson.databind.ObjectMapper;
              import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

              class Test {
                  ObjectMapper create() {
                      ObjectMapper mapper = new ObjectMapper();
                      mapper.registerModule(new JavaTimeModule());
                      return mapper;
                  }
              }
              """,
            """
              import tools.jackson.databind.ObjectMapper;
              import tools.jackson.databind.json.JsonMapper;

              class Test {
                  ObjectMapper create() {
                      ObjectMapper mapper = JsonMapper.builderWithJackson2Defaults().build();
                      return mapper;
                  }
              }
              """
          )
        );
    }

    @Test
    void buildMapperOfOtherFormat() {
        rewriteRun(
          spec -> spec.parser(JavaParser.fromJavaVersion().classpathFromResources(new InMemoryExecutionContext(),
            "jackson-annotations-2",
            "jackson-core-2",
            "jackson-databind-2",
            "jackson-dataformat-cbor-2")),
          //language=java
          java(
            """
              import com.fasterxml.jackson.dataformat.cbor.databind.CBORMapper;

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
    void buildXmlMapper() {
        rewriteRun(
          spec -> spec.parser(JavaParser.fromJavaVersion().classpathFromResources(new InMemoryExecutionContext(),
            "jackson-annotations-2",
            "jackson-core-2",
            "jackson-databind-2",
            "jackson-dataformat-xml-2")),
          //language=java
          java(
            """
              import com.fasterxml.jackson.dataformat.xml.XmlMapper;

              class Test {
                  XmlMapper created = new XmlMapper();
                  XmlMapper built = XmlMapper.builder().build();
              }
              """,
            """
              import tools.jackson.dataformat.xml.XmlMapper;

              class Test {
                  XmlMapper created = XmlMapper.builderWithJackson2Defaults().build();
                  XmlMapper built = XmlMapper.builderWithJackson2Defaults().build();
              }
              """
          )
        );
    }

    @Test
    void buildJackson1Mapper() {
        rewriteRun(
          spec -> spec.parser(JavaParser.fromJavaVersion().classpathFromResources(new InMemoryExecutionContext(),
            "jackson-core-asl",
            "jackson-mapper-asl",
            "jackson-annotations-2",
            "jackson-core-2",
            "jackson-databind-2")),
          //language=java
          java(
            """
              import org.codehaus.jackson.map.ObjectMapper;

              class Test {
                  ObjectMapper mapper = new ObjectMapper();
              }
              """,
            """
              import tools.jackson.databind.ObjectMapper;
              import tools.jackson.databind.json.JsonMapper;

              class Test {
                  ObjectMapper mapper = JsonMapper.builderWithJackson2Defaults().build();
              }
              """
          )
        );
    }

    @Test
    void keepDetectingParameterNames() {
        rewriteRun(
          //language=java
          java(
            """
              import com.fasterxml.jackson.databind.ObjectMapper;
              import com.fasterxml.jackson.databind.json.JsonMapper;
              import com.fasterxml.jackson.module.paramnames.ParameterNamesModule;

              class Test {
                  JsonMapper built = JsonMapper.builder()
                          .addModule(new ParameterNamesModule())
                          .build();

                  ObjectMapper create() {
                      ObjectMapper mapper = new ObjectMapper();
                      mapper.registerModule(new ParameterNamesModule());
                      return mapper;
                  }
              }
              """,
            """
              import tools.jackson.databind.MapperFeature;
              import tools.jackson.databind.ObjectMapper;
              import tools.jackson.databind.json.JsonMapper;

              class Test {
                  JsonMapper built = JsonMapper.builderWithJackson2Defaults()
                          .enable(MapperFeature.DETECT_PARAMETER_NAMES)
                          .build();

                  ObjectMapper create() {
                      return JsonMapper.builderWithJackson2Defaults()
                              .enable(MapperFeature.DETECT_PARAMETER_NAMES)
                              .build();
                  }
              }
              """
          )
        );
    }

    @Test
    void keepDetectingParameterNamesOnBuilderWithFactory() {
        rewriteRun(
          //language=java
          java(
            """
              import com.fasterxml.jackson.core.JsonFactory;
              import com.fasterxml.jackson.databind.json.JsonMapper;
              import com.fasterxml.jackson.module.paramnames.ParameterNamesModule;

              class Test {
                  JsonMapper create(JsonFactory factory) {
                      return JsonMapper.builder(factory)
                              .addModule(new ParameterNamesModule())
                              .build();
                  }
              }
              """,
            """
              import tools.jackson.databind.MapperFeature;
              import tools.jackson.databind.json.JsonMapper;
              import tools.jackson.core.json.JsonFactory;

              class Test {
                  JsonMapper create(JsonFactory factory) {
                      return JsonMapper.builder(factory)
                              .configureForJackson2()
                              .enable(MapperFeature.DETECT_PARAMETER_NAMES)
                              .build();
                  }
              }
              """
          )
        );
    }

    @Test
    void keepDetectingParameterNamesOnBuilderHeldInVariable() {
        rewriteRun(
          //language=java
          java(
            """
              import com.fasterxml.jackson.databind.json.JsonMapper;
              import com.fasterxml.jackson.module.paramnames.ParameterNamesModule;

              class Test {
                  JsonMapper create() {
                      JsonMapper.Builder builder = JsonMapper.builder();
                      builder.addModule(new ParameterNamesModule());
                      return builder.build();
                  }
              }
              """,
            """
              import tools.jackson.databind.MapperFeature;
              import tools.jackson.databind.json.JsonMapper;

              class Test {
                  JsonMapper create() {
                      JsonMapper.Builder builder = JsonMapper.builderWithJackson2Defaults();
                      builder.enable(MapperFeature.DETECT_PARAMETER_NAMES);
                      return builder.build();
                  }
              }
              """
          )
        );
    }

    @Test
    void commentWhereXmlFactoryFeaturesAreReset() {
        rewriteRun(
          spec -> spec.parser(JavaParser.fromJavaVersion().classpathFromResources(new InMemoryExecutionContext(),
            "jackson-annotations-2",
            "jackson-core-2",
            "jackson-databind-2",
            "jackson-dataformat-xml-2")),
          //language=java
          java(
            """
              import com.fasterxml.jackson.dataformat.xml.XmlFactory;
              import com.fasterxml.jackson.dataformat.xml.XmlMapper;

              class Test {
                  XmlMapper unconfigured = XmlMapper.builder(new XmlFactory()).build();

                  XmlMapper create(XmlFactory factory) {
                      return new XmlMapper(factory);
                  }
              }
              """,
            """
              import tools.jackson.dataformat.xml.XmlFactory;
              import tools.jackson.dataformat.xml.XmlMapper;

              class Test {
                  XmlMapper unconfigured = XmlMapper.builder(new XmlFactory()).configureForJackson2().build();

                  XmlMapper create(XmlFactory factory) {
                      // TODO configureForJackson2() also resets the XML features set on the factory. Set those on this builder instead, after that call.
                      return XmlMapper.builder(factory).configureForJackson2().build();
                  }
              }
              """
          )
        );
    }

    @Test
    void keepMapperWrittenForJackson3() {
        rewriteRun(
          spec -> spec.parser(JavaParser.fromJavaVersion().classpathFromResources(new InMemoryExecutionContext(),
            "jackson-annotations-2", "jackson-core-3", "jackson-databind-3")),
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
    void configureMappersOfKotlinModule() {
        rewriteRun(
          spec -> spec.parser(KotlinParser.builder().classpathFromResources(new InMemoryExecutionContext(),
            "jackson-annotations-2",
            "jackson-core-2",
            "jackson-databind-2",
            "jackson-module-kotlin-2")),
          //language=kotlin
          kotlin(
            """
              import com.fasterxml.jackson.module.kotlin.jacksonMapperBuilder
              import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper

              val mapper = jacksonObjectMapper()
              val built = jacksonMapperBuilder()
                  .build()
              """,
            """
              import tools.jackson.module.kotlin.jacksonMapperBuilder

              val mapper = jacksonMapperBuilder().configureForJackson2().build()
              val built = jacksonMapperBuilder()
                  .configureForJackson2()
                  .build()
              """
          )
        );
    }

    @Test
    void keepDefaultsInKotlin() {
        rewriteRun(
          spec -> spec.parser(KotlinParser.builder().classpath(
            "jackson-annotations",
            "jackson-core",
            "jackson-databind",
            "jackson-datatype-jsr310",
            "jackson-module-parameter-names")),
          //language=kotlin
          kotlin(
            """
              import com.fasterxml.jackson.databind.ObjectMapper
              import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule
              import com.fasterxml.jackson.module.paramnames.ParameterNamesModule

              class Test {
                  val mapper: ObjectMapper = ObjectMapper()
                      .registerModule(ParameterNamesModule())
                      .registerModule(JavaTimeModule())
              }
              """,
            """
              import tools.jackson.databind.MapperFeature
              import tools.jackson.databind.ObjectMapper
              import tools.jackson.databind.json.JsonMapper

              class Test {
                  val mapper: ObjectMapper = JsonMapper.builderWithJackson2Defaults()
                      .enable(MapperFeature.DETECT_PARAMETER_NAMES)
                      .build()
              }
              """
          )
        );
    }
}
