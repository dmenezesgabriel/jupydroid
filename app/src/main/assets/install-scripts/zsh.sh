#!/bin/sh
# Installs zsh, oh-my-zsh and zsh-autosuggestions into a Space through its own package
# manager: Alpine's v3.23 index carries all three (zsh in main, the other two in community,
# both enabled in the shipped rootfs's etc/apk/repositories). The oh-my-zsh tree is
# apk-owned at /usr/share/oh-my-zsh, so the .zshrc below disables omz's self-update - a
# self-pull would write into a package-managed dir. The plugin does not join
# plugins=(...): apk puts it at /usr/share/zsh/plugins/zsh-autosuggestions, outside omz's
# tree, so .zshrc sources it directly. $HOME is the Space's workspace
# (SpaceRuntime.environment in
# app/src/main/java/com/jupydroid/app/data/space/SpaceRuntime.kt).
set -eu

timeout -s KILL 600 apk add --no-cache zsh oh-my-zsh zsh-autosuggestions

# The user's own rc is theirs: the starter below is written only when none exists, so a
# re-run repairs the packages without shredding edits made in the terminal.
if [ ! -f "$HOME/.zshrc" ]; then
  cat > "$HOME/.zshrc" <<'EOF'
export ZSH=/usr/share/oh-my-zsh
ZSH_THEME="robbyrussell"
plugins=(git)
DISABLE_AUTO_UPDATE=true
DISABLE_UPDATE_PROMPT=true
source $ZSH/oh-my-zsh.sh
source /usr/share/zsh/plugins/zsh-autosuggestions/zsh-autosuggestions.zsh
EOF
fi

# The script's own verdict, and the next terminal's whole question: zsh on PATH, and a
# bounded --version so a hung binary cannot hold the install open.
path=$(command -v zsh 2>/dev/null) || {
  echo "zsh is not on PATH after install" >&2
  exit 1
}
echo "installed $path"
timeout -s KILL 15 zsh --version
