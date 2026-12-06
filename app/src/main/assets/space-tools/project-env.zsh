# shellcheck shell=sh
# zsh's project-environment hook.
#
# Alpine's zsh sources /etc/zsh/zshrc.d/*.zsh from its own /etc/zsh/zshrc, for interactive shells
# only; the shared hook installs `chpwd` there, so a `cd` into a project activates exactly as it
# does under sh's `ENV` (SpaceRuntime.environment).
if [ -r /usr/local/share/jupydroid/project-env.sh ]; then
  # shellcheck disable=SC1091 # the file is installed into the Space at this path
  . /usr/local/share/jupydroid/project-env.sh
fi
