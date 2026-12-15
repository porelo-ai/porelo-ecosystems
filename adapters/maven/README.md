# Maven

The Maven adapter of Porelo, a native executable found at run time over the contract. It recognizes what a Maven checkout needs, from its poms and the person's Maven settings, offline and without running any of its code: the JDK, Maven, the shfmt Spotless pins and system packages, the repository hosts a build must reach, parents and properties merged as Maven merges them, its memory and the ids of its credentials, each with its file and line. It offers the repository credentials of the person's settings for Porelo to store, a plain secret only after the person confirmed its offer. For a task it writes the settings that reach its repositories through the broker.

`./mvnw -s settings.xml -Pnative verify` builds the executable and its `.deb` and `.rpm`, and tests it. `porelo-ecosystem-maven` depends on Porelo, and Porelo only recommends it, so it can be left out or removed.

It must never depend on a library that reaches a network or decrypts a password: `maven-model-builder` for the poms, with a resolver that reads only the local repository, and SnakeYAML for what a vendor answers. Its main code reaches only its own Porelo package and those of `porelo-ecosystem-shared`, `porelo-ecosystem-api` and `porelo-wire`, which its pom declares, as `PackageRelationsTest` holds.
