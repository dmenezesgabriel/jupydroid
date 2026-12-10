#!/bin/sh
# jupydroid's project-environment hook - sourced by an interactive shell, never run.
#
# `sh` reads it through `ENV` (SpaceRuntime.environment); zsh sources it from
# /etc/zsh/zshrc.d/jupydroid-project-env.zsh, a drop-in Alpine's own /etc/zsh/zshrc reads for
# interactive shells. It follows `cd`: the nearest ancestor with a `.venv` made by `jupydroid-env`
# becomes the environment, the environment's `.jupydroid/bin` wrappers go first on PATH, and the
# prompt names the project. `JUPYDROID_PROJECT_ENV=0` (Space Settings' environment variables)
# turns it off.
#
# A wrapper is the activation, not a PATH export: ADR-0182 measured a gnu environment's script
# failing under the terminal's PATH, because PATH cannot carry `LD_PRELOAD` or the user base.
# `apk`, `busybox`, the musl `python3` and `jupyter` keep resolving to the image; only names the
# environment's own bin holds are shadowed.

# `ENV` is read by an interactive shell alone; the drop-in is sourced for interactive zsh alone.
# A non-interactive shell still gets the functions, but no hook is installed and nothing runs.
# The bare-pip notice ships beside this hook and is sourced with it; a Space whose APK predates
# it has no file and simply gets no notice.
if [ -r /usr/local/share/jupydroid/pip-hint.sh ]; then
  # shellcheck disable=SC1091 # installed beside this hook at Space start
  . /usr/local/share/jupydroid/pip-hint.sh
fi

case $- in
  *i*) __jupydroid_project_interactive=1 ;;
  *) __jupydroid_project_interactive= ;;
esac

__jupydroid_project_environment=
__jupydroid_project_mirror=
__jupydroid_project_old_path=
__jupydroid_project_old_prompt=
__jupydroid_project_old_virtual_env=

__jupydroid_project_refresh() {
  if [ "${JUPYDROID_PROJECT_ENV:-1}" = "0" ]; then
    __jupydroid_project_leave
    return 0
  fi
  __jupydroid_project_find
  venv=$__jupydroid_project_found
  if [ "$venv" = "$__jupydroid_project_environment" ]; then
    return 0
  fi
  __jupydroid_project_leave
  [ -n "$venv" ] || return 0
  # Whether anything is stale is the helper's answer, not this hook's: the mirror missing or older
  # than the environment's own bin, or an `activate` that does not carry the rewrite yet. An
  # environment made by an APK that predates the rewrite has a mirror newer than its bin and would
  # look current for ever, so the timestamps alone cannot see it (ADR-0218). Asking costs one short
  # process when the environment changes, and a `cd` that stays in it asks nothing.
  if jupydroid-env needs-sync "$venv"; then
    if ! jupydroid-env sync "$venv"; then
      return 0
    fi
  fi
  __jupydroid_project_mirror=$venv/.jupydroid/bin
  __jupydroid_project_old_path=$PATH
  PATH=$__jupydroid_project_mirror:$PATH
  __jupydroid_project_environment=$venv
  __jupydroid_project_old_virtual_env=${VIRTUAL_ENV:-}
  VIRTUAL_ENV=$venv
  export VIRTUAL_ENV
  project=${venv%/.venv}
  __jupydroid_project_mark "(${project##*/}) "
}

__jupydroid_project_leave() {
  [ -n "$__jupydroid_project_environment" ] || return 0
  case "$PATH" in
    "$__jupydroid_project_mirror:"*) PATH=${PATH#"$__jupydroid_project_mirror:"} ;;
    *) PATH=$__jupydroid_project_old_path ;;
  esac
  __jupydroid_project_unmark
  if [ -n "${__jupydroid_project_old_virtual_env:-}" ]; then
    VIRTUAL_ENV=$__jupydroid_project_old_virtual_env
    export VIRTUAL_ENV
  else
    unset VIRTUAL_ENV
  fi
  __jupydroid_project_environment=
  __jupydroid_project_mirror=
}

__jupydroid_project_mark() {
  if [ -n "${ZSH_VERSION:-}" ]; then
    __jupydroid_project_old_prompt=$PROMPT
    PROMPT=$1$PROMPT
    return 0
  fi
  __jupydroid_project_old_prompt=$PS1
  PS1=$1$PS1
}

__jupydroid_project_unmark() {
  if [ -n "${ZSH_VERSION:-}" ]; then
    PROMPT=$__jupydroid_project_old_prompt
    return 0
  fi
  PS1=$__jupydroid_project_old_prompt
}

# The nearest ancestor of `$PWD` (itself included) holding a `.venv` whose `pyvenv.cfg` names the
# gnu payload - PythonEnvironment.isGnu's rule - left in `__jupydroid_project_found`, empty when
# there is none. A shell variable rather than stdout: command substitution forks, and this runs on
# every `cd`.
__jupydroid_project_found=
__jupydroid_project_find() {
  __jupydroid_project_found=
  dir=$PWD
  while :; do
    cfg=$dir/.venv/pyvenv.cfg
    if [ -f "$cfg" ]; then
      home=
      while IFS= read -r line; do
        case "$line" in
          home*)
            # `home = /opt/gnu/...`: three words, read without forking sed.
            # shellcheck disable=SC2086 # the splitting is the point: no fork to read one line
            set -- $line
            [ "$2" = = ] && home=$3
            break
            ;;
        esac
      done <"$cfg"
      case "$home" in
        /opt/gnu/*) __jupydroid_project_found=$dir/.venv; return 0 ;;
      esac
    fi
    [ "$dir" = / ] && return 0
    dir=${dir%/*}
    [ -n "$dir" ] || dir=/
  done
}

if [ -n "${__jupydroid_project_interactive:-}" ]; then
  if [ -n "${ZSH_VERSION:-}" ]; then
    autoload -Uz add-zsh-hook 2>/dev/null
    add-zsh-hook chpwd __jupydroid_project_refresh 2>/dev/null
  else
    cd() {
      command cd "$@" && __jupydroid_project_refresh
    }
  fi
  __jupydroid_project_refresh
fi
