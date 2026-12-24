# Gradle

The Gradle adapter of Porelo, a native executable found at run time over the contract. It recognizes what a Gradle checkout needs, from its scripts, catalog and properties and the person's own init scripts and `gradle.properties`, offline and without running any of its code: the JDK that runs Gradle and each toolchain beside it, Gradle itself, the repository hosts a build must reach with those they redirect to, its memory and the property names of its credentials, each with its file and line. A script is a program, so only a literal or a name the catalog or a `gradle.properties` resolves counts; what code computes is named as unknown with its place.

`resolve` lays the wrapper's Gradle into the image where the wrapper looks for it, checked by its digest, so no host is opened for it, and installs the newest stable one where a checkout has no wrapper. Beside a `pom.xml` at the root it leaves `JAVA_HOME` to the Maven adapter and points Gradle at its JDK through `GRADLE_OPTS`.

For a task it writes an init script that points each declared repository at the broker and holds no credential. Gradle checks credentials a build takes by the repository's name, `credentials(PasswordCredentials)`, before any script can fill them, so such a build stops in a task until the two properties it names are set there to any value.

A repository's key is `gradle-`, its host and a digest of its address, so it never meets an id the Maven adapter writes for the same checkout.

`./mvnw -s settings.xml -Pnative verify` builds the executable and its `.deb` and `.rpm`, and tests it. `porelo-ecosystem-gradle` depends on Porelo, and Porelo only recommends it, so it can be left out or removed.

It must never depend on a library that runs a script or reaches a network: `tomlj` reads the catalog. The one exception is `porelo-telemetry`, which sends the traces and measures of its calls to the collector Porelo names. Its main code reaches only its own Porelo package and those of the Porelo modules its pom declares, as `PackageRelationsTest` holds.
