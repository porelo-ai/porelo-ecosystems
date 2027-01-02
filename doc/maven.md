# The Maven adapter

It reads a Maven project and proposes the lines a task needs in `project.yml`. It runs no Maven, no plugin and no code
of the project.

## What it reads

| File | What for |
|---|---|
| `pom.xml`, with its modules and parents | almost everything below |
| `.mvn/wrapper/maven-wrapper.properties` | the Maven version, and the host it comes from; `mvnw` beside it runs the build |
| `.mvn/jvm.config`, `.mvn/maven.config` | Maven's memory; options every build gets |
| `.m2/settings.xml` in your home folder, or the file `-s` names in `.mvn/maven.config` | your repositories, mirrors and proxies |
| the global Maven settings: the file `-gs` names there, or those of the Maven your wrapper unpacked | the same |
| `.github/workflows/` | a Maven settings file in the project that a build uses with `-s` |
| shell scripts of the project that `exec-maven-plugin` or `maven-antrun-plugin` runs, and those they run | the programs they need |
| Java files among the tests | the images Testcontainers starts |
| Java files among the main sources, at most 5,000 | whether a program opens a Swing window |

A parent that is not in the project is read from your local Maven repository. Nothing is downloaded for it.

## What it finds, and what that becomes

| It finds | In `project.yml` |
|---|---|
| the Java version | `image.run`: lines that install the JDK; `image.env`: `JAVA_HOME` |
| the Maven version, if no `mvnw` brings it | `image.run`: lines that install Maven |
| a native image, from `native-maven-plugin` | `image.run`: lines that install GraalVM and a C compiler; `image.env`: `GRAALVM_HOME` |
| programs the build runs, such as `git` | `image.run`: a line that installs the package |
| the hosts the build reaches, and those they redirect to | `egress.domains` |
| the repositories themselves | `tool_repositories` |
| what a mirror takes, and a settings file the project holds | `extensions.maven` |
| the images of containers the build starts | `containers.images` |
| a program with a window, or with pages | `view`, with `browser: true` for the pages |
| the memory of the build and its tests | nothing: Porelo shows it, and you set `limits.memory` if the default of 8 GB is too little |

In a repository without a project of its own the file is `porelo.yml`, with the same lines.

## Examples

Each example is a piece of a file and the lines of the answer it leads to; the whole answer may hold more. A test runs
every example through the adapter.

### The Java version

In `pom.xml`:

```xml
<properties>
  <maven.compiler.release>21</maven.compiler.release>
</properties>
```

Answer:

```text
maven.java.version = 21 (pom.xml)
```

In each pom the compiler plugin's `release`, `target` and `source` count. Where it states none, the first of these
properties does: `maven.compiler.release`, `maven.compiler.target`, `maven.compiler.source`, `java.version`. The
enforcer's `requireJavaVersion` counts as well. The adapter takes the lowest Java that fits all modules, and Java 25 if
nothing asks for one. A JDK the pom pins by address and checksum is installed as pinned.

### The Maven version

In `.mvn/wrapper/maven-wrapper.properties`:

```properties
distributionUrl=https://repo.maven.apache.org/maven2/org/apache/maven/apache-maven/3.9.9/apache-maven-3.9.9-bin.zip
```

Answer:

```text
maven.version = 3.9.9 (.mvn/wrapper/maven-wrapper.properties)
host.repo.maven.apache.org = repo.maven.apache.org (.mvn/wrapper/maven-wrapper.properties)
```

The wrapper runs the build only if `mvnw` is there; otherwise Porelo installs that version. Without a wrapper it takes
the enforcer's `requireMavenVersion` or the pom's `prerequisites`. If nothing asks for a version, the newest stable
one is proposed.

### A repository of your own

In your home folder's `.m2/settings.xml`:

```xml
<settings>
  <mirrors>
    <mirror>
      <id>company</id>
      <mirrorOf>*</mirrorOf>
      <url>https://repo.example.org/maven</url>
    </mirror>
  </mirrors>
  <servers>
    <server>
      <id>company</id>
      <username>jane</username>
      <password>not-shown</password>
    </server>
  </servers>
</settings>
```

Answer:

```text
host.repo.example.org = repo.example.org (.m2/settings.xml)
credential.company = company (.m2/settings.xml)
repository.company = https://repo.example.org/maven (.m2/settings.xml)
extension.mirrorOf.company = * (.m2/settings.xml)
```

The answer names the credential, never its password. Porelo offers to store it, and only after your yes is the password
read from your settings. One that Maven decrypts or fills in from the environment you type yourself. Nothing is offered
from a settings file in the project. In a task, the adapter writes Maven settings that reach these repositories through
Porelo's broker.

### A program the build runs

In `pom.xml`:

```xml
<build>
  <plugins>
    <plugin>
      <groupId>io.github.git-commit-id</groupId>
      <artifactId>git-commit-id-maven-plugin</artifactId>
      <version>9.0.1</version>
    </plugin>
  </plugins>
</build>
```

Answer:

```text
package.git = git (pom.xml)
```

It knows the plugins that need `git`, `gnupg`, `rpm` or GraalVM, the common programs `exec-maven-plugin` and
`maven-antrun-plugin` start, and the `shfmt` that Spotless checks shell scripts with.

### The memory of the tests

In `pom.xml`:

```xml
<properties>
  <argLine>-Xmx2g</argLine>
</properties>
```

Answer:

```text
memory.tests = 2g (pom.xml)
```

### Containers from docker-maven-plugin

In `pom.xml`:

```xml
<build>
  <plugins>
    <plugin>
      <groupId>io.fabric8</groupId>
      <artifactId>docker-maven-plugin</artifactId>
      <version>0.45.1</version>
      <configuration>
        <images>
          <image>
            <name>postgres:16</name>
          </image>
        </images>
      </configuration>
    </plugin>
  </plugins>
</build>
```

Answer:

```text
container.postgres:16 = postgres:16 (pom.xml)
```

An image the plugin builds itself is not named, since nothing fetches it.

### Containers from Testcontainers

In `pom.xml`:

```xml
<dependencies>
  <dependency>
    <groupId>org.testcontainers</groupId>
    <artifactId>postgresql</artifactId>
    <version>1.21.4</version>
    <scope>test</scope>
  </dependency>
</dependencies>
```

In `src/test/java/ShopTest.java`:

```java
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;

class ShopTest {
    static final String DATABASE = "postgres:16";

    Object database = new PostgreSQLContainer<>(DATABASE);
    Object cache = new GenericContainer<>(System.getenv("CACHE_IMAGE"));
}
```

Answer:

```text
container.postgres:16 = postgres:16 (src/test/java/ShopTest.java)
container = unknown (src/test/java/ShopTest.java)
```

The first image stands in the file, as a text or as a constant. The second one is known only when the test runs, so it
is unknown, with its line. Another module of the project may bring Testcontainers in; the images are found just the
same.

### All of it in one project

With the examples from the pom and the test in one project, Porelo proposes this. The two long lines that fetch the JDK
and Maven by address and checksum are cut at `…`.

```yaml
image:
  from: ubuntu:24.04
  env:
    JAVA_HOME: /opt/java-21
    JDK_HOME: /opt/java-21
    JRE_HOME: /opt/java-21
    MAVEN_HOME: /opt/maven
  run: |
    RUN apt-get update && apt-get install -y --no-install-recommends git && rm -rf /var/lib/apt/lists/*
    RUN set -eu; mkdir -p /opt/java-21; …
    RUN ln -sf /opt/java-21/bin/* /usr/local/bin/
    RUN set -eu; mkdir -p /opt/maven; …
containers:
  images:
    - postgres:16
egress:
  domains:
    - repo.maven.apache.org
tool_repositories:
  - ecosystem: maven
    name: central
    url: https://repo.maven.apache.org/maven2
```

### A view of the program

In `pom.xml`:

```xml
<build>
  <plugins>
    <plugin>
      <groupId>com.vaadin</groupId>
      <artifactId>vaadin-maven-plugin</artifactId>
      <version>25.0.0</version>
    </plugin>
  </plugins>
</build>
```

Answer:

```text
browser = true (pom.xml)
```

- **`browser = true`** comes from Vaadin too, and from pages:
  - of a Spring Boot program, with a starter for Thymeleaf, FreeMarker or Mustache, or an `index.html` in a folder it serves,
    such as `static/` or `public/` of its resources;
  - of a Quarkus program, with Qute or FreeMarker, or an `index.html` under `META-INF/resources/`.
- **`browser = false`** comes from a window: JavaFX, or a main source that imports `javax.swing` and opens a `JFrame`.
- **A window counts only in a build that makes a program:** a plugin that packs or starts one, such as `maven-jar-plugin` or
  `javafx-maven-plugin`, names a main class, or `exec-maven-plugin` runs `jpackage`. A main class of
  `exec-maven-plugin` does not count, since builds run generators with it.
- **Folders of examples, demos, tests, benchmarks and documentation do not count.** Where the signs leave a doubt nothing is
  proposed: you then add `view` to `project.yml` yourself.

## What it cannot recognize

It says so, with the file and, where there is one, the line. You then add what is missing to `project.yml`.

| It names | Why |
|---|---|
| a Maven extension | its code may change the build, and it is not run |
| a profile you turn on with `-P` on the command line | no file says so |
| a profile that depends on the machine, such as its JDK, its system or its environment | a task is another machine |
| a value set outside every file it reads, such as an environment variable | it is not there to read |
| a parent not in your local repository | build the project once on your machine, then ask again |
| a program of `exec-maven-plugin` or `maven-antrun-plugin` it does not know | no package is guessed |
| a program in such a script it does not know | the program is named with its script and line, and no package is guessed |
| such a script in another language, or a program a variable names | it says that this is not read |
| a workflow step whose runner's labels name no system, if bash and PowerShell read it differently | it says that the step is not read |
| a JDK a toolchain asks for | a task has no `toolchains.xml` |
| the images of `dockerfile-maven-plugin`, `kubernetes-maven-plugin`, `openshift-maven-plugin` and `fabric8-maven-plugin` | only `docker-maven-plugin` is read |

It does not look for container images in main sources, Kotlin or Groovy tests, compose files, `jdbc:tc:` addresses, or
a class that hands its image to `super(…)`. Such an image is not in the answer, so add it under `containers.images`
yourself.

How Porelo uses an adapter: [How it works](how-it-works.md).
