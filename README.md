# porelo-ecosystems

<img src="doc/images/crazy-chicken.svg" width="350" alt="Crazy chicken - just hatched">

> **Crazy chicken - just hatched.** Interfaces, formats and even the purpose may change any day. Use it only to try ideas, never to build on.

An ecosystem adapter reads your project once and proposes what Porelo's tasks for it need: the tools in their
versions, the servers the build reaches and, for Maven, the container images it starts.

- **You decide.** You read the proposal and say yes; only then is it written into `project.yml`, and from then on
  that file is yours.
- **Every line says where it came from**, by file and line.
- **It only reads files.** It never runs your project's code.
- **What it cannot tell, it says.** A value your files do not settle is marked unknown, with where it is set.
- **One adapter per build tool.** There is one each for Maven, Gradle, npm, pip and Flutter.

For example, for a Java project built with Maven, the Maven adapter reads your `pom.xml` files and your own Maven
settings and proposes the JDK and Maven in the versions your project asks for and the repository hosts its build
downloads from. The [documentation](doc/index.md) tells more, with a page for each adapter:
[Maven](doc/maven.md), [Gradle](doc/gradle.md), [npm](doc/npm.md), [pip](doc/pip.md), [Flutter](doc/flutter.md).

## How to install it

Each adapter comes from the same package repositories as Porelo, as `porelo-ecosystem-` and its name, for x86-64 and arm64 Linux:

```
sudo apt install porelo-ecosystem-maven     # Debian, Ubuntu
sudo dnf install porelo-ecosystem-maven     # Fedora
```

In place of `maven`: `gradle`, `npm`, `pip`, `flutter`.

`porelo ecosystems` then names `maven` among the adapters Porelo found.

## A short technical overview

An adapter is a native executable of its own, found by Porelo at run time and spoken to over a contract; it reads
files offline and asks the vendors once for the newest stable versions. [adapters](adapters/README.md) holds one module
per build tool, and [How it works](doc/how-it-works.md) tells the steps and how to build one from this repository.
See [AGENTS.md](AGENTS.md) for the conventions, [Contributing](CONTRIBUTING.md) for building and checking a change, and
the [security policy](SECURITY.md).

## License

GPL-3.0-or-later, see [LICENSE](LICENSE).
