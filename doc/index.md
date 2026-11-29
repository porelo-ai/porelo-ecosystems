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
- **One adapter per build tool.** The one for Maven exists today.

## What you need them for

Say you have a Java project built with Maven, and you want an agent to work on it in a Porelo task. For the agent's
build to work in that task, the task must hold the right Java Development Kit (the JDK, which compiles and runs Java)
and the right Maven, and it must be able to reach the servers your build downloads its libraries from. It also needs
enough memory for the build.

**Without an adapter**, you find all of that out yourself and write it into the project's file, `project.yml`, which
says what Porelo puts into each task: which JDK and Maven, in which version, which servers, how much memory.

**With the Maven adapter installed**, Porelo does it for you when you first start a task in the project:

1. It reads your project's build files (`pom.xml`) and your own Maven settings.
2. It proposes a `project.yml`: for example the JDK and Maven in the exact versions your project asks for, the
   servers its build reaches, and the memory it needs. Each line says which file and line it came from.
3. You read the proposal and say yes. Only then is it written; from then on the file is yours to change.
4. The agent's build works in the task from its first start.

For a build tool without an adapter, such as Gradle today, you write those lines into `project.yml` by hand.

## How to install it

The Maven adapter comes from the same package repositories as Porelo, as `porelo-ecosystem-maven`, for x86-64 Linux:

```
sudo apt install porelo-ecosystem-maven     # Debian, Ubuntu
sudo dnf install porelo-ecosystem-maven     # Fedora
```

To see that Porelo finds it, list the adapters it found:

```
porelo ecosystems
```

The answer names `maven` with its path, `/usr/libexec/porelo/ecosystems/maven`. Porelo recommends the package and
does not need it, so it can be left out or removed at any time.

## A short technical overview

An adapter is a program of its own, installed apart from Porelo and found by it at run time. Porelo asks it what a
checkout needs, and once for the newest stable version of each tool; the proposal fetches each tool by its address and
checksum. [How it works](how-it-works.md) tells the steps, what the Maven adapter reads and answers, where Porelo looks
for adapters, and how to build one from this repository. The [decisions](decisions.md) say why the adapters read what
they read. To write an adapter for another build tool, see
[Writing an ecosystem adapter](https://porelo-ai.github.io/core/ecosystem-adapters/).
