#!/bin/sh
# Exercises the installed Colab CLI and Space keyring without signing in: version, ssh tooling,
# the keyring plugin through its real socket, `colab url --open` through the BROWSER helper, and
# `colab ssh`'s own missing-key guidance. Results land in jd165-terminal.out for the driver.
exec > jd165-terminal.out 2>&1
echo "== colab version =="
echo "colab=$(command -v colab || echo missing)"
timeout -s KILL 20 colab version
echo "colab-version-rc=$?"
echo "== binaries =="
echo "ssh=$(command -v ssh || echo missing)"
echo "ssh-keygen=$(command -v ssh-keygen || echo missing)"
echo "== keyring =="
python3 - <<'PY'
import keyring
print("backend=" + type(keyring.get_keyring()).__name__)
keyring.set_password("jd165-test", "token", "secret-123")
print("read=" + str(keyring.get_password("jd165-test", "token")))
print("missing=" + str(keyring.get_password("jd165-test", "absent")))
PY
echo "keyring-rc=$?"
echo "== colab url =="
timeout -s KILL 30 colab url -s jd165-fake --open
echo "colab-url-rc=$?"
echo "== colab ssh =="
timeout -s KILL 30 colab ssh -s jd165-fake -- echo hi
echo "colab-ssh-rc=$?"
echo "jd165-terminal-done"
