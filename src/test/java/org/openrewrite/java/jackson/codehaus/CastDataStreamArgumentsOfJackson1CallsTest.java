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

class CastDataStreamArgumentsOfJackson1CallsTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec
                .recipe(new CastDataStreamArgumentsOfJackson1Calls())
                .parser(JavaParser.fromJavaVersion().classpathFromResources(new InMemoryExecutionContext(),
                        "jackson-core-asl", "jackson-mapper-asl"));
    }

    @DocumentExample
    @Test
    void dataStreamsAreCastToTheirStreamType() {
        rewriteRun(
                //language=java
                java(
                        """
                                import org.codehaus.jackson.JsonFactory;
                                import org.codehaus.jackson.JsonGenerator;
                                import org.codehaus.jackson.map.ObjectMapper;

                                import java.io.DataInputStream;
                                import java.io.DataOutputStream;
                                import java.io.IOException;

                                class Streams {
                                    String read(ObjectMapper mapper, DataInputStream in) throws IOException {
                                        return mapper.readValue(in, String.class);
                                    }

                                    JsonGenerator generator(JsonFactory factory, DataOutputStream out) throws IOException {
                                        return factory.createJsonGenerator(out);
                                    }
                                }
                                """,
                        """
                                import org.codehaus.jackson.JsonFactory;
                                import org.codehaus.jackson.JsonGenerator;
                                import org.codehaus.jackson.map.ObjectMapper;

                                import java.io.*;

                                class Streams {
                                    String read(ObjectMapper mapper, DataInputStream in) throws IOException {
                                        return mapper.readValue((InputStream) in, String.class);
                                    }

                                    JsonGenerator generator(JsonFactory factory, DataOutputStream out) throws IOException {
                                        return factory.createJsonGenerator((OutputStream) out);
                                    }
                                }
                                """
                )
        );
    }

    @Test
    void plainStreamsAndOtherLibrariesAreLeftAlone() {
        rewriteRun(
                //language=java
                java(
                        """
                                import org.codehaus.jackson.map.ObjectMapper;

                                import java.io.DataInputStream;
                                import java.io.IOException;
                                import java.io.InputStream;

                                class Streams {
                                    String read(ObjectMapper mapper, InputStream in, DataInputStream data) throws IOException {
                                        data.readFully(new byte[0]);
                                        return mapper.readValue(in, String.class);
                                    }
                                }
                                """
                )
        );
    }
}
