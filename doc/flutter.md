# The Flutter adapter

It reads a Flutter or Dart project and proposes the lines a task needs in `project.yml`. It runs neither Flutter nor
Dart.

## What it reads

| File | What for |
|---|---|
| `pubspec.yaml`, of every package of the workspace | Flutter or Dart, and the packages; without a `pubspec.lock`, whether one brings a `sqlite3` that downloads its library |
| `pubspec_overrides.yaml`, `pubspec.lock` | the hosts packages come from |
| `melos.yaml` | which packages belong to the workspace |
| `.fvmrc`, `.fvm/fvm_config.json`, `.tool-versions` | the version a developer uses |
| `linux/CMakeLists.txt`, `android/build.gradle`, also as `.kts` | which platforms the app is built for |
| `web/index.html` | whether an app without a Linux desktop has a web page |
| `pub-tokens.json`, pub's own file in your home folder | the hosts you have a token for, never the token |

## What it finds, and what that becomes

| It finds | In `project.yml` |
|---|---|
| the Flutter version, or Dart's where no package needs Flutter | `image.run`: lines that install that one SDK |
| an app for the Linux desktop | `image.run`: a line that installs the packages its build needs, such as `clang` and `cmake` |
| an app with a window or, without a Linux desktop, a web page | `view`, with `browser: true` for the page alone |
| the hosts packages come from, and those the library of `sqlite3` is downloaded from | `egress.domains` |

In a repository without a project of its own the file is `porelo.yml`, with the same lines.

## Examples

Each example is a piece of a file and the lines of the answer it leads to; the whole answer may hold more. A test runs
every example through the adapter.

### A Dart package

In `pubspec.yaml`:

```yaml
name: shop
environment:
  sdk: ^3.5.0
```

Answer:

```text
dart.version = >=3.5.0 <4.0.0 (pubspec.yaml)
host.pub.dev = pub.dev ()
```

Porelo then proposes the newest stable Dart in that range. With several packages, it takes a version that all of them
and every file that pins one allow. `pub.dev` stands in no file, so none is named beside it.

### A Flutter app with a pinned version

In `pubspec.yaml`:

```yaml
name: shop
environment:
  sdk: ^3.5.0
dependencies:
  flutter:
    sdk: flutter
```

In `.fvmrc`:

```json
{ "flutter": "3.47.9" }
```

Answer:

```text
flutter.version = 3.47.9 (.fvmrc)
```

### An app for the Linux desktop

In `pubspec.yaml`:

```yaml
name: shop
environment:
  sdk: ^3.5.0
dependencies:
  flutter:
    sdk: flutter
```

In `linux/CMakeLists.txt`:

```cmake
cmake_minimum_required(VERSION 3.13)
```

Answer:

```text
package.clang = clang (linux/CMakeLists.txt)
package.cmake = cmake (linux/CMakeLists.txt)
package.libgtk-3-dev = libgtk-3-dev (linux/CMakeLists.txt)
```

### A view of the app

In `pubspec.yaml`:

```yaml
name: shop
environment:
  sdk: ^3.5.0
dependencies:
  flutter:
    sdk: flutter
```

In `web/index.html`:

```html
<title>Shop</title>
```

Answer:

```text
browser = true (web/index.html)
```

- **`browser = false`** comes from a `linux/CMakeLists.txt`, also beside a web page: the desktop app shows the same without a
  browser.
- **A plugin and a DevTools extension** open nothing of their own.
- **With several apps**, one that needs a browser decides.
- **Folders of examples, demos, tests, benchmarks and documentation do not count.** Where the signs leave a doubt nothing is
  proposed: you then add `view` to `project.yml` yourself.

## What it cannot recognize

It says so, with the file and, where there is one, the line. You then add what is missing to `project.yml`.

| It names | Why |
|---|---|
| the Android SDK | only you can accept its license |
| a channel instead of a version, such as `master` | it names no stable release |
| Flutter on an arm64 machine | its vendor offers no Linux archive for arm64; Dart alone works |
| a package host that wants a token | a task cannot be given one yet |

It does not look for container images: name each image your build starts under `containers.images` yourself.

How Porelo uses an adapter: [How it works](how-it-works.md).
