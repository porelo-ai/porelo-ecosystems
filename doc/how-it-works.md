# How it works

An ecosystem adapter is a native executable, found by Porelo at run time and spoken to over Porelo's ecosystem
contract. Porelo names no build tool itself. The contract is described in
[Writing an ecosystem adapter](https://porelo-ai.github.io/core/ecosystem-adapters/).

## The adapters

| Adapter | What it reads and answers | Package, as `.deb` and `.rpm` |
|---|---|---|
| Maven | [The Maven adapter](maven.md) | `porelo-ecosystem-maven` |
| Gradle | [The Gradle adapter](gradle.md) | `porelo-ecosystem-gradle` |
| npm | [The npm adapter](npm.md) | `porelo-ecosystem-npm` |
| pip | [The pip adapter](pip.md) | `porelo-ecosystem-pip` |
| Flutter | [The Flutter adapter](flutter.md) | `porelo-ecosystem-flutter` |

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
2. **Resolve** asks each tool's vendor for the exact version of what the project asks, and the archive's checksum: the
   one step that asks anyone outside, and it asks again only after a lost connection, a server error or a rate limit,
   within the call's time. Offline, or on a vendor's failure, the draft says unknown and names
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
