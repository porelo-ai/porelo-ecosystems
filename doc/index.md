# Ecosystem adapters

An ecosystem adapter reads your project once and proposes what Porelo's tasks for it need, so you do not have to find
it out yourself.

- **It names what a task holds.** A task is the closed container an agent works on your code in: it holds only the
  tools named for it and reaches only the servers named for it. The adapter proposes those names.
- **You decide.** Nothing it proposes counts until you say yes; from then on the file is yours to change.
- **It only reads files.** It never runs your project's code: no build, no build script, no plugin of your project's.
- **What it cannot tell, it says.** A value your files alone do not settle is marked unknown, with where it is set,
  so you fill it in.
- **You never call it yourself.** Porelo asks it when a project file is made.
- **One adapter per build tool.** There is one each for Maven, Gradle, npm, pip and Flutter.

## What you need them for

You want an agent to work on your Java project, built with Maven, in a Porelo task. For its build to work there, the
task needs:

- the right Java Development Kit (the JDK, which compiles and runs Java) and the right Maven;
- the servers your build downloads its libraries from;
- the container images your build starts for its tests, if it does.

All of that goes into the project's file, `project.yml`, which says what Porelo puts into each task. Without an
adapter, you find it out and write it yourself.

With the Maven adapter installed, Porelo does it when you first start a task in the project:

1. You start the task, for example with `porelo task start` in your checkout.
2. Porelo reads your build files (`pom.xml`) and your own Maven settings.
3. It shows you a proposed `project.yml`: the JDK and Maven in the versions your project asks for, the servers its
   build reaches, and the container images it starts. Each line says which file and line it came from.
4. You read it and say yes. Only then is it written; from then on the file is yours to change.
5. The agent's build works in the task from its first start.

For a build tool without an adapter, you write those lines into `project.yml` by hand.

What each adapter recognizes, with examples: [Maven](maven.md), [Gradle](gradle.md), [npm](npm.md), [pip](pip.md),
[Flutter](flutter.md).

In detail: [How it works](how-it-works.md).

## How to install it

Each adapter comes from the same package repositories as Porelo, as `porelo-ecosystem-` and its name, for x86-64 and arm64 Linux:

```
sudo apt install porelo-ecosystem-maven     # Debian, Ubuntu
sudo dnf install porelo-ecosystem-maven     # Fedora
```

In place of `maven`: `gradle`, `npm`, `pip`, `flutter`.

To see that Porelo finds it, list the adapters it found:

```
porelo ecosystems
```

The answer names `maven` with its path, `/usr/libexec/porelo/adapters/maven/adapter`. Porelo recommends the package and
does not need it, so it can be left out or removed at any time.

## A short technical overview

An adapter is a program of its own, installed apart from Porelo and found by it at run time. Porelo asks it what a
checkout needs, and once for the newest stable version of each tool; the proposal fetches each tool by its address and
checksum. [How it works](how-it-works.md) tells the steps, where Porelo looks for adapters, and how to build one from
this repository. The [decisions](https://github.com/porelo-ai/porelo-ecosystems/blob/main/doc/decisions.md) say why the adapters read what
they read. To write an adapter for another build tool, see
[Writing an ecosystem adapter](https://porelo-ai.github.io/core/ecosystem-adapters/).
