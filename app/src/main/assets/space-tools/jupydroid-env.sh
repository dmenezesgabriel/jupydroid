#!/bin/sh
# jupydroid-env - a Space's environments, kernels and the kernel's own pip.
#
#   jupydroid-env create <project>
#   jupydroid-env register <env-or-interpreter>
#   jupydroid-env pip <pip arguments>
#   jupydroid-env sync <environment>
#   jupydroid-env needs-sync <environment>
#
# create: <project> is a top-level folder of the workspace - the folders DiskSpaceEnvironments
# scans (app/src/main/java/com/jupydroid/app/data/disk/DiskSpaceEnvironments.kt). The environment
# made is <project>/.venv, vscode-python's own create convention, by the gnu payload's interpreter -
# the only one whose venv can carry the manylinux wheels a kernel exists for (ADR-0166); a musl
# env stays the terminal's `python3 -m venv` plus register.
#
# register: an existing interpreter - one of the Space's pythons, a hand-made venv's bin/python -
# or an environment directory becomes a kernelspec every notebook's picker offers, with no env
# created: ADR-0078's registration is the person's act, never an implicit discovery. A path that
# is an environment's own interpreter - `…/bin/python` beside a pyvenv.cfg - registers the
# environment, so both spellings land on one kernel name.
#
# pip: the Space's kernel pip, passed straight through - the one install a person can type in the
# terminal that the notebook's next cell imports. Bare `pip` is the musl interpreter's and writes
# the user base no glibc kernel reads (ADR-0166); this runs the kernelspec's own interpreter under
# the spec's own environment, which is exactly what `%pip` does in a cell.
#
# needs-sync: answers by exit code - 0 when a sync would change something, 1 when nothing is stale -
# so a `cd` that enters a project asks before paying for one. The rule is [needs_sync].
#
# The kernelspec written is the one SpaceKernelSpec.installEnvironment writes for the same
# interpreter (app/src/main/java/com/jupydroid/app/data/space/SpaceKernelSpec.kt) - one shape, two
# writers, pinned field-for-field by KernelRegisterDeviceTest and EnvironmentCreateDeviceTest.
#
# Installed at /usr/local/bin by JupydroidEnvHelper.install
# (app/src/main/java/com/jupydroid/app/data/space/JupydroidEnvHelper.kt): the Space's terminal
# runs it by name and SpaceShell runs these same bytes for the app.
set -eu

GNU_PYTHON=/opt/gnu/python/bin/python3.12
KERNELS_DIR=/usr/local/share/jupyter/kernels

usage() {
  echo "usage: jupydroid-env create <project>" >&2
  echo "       jupydroid-env register <env-or-interpreter>" >&2
  echo "       jupydroid-env pip <pip arguments>" >&2
  echo "       jupydroid-env sync <environment>" >&2
  echo "       jupydroid-env needs-sync <environment>" >&2
  exit 2
}

refuse() {
  echo "jupydroid-env: $1" >&2
  exit "${2:-1}"
}

# The gnu kernel's LD_PRELOAD, one rule for both writers of the gnu env (this script and
# SpaceKernelSpec.gnuKernelEnv): the payload's shm-sem interposer where the image carries it -
# glibc's sem_open publishes its name by an intra-libc link() no preload can reach and Android
# denies - emptied rather than dangling where absent, since the glibc loader warns on every exec
# over a missing preload.
gnu_ld_preload() {
  shm_sem_shim=/usr/lib/aarch64-linux-gnu/libshm_sem_shim.so
  if [ -f "$shm_sem_shim" ]; then printf %s "$shm_sem_shim"; fi
}

# kernel_env_run <gnu|musl> <cmd...>: under the kernel env that decides whether a glibc process
# survives proot - no musl preload may enter it, and the patched tracer answers its seccomp traps
# with ENOSYS rather than a SIGSYS glibc's threads cannot survive (ADR-0166) - while a musl
# process inherits the Space's own environment.
kernel_env_run() {
  libc=$1
  shift
  if [ "$libc" = gnu ]; then
    env LD_PRELOAD="$(gnu_ld_preload)" PROOT_SIGSYS_ENOSYS=1 "$@"
  else
    "$@"
  fi
}

# The marker on a wrapper's second line: what lets [drop_stale_environment_wrappers] delete its own
# files and nothing a person put in the directory.
ENVIRONMENT_WRAPPER_MARKER="jupydroid project environment wrapper"

# Whether [path] carries the two-line header every generated wrapper starts with.
has_environment_wrapper_header() { # has_environment_wrapper_header <path>
  {
    IFS= read -r shebang || return 1
    IFS= read -r marker_line || return 1
  } < "$1"
  [ "$shebang" = "#!/bin/sh" ] && [ "$marker_line" = "# $ENVIRONMENT_WRAPPER_MARKER" ]
}

# Whether [wrapper] already answers [source]: present and not older than its script. A tie is
# current, since one clock tick cannot tell which of two writes landed first.
wrapper_is_current() { # wrapper_is_current <source> <wrapper>
  [ -f "$2" ] || return 1
  ! [ "$1" -nt "$2" ]
}

# Single-quotes [value] for a generated `#!/bin/sh` line, an embedded quote escaped the POSIX way.
shell_quote() {
  printf "'%s'" "$(printf '%s' "$1" | sed "s/'/'\\\\''/g")"
}

# The glibc half of the env split, as a generated wrapper names it (SpaceKernelSpec.gnuKernelEnv):
# the environment's own bin leads PATH, no musl user base can shadow it, and the tracer answers the
# seccomp traps glibc's threads cannot survive (ADR-0166). `$PATH` stays a runtime expansion so the
# wrapper inherits what the terminal was given.
environment_prefix() { # environment_prefix <env dir> <preload>
  # shellcheck disable=SC2016 # the generated wrapper expands $PATH, not this script
  printf 'PATH=%s:"$PATH" PYTHONFAULTHANDLER=1 LD_PRELOAD=%s PYTHONUSERBASE=/pkgs-gnu PROOT_SIGSYS_ENOSYS=1' \
    "$(shell_quote "$1/bin")" "$(shell_quote "$2")"
}

write_environment_wrapper() { # write_environment_wrapper <env dir> <source> <name> <preload>
  env_dir=$1 source=$2 name=$3 preload=$4
  wrapper=$env_dir/.jupydroid/bin/$name
  {
    echo '#!/bin/sh'
    echo "# $ENVIRONMENT_WRAPPER_MARKER"
    if [ "$name" = pip ] || [ "$name" = pip3 ]; then
      # Not exec'd: an install that wrote a new console script leaves the wrappers one script
      # behind, so this one refreshes them after pip finishes and keeps pip's own status.
      echo "env $(environment_prefix "$env_dir" "$preload") $(shell_quote "$source") \"\$@\""
      echo 'rc=$?'
      echo "command -v jupydroid-env >/dev/null 2>&1 && jupydroid-env sync $(shell_quote "$env_dir") >/dev/null"
      # shellcheck disable=SC2016 # the generated wrapper expands $rc, not this script
      echo 'exit "$rc"'
    else
      echo "exec env $(environment_prefix "$env_dir" "$preload") $(shell_quote "$source") \"\$@\""
    fi
  } >"$wrapper"
  chmod 0755 "$wrapper"
}

# The marker a rewritten activation carries, so a second sync leaves the file alone.
ACTIVATION_MARKER="# jupydroid-env: an activated environment is entered through its wrapper mirror"

# Whether the environment's own `activate` already carries [enter_through_the_mirror]'s block. An
# environment with no `activate` at all has nothing to rewrite, so it answers yes. One reader for
# the marker, so the rewrite and the `cd` hook's own question - "is this environment current?" -
# cannot disagree.
activation_is_rewritten() { # activation_is_rewritten <env dir>
  activation=$1/bin/activate
  [ -f "$activation" ] || return 0
  grep -qF "$ACTIVATION_MARKER" "$activation"
}

# enter_through_the_mirror <env dir>: the environment's own `activate` enters the wrapper mirror,
# and names the environment once.
#
# CPython 3.12 puts `$VIRTUAL_ENV/bin` first (`Lib/venv/scripts/common/activate`), so a console
# script the environment owns ran as its raw glibc start under the terminal's musl environment -
# the seccomp death ADR-0195's mirror exists to avoid - and its `context.prompt = '(%s) '` beside
# the template's own pair rendered `((.venv) )`. 3.13 fixed the prompt, not the PATH order, so both
# are answered here, at the one file a person sources. `venv` writes this file once and pip never
# owns it; the block is marked so a second sync cannot stack it, and every part of it is a no-op
# once the environment is already right.
enter_through_the_mirror() { # enter_through_the_mirror <env dir>
  activation=$1/bin/activate
  [ -f "$activation" ] || return 0
  activation_is_rewritten "$1" && return 0
  cat >>"$activation" <<'SH'

# jupydroid-env: an activated environment is entered through its wrapper mirror
#
# A wrapper is the activation, not a PATH export (ADR-0195): the environment's own bin cannot
# carry the gnu half of the env split (ADR-0182), so the mirror answers first and every name it
# holds runs under it. Done here as well as by the `cd` hook, because a person who sources this
# file must land where a `cd` already put them. Tested by first position, not presence: the hook
# may already have put the mirror behind this file's own `bin` prepend.
case "$PATH" in
  "$VIRTUAL_ENV/.jupydroid/bin:"*|"$VIRTUAL_ENV/.jupydroid/bin") ;;
  *) PATH="$VIRTUAL_ENV/.jupydroid/bin:$PATH"; export PATH ;;
esac
# CPython 3.12 names an activated environment twice: its `(%s) ` prompt and the template's own
# pair. Name it once. 3.13 and later write one pair, and this leaves those untouched.
case "${PS1:-}" in
  "(("*") ) "*)
    __jupydroid_activation_label=${PS1#"(("}
    __jupydroid_activation_rest=${PS1#*) ) }
    PS1="(${__jupydroid_activation_label%") ) "*}) $__jupydroid_activation_rest"
    unset __jupydroid_activation_label __jupydroid_activation_rest
    ;;
esac
hash -r 2>/dev/null
SH
}

drop_stale_environment_wrappers() { # drop_stale_environment_wrappers <env dir> <mirror>
  env_dir=$1 mirror=$2
  for wrapper in "$mirror"/*; do
    [ -f "$wrapper" ] || continue
    name=${wrapper##*/}
    has_environment_wrapper_header "$wrapper" || continue
    [ -e "$env_dir/bin/$name" ] && continue
    rm -f "$wrapper"
  done
}

# Whether every executable source in the environment's `bin` has a current wrapper and every
# marked wrapper still names a source: directory mtimes alone tie with a change made in the same
# tick, and a script added or removed then would otherwise look current for ever.
mirror_wrappers_are_current() { # mirror_wrappers_are_current <env dir> <mirror>
  env_dir=$1 mirror=$2
  for source in "$env_dir"/bin/*; do
    [ -f "$source" ] || continue
    [ -x "$source" ] || continue
    name=${source##*/}
    case "$name" in
      activate | activate.csh | activate.fish | Activate.ps1) continue ;;
    esac
    wrapper_is_current "$source" "$mirror/$name" || return 1
  done
  for wrapper in "$mirror"/*; do
    [ -f "$wrapper" ] || continue
    has_environment_wrapper_header "$wrapper" || continue
    name=${wrapper##*/}
    [ -e "$env_dir/bin/$name" ] || return 1
  done
  return 0
}

# jupydroid-env sync <environment>: one `#!/bin/sh` wrapper per executable of a gnu environment's
# `bin`, under the environment's own `.jupydroid/bin` - the directory a project's activation puts
# on PATH. A wrapper is the env: PATH cannot carry the gnu half (ADR-0182), so each executable is
# run under it instead of the terminal's musl environment. The environment's own `activate` gains
# the same entry and one name for the prompt ([enter_through_the_mirror]).
#
# A musl environment is refused: its interpreter already inherits the terminal's env, and the gnu
# half would be the contamination ADR-0166 forbids.
sync_environment() {
  env_dir=$1
  case "$env_dir" in
    /*) ;;
    *) env_dir=$PWD/$env_dir ;;
  esac
  [ -f "$env_dir/pyvenv.cfg" ] ||
    refuse "'$env_dir' is no Python environment; expected a directory holding pyvenv.cfg"
  home=$(sed -n 's/^home *= *\([^ \t]*\).*/\1/p' "$env_dir/pyvenv.cfg" | head -1)
  case "$home" in
    /opt/gnu/*) ;;
    *) refuse "'$env_dir' is no gnu environment; pyvenv.cfg's home is '$home', expected a path under /opt/gnu" ;;
  esac
  mirror=$env_dir/.jupydroid/bin
  # Before the freshness check: an environment last synced by an APK that did not rewrite the
  # activation still needs it, and its mirror can look current.
  enter_through_the_mirror "$env_dir"
  # Nothing to do when the mirror is newer than the environment's own bin and every wrapper
  # matches: the rewrite above is in place by now, and `create`, the pip wrapper and a `cd` all
  # call this - only a changed bin can have made a wrapper stale.
  if ! mirror_is_stale "$env_dir"; then return 0; fi
  mkdir -p "$mirror"
  preload=$(gnu_ld_preload)
  for source in "$env_dir"/bin/*; do
    [ -f "$source" ] || continue
    [ -x "$source" ] || continue
    name=${source##*/}
    case "$name" in
      activate | activate.csh | activate.fish | Activate.ps1) continue ;;
    esac
    wrapper=$mirror/$name
    if wrapper_is_current "$source" "$wrapper"; then continue; fi
    write_environment_wrapper "$env_dir" "$source" "$name" "$preload"
  done
  drop_stale_environment_wrappers "$env_dir" "$mirror"
  # The sync's own timestamp: the activation rewrite above bumps `bin`, and a mirror left older
  # than it would make every following `cd` pay for a sync that has nothing to do.
  touch "$mirror"
}

# Whether the environment's wrapper mirror is absent, older than its own bin, or out of step with
# the wrappers `bin` needs: the one freshness rule `create`, the pip wrapper and the `cd` hook all
# ask before paying for a sync. The mirror is the last thing a sync writes, so "the mirror is not
# older" is "the last sync saw this bin" - and the wrapper check catches a change that landed in
# the same timestamp tick as that touch.
mirror_is_stale() { # mirror_is_stale <env dir>
  [ -d "$1/.jupydroid/bin" ] || return 0
  [ "$1/bin" -nt "$1/.jupydroid/bin" ] && return 0
  ! mirror_wrappers_are_current "$1" "$1/.jupydroid/bin"
}

# jupydroid-env needs-sync <environment>: whether the next sync would change anything - the mirror
# is absent or older than the environment's bin, or the activation does not carry the rewrite yet.
# 0 answers yes and 1 no, so a `cd` that enters a project asks this instead of testing timestamps:
# an environment made by an APK that predates [enter_through_the_mirror] has a mirror newer than its
# bin (the old sync ran after pip), so the timestamps alone would call it current for ever.
needs_sync() { # needs_sync <env dir>
  env_dir=$1
  case "$env_dir" in
    /*) ;;
    *) env_dir=$PWD/$env_dir ;;
  esac
  mirror_is_stale "$env_dir" && return 0
  ! activation_is_rewritten "$env_dir"
}

# The spec's name is PythonEnvironment.kernelName's rule
# (app/src/main/java/com/jupydroid/app/domain/model/PythonEnvironment.kt): lowercased, every
# [^a-z0-9._-] folded to '-'. python3 does the fold, so a path named with a quote or a backslash
# cannot break the command.
kernel_name() {
  python3 -c 'import re, sys; print(re.sub(r"[^a-z0-9._-]", "-", sys.argv[1].lower()))' "$1"
}

# specPath's one leading envs-directory strip - ENVIRONMENT_CONTAINER_DIRS in PythonEnvironment.kt,
# the same list the scan finds its roots by: a container's children are environments, so
# `envs/stats` is `stats` while `proj-a/envs/stats` keeps every later segment.
env_spec_path() {
  rel=$1
  for container in envs Envs .direnv .venvs .virtualenvs .local/share/virtualenvs; do
    case "$rel" in
      "$container/"*) rel=${rel#"$container"/}; break ;;
    esac
  done
  printf %s "$rel"
}

# One spec shape, two writers - this script and SpaceKernelSpec.installEnvironment
# (app/src/main/java/com/jupydroid/app/data/space/SpaceKernelSpec.kt): argv[0] the interpreter, the
# image's jupydroid_kernel run by path because a venv's sys.path lacks the system site-packages
# (`tools/rootfs/jupydroid_kernel.py`), and the libc's half of the env split (ADR-0166), its
# LD_PRELOAD resolved by gnu_ld_preload so the spec cannot outlive the shim file it names.
write_spec() {
  python3 - "$KERNELS_DIR/$1/kernel.json" "$2" "$3" "$4" "$(gnu_ld_preload)" <<'PY'
import json, os, sys

path, interpreter, display, libc, preload = sys.argv[1:6]
spec = {
    "argv": [
        interpreter,
        "-c",
        "import runpy; runpy.run_path('/usr/lib/python3.12/site-packages/jupydroid_kernel.py', run_name='__main__')",
        "-f",
        "{connection_file}",
        "--log-level=DEBUG",
    ],
    "display_name": display,
    "language": "python",
    "env": {
        "PYTHONFAULTHANDLER": "1",
        "LD_PRELOAD": preload,
        "PYTHONUSERBASE": "/pkgs-gnu",
        "PROOT_SIGSYS_ENOSYS": "1",
        "PATH": "/pkgs-gnu/bin:/pkgs/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin",
    }
    if libc == "gnu"
    else {"PYTHONFAULTHANDLER": "1"},
    "metadata": {"debugger": True},
}
os.makedirs(os.path.dirname(path), exist_ok=True)
with open(path, "w") as f:
    json.dump(spec, f)
PY
}

# NAME/INTERPRETER/LIBC/SPEC_PATH for an environment inside the workspace: pyvenv.cfg is the env's
# own signal - what the scan finds and what a venv always writes - and its `home` is the directory
# of the interpreter that made it, the libc question `isGnuVenv` answers the same way
# (app/src/main/java/com/jupydroid/app/data/disk/DiskSpaceEnvironments.kt).
resolve_environment() {
  env_dir=$1
  [ -f "$env_dir/pyvenv.cfg" ] ||
    refuse "'$env_dir' is no Python environment; expected a directory holding pyvenv.cfg"
  SPEC_PATH=$(env_spec_path "${env_dir#"$HOME"/}")
  NAME=$(kernel_name "$SPEC_PATH")
  INTERPRETER=$env_dir/bin/python
  [ -x "$INTERPRETER" ] ||
    refuse "'$INTERPRETER' is no interpreter a kernel can start; expected an executable"
  home=$(sed -n 's/^home *= *\([^ \t]*\).*/\1/p' "$env_dir/pyvenv.cfg" | head -1)
  case "$home" in
    /opt/gnu/*) LIBC=gnu ;;
    *) LIBC=musl ;;
  esac
}

# The name must be one no kernel of the Space has - jupyter's own catalogue is the oracle, the
# same list `registrableEnvironment` refuses by.
refuse_if_held() {
  held=$(jupyter kernelspec list 2>/dev/null | awk -v n="$1" '$1 == n { print $2; exit }')
  [ -z "$held" ] ||
    refuse "a kernel named '$1' is already held by '$held'; expected a name no kernel here has"
}

# `import ipykernel` under the kernel's own env, not a file probe: the script runs inside the
# Space, where "a kernel can start in it" is whether the interpreter imports it - an env whose
# include-system-site-packages reaches the base's ipykernel is invisible to a file scan.
has_ipykernel() {
  kernel_env_run "$1" "$2" -c "import ipykernel" >/dev/null 2>&1
}

# The spec the server offers is jupyter's own search path's verdict: pip's exit code cannot be
# trusted through proot - a tracee killed by SIGSYS still reports 0 (KernelModelProbeDeviceTest).
require_listed() {
  jupyter kernelspec list | awk '{print $1}' | grep -qxF "$1" ||
    refuse "kernel '$1' does not appear in 'jupyter kernelspec list' though its spec was written"
}

# jupydroid-env create <project>: make <project>/.venv with the gnu interpreter, pip ipykernel
# into it, and write its kernelspec - registration folded into creation because creation's purpose
# is a kernel.
create() {
  project=$1
  # A project is one top-level folder: a single segment, not hidden, not itself an env container -
  # DiskSpaceEnvironments' scan rule, so what it offers is what this accepts.
  case "$project" in
    "" | . | .. | */* | .* | envs | Envs)
      refuse "'$project' is no project folder; expected a top-level directory name" 2
      ;;
  esac
  [ -d "$HOME/$project" ] || refuse "no project folder '$project' in $HOME"

  env_path="$project/.venv"
  env_dir="$HOME/$env_path"
  [ ! -e "$env_dir" ] || refuse "'$env_dir' already exists"

  echo "== $GNU_PYTHON -m venv $env_dir"
  kernel_env_run gnu "$GNU_PYTHON" -m venv "$env_dir"

  echo "== $env_dir/bin/python -m pip install ipykernel"
  kernel_env_run gnu "$env_dir/bin/python" -m pip install --no-input ipykernel

  resolve_environment "$env_dir"
  write_spec "$NAME" "$INTERPRETER" "Python ($SPEC_PATH)" "$LIBC"
  # Create's own verdict, after the write: the kernel's interpreter must import ipykernel, and
  # jupyter's catalogue must list the spec.
  kernel_env_run "$LIBC" "$INTERPRETER" -c "import ipykernel"
  require_listed "$NAME"
  sync_environment "$env_dir"
  echo "== created $env_path; kernel '$NAME' registered"
}

# jupydroid-env register <env-or-interpreter>: an env directory holding pyvenv.cfg, or an
# interpreter - a bare command name resolves through PATH. `…/bin/python` inside an environment is
# the environment: one kernel name per env however the path is spelled.
register() {
  arg=$1
  if [ ! -e "$arg" ]; then
    case "$arg" in
      */*) refuse "'$arg' is no environment directory and no interpreter; expected a path that exists" ;;
      *)
        arg=$(command -v "$arg" || true)
        [ -n "$arg" ] ||
          refuse "'$1' is no path and no command on PATH; expected an env directory or an interpreter"
        ;;
    esac
  fi
  case "$arg" in
    /*) ;;
    *) arg=$PWD/$arg ;;
  esac

  env_dir=
  if [ -d "$arg" ]; then
    env_dir=$arg
  elif [ -f "$arg" ]; then
    env_root=$(dirname "$(dirname "$arg")")
    if [ -f "$env_root/pyvenv.cfg" ]; then
      env_dir=$env_root
    fi
  fi

  if [ -n "$env_dir" ]; then
    case "$env_dir" in
      "$HOME/"*) ;;
      *) refuse "'$env_dir' is outside the workspace; expected an environment inside $HOME" ;;
    esac
    resolve_environment "$env_dir"
    refuse_if_held "$NAME"
    has_ipykernel "$LIBC" "$INTERPRETER" ||
      refuse "'${env_dir#"$HOME"/}' has no ipykernel, so no kernel can start in it; add it with: ~/${env_dir#"$HOME"/}/bin/pip install ipykernel"
    write_spec "$NAME" "$INTERPRETER" "Python ($SPEC_PATH)" "$LIBC"
  else
    INTERPRETER=$arg
    [ -x "$INTERPRETER" ] ||
      refuse "'$INTERPRETER' is no interpreter a kernel can start; expected an executable"
    case "$INTERPRETER" in
      /opt/gnu/*) LIBC=gnu ;;
      *) LIBC=musl ;;
    esac
    NAME=$(kernel_name "${INTERPRETER#/}")
    refuse_if_held "$NAME"
    has_ipykernel "$LIBC" "$INTERPRETER" ||
      refuse "'$INTERPRETER' has no ipykernel, so no kernel can start in it; add it with: $INTERPRETER -m pip install ipykernel"
    write_spec "$NAME" "$INTERPRETER" "Python ($INTERPRETER)" "$LIBC"
  fi

  require_listed "$NAME"
  echo "== registered ${env_dir:-$INTERPRETER}; kernel '$NAME'"
}

# jupydroid-env pip <pip arguments...>: the Space's kernel pip - the same install a cell's `%pip`
# runs, under the same environment. The kernelspec names both the interpreter and its half of the
# env split (PYTHONUSERBASE, the libc's preload, the tracer's ENOSYS flag), so running the
# interpreter by path from this shell would carry the terminal's musl half into a glibc process:
# ADR-0166 measured the wrong libc inside, and ADR-0182 the `ModuleNotFoundError` a user base
# without the install gives. The spec is read, never restated - `SpaceKernelSpec.install` and
# `write_spec` above are its two writers, so a change there reaches this verb unchanged.
#
# The kernel is the Space's own setting, exported as JUPYDROID_DEFAULT_KERNEL by
# SpaceRuntime.environment; a name with no spec is refused rather than answered with `python3`.
kernel_pip() {
  name=${JUPYDROID_DEFAULT_KERNEL:-python3}
  spec=$(kernel_spec_file "$name") ||
    refuse "the Space's kernel '$name' is not in 'jupyter kernelspec list'; expected the kernelspec its notebooks start (JUPYDROID_DEFAULT_KERNEL)"
  [ -f "$spec" ] ||
    refuse "the kernelspec for '$name' names no file at '$spec'; expected jupyter's resource_dir to hold kernel.json"
  python3 -c 'import json, os, sys
with open(sys.argv[1]) as spec_file:
    spec = json.load(spec_file)
launch = spec["argv"][0]
environment = {**os.environ, **spec.get("env", {})}
try:
    os.execve(launch, [launch, "-m", "pip"] + sys.argv[2:], environment)
except OSError as error:
    sys.exit("jupydroid-env: cannot start \"" + launch + "\" for pip; expected a kernelspec argv[0] that is an interpreter: " + str(error))' \
    "$spec" "$@"
}

# The file backing a listed kernelspec, from the catalogue the server itself reads: `jupyter
# kernelspec list --json` applies the search order (the workspace's, the user base's, the image's),
# so the image's `python3` and a registered environment's spec are both found here without this
# script knowing that order. Answers nothing and fails when no spec holds the name.
kernel_spec_file() {
  jupyter kernelspec list --json 2>/dev/null |
    python3 -c 'import json, sys
try:
    spec = json.load(sys.stdin)["kernelspecs"][sys.argv[1]]
except (KeyError, ValueError):
    sys.exit(1)
print(spec["resource_dir"] + "/kernel.json")' "$1"
}

case "${1:-}" in
  create)
    [ "$#" -eq 2 ] || usage
    create "$2"
    ;;
  register)
    [ "$#" -eq 2 ] || usage
    register "$2"
    ;;
  pip)
    shift
    kernel_pip "$@"
    ;;
  sync)
    [ "$#" -eq 2 ] || usage
    sync_environment "$2"
    ;;
  needs-sync)
    [ "$#" -eq 2 ] || usage
    needs_sync "$2"
    ;;
  *) usage ;;
esac
