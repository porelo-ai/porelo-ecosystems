# The pip adapter

It reads a Python project and proposes the lines a task needs in `project.yml`, whether it is installed with pip or uv.
It runs no Python: `setup.py` is read as text.

## What it reads

| File | What for |
|---|---|
| `pyproject.toml`, `setup.cfg` | the Python version, the build tools, the indexes |
| `.python-version` | the Python a developer uses |
| `setup.py`, as text; the main sources, at most 5,000 | a view |
| `.github/workflows/` | the Python the project tests with, from `actions/setup-python` |
| `*requirements*.txt`, `requirements/*.txt` and the files they include | the indexes and hosts packages come from |
| `tox.ini` | the indexes `set_env` gives pip, as `PIP_INDEX_URL`, `PIP_EXTRA_INDEX_URL` and `PIP_FIND_LINKS` |
| `uv.lock` | uv; the hosts packages come from |
| `uv.toml` | uv's version and indexes |
| `poetry.lock`, `pdm.lock`, `pylock.toml`, `Pipfile.lock` | the hosts packages come from |
| pip's own settings, such as the `pip.conf` in your home folder | your own indexes |

## What it finds, and what that becomes

| It finds | In `project.yml` |
|---|---|
| the Python version | `image.run`: Ubuntu's own Python 3.12 where it is enough, otherwise lines that install another; `image.env`: `PIP_BREAK_SYSTEM_PACKAGES`, so that `pip install` works |
| uv, if there is a `uv.lock` or a `[tool.uv]` in `pyproject.toml` | `image.run`: lines that install uv |
| a makefile, or a build that compiles C or C++ | `image.run`: `make`, a compiler |
| the hosts packages come from | `egress.domains` |
| the indexes your pip settings name | `tool_repositories` |
| a program with a window, or with pages | `view`, with `browser: true` for the pages |

In a repository without a project of its own the file is `porelo.yml`, with the same lines.

## Examples

Each example is a piece of a file and the lines of the answer it leads to; the whole answer may hold more. A test runs
every example through the adapter.

### A Python that Ubuntu has

In `pyproject.toml`:

```toml
[project]
name = "shop"
version = "1.0"
requires-python = ">=3.10"
```

Answer:

```text
package.python3 = python3 (pyproject.toml)
package.python3-pip = python3-pip (pyproject.toml)
package.python3-venv = python3-venv (pyproject.toml)
```

### Another Python

In `pyproject.toml`:

```toml
[project]
name = "shop"
version = "1.0"
requires-python = ">=3.13"
```

Answer:

```text
python.version = >=3.13 (pyproject.toml)
```

Porelo then proposes the newest stable Python in that range, but none newer than the newest its classifiers name, or its
workflows where it has no classifiers.

`.python-version`, `requires-python`, Poetry's `python` and `python_requires` hold together. Only where none of them is
there, the Python of the workflows counts, and then the classifiers.

### uv and a compiler

In `pyproject.toml`:

```toml
[project]
name = "shop"
version = "1.0"
requires-python = ">=3.12"

[build-system]
requires = ["setuptools", "cython"]

[tool.uv]
required-version = ">=0.9"
```

Answer:

```text
uv.version = >=0.9 (pyproject.toml)
package.g++ = g++ (pyproject.toml)
```

### An index the project names

In `requirements.txt`:

```text
--index-url https://pypi.example.org/simple
requests==2.32.5
```

Answer:

```text
host.pypi.example.org = pypi.example.org (requirements.txt)
```

A login in an address is never in the answer. For an index of your own pip settings, the adapter writes a `pip.conf` in
a task that reaches it through Porelo's broker.

### A view of the program

In `pyproject.toml`:

```toml
[project]
name = "shop"
version = "1.0"
dependencies = ["streamlit>=1.40"]

[project.scripts]
shop = "shop.main:run"
```

Answer:

```text
browser = true (pyproject.toml)
```

- **`browser = true`** comes from Streamlit, Gradio, Dash and NiceGUI, a `manage.py` of Django, and a Flask program with a
  `templates/` folder.
- **`browser = false`** comes from a start script under `gui-scripts`, from PyQt, PySide or wxPython, and from a `Tk()` in the
  module a start script names.
- **A GTK window** counts with a start script of any kind, `PyGObject` among the dependencies, and a source that makes a
  `Gtk.Application` or `Adw.Application` or calls `Gtk.main()`.
- **A library counts only in a program:** a project with a start script, or one that nothing packages: it has no
  `[build-system]` and no `setup.py`, and names what it needs in `[project]` or in requirements files. A framework that
  `[tool.uv.sources]` takes from the checkout itself does not count there.
  Optional and development dependencies do not count.
- **Folders of examples, demos, tests, benchmarks and documentation do not count.** Where the signs leave a doubt nothing is
  proposed: you then add `view` to `project.yml` yourself.

## What it cannot recognize

It says so, with the file and, where there is one, the line. You then add what is missing to `project.yml`.

| It names | Why |
|---|---|
| what only `setup.py` asks for | it is code, and it is not run |
| tox, nox, Poetry, PDM and pipenv | they are not installed; `pip install` puts them into the task |
| an index or a `--find-links` address of a requirements file or a `tox.ini` that stands whole in a variable | it is not looked up |
| a build that compiles Rust | Rust is not installed |
| an index that wants a login the task's tool cannot be given yet | installing from it does not work in a task |

It does not look for container images: name each image your build starts under `containers.images` yourself.

How Porelo uses an adapter: [How it works](how-it-works.md).
