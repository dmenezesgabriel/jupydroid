# Environments

Every folder in the workspace can carry its own Python **environment** — a `.venv` made inside
the Space and registered as a kernel named for the project, so two notebooks on the same Space
can depend on different versions of one package. The **Environments** panel — the flask on the
rail — lists them beside the Space's own interpreters.

![The Environments panel on a tablet: a project folder offering Create environment, and the interpreters section below](images/environments-panel-light.png#only-light)
![The Environments panel on a tablet: a project folder offering Create environment, and the interpreters section below](images/environments-panel-dark.png#only-dark)

## Creating an environment

- Each project folder's section offers **Create environment**, which builds `<project>/.venv`
  inside it, installs `ipykernel` and registers a kernel named `<project>-.venv` — one act,
  shown in the panel while it runs.

![An environment creation in flight on a tablet: the command it runs streaming under a progress bar](images/environments-creating-light.png#only-light)
![An environment creation in flight on a tablet: the command it runs streaming under a progress bar](images/environments-creating-dark.png#only-dark)

- A create is a download, so keep Jupydroid open until it finishes; a stopped run leaves a
  half-made `.venv` to remove in a terminal.
- The same act from a terminal inside the Space is `jupydroid-env create <project>` — the
  panel's button and the command run the same script, so an environment made in the terminal
  is listed in the panel the same way.

![A created environment on a tablet: the project listing .venv with ipykernel installed, registered as a kernel](images/environments-registered-light.png#only-light)
![A created environment on a tablet: the project listing .venv with ipykernel installed, registered as a kernel](images/environments-registered-dark.png#only-dark)

## Working in a project's environment

An environment made by `jupydroid-env create` activates itself in the **Terminal** when you
enter its folder — no `activate` script to type.

- `cd` into the project, or any folder under it, and the prompt leads with `(project)`. `python`,
  `pip` and the environment's console scripts are the environment's; `pip install` there installs
  for the project's kernel, so the next cell's `import` works.
- `cd` out and the prompt drops the mark: `python3`, `pip` and `apk` are the Space's own again.
  While the project is active, every executable the environment's `bin` holds shadows the
  image's — its own `pip`, `python`, `python3`, and the `jupyter`, `ipython` and `jupyter-*` tools
  `ipykernel` brings, exactly as a virtualenv's activation would. `apk` and `busybox` are not in a
  virtualenv, so they keep resolving to the image.
- A script, a pipe or another program's shell never activates: only an interactive terminal does.
- To turn it off, add `JUPYDROID_PROJECT_ENV` = `0` under **Settings → Environment variables** and
  restart the Space. The prompt stops marking projects and bare `pip` stays the system's.
- A `.venv` made by hand with `python3 -m venv` is not activated; it is the Space's own Python, so
  its `bin/pip` already works, and `jupydroid-env register` gives it a kernel.

## Installing from the terminal

- Bare `pip install` in the terminal installs into the terminal's own Python, not the notebook's
  kernel. When the install changes something, the terminal says so in two lines and gives the
  command that installs for the kernel: `jupydroid-env pip install <package>` — the same install a
  cell's `%pip` runs.
- An install the terminal's Python cannot resolve — a package with no wheel for its libc — is
  completed for the notebook's kernel instead: `pip install streamlit` prints pip's own failure,
  then two lines saying it is installing for the kernel, then the kernel's `Successfully installed`.
  A `pip uninstall` that removed nothing from the terminal's Python is completed the same way. pip's
  own output is untouched, and the exit status is the kernel run's.
- Inside a project's environment (above), bare `pip` is already the kernel's, so nothing is said or
  completed. Nor is anything said or completed for `pip --version`, `list`, `show`, `help` or
  `download`, for output redirected to a file or a pipe, or when the Space's default kernel is the
  system's Python.
- To turn the notice and the completion off, add `JUPYDROID_PIP_HINT` = `0` under **Settings →
  Environment variables** and restart the Space.

## Registering a kernel

Making a kernel is an act of its own — no environment needs creating when one already exists.

- An environment the panel did not make — a `python3 -m venv` typed in the terminal, anywhere
  in the workspace — is found by the panel's scan and offers **Register as kernel**.
- The **Interpreters** section lists the Space's own pythons, and each offers the same
  **Register as kernel**; from the terminal, `jupydroid-env register <path>` does it for an
  interpreter or an environment's python alike.

## Picking a kernel

- A notebook's **kernel indicator** opens **Select Kernel**, which offers every registered
  kernel — environments list as `Python (<project>/.venv)`, registered interpreters by their
  path. The pick is recorded in the notebook, which reopens on it.

![A notebook's Select Kernel dialog on a tablet offering the environment's kernel](images/environments-kernel-picker-light.png#only-light)
![A notebook's Select Kernel dialog on a tablet offering the environment's kernel](images/environments-kernel-picker-dark.png#only-dark)

- The **Launcher** offers a notebook and a console card per registered kernel, so a new
  document can start on the environment directly — no pick needed.

![A notebook bound to an environment's kernel on a tablet: the kernel indicator naming it](images/environments-kernel-chip-light.png#only-light)
![A notebook bound to an environment's kernel on a tablet: the kernel indicator naming it](images/environments-kernel-chip-dark.png#only-dark)

- What runs there is the environment's own interpreter: `%pip install` in a cell or the
  terminal lands in its site-packages, and nothing it installs touches the Space's other
  environments or its system python.
