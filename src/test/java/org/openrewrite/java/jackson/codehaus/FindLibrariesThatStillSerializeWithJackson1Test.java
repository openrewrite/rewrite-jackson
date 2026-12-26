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
import org.openrewrite.test.RecipeSpec;
import org.openrewrite.test.RewriteTest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.openrewrite.java.Assertions.mavenProject;
import static org.openrewrite.maven.Assertions.pomXml;

class FindLibrariesThatStillSerializeWithJackson1Test implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec.recipe(new FindLibrariesThatStillSerializeWithJackson1());
    }

    @DocumentExample
    @Test
    void resteasyJacksonProviderAndOldSpringHateoas() {
        rewriteRun(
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
                                            <groupId>org.jboss.resteasy</groupId>
                                            <artifactId>resteasy-jackson-provider</artifactId>
                                            <version>2.3.3.Final</version>
                                        </dependency>
                                        <dependency>
                                            <groupId>org.springframework.hateoas</groupId>
                                            <artifactId>spring-hateoas</artifactId>
                                            <version>0.3.0.RELEASE</version>
                                        </dependency>
                                    </dependencies>
                                </project>
                                """,
                        """
                                <project>
                                    <modelVersion>4.0.0</modelVersion>
                                    <groupId>com.mycompany.app</groupId>
                                    <artifactId>my-app</artifactId>
                                    <version>1</version>
                                    <dependencies>
                                        <!--~~(Serializes with Jackson 1, so it ignores the Jackson 2 annotations the migration moves the code to: RESTEasy's Jackson provider; replace it with resteasy-jackson2-provider)~~>--><dependency>
                                            <groupId>org.jboss.resteasy</groupId>
                                            <artifactId>resteasy-jackson-provider</artifactId>
                                            <version>2.3.3.Final</version>
                                        </dependency>
                                        <!--~~(Serializes with Jackson 1, so it ignores the Jackson 2 annotations the migration moves the code to: Spring HATEOAS before 0.4; upgrade it to a version built on Jackson 2)~~>--><dependency>
                                            <groupId>org.springframework.hateoas</groupId>
                                            <artifactId>spring-hateoas</artifactId>
                                            <version>0.3.0.RELEASE</version>
                                        </dependency>
                                    </dependencies>
                                </project>
                                """
                )
        );
    }

    @Test
    void springHateoasBuiltOnJackson2IsLeftAlone() {
        rewriteRun(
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
                                            <groupId>org.springframework.hateoas</groupId>
                                            <artifactId>spring-hateoas</artifactId>
                                            <version>0.4.0.RELEASE</version>
                                        </dependency>
                                    </dependencies>
                                </project>
                                """
                )
        );
    }

    @Test
    void springHateoasBroughtInTransitively() {
        rewriteRun(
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
                                            <groupId>org.springframework.data</groupId>
                                            <artifactId>spring-data-rest-repository</artifactId>
                                            <version>1.0.0.RELEASE</version>
                                        </dependency>
                                    </dependencies>
                                </project>
                                """,
                        """
                                <project>
                                    <modelVersion>4.0.0</modelVersion>
                                    <groupId>com.mycompany.app</groupId>
                                    <artifactId>my-app</artifactId>
                                    <version>1</version>
                                    <dependencies>
                                        <!--~~(Brings in org.springframework.hateoas:spring-hateoas:0.3.0.RELEASE, which serializes with Jackson 1, so it ignores the Jackson 2 annotations the migration moves the code to: Spring HATEOAS before 0.4; upgrade it to a version built on Jackson 2)~~>--><dependency>
                                            <groupId>org.springframework.data</groupId>
                                            <artifactId>spring-data-rest-repository</artifactId>
                                            <version>1.0.0.RELEASE</version>
                                        </dependency>
                                    </dependencies>
                                </project>
                                """
                )
        );
    }

    @Test
    void jersey1BroughtInByHadoopIsLeftAlone() {
        rewriteRun(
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
                                            <groupId>org.apache.hadoop</groupId>
                                            <artifactId>hadoop-common</artifactId>
                                            <version>2.7.3</version>
                                        </dependency>
                                    </dependencies>
                                </project>
                                """
                )
        );
    }

    @Test
    void dubboRestProtocolThatBringsInRestEasysJackson1Provider() {
        rewriteRun(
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
                                            <groupId>org.apache.dubbo</groupId>
                                            <artifactId>dubbo-rpc-rest</artifactId>
                                            <version>2.7.23</version>
                                        </dependency>
                                    </dependencies>
                                </project>
                                """,
                        """
                                <project>
                                    <modelVersion>4.0.0</modelVersion>
                                    <groupId>com.mycompany.app</groupId>
                                    <artifactId>my-app</artifactId>
                                    <version>1</version>
                                    <dependencies>
                                        <!--~~(Serializes with Jackson 1, so it ignores the Jackson 2 annotations the migration moves the code to: Dubbo's REST protocol, through RESTEasy's Jackson provider; replace that with resteasy-jackson2-provider)~~>--><dependency>
                                            <groupId>org.apache.dubbo</groupId>
                                            <artifactId>dubbo-rpc-rest</artifactId>
                                            <version>2.7.23</version>
                                        </dependency>
                                    </dependencies>
                                </project>
                                """
                )
        );
    }

    @Test
    void dubbosOwnModulesThatDependOnItsRestProtocolAreLeftAlone() {
        rewriteRun(
                //language=xml
                pomXml(
                        """
                                <project>
                                    <modelVersion>4.0.0</modelVersion>
                                    <groupId>org.apache.dubbo</groupId>
                                    <artifactId>dubbo-parent</artifactId>
                                    <version>2.7.23</version>
                                    <packaging>pom</packaging>
                                    <modules>
                                        <module>dubbo-rpc-rest</module>
                                        <module>dubbo-all</module>
                                    </modules>
                                </project>
                                """
                ),
                mavenProject("dubbo-rpc-rest",
                        //language=xml
                        pomXml(
                                """
                                        <project>
                                            <modelVersion>4.0.0</modelVersion>
                                            <parent>
                                                <groupId>org.apache.dubbo</groupId>
                                                <artifactId>dubbo-parent</artifactId>
                                                <version>2.7.23</version>
                                            </parent>
                                            <artifactId>dubbo-rpc-rest</artifactId>
                                            <dependencies>
                                                <dependency>
                                                    <groupId>org.jboss.resteasy</groupId>
                                                    <artifactId>resteasy-jackson-provider</artifactId>
                                                    <version>3.0.20.Final</version>
                                                </dependency>
                                            </dependencies>
                                        </project>
                                        """,
                                spec -> spec.after(actual -> assertThat(actual).contains("<!--~~(Serializes with Jackson 1").contains("RESTEasy's Jackson provider").actual())
                        )
                ),
                mavenProject("dubbo-all",
                        //language=xml
                        pomXml(
                                """
                                        <project>
                                            <modelVersion>4.0.0</modelVersion>
                                            <parent>
                                                <groupId>org.apache.dubbo</groupId>
                                                <artifactId>dubbo-parent</artifactId>
                                                <version>2.7.23</version>
                                            </parent>
                                            <artifactId>dubbo-all</artifactId>
                                            <dependencies>
                                                <dependency>
                                                    <groupId>org.apache.dubbo</groupId>
                                                    <artifactId>dubbo-rpc-rest</artifactId>
                                                    <version>2.7.23</version>
                                                </dependency>
                                            </dependencies>
                                        </project>
                                        """
                        )
                )
        );
    }
}
