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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.openrewrite.DocumentExample;
import org.openrewrite.InMemoryExecutionContext;
import org.openrewrite.java.JavaParser;
import org.openrewrite.test.RecipeSpec;
import org.openrewrite.test.RewriteTest;

import static org.openrewrite.java.Assertions.java;
import static org.openrewrite.java.Assertions.mavenProject;
import static org.openrewrite.java.Assertions.srcTestJava;
import static org.openrewrite.maven.Assertions.pomXml;
import static org.openrewrite.test.SourceSpecs.other;
import static org.openrewrite.test.SourceSpecs.text;

class FindJackson1CodeThatBehavesDifferentlyOnJackson2Test implements RewriteTest {

    //language=java
    private static final String MOCKITO = """
            package org.mockito;
            public class Mockito {
                public static <T> T mock(Class<T> type) { return null; }
            }
            """;

    //language=java
    private static final String MOCK = """
            package org.mockito;
            public @interface Mock {}
            """;

    @Override
    public void defaults(RecipeSpec spec) {
        spec.recipe(new FindJackson1CodeThatBehavesDifferentlyOnJackson2())
                .parser(JavaParser.fromJavaVersion()
                        .classpathFromResources(new InMemoryExecutionContext(), "jackson-core-asl", "jackson-mapper-asl")
                        .dependsOn(MOCKITO, MOCK));
    }

    @DocumentExample
    @Test
    void overrideOfParserDelegate() {
        rewriteRun(
                //language=java
                java(
                        """
                                import org.codehaus.jackson.JsonParser;
                                import org.codehaus.jackson.util.JsonParserDelegate;

                                import java.io.IOException;

                                class Validating extends JsonParserDelegate {
                                    Validating(JsonParser parser) {
                                        super(parser);
                                    }

                                    @Override
                                    public String getText() throws IOException {
                                        return check(super.getText());
                                    }

                                    private String check(String text) {
                                        return text;
                                    }
                                }
                                """,
                        """
                                import org.codehaus.jackson.JsonParser;
                                import org.codehaus.jackson.util.JsonParserDelegate;

                                import java.io.IOException;

                                class Validating extends JsonParserDelegate {
                                    Validating(JsonParser parser) {
                                        super(parser);
                                    }

                                    @Override
                                    public String /*~~(Jackson 2's deserializers read values through other parser methods than Jackson 1's, such as getValueAsString() and getIntValue(), so this override may no longer see every value it checks or changes)~~>*/getText() throws IOException {
                                        return check(super.getText());
                                    }

                                    private String check(String text) {
                                        return text;
                                    }
                                }
                                """
                )
        );
    }

    @Test
    void overrideInAnonymousParserDelegate() {
        rewriteRun(
                //language=java
                java(
                        """
                                import org.codehaus.jackson.JsonParser;
                                import org.codehaus.jackson.util.JsonParserDelegate;

                                import java.io.IOException;

                                class Validator {
                                    JsonParser wrap(JsonParser parser) {
                                        return new JsonParserDelegate(parser) {
                                            @Override
                                            public String getText() throws IOException {
                                                return delegate.getText().trim();
                                            }
                                        };
                                    }
                                }
                                """,
                        """
                                import org.codehaus.jackson.JsonParser;
                                import org.codehaus.jackson.util.JsonParserDelegate;

                                import java.io.IOException;

                                class Validator {
                                    JsonParser wrap(JsonParser parser) {
                                        return new JsonParserDelegate(parser) {
                                            @Override
                                            public String /*~~(Jackson 2's deserializers read values through other parser methods than Jackson 1's, such as getValueAsString() and getIntValue(), so this override may no longer see every value it checks or changes)~~>*/getText() throws IOException {
                                                return delegate.getText().trim();
                                            }
                                        };
                                    }
                                }
                                """
                )
        );
    }

    @Test
    void mocksOfConfigsThatJackson2MakesFinal() {
        rewriteRun(
                //language=java
                java(
                        """
                                import org.codehaus.jackson.map.DeserializationConfig;
                                import org.codehaus.jackson.map.SerializationConfig;
                                import org.mockito.Mock;
                                import org.mockito.Mockito;

                                class ConfigTest {
                                    @Mock
                                    DeserializationConfig deserializationConfig;

                                    SerializationConfig serializationConfig = Mockito.mock(SerializationConfig.class);
                                }
                                """,
                        """
                                import org.codehaus.jackson.map.DeserializationConfig;
                                import org.codehaus.jackson.map.SerializationConfig;
                                import org.mockito.Mock;
                                import org.mockito.Mockito;

                                class ConfigTest {
                                    /*~~(Jackson 2's DeserializationConfig is final, which EasyMock and Mockito before 5 can't mock: use a real instance, or Mockito's inline mock maker, the default from Mockito 5)~~>*/@Mock
                                    DeserializationConfig deserializationConfig;

                                    SerializationConfig serializationConfig = /*~~(Jackson 2's SerializationConfig is final, which EasyMock and Mockito before 5 can't mock: use a real instance, or Mockito's inline mock maker, the default from Mockito 5)~~>*/Mockito.mock(SerializationConfig.class);
                                }
                                """
                )
        );
    }

    @Test
    void expectedParseException() {
        rewriteRun(
                //language=java
                java(
                        """
                                import org.codehaus.jackson.JsonParseException;
                                import org.codehaus.jackson.map.ObjectMapper;

                                class ReadTest {
                                    Class<? extends Exception> expected = JsonParseException.class;

                                    void read() throws Exception {
                                        new ObjectMapper().readTree("{");
                                    }
                                }
                                """,
                        """
                                import org.codehaus.jackson.JsonParseException;
                                import org.codehaus.jackson.map.ObjectMapper;

                                class ReadTest {
                                    Class<? extends Exception> expected = /*~~(Jackson 2 reports some input that Jackson 1 rejected with a JsonParseException, such as truncated JSON, with a JsonMappingException such as MismatchedInputException instead)~~>*/JsonParseException.class;

                                    void read() throws Exception {
                                        new ObjectMapper().readTree("{");
                                    }
                                }
                                """
                )
        );
    }

    @Test
    void copyOfJackson1SourceIsLeftAlone() {
        rewriteRun(
                //language=java
                java(
                        """
                                package org.codehaus.jackson.util;

                                import org.codehaus.jackson.JsonParser;

                                import java.io.IOException;

                                public class JsonParserSequence extends JsonParserDelegate {
                                    JsonParserSequence(JsonParser parser) {
                                        super(parser);
                                    }

                                    @Override
                                    public String getText() throws IOException {
                                        return super.getText();
                                    }
                                }
                                """
                )
        );
    }

    @CsvSource({"mockito-core,5.11.0", "mockito-inline,4.11.0"})
    @ParameterizedTest
    void mocksOfFinalConfigsWithMockitosInlineMockMaker(String artifactId, String version) {
        rewriteRun(
                mavenProject("my-app",
                        //language=java
                        srcTestJava(java(
                                """
                                        import org.codehaus.jackson.map.SerializationConfig;
                                        import org.mockito.Mock;
                                        import org.mockito.Mockito;

                                        class ConfigTest {
                                            @Mock
                                            SerializationConfig mocked;
                                            SerializationConfig serializationConfig = Mockito.mock(SerializationConfig.class);
                                        }
                                        """
                        )),
                        //language=xml
                        pomXml(
                                """
                                        <project>
                                            <modelVersion>4.0.0</modelVersion>
                                            <groupId>com.mycompany.app</groupId>
                                            <artifactId>my-app</artifactId>
                                            <version>1</version>
                                            <dependencies>
                                                <dependency>
                                                    <groupId>org.mockito</groupId>
                                                    <artifactId>%s</artifactId>
                                                    <version>%s</version>
                                                    <scope>test</scope>
                                                </dependency>
                                            </dependencies>
                                        </project>
                                        """.formatted(artifactId, version)
                        )
                )
        );
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void mocksOfFinalConfigsWhereAMockitoExtensionsFileSelectsTheInlineMockMaker(boolean parsedAsText) {
        var mockMaker = "src/test/resources/mockito-extensions/org.mockito.plugins.MockMaker";
        rewriteRun(
                mavenProject("my-app",
                        //language=java
                        srcTestJava(java(
                                """
                                        import org.codehaus.jackson.map.SerializationConfig;
                                        import org.mockito.Mockito;

                                        class ConfigTest {
                                            SerializationConfig serializationConfig = Mockito.mock(SerializationConfig.class);
                                        }
                                        """
                        )),
                        // A file with no extension may reach the recipe unparsed, as a Quark
                        parsedAsText ? text("mock-maker-inline", spec -> spec.path(mockMaker)) :
                                other("mock-maker-inline", spec -> spec.path(mockMaker)),
                        //language=xml
                        pomXml(
                                """
                                        <project>
                                            <modelVersion>4.0.0</modelVersion>
                                            <groupId>com.mycompany.app</groupId>
                                            <artifactId>my-app</artifactId>
                                            <version>1</version>
                                            <dependencies>
                                                <dependency>
                                                    <groupId>org.mockito</groupId>
                                                    <artifactId>mockito-core</artifactId>
                                                    <version>4.11.0</version>
                                                    <scope>test</scope>
                                                </dependency>
                                            </dependencies>
                                        </project>
                                        """
                        )
                )
        );
    }

    @Test
    void mocksOfFinalConfigsWhereAMockitoExtensionsFileOutsideAnyProjectSelectsTheInlineMockMaker() {
        rewriteRun(
                // Real LSTs give a resource file like this one no JavaProject
                text("mock-maker-inline", spec -> spec.path("my-app/src/test/resources/mockito-extensions/org.mockito.plugins.MockMaker")),
                mavenProject("my-app",
                        //language=java
                        srcTestJava(java(
                                """
                                        import org.codehaus.jackson.map.SerializationConfig;
                                        import org.mockito.Mockito;

                                        class ConfigTest {
                                            SerializationConfig serializationConfig = Mockito.mock(SerializationConfig.class);
                                        }
                                        """,
                                spec -> spec.path("my-app/src/test/java/ConfigTest.java")
                        )),
                        //language=xml
                        pomXml(
                                """
                                        <project>
                                            <modelVersion>4.0.0</modelVersion>
                                            <groupId>com.mycompany.app</groupId>
                                            <artifactId>my-app</artifactId>
                                            <version>1</version>
                                            <dependencies>
                                                <dependency>
                                                    <groupId>org.mockito</groupId>
                                                    <artifactId>mockito-core</artifactId>
                                                    <version>4.11.0</version>
                                                    <scope>test</scope>
                                                </dependency>
                                            </dependencies>
                                        </project>
                                        """,
                                spec -> spec.path("my-app/pom.xml")
                        )
                )
        );
    }
}
