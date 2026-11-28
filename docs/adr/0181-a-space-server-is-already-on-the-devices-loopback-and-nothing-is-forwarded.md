# ADR-0181 — A Space's server is already on the device's loopback, and nothing is forwarded

Status: accepted

## Context

A server run in a Space — `streamlit hello`, `uvicorn main:app`, `flask run`, `gradio app.py` —
prints a `http://localhost:<port>` or `http://127.0.0.1:<port>` URL and expects the user to open
it. The neighbours split on what that URL costs them:

- **vscode-jupyter and intellij** forward ports, because their kernel or server can live on a
  different machine than the UI. Their forwarding machinery exists to cross a host boundary.
- **termux-app**, whose packages share the Android device's own network namespace exactly as a
  Space does, builds no forwarding at all: a server bound to `127.0.0.1` in a termux shell is
  already reachable by any browser on the device.

Measured on the tablet: a Space's proot tree makes no network-namespace syscalls — a bind to
`127.0.0.1:8000` inside it is a bind on the device's own loopback interface, identical to any
Android process's. The device browser resolves `localhost` there, and `adb forward tcp:PORT`
reaches the same socket from a host. The printed-link → "Open Link?" → browser path is already
shipped (`TerminalWebLink`, `IntentExternalLinkOpener`), so the URL a server prints taps through
the terminal into the browser with no new code.

## Decision

There is no port-forwarding layer and no port UI. A Space server answers on the loopback port it
prints, and the terminal's existing link mechanism carries that URL into the device browser.
Forwarding would proxy the device's own loopback back to itself.

This also keeps the security surface small by construction: frameworks bind `127.0.0.1` by
default, so a server is reachable on-device only — never on the LAN — unless the user asks for
`0.0.0.0` explicitly, which stays their choice and is out of scope.

## Consequences

- Nothing to build, configure, or maintain: no forward table, no per-port UI, no tunnel process.
- The browser tab belongs to the browser app; a Space server dying leaves a dead tab, the same
  as on a desktop.
- Host-side tooling (a desktop browser, `curl`) still reaches a server through the platform's
  own `adb forward` — an Android mechanism, not one the app maintains.
