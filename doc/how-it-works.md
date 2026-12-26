# How it works

An ecosystem adapter is a native executable, found by Porelo at run time and spoken to over Porelo's ecosystem
contract. Porelo names no build tool itself. The contract is described in
[Writing an ecosystem adapter](https://porelo-ai.github.io/core/ecosystem-adapters/).

## The adapters

| Adapter | State |
|---|---|
| Maven | Built: a native executable, packaged as `porelo-ecosystem-maven` (`.deb` and `.rpm`) |
| pip | Built: a native executable, packaged as `porelo-ecosystem-pip` (`.deb` and `.rpm`) |
| npm | Built: a native executable, packaged as `porelo-ecosystem-npm` (`.deb` and `.rpm`) |
| Flutter | Built: a native executable, packaged as `porelo-ecosystem-flutter` (`.deb` and `.rpm`) |
| Gradle | Built: a native executable, packaged as `porelo-ecosystem-gradle` (`.deb` and `.rpm`) |

## The steps

Porelo asks every adapter it finds when a project file is made: by `porelo project init`, or at a first
`porelo task start` in a checkout without a `project.yml`. First it asks the adapter to describe itself: the Maven
adapter names one service, `build-tool` on the contract `Ecosystem` at version 5.0, with the functions `detect`,
`configure`, `resolve`, `offered-credentials` and `offered-secret` and the credential kinds `basic` and `header` that
Porelo's broker lends its repositories. The other adapters leave the two `offered` functions out: the person records
their credentials with Porelo.
Porelo refuses an adapter whose describe it does not speak, and calls no function the describe leaves out.

1. **Detect** reads the checkout and the person's own settings for the tool, offline, and returns what it found, each
   value with its file and line, and what it could not place. A value it cannot read without running code is unknown,
   with where it is set.
2. **Resolve** asks each tool's vendor once for the exact version of what the project asks, and the archive's
   checksum: the one step that asks anyone outside. Offline, or on a vendor's failure, the draft says unknown and names
   what was asked. A version open to a known flaw is not taken: for Java 25, no JDK open to CVE-2026-114938 goes into
   a task, neither the vendor's newest nor a JDK the checkout pins itself.
3. **Offered credentials** are the repository credentials the person's own Maven settings hold, one offer per
   address a server serves, so the person stores each with one confirmation instead of typing it anew. An offer names
   the server's id, the address with its path, the kind with its login or header name, and where the server and the
   address stand; never a secret. A secret Maven decrypts with its master password or fills in from the build's
   environment is marked as one the person types. Only after the person confirmed an offer does Porelo ask the
   adapter for its plain secret, which the adapter reads again from the settings and Porelo writes to the vault at
   once; a server it cannot offer, such as one with only a private key or several headers, is named with the reason.
4. Porelo turns the answer into a draft of `project.yml`: image lines that fetch each tool by its address and checksum,
   each naming the archive for x86-64 and the one for arm64 where the vendor packs a tool for each processor,
   variables such as `JAVA_HOME`, and the hosts a build reaches. The person reads the draft and confirms it; nothing an
   adapter found counts before that.
5. **Configure** writes the tool's settings for a task, such as the Maven settings that reach the project's
   repositories through Porelo's broker.

Once `project.yml` exists, what stands in it is the person's: an adapter only helps a project start, and Porelo never
compares it with an adapter's answer again.

## What the Maven adapter reads and answers

It reads the poms, with parents and properties merged as Maven merges them, the parents found in the person's local
Maven repository, and the person's Maven settings. It answers:

- the JDK, Maven, the shfmt that Spotless pins, and the system packages a build needs;
- the repository hosts the build reaches, with the ids of their credentials, never a value;
- the credentials of the person's settings for those repositories, offered to store; a settings file in the checkout
  is never offered from, since only the person's own and the machine's settings are theirs to lend;
- the memory the build is given;
- the container images the build starts: those the `docker-maven-plugin` is configured with, and those a module's Java
  tests start with Testcontainers, also where another module of the project brings it in; the image stands there as a
  text or a constant of the same file. Any other image in `DockerImageName.parse(…)` or `new …Container(…)` there is
  named as unknown at its line. Other places are not read, such as main sources, a subclass's `super(…)`, Kotlin
  and Groovy tests, compose files and `jdbc:tc:` addresses;
- for a task, the Maven settings that reach those repositories through Porelo's broker.

A Maven extension, a profile turned on only from the command line and a value set outside any file are named as
unknown or not placed, with their file and line.

## What the pip adapter reads and answers

It reads `pyproject.toml`, `uv.toml`, `setup.cfg`, the requirements files, `.python-version`, the locks, the workflows'
`setup-python` and pip's own settings; `setup.py` is only named. It answers:

- Python, Ubuntu's own where that is enough and a fetched one where not, and uv, make and a compiler where the project
  asks for them;
- the hosts of the indexes and of the files an installation reads, never a login;
- for a task, the `pip.conf` that reaches the person's indexes through Porelo's broker.

tox, nox, Poetry, PDM and pipenv are named, not installed. An index that needs a login is named where the task's tool
cannot be given one yet.

## What the npm adapter reads and answers

It reads `package.json`, the version files, the workflows' `setup-node`, the lockfile and the registries' settings, the
checkout's, the person's and the machine's. It answers:

- Node, npm, pnpm, Yarn or nub in one exact version each, and a compiler where a package builds a native addon;
- the registries and the hosts packages come from, with the names of their credentials, never a value;
- for a task, the `.npmrc` that reaches the declared registries through Porelo's broker, with the scopes each serves, which
  stand in `project.yml` under `extensions.npm.scopes`.

A package whose install script may download from a host of its own, which no file names, gets a note. So does a registry
that needs a token where the task's tool cannot be given one yet.

## What the Flutter adapter reads and answers

It reads every `pubspec.yaml` of the workspace, the lock, the version files and pub's token store, of which it takes the
hosts alone. It answers:

- one SDK, Flutter or, where no package needs it, Dart alone, in the exact version every package allows, and the packages a
  Linux desktop build needs;
- `pub.dev` and the hosts of the packages that come from elsewhere.

The Android SDK is named, not installed, since its license is the person's to accept. So is a package host that needs a
token, which a task cannot be given yet.

## What the Gradle adapter reads and answers

It reads the wrapper's properties, the version catalog, the properties files, every build script as text and the person's
init scripts, and runs none of them: a literal counts, and what code computes is unknown, with its line. It answers:

- Gradle, laid where its wrapper looks for it, the JDK that runs it and every other JDK a toolchain names;
- the repositories' hosts and those they redirect to, with the names of their credentials, never a value;
- the memory the build is given;
- for a task, the init script that reaches the declared repositories through Porelo's broker.

A JDK whose version the build computes is fetched by Gradle itself in the task, which the answer says.

## Where Porelo looks for adapters

An adapter is installed as the file `adapter` in a directory named for it, such as `adapters/maven/`, under one
of these places; the first one holding a name wins:

1. `$XDG_DATA_HOME/porelo`, for one account;
2. `/usr/libexec/porelo`, where the package puts it.

The directory's name must equal the name the adapter's `describe` answers, or Porelo refuses it.

`porelo ecosystems` lists what Porelo found, each with its path, or why it was refused.

## Building it

With GraalVM 25.6 or later and Maven, from this repository's root, the executable and its packages are built and
tested by:

```
./mvnw -B -s settings.xml -Pnative verify
```
