# pip

The pip adapter of Porelo, a native executable found at run time over the contract. It recognizes what a Python checkout needs, from `pyproject.toml`, `uv.toml`, `setup.cfg`, the requirements files, `tox.ini`, `.python-version`, the locks, the workflows' `setup-python` and pip's own settings, offline and without running any of its code, `setup.py` among it: Python, uv, make and a compiler, and the hosts an installation reaches, each with its file and line. For a task it writes the `pip.conf` that reaches the person's indexes through the broker.

`./mvnw -s settings.xml -Pnative verify` builds the executable and its `.deb` and `.rpm`, and tests it. `porelo-ecosystem-pip` depends on Porelo, and Porelo only recommends it, so it can be left out or removed.

Ubuntu's Python serves where it is enough; otherwise one of `python-build-standalone` is fetched, whose releases hold only the newest patch of each version. A login in an index's address is never read: the person records it with Porelo. An index that needs one and is named in the checkout, or asked by uv, cannot be given it yet, which the answer says at its line.

It must never depend on a library that decrypts a password or reaches a network: `tomlj` for TOML, and what [shared](../shared/README.md) brings. The one exception is `porelo-telemetry`, which sends the traces and measures of its calls to the collector Porelo names. Its main code reaches only its own Porelo package and those of the Porelo modules its pom declares, as `PackageRelationsTest` holds.
