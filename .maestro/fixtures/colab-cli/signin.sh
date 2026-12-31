#!/bin/sh
# Starts `colab new`: the copy-paste OAuth URL is printed and the CLI waits for the authorization
# code on stdin (the terminal pty). The driver reads the URL from colab-signin.log, opens Chrome
# as a pop-up, and stops at Google's consent screen; it never types credentials or a code.
colab new 2>&1 | tee colab-signin.log
