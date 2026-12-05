# How it works

An ecosystem adapter is a native executable, found by Porelo at run time and spoken to over Porelo's ecosystem
contract. Porelo names no build tool itself. The contract is described in
[Writing an ecosystem adapter](https://porelo-ai.github.io/core/ecosystem-adapters/).

## The adapters

| Adapter | State |
|---|---|
| Maven | Built: a native executable, packaged as `porelo-ecosystem-maven` (`.deb` and `.rpm`) |
| Gradle, npm, pip, Flutter | Not begun |

## The steps

Porelo asks every adapter it finds when a project file is made: by `porelo project init`, or at a first
`porelo task start` in a checkout without a `project.yml`. First it asks the adapter to describe itself: the Maven
adapter names one service, `build-tool` on the contract `Ecosystem` at version 4, with the functions `detect`,
`configure` and `resolve` and the credential kinds `basic` and `header` that Porelo's broker lends its repositories.
Porelo refuses an adapter whose describe it does not speak, and calls no function the describe leaves out.

1. **Detect** reads the checkout and the person's own settings for the tool, offline, and returns what it found, each
   value with its file and line, and what it could not place. A value it cannot read without running code is unknown,
   with where it is set.
2. **Resolve** asks each tool's vendor once for the exact version of what the project asks, and the archive's
   checksum: the one step that reaches a network. Offline, or on a vendor's failure, the draft says unknown and names
   what was asked. A version open to a known flaw is not taken: for Java 25, no JDK open to CVE-2026-114938 goes into
   a task, neither the vendor's newest nor a JDK the checkout pins itself.
3. Porelo turns the answer into a draft of `project.yml`: image lines that fetch each tool by its address and checksum,
   variables such as `JAVA_HOME`, and the hosts a build reaches. The person reads the draft and confirms it; nothing an
   adapter found counts before that.
4. **Configure** writes the tool's settings for a task, such as the Maven settings that reach the project's
   repositories through Porelo's broker.

Once `project.yml` exists, what stands in it is the person's: an adapter only helps a project start, and Porelo never
compares it with an adapter's answer again.

## What the Maven adapter reads and answers

It reads the poms, with parents and properties merged as Maven merges them, the parents found in the person's local
Maven repository, and the person's Maven settings. It answers:

- the JDK, Maven, the shfmt that Spotless pins, and the system packages a build needs;
- the repository hosts the build reaches, with the ids of their credentials, never a value;
- the memory the build is given;
- for a task, the Maven settings that reach those repositories through Porelo's broker.

A Maven extension, a profile turned on only from the command line and a value set outside any file are named as
unknown or not placed, with their file and line.

## Where Porelo looks for adapters

An adapter is installed under its ecosystem's name in one of these directories; the first one holding a name wins:

1. `$XDG_DATA_HOME/porelo/ecosystems`, for one account;
2. `/usr/libexec/porelo/ecosystems`, where the package puts it.

`porelo ecosystems` lists what Porelo found, each with its path, or why it was refused.

## Building it

With GraalVM 25.6 or later and Maven, from this repository's root, the executable and its packages are built and
tested by:

```
./mvnw -B -s settings.xml -Pnative verify
```
