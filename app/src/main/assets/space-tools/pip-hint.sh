#!/bin/sh
# The bare-`pip` notice - sourced by the interactive shell hook (`project-env.sh`), never run.
#
# A Space's terminal `pip` is the image's musl interpreter and installs into the terminal's user
# base; a notebook's kernel is the gnu payload and imports from `/pkgs-gnu` (ADR-0166, ADR-0192).
# `jupydroid-env pip` is the command that installs for the kernel, and this is what tells a person
# it exists at the moment bare pip answers them.
#
# `pip` is a shell function, not a PATH wrapper: `/pkgs/bin` is the user base's own bin and comes
# first on PATH, so a wrapper in any other directory would lose, and one written into `/pkgs/bin`
# is a file pip owns. The function exists only in an interactive shell, so a script or
# `python3 -m pip` never sees it. pip's stdout, stderr and exit code pass through untouched; the
# notice is two lines on stderr, after pip finishes.

# Where the terminal's pip puts what it installs; the app gives every process `PYTHONUSERBASE=/pkgs`.
__jupydroid_pip_site() {
  printf %s "${PYTHONUSERBASE:-/pkgs}/lib/python3.12/site-packages"
}

# Leaves a plainly safe argument bare and single-quotes anything else, so the printed command can
# be pasted as it reads.
__jupydroid_pip_quote() {
  case "$1" in
    "" | *[!A-Za-z0-9._=/:+@-]*) printf "'%s'" "$(printf %s "$1" | sed "s/'/'\\\\''/g")" ;;
    *) printf %s "$1" ;;
  esac
}

# The two lines: what happened, then the command that would have installed for the notebook.
__jupydroid_pip_notice() { # __jupydroid_pip_notice <subcommand> <arguments...>
  sub=$1
  shift
  command_line="jupydroid-env pip $sub"
  for argument in "$@"; do
    command_line="$command_line $(__jupydroid_pip_quote "$argument")"
  done
  if [ "$sub" = uninstall ]; then
    printf '%s\n' "That uninstalled from the terminal's Python, not the notebook's kernel." >&2
  else
    printf '%s\n' "That installed into the terminal's Python, not the notebook's kernel." >&2
  fi
  printf '%s\n' "Run: $command_line" >&2
}

pip() {
  case "${1:-}" in
    install | uninstall) ;;
    *)
      command pip "$@"
      return $?
      ;;
  esac
  # Only a terminal that will actually show the notice pays for the two stats around pip.
  if [ "${JUPYDROID_PIP_HINT:-1}" = "0" ] ||
    [ "${JUPYDROID_DEFAULT_KERNEL_IS_GNU:-0}" != "1" ] ||
    [ -n "${VIRTUAL_ENV:-}" ] ||
    [ -n "${__jupydroid_project_environment:-}" ] ||
    [ ! -t 1 ]; then
    command pip "$@"
    return $?
  fi
  site=$(__jupydroid_pip_site)
  before=$(stat -c %y "$site" 2>/dev/null || printf 0)
  command pip "$@"
  rc=$?
  after=$(stat -c %y "$site" 2>/dev/null || printf 0)
  [ "$before" != "$after" ] || return $rc
  __jupydroid_pip_notice "$@"
  return $rc
}
