#!/bin/sh
# The bare-`pip` notice - sourced by the interactive shell hook (`project-env.sh`), never run.
#
# A Space's terminal `pip` is the image's musl interpreter and installs into the terminal's user
# base; a notebook's kernel is the gnu payload and imports from `/pkgs-gnu` (ADR-0166, ADR-0192).
# `jupydroid-env pip` is the command that installs for the kernel: this names it after a bare pip
# that changed the terminal's base, and completes for the kernel the install or uninstall the
# terminal's Python could not do (ADR-0220).
#
# `pip` is a shell function, not a PATH wrapper: `/pkgs/bin` is the user base's own bin and comes
# first on PATH, so a wrapper in any other directory would lose, and one written into `/pkgs/bin`
# is a file pip owns. The function exists only in an interactive shell, so a script or
# `python3 -m pip` never sees it. pip's stdout and stderr pass through untouched; the notice is two
# lines on stderr after pip finishes, and a completed install returns the kernel pip's status.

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

# Completes for the kernel the verb the terminal's Python did not do: an install it could not
# resolve (no wheel for its libc) installed nothing, and an uninstall that left the base untouched
# removed nothing - possibly the package the first case put there. The two lines say why the
# kernel's pip is about to speak; its own output and status are the command's.
__jupydroid_pip_complete() { # __jupydroid_pip_complete <subcommand> <arguments...>
  sub=$1
  shift
  if [ "$sub" = uninstall ]; then
    printf '%s\n' "That uninstalled nothing from the terminal's Python." >&2
    printf '%s\n' "Uninstalling it from the notebook's kernel instead." >&2
  else
    printf '%s\n' "That could not be installed into the terminal's Python." >&2
    printf '%s\n' "Installing it for the notebook's kernel instead." >&2
  fi
  jupydroid-env pip "$sub" "$@"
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
  if [ "$1" = install ] && [ "$rc" -ne 0 ]; then
    __jupydroid_pip_complete "$@"
    return $?
  fi
  if [ "$1" = uninstall ] && [ "$before" = "$after" ]; then
    __jupydroid_pip_complete "$@"
    return $?
  fi
  [ "$before" != "$after" ] || return $rc
  __jupydroid_pip_notice "$@"
  return $rc
}
