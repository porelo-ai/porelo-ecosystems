# The Gradle adapter

It reads a Gradle project and proposes the lines a task needs in `project.yml`. It runs no Gradle, no wrapper, no
plugin and no build script: scripts are read as text, in Groovy and in Kotlin.

## What it reads

| File | What for |
|---|---|
| `gradle/wrapper/gradle-wrapper.properties` | the Gradle version, and the host it comes from; `gradlew` beside it runs the build |
| `settings.gradle`, `build.gradle` and their `.kts` forms, with included builds, `buildSrc` and convention plugins | the JDKs and the repositories |
| `gradle/libs.versions.toml` | versions, plugins and libraries the scripts take from the catalog |
| Java files among the main sources, at most 5,000 | whether a program opens a Swing window, or requires JavaFX in its `module-info.java` |
| `gradle/gradle-daemon-jvm.properties` | the JDK Gradle itself runs on |
| `gradle.properties`, the project's and the one in your home folder's `.gradle` | Gradle's memory, from the project's file only; parts of repository addresses |
| `init.gradle` and `init.d/` in your home folder's `.gradle`, also as `.kts` | your own repositories |

## What it finds, and what that becomes

| It finds | In `project.yml` |
|---|---|
| the Gradle version | `image.run`: lines that lay Gradle where the wrapper looks for it |
| the JDK Gradle runs on, and every other JDK a toolchain names | `image.run`: lines that install them; `image.env`: `JAVA_HOME`, or `GRADLE_OPTS` beside a `pom.xml` |
| the hosts the build reaches, and those they redirect to | `egress.domains`, without the wrapper's host, since Gradle is in the image |
| the `https` repositories given by their address | `tool_repositories` |
| the memory of Gradle | nothing: Porelo shows it, and you set `limits.memory` if the default of 8 GB is too little |
| a program with a window, or with pages | `view`, with `browser: true` for the pages |

In a repository without a project of its own the file is `porelo.yml`, with the same lines.

## Examples

Each example is a piece of a file and the lines of the answer it leads to; the whole answer may hold more. A test runs
every example through the adapter.

### The Gradle version

In `gradle/wrapper/gradle-wrapper.properties`:

```properties
distributionUrl=https\://services.gradle.org/distributions/gradle-9.1.0-bin.zip
```

In `gradlew`:

```text
the wrapper's own script
```

In `settings.gradle.kts`:

```kotlin
rootProject.name = "shop"
```

Answer:

```text
gradle.version = 9.1.0 (gradle/wrapper/gradle-wrapper.properties)
host.services.gradle.org = services.gradle.org (gradle/wrapper/gradle-wrapper.properties)
```

Both files must be there: `gradlew` runs the build, and its properties name the version. Without them, the newest stable
Gradle is proposed.

### The JDKs

In `build.gradle.kts`:

```kotlin
plugins {
    java
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}
```

Answer:

```text
gradle.java.version = 21 (build.gradle.kts)
```

A version from the catalog, such as `libs.versions.java`, is found there. The first of these
runs Gradle:

1. the JDK pinned for its daemon;
2. the newest toolchain this Gradle runs on;
3. the newest `sourceCompatibility` or `targetCompatibility` this Gradle runs on;
4. the newest JDK with long-term support this Gradle runs on.

The other toolchains are installed beside it.

### A repository of your own

In `build.gradle`:

```groovy
repositories {
    mavenCentral()
    maven {
        url = 'https://repo.example.org/maven'
        credentials {
            username = findProperty('companyUser')
            password = findProperty('companyPassword')
        }
    }
}
```

Answer:

```text
host.repo.maven.apache.org = repo.maven.apache.org (build.gradle)
host.repo.example.org = repo.example.org (build.gradle)
```

The answer names where a credential is set, never its value. Record the credential with Porelo yourself. In a
task, the adapter writes an init script that reaches these repositories through Porelo's broker.

### The memory of Gradle

In `gradle.properties`:

```properties
org.gradle.jvmargs=-Xmx3g
```

In `build.gradle`:

```groovy
plugins { id 'java' }
```

Answer:

```text
memory.gradle = 3g (gradle.properties)
```

### A view of the program

In `build.gradle`:

```groovy
plugins {
  id 'application'
  id 'org.openjfx.javafxplugin' version '0.1.0'
}
```

Answer:

```text
browser = false (build.gradle)
```

- **A window counts only in a build that makes a program:** with the `application` plugin, a `mainClass` or a `Main-Class`.
  It is JavaFX, or a main source that imports `javax.swing` and opens a `JFrame`. An IntelliJ plugin and a
  `compose.desktop` block need no more.
- **JavaFX counts by its plugin, by a dependency** on `org.openjfx`, or by a `requires` of `javafx.controls` or `javafx.fxml`
  in the `module-info.java` of the module that makes the program itself.
- **`browser = true`** comes from Vaadin and from a Spring Boot program with a starter for Thymeleaf, FreeMarker or Mustache,
  or an `index.html` in a folder it serves, such as `static/` or `public/` of its resources. It wins over a window.
- **A plugin named with `apply false`** counts only where a module applies it.
- **Folders of examples, demos, tests, benchmarks and documentation do not count.** Where the signs leave a doubt nothing is
  proposed: you then add `view` to `project.yml` yourself.

## What it cannot recognize

It says so, with the file and, where there is one, the line. You then add what is missing to `project.yml`.

| It names | Why |
|---|---|
| a version or an address a script computes | only running the script would tell |
| a JDK whose version the build computes, or of another vendor | Gradle downloads it in the task if the build uses foojay's resolver; otherwise it must be in the image |
| a JDK of another vendor for Gradle's daemon | only Temurin is installed |
| the Android SDK | only you can accept its license |
| a JDK with `native-image` | it is not installed |
| an included build outside the project | a task holds the project alone |
| a build scan | its host stays closed |
| a file too large or broken | nothing in it is known |

It does not look for container images: name each image your build starts under `containers.images` yourself.

How Porelo uses an adapter: [How it works](how-it-works.md).
