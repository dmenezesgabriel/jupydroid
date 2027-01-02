#!/bin/sh
# Removes the Colab CLI package from the Space's user site (pip uninstall), leaving the keyring
# plugin and helper in place; Settings' live probe must then show Not installed and offer Install.
exec > jd165-uninstall.out 2>&1
python3 -m pip uninstall -y google-colab-cli
echo "pip-uninstall-rc=$?"
echo "colab=$(command -v colab || echo missing)"
echo "jd165-uninstall-done"
