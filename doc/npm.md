# The npm adapter

It reads a project for Node and proposes the lines a task needs in `project.yml`, whether it is built with npm, pnpm,
Yarn or nub. It runs no package manager and no script of the project.

## What it reads

| File | What for |
|---|---|
| `package.json` | Node, the package manager, the packages |
| `.nvmrc`, `.node-version`, `.mise.toml`, `mise.toml` | the Node a developer uses |
| `.github/workflows/` | the Node the project tests with, from `actions/setup-node` |
| `package-lock.json`, `npm-shrinkwrap.json`, `pnpm-lock.yaml`, `yarn.lock` | the package manager; the hosts packages come from |
| `.npmrc`, `.yarnrc`, `.yarnrc.yml`, the project's and your own, `pnpm-workspace.yaml`, and the machine's `npmrc` | the registries |
| `binding.gyp` | an addon that is compiled |
| `package.json` of the packages the root names as `workspaces` or in `pnpm-workspace.yaml`, and the page or settings file of their web framework | a view |

## What it finds, and what that becomes

| It finds | In `project.yml` |
|---|---|
| the Node version | `image.run`: lines that install Node |
| the package manager | `image.run`: lines that install pnpm, Yarn, nub or another npm |
| a package that compiles an addon | `image.run`: lines that install a compiler |
| a desktop app on Electron, or a web page | `view`, with `browser: true` for the page |
| the hosts packages come from | `egress.domains` |
| the registries set outside the project, by you or the machine, except with Yarn 2 or newer | `tool_repositories`; `extensions.npm.scopes` for the scopes each serves |

In a repository without a project of its own the file is `porelo.yml`, with the same lines.

## Examples

Each example is a piece of a file and the lines of the answer it leads to; the whole answer may hold more. A test runs
every example through the adapter.

### The Node version

In `package.json`:

```json
{
  "name": "shop",
  "engines": { "node": ">=22" }
}
```

Answer:

```text
node.version = >=22 (package.json)
```

Porelo then proposes the newest Node with long-term support in that range, or the newest one where none has it. The
first of these that is there counts: `.nvmrc`, `.node-version`, `.mise.toml`, `mise.toml`, Volta's or `devEngines`'
version, the versions of the workflows that `engines` allows, and last `engines`. All those versions of the workflows
count together: Porelo proposes the newest released one with long-term support, or the newest released one where none has
it. If nothing names a Node, it is the newest with long-term support.

### The package manager

In `package.json`:

```json
{
  "name": "shop",
  "packageManager": "pnpm@10.4.1"
}
```

Answer:

```text
package-manager = pnpm 10.4.1 (package.json)
```

Without `packageManager`, `devEngines.packageManager` counts, then the lockfile, which tells what wrote it. Without any
of them, it is the npm that comes with Node.

### A registry the project names

In `package.json`:

```json
{
  "name": "shop"
}
```

In `.npmrc`:

```ini
registry=https://npm.example.org/
@shop:registry=https://packages.example.org/npm/
```

Answer:

```text
host.npm.example.org = npm.example.org (.npmrc)
host.packages.example.org = packages.example.org (.npmrc)
```

A token beside a registry is never in the answer; only that there is one, and where. For a registry of your own
settings, the adapter writes an `.npmrc` in a task that reaches it through Porelo's broker.

### A view of the page

In `package.json`:

```json
{
  "name": "shop",
  "dependencies": { "next": "16.0.0" }
}
```

In `next.config.mjs`:

```js
export default {};
```

Answer:

```text
browser = true (next.config.mjs)
```

- **A framework counts only with its own file:** `next`, `nuxt` and `astro` with their `.config` file, `@sveltejs/kit` with
  `src/app.html`, `react-scripts` with `public/index.html`, `@angular/core` with `angular.json`; `react-dom`, `vue`,
  `svelte`, `solid-js` and `preact` with an `index.html` in the package or its `public/`.
- **`browser = false`** comes from `electron` beside a `main`.
- **A framework that is itself a package of the checkout** does not count: its pages are there to try it.
- **A package that asks for `electron` as a peer** is a library for desktop apps, not one.
- **With several packages**, one that needs a browser decides. Playgrounds and templates do not count.
- **Folders of examples, demos, tests, benchmarks and documentation do not count.** Where the signs leave a doubt nothing is
  proposed: you then add `view` to `project.yml` yourself.

## What it cannot recognize

It says so, with the file and, where there is one, the line. You then add what is missing to `project.yml`.

| It names | Why |
|---|---|
| a package that runs a script when it is installed | no file names a host the script may fetch from |
| a registry that wants a token the task's tool cannot be given yet | installing from it does not work in a task |
| Bun, and any other package manager it does not know | none is installed for it |
| a lockfile it cannot read | the hosts in it are not known |

For `cypress`, `electron`, `prebuild-install`, `puppeteer`, `re2` and `sqlite3` it knows the hosts and adds them.
Where the project turns install scripts off, by `ignore-scripts` in its `.npmrc`, by `enableScripts` in its
`.yarnrc.yml` or for one package, named without a version, by `built` in `package.json`, such a script's hosts are left out and it is not named.
Yarn runs none from 4.14 on unless the project turns them on.

It does not look for container images: name each image your build starts under `containers.images` yourself.

How Porelo uses an adapter: [How it works](how-it-works.md).
