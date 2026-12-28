# Decisions

The choices the ecosystem adapters are built on, each with why it holds.

| Subject | What holds | Link |
|---|---|---|
| An adapter has nothing to secure | it runs no code and stays bounded, its answer is untrusted input, and the person's confirmation is the control; so it aims at the hosts the real build would reach, each with its file and line, no password appears, and a broken or huge pom gets an answer, not a crash | [entry](#an-adapter-has-nothing-to-secure) |
| An adapter is judged by real builds | open source projects, by a plain clone at pinned commits, must build in a real task from the file Porelo's own first start writes, with only the adapter's code fixed | [entry](#an-adapter-is-judged-by-real-builds) |
| The Maven answer follows real Maven | where Maven's behavior is not obvious, the answer does what real Maven was measured doing; what stays out of it is named | [entry](#the-maven-answer-follows-real-maven) |
| A project's tools are fetched by URL and digest | the JDK, Maven, GraalVM and shfmt come from their vendors' archives, each checked against the digest its vendor names, in ordinary image lines the person can read and change; no tool manager, and pre-releases never count | [entry](#a-projects-tools-are-fetched-by-url-and-digest) |

## An adapter has nothing to secure

An adapter may run on a checkout just cloned, before the person has said anything. It runs no code of the project and stays bounded, by its limits on what it reads and by Porelo's limit on each call. Porelo treats its answer as untrusted input, and nothing in that answer takes effect until the person has read it and confirmed it: the confirmation is the control, not the adapter. An adapter's task is to make the developer's start easier by reading what the build would use.

So the aim is the right answer: the same hosts the developer's real build would reach, each with its file and line. A finding against an adapter is a wrong answer, never a security finding, and no hostile checkout is hardened against.

What a build reads is input to the answer as it is to the build, and is evaluated where that is simple; what cannot be followed stays an unknown naming it.

A value comes from the builder and names the line of its `<url>`; its origin says where that line stands, not who could steer it.

The real build runs in the box, so what the box decides is an unknown naming it: `${env.X}`, a system property, and a profile on a JDK, an OS or the environment. A `-D` from `.mvn/maven.config` and a file in the checkout are evaluated.

Three things stay: no code of the project runs, no password appears in an answer but `offered-secret`'s, asked after the person confirmed that offer, and a broken or huge pom gets an answer rather than a crash.

The decision is about what an adapter answers. It says nothing of the agent's box and its egress.

## The Maven adapter offers the person's credentials

A person who builds with private repositories holds their credentials in Maven's settings already, and typing each into the Porelo-Vault again is the work an adapter should spare. Reading Maven's settings is the adapter's work, so it offers them, one per address a server serves.

- **A plain secret is answered in one function alone, `offered-secret`,** asked only after the person confirmed that offer; the list of offers and every other answer name a credential by its id. The adapter reads the settings again for it and answers nothing for an offer gone or no longer plain, so a secret is held only for that call.
- **Detect reads no credential at all,** not even its form: only `offered-credentials` and `offered-secret` read a server's values, in a reader of their own.
- **An encrypted password is never decrypted,** and a value Maven fills in from the environment is not read: such an offer is one the person types, since the adapter runs without the person's environment and Maven's master password is the person's.
- **A settings file in the checkout is never offered from,** since only the person's own and the machine's settings are theirs to lend; an address a checkout's pom names is offered with that said, and Porelo decides.
- **What cannot become one of Porelo's records is named with the reason** (a private key alone, several headers, a password beside a header, a header name Porelo does not send, a username Maven fills in, an address that is not https), never left out silently. A private key beside a password or a header does not refuse a server: Maven's https transport sends the password or the header and never the key, so that is what is offered.

## An adapter is judged by real builds

Unit tests show that an adapter reads what it was written to read. Whether its answer is enough shows only when the tool's real build runs in a real task from that answer, so every adapter is tested this way, each with its own list of projects.

- **The projects:** about ten open source ones of the tool, small libraries, large ones, an application, one using the tool's extension mechanism and one with a package source of its own. Each comes to disk by a plain `git clone` of its public address, at a pinned commit, and nothing else is set up.
- **A reference first:** the project's build without Porelo, at that commit. A project broken by itself, or needing a container engine or a browser, is not counted against the adapter. The reference also fills the account's caches, as a person's own earlier build would; the empty case runs once per project and is reported apart.
- **The file comes from Porelo's real first start:** the question and the yes on the daemon, with the adapter's code answering. No script writes it and nobody edits it.
- **A task with the stub agent:** the tool's real build runs by `podman exec`, in the same network and firewall as an agent. The environment of `podman exec` is compared first with the agent session's, and the build runs the way the session has it. Without tests as the first stage, with tests after.
- **Failures are sorted by the firewall's log:** a refused host, a wrong tool version or a missing tool is the adapter's. A test needing a service is not.
- **Only the adapter's code is fixed,** each fault with a test seen to fail first, and the build runs again from a newly written file. No handwork, no edited file, no workaround, and no rule for one project or by a project's name: only what the repository says.
- **About a third of the projects are held back** and run only at the end, their result stated apart.
- **"Not recognizable" is a result:** what a reader cannot know offline, such as a host a test asks for at run time, gets no fix and is written down.
- **A real agent comes last,** on about two projects, with a cheap model and the words "build the project". It stays out of the corpus, since an agent may work around what should fail.

## The Maven answer follows real Maven

The answer is compared with `help:effective-pom` from the Maven the wrapper pins, on the same fixtures, in tests only. One run of real Maven takes about 2.7 s, so the comparison costs seconds per fixture; a first run on a clean machine fetches the help plugin, so it runs online. On six of Porelo's own checkouts the answer takes 4 to 303 ms.

What real Maven was measured doing, where a reading suggests otherwise:

- **An imported BOM is not read.** A repository or a property declared in a BOM or its parent does not reach the effective model, and a Java release set there stays the pom's. Two-phase building stopped after the first phase never asks for the import, so a missing BOM answers the same repositories and properties, and only managed versions are lost.
- **A settings profile `activeByDefault` applies beside an explicit one**, does not activate a pom's profile of its id, and does not stop a pom's default one.
- **A parent with an empty `relativePath` comes from the local repository**, even where the checkout's own reactor holds it.
- **`.mvn/maven.config` and `.mvn/jvm.config` each redirect a repository of the person's settings through a property**, since Maven fills in settings when it reads them; `-Dmaven.repo.central` in `jvm.config` moves nothing there.
- **Each line of `maven.config` is one argument:** `-s ci/settings.xml` on one line names a file with a space in its name, and Maven stops; on two lines it reads the file.
- **An empty `<mirrorOfLayouts/>` means any layout**, in both of Maven's selectors, not `default,legacy`.
- **A settings profile has no modules**, so a `<module>` is never named at the settings.
- **Of two servers with one id in one settings file, the last is sent**: Maven only warns of the second and adds each server in turn, as its 3.9 code reads; across the files the person's replaces the machine's. An id filled in from `.mvn/maven.config` names the server as its filled-in value.

A pom doubling through 40 levels, and 100,000 uses of a 1 MiB value, end in under two seconds with a 1 GiB heap, as a refusal naming the pom, so filling in needs no bound of its own. This is not measured in a native image.

What stays out of the answer, each named here because no fixture shows it:

- **Builder and comparison differ in version:** the module builds on `maven-model-builder` 3.10.0 and compares with the wrapper's Maven 3.9.15, so what only 3.10 does has no reference. It stays because the comparison runs the Maven a build runs; a wrapper on 3.10 closes it.
- **A server is matched by id alone,** while Maven 3.10 can hold a credential back from a host not declared for that server, so the answer can call a server known where such a build sends nothing. It stays because an offer at such a host is one the person confirms, and a credential Porelo lends there is sent to a repository the build names.
- **A settings profile on a property or a file stays an unknown,** though a pom's is evaluated. It stays because an unknown names it rather than guessing; a checkout that needs it answered would change it.
- **A `-D` or `-P` on the command line is not seen:** it stands in no file, and nothing else can be read for it. A pom's profile left off whose plugins need GraalVM, a package or a script is named at its plugin's line instead, so the person adds what a build that turns it on needs.

## The pip answer follows what the tools really do

- **Ubuntu's Python serves where it is enough,** otherwise a build of `python-build-standalone`, checked against the `SHA256SUMS` of its release. A release holds only the newest patch of each version, so an older exact pin gets that one, and the answer says so. uv then refuses to run; the project's pin is not overruled, and a note at its line says what helps.
- **`CC=cc` and `CXX=c++` are set where a project compiles with a fetched Python:** that Python names the clang it was built with, and an extension would fail with g++ installed.
- **An index ending in `/simple` is declared one folder up,** since many package managers keep the files beside the index, where the broker must reach them too.
- **TOML is read with `tomlj`,** whose version stands once for every adapter. After an array holding a date it refuses the next line, and the file is then named as one that cannot be read.

## The npm answer follows what the tools really do

- **The workflows decide Node where no file pins it.** `engines` is often far too wide, so the newest version the project's own workflows set up, within `engines`, comes before it.
- **The package manager is laid into the image from its archive in the registry,** checked against its digest, so nothing is fetched by corepack in a task. Only managers in a fixed table are installed, since a bare name in the registry may belong to somebody else: `nub` is not `@nubjs/nub`.
- **Which scopes a registry serves is kept in `project.yml`,** under `extensions.npm.scopes`: without it the `.npmrc` of a task cannot say which registry a scope belongs to.

## The Flutter answer names one SDK

- **Flutter brings its own Dart,** so one SDK serves the whole workspace: Flutter as soon as one package needs it, otherwise Dart alone, whose archive is a small part of Flutter's.
- **The newest stable release every package allows is taken,** with the version and the SHA-256 of the vendor's own index of releases.
- **Flutter is missing on arm64:** its vendor publishes no Linux archive for that processor, so the image build ends there and says so, and nothing is named in its place. Dart alone has both.
- **The Android SDK is named and not installed,** since its license is the person's to accept.

## The Gradle answer is read from the scripts' text

- **No script is run, so only a literal counts,** or a name the catalog or a properties file resolves. Gradle has no model without running the scripts; what code computes is unknown, with its line.
- **Gradle is laid where its wrapper looks for it,** checked against the digest, so the wrapper downloads nothing in a task and the hosts it would ask are not opened.
- **Beside a `pom.xml` the Maven adapter's JDK stays `JAVA_HOME`,** and Gradle's own JDK is named by `GRADLE_OPTS`, so both builds run in one task.
- **One exception to the rule on JDKs open to Java4Shell:** where a build computes its toolchain and asks foojay's resolver, Gradle fetches that JDK itself in the task, unchecked by the adapter and also against that rule. The answer says so and names the hosts, since the build would fail without them.

## A project's tools are fetched by URL and digest

A distribution's packages decide a tool's version, and a pom asking Maven 3.9 then meets 3.8.7. So what a project asks is installed in the exact version, found once when `porelo.yml` is made and written there as ordinary `image.run` lines and `image.env` values, which are the person's from then on.

- **No tool manager.** SDKMAN's installer fetches its own code with no digest, and its service sends no checksum for Temurin, GraalVM, Maven or Gradle, so their archives go unchecked; it also adds a host and a mapping of its own, and holds no Node, Python or Flutter. Every vendor names a digest beside its archive, and one small `RUN` that fetches, checks and unpacks serves every tool; a tool that is one program, as shfmt, is fetched, checked and installed the same way.
- **The vendors' own lists answer the version.** Foojay's service was weighed as one source for all JDKs; on the day a release appeared it still answered the one before. GraalVM's major is read from an asset's name, since its tags no longer carry it.
- **A version a build pins exactly is fetched in that version, never the newest:** Spotless compares every script against the shfmt it pins and downloads none, so another version fails the build, and a distribution's shfmt never stands in for it.
- **Pre-releases are filtered by the version itself, never by the source's word:** a version is stable only without a qualifier, and a range is applied after that filter. Maven's metadata names a release candidate as its `release`.
- **No JDK open to Java4Shell (CVE-2026-114938) goes into a task:** for Java 25, GraalVM CE 25.1 up to but not including 25.6 and any JDK below 25.0.5.1 are refused, whether a vendor's newest or a checkout's own pin. A refused pin is named with its place and the reason, and the vendor's newest fixed JDK stands in; when that is refused too, the JDK is unknown and no distribution's package of the release stands in, since its version is not read. The person can still write that pin into `project.yml`. Temurin's version is read from `openjdk_version`, since its `semver` folds a fourth part such as 25.0.5.1 into the build number.
- **The digest comes from the same source as the archive.** It catches a broken or changed download from then on; of the first sight it proves no more than the TLS connection it was read over. The person confirms each line.
- **What a vendor answered becomes a line a build runs as root,** so a URL, version and digest are written only when each is `https`, on a known host, of a plain character set, and a hex digest; anything else is unknown.
- **One line serves x86-64 and arm64.** Where a vendor packs a tool for each processor, the line names both archives, each with its own digest, and takes the one of the machine the image is built on (`uname -m`), so one committed file serves a team with both. The adapter never asks which machine it runs on. A processor without an archive ends the image build with the reason, which stands at the tool too and is read before confirming; nothing is put in its place. The version is the one of the x86-64 archive, and arm64 gets the same.
- **Only Temurin's version may differ between the two.** It publishes one release at different times for each processor. Taking x86-64's version for both would leave arm64 without a JDK in those days, and the newest version both have would hold a security fix back on x86-64, so each gets its own newest, and the note at the tool names both.
- **A pom's pin holds for the processor it names.** Two pins of one release, one for each processor, are one JDK; with one alone the other processor's image build ends, saying that the pom pins none for it.
- **`PATH` is never set:** Porelo sets it in every task, so each tool's commands are linked into `/usr/local/bin`, and from a second tool holding the same names only what it adds.
- **A JDK is unpacked by one line and linked by another.** Several adapters read one checkout, and Porelo drops a key two of them give different values. So the line that unpacks a JDK is named by its version, `run.1-java-<version>` into `/opt/java-<version>`, and reads alike from every adapter; which JDK is `JAVA_HOME` and has its commands on the path is `run.1-java-home`, written by one adapter only, Maven's where the root has a `pom.xml`. What each adapter reads as the version asked stands under a key of its own, `maven.java.version` for Maven's.
- **JSON is read by a small parser of this repository's own**, with the line of each value, which the JSON libraries weighed do not keep, and as strictly as JSON is written: read as YAML, valid JSON such as the escape `\/` was refused. A vendor's answer that names a key twice is refused, since which of the two counts is no answer; of a checkout's file the last counts, as its tool reads it.
- **A proxy is taken or refused, never passed by:** a proxy variable that cannot be read makes each tool unknown, naming the variable and never its value, and opens no direct connection in its place.
- **A vendor is asked again only after a lost or refused connection, a server error or a rate limit,** at most four times for one read, by the small retry the forge clients share. A rate limit is waited for as long as the vendor asks, and only when that wait and another try fit into the call's time. A timeout is not tried again: a silent vendor would use up the time of every tool looked up after it. Neither is a name that is not found: without a network, each host would cost every wait. A try is one exchange of the JDK's client, which may itself send a request anew when a connection closes before any answer.
- **There is no circuit breaker:** Porelo starts one process for each call, so a breaker would forget what it learned. Within a call, a host whose tries are used up, or that asks for a longer wait than the call has, is not asked again.
- **The adapter stops asking before Porelo stops waiting,** by a tenth of the call's time: Porelo's clock starts first, and it drops every finding of a call that is late, the tools already found included.
- **No test parses a vendor's answer through the native executable:** its hosts are fixed `https` addresses, which a test cannot answer for without a certificate the executable trusts. The native executable's real call is run against the vendors instead.

One reader differs from the file's own, accepted:

- **The wrapper's file is read as `java.util.Properties` reads it, in ISO-8859-1:** a malformed `\u` escape leaves the whole file unread, said as a note, and non-ASCII bytes in a URL read as Latin-1. It stays because Maven's own wrapper reads the file the same way; only the script-only `mvnw` reads more loosely, and the wrapper's own tools never write such a file.
