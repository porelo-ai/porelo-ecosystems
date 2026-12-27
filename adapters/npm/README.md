# npm

The npm adapter of Porelo, a native executable found at run time over the contract. It recognizes what a checkout built with npm, pnpm, Yarn or nub needs, from its `package.json`, lockfiles, `mise.toml`, workflows and the npm settings, offline and without running any of its code: Node, the package manager, a compiler where an addon is built, and the registries and other hosts an installation reaches, each with its file and line. For a task it writes the `.npmrc` that reaches its registries through the broker. A credential is named by its registry alone and never offered.

`./mvnw -s settings.xml -Pnative verify` builds the executable and its `.deb` and `.rpm`, and tests it. `porelo-ecosystem-npm` depends on Porelo, and Porelo only recommends it, so it can be left out or removed.

It must never depend on a library that decrypts a password or reaches a network: `tomlj` reads its TOML, and [the shared part](../shared/README.md) every JSON and YAML file. The one exception is `porelo-telemetry`, which sends the traces and measures of its calls to the collector Porelo names. Its main code reaches only its own Porelo package and those of the Porelo modules its pom declares, as `PackageRelationsTest` holds.
