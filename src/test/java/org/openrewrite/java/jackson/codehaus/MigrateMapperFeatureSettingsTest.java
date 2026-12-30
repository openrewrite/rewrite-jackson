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

import static org.openrewrite.java.Assertions.java;

class MigrateMapperFeatureSettingsTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec
          .recipe(new MigrateMapperFeatureSettings())
          .parser(JavaParser.fromJavaVersion().classpathFromResources(new InMemoryExecutionContext(),
            "jackson-core-asl", "jackson-mapper-asl"));
    }

    @DocumentExample
    @Test
    void mapperFeatureStaysOnItsDirection() {
        rewriteRun(
          //language=java
          java(
            """
              import org.codehaus.jackson.map.DeserializationConfig;
              import org.codehaus.jackson.map.ObjectMapper;
              import org.codehaus.jackson.map.SerializationConfig;

              class Test {
                  void configure(ObjectMapper mapper, boolean sorted) {
                      mapper.configure(DeserializationConfig.Feature.AUTO_DETECT_FIELDS, false);
                      mapper.enable(SerializationConfig.Feature.USE_STATIC_TYPING);
                      mapper.disable(SerializationConfig.Feature.AUTO_DETECT_GETTERS, SerializationConfig.Feature.AUTO_DETECT_IS_GETTERS);
                      mapper.configure(SerializationConfig.Feature.SORT_PROPERTIES_ALPHABETICALLY, sorted);
                  }
              }
              """,
            """
              import org.codehaus.jackson.map.DeserializationConfig;
              import org.codehaus.jackson.map.ObjectMapper;
              import org.codehaus.jackson.map.SerializationConfig;

              class Test {
                  void configure(ObjectMapper mapper, boolean sorted) {
                      mapper.setDeserializationConfig(mapper.getDeserializationConfig().without(DeserializationConfig.Feature.AUTO_DETECT_FIELDS));
                      mapper.setSerializationConfig(mapper.getSerializationConfig().with(SerializationConfig.Feature.USE_STATIC_TYPING));
                      mapper.setSerializationConfig(mapper.getSerializationConfig().without(SerializationConfig.Feature.AUTO_DETECT_GETTERS, SerializationConfig.Feature.AUTO_DETECT_IS_GETTERS));
                      mapper.setSerializationConfig(sorted ? mapper.getSerializationConfig().with(SerializationConfig.Feature.SORT_PROPERTIES_ALPHABETICALLY) : mapper.getSerializationConfig().without(SerializationConfig.Feature.SORT_PROPERTIES_ALPHABETICALLY));
                  }
              }
              """
          )
        );
    }

    @Test
    void keepLineBreakAndCommentBeforeCall() {
        rewriteRun(
          //language=java
          java(
            """
              import org.codehaus.jackson.map.ObjectMapper;
              import org.codehaus.jackson.map.SerializationConfig;

              class Test {
                  void configure(ObjectMapper mapper) {
                      mapper
                          // fail on unknown types
                          .enable(SerializationConfig.Feature.USE_STATIC_TYPING);
                  }
              }
              """,
            """
              import org.codehaus.jackson.map.ObjectMapper;
              import org.codehaus.jackson.map.SerializationConfig;

              class Test {
                  void configure(ObjectMapper mapper) {
                      mapper
                          // fail on unknown types
                          .setSerializationConfig(mapper.getSerializationConfig().with(SerializationConfig.Feature.USE_STATIC_TYPING));
                  }
              }
              """
          )
        );
    }

    @Test
    void writeNullPropertiesBecomesInclusion() {
        rewriteRun(
          //language=java
          java(
            """
              import org.codehaus.jackson.map.ObjectMapper;
              import org.codehaus.jackson.map.SerializationConfig;

              class Test {
                  void configure(ObjectMapper mapper, ObjectMapper other) {
                      mapper.configure(SerializationConfig.Feature.WRITE_NULL_PROPERTIES, false);
                      other.enable(SerializationConfig.Feature.WRITE_NULL_PROPERTIES);
                  }
              }
              """,
            """
              import org.codehaus.jackson.map.ObjectMapper;
              import org.codehaus.jackson.map.annotate.JsonSerialize;

              class Test {
                  void configure(ObjectMapper mapper, ObjectMapper other) {
                      mapper.setSerializationInclusion(JsonSerialize.Inclusion.NON_NULL);
                      other.setSerializationInclusion(JsonSerialize.Inclusion.ALWAYS);
                  }
              }
              """
          )
        );
    }

    @Test
    void chainedCallsAreAllRewritten() {
        rewriteRun(
          //language=java
          java(
            """
              import org.codehaus.jackson.map.ObjectMapper;
              import org.codehaus.jackson.map.SerializationConfig;

              class Test {
                  ObjectMapper mapper = new ObjectMapper()
                      // nulls
                      .configure(SerializationConfig.Feature.WRITE_NULL_PROPERTIES, false)
                      .configure(SerializationConfig.Feature.WRITE_NULL_PROPERTIES, true);
              }
              """,
            """
              import org.codehaus.jackson.map.ObjectMapper;
              import org.codehaus.jackson.map.annotate.JsonSerialize;

              class Test {
                  ObjectMapper mapper = new ObjectMapper()
                      // nulls
                      .setSerializationInclusion(JsonSerialize.Inclusion.NON_NULL)
                      .setSerializationInclusion(JsonSerialize.Inclusion.ALWAYS);
              }
              """
          )
        );
    }

    @Test
    void whatCannotBeRewrittenIsMarked() {
        rewriteRun(
          //language=java
          java(
            """
              import org.codehaus.jackson.map.ObjectMapper;
              import org.codehaus.jackson.map.SerializationConfig;

              class Test {
                  ObjectMapper mapper() {
                      return new ObjectMapper();
                  }

                  boolean configure(ObjectMapper mapper, boolean nulls) {
                      mapper().configure(SerializationConfig.Feature.AUTO_DETECT_FIELDS, false);
                      mapper.enable(SerializationConfig.Feature.AUTO_DETECT_FIELDS, SerializationConfig.Feature.INDENT_OUTPUT);
                      mapper().disable(SerializationConfig.Feature.AUTO_DETECT_FIELDS, SerializationConfig.Feature.AUTO_DETECT_GETTERS);
                      mapper.configure(SerializationConfig.Feature.WRITE_NULL_PROPERTIES, nulls);
                      return mapper.getSerializationConfig().isEnabled(SerializationConfig.Feature.WRITE_NULL_PROPERTIES);
                  }
              }
              """,
            """
              import org.codehaus.jackson.map.ObjectMapper;
              import org.codehaus.jackson.map.SerializationConfig;
              import org.codehaus.jackson.map.annotate.JsonSerialize;

              class Test {
                  ObjectMapper mapper() {
                      return new ObjectMapper();
                  }

                  boolean configure(ObjectMapper mapper, boolean nulls) {
                      /*~~(In Jackson 2 `AUTO_DETECT_FIELDS` is a `MapperFeature`, which `ObjectMapper` applies to both serialization and deserialization. To set it only for serialization, pass `mapper.getSerializationConfig().with(feature)` or `.without(feature)` to `mapper.setConfig`.)~~>*/mapper().configure(SerializationConfig.Feature.AUTO_DETECT_FIELDS, false);
                      /*~~(In Jackson 2 `AUTO_DETECT_FIELDS` is a `MapperFeature`, which `ObjectMapper` applies to both serialization and deserialization. To set it only for serialization, take it out of this call and pass `mapper.getSerializationConfig().with(feature)` or `.without(feature)` to `mapper.setConfig`.)~~>*/mapper.enable(SerializationConfig.Feature.AUTO_DETECT_FIELDS, SerializationConfig.Feature.INDENT_OUTPUT);
                      /*~~(In Jackson 2 `AUTO_DETECT_FIELDS` and `AUTO_DETECT_GETTERS` are `MapperFeature` constants, which `ObjectMapper` applies to both serialization and deserialization. To set them only for serialization, pass `mapper.getSerializationConfig().with(feature)` or `.without(feature)` to `mapper.setConfig`.)~~>*/mapper().disable(SerializationConfig.Feature.AUTO_DETECT_FIELDS, SerializationConfig.Feature.AUTO_DETECT_GETTERS);
                      mapper.setSerializationInclusion(nulls ? JsonSerialize.Inclusion.ALWAYS : JsonSerialize.Inclusion.NON_NULL);
                      return mapper.getSerializationConfig().isEnabled(/*~~(Jackson 2 has no `WRITE_NULL_PROPERTIES`. To leave out null properties, call `ObjectMapper.setSerializationInclusion(JsonInclude.Include.NON_NULL)`.)~~>*/SerializationConfig.Feature.WRITE_NULL_PROPERTIES);
                  }
              }
              """
          )
        );
    }

    @Test
    void otherFeaturesAreLeftAlone() {
        rewriteRun(
          //language=java
          java(
            """
              import org.codehaus.jackson.map.DeserializationConfig;
              import org.codehaus.jackson.map.ObjectMapper;
              import org.codehaus.jackson.map.SerializationConfig;

              class Test {
                  void configure(ObjectMapper mapper) {
                      mapper.configure(SerializationConfig.Feature.INDENT_OUTPUT, true);
                      mapper.disable(DeserializationConfig.Feature.FAIL_ON_UNKNOWN_PROPERTIES);
                      mapper.setSerializationConfig(mapper.getSerializationConfig().with(SerializationConfig.Feature.AUTO_DETECT_FIELDS));
                  }
              }
              """
          )
        );
    }
}
