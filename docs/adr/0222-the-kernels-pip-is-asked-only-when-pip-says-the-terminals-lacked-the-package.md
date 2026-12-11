# ADR-0222 — The kernel's pip is asked only when pip says the terminal's Python lacked the package

Status: accepted
Date: 2026-12-10

## Context

A Space's terminal and its kernels do not share a user base
([ADR-0166](0166-a-spaces-kernel-runs-on-a-second-glibc-interpreter-beside-musl.md)), and bare `pip`
installs for the terminal's musl interpreter while cells import from `/pkgs-gnu`
([ADR-0192](0192-a-spaces-terminal-installs-for-its-kernel-with-a-verb-and-bare-pip-stays-the-systems.md)).
[ADR-0220](0220-an-install-the-terminals-pip-cannot-complete-is-completed-for-the-kernel.md) completes
for the kernel what the terminal's pip could not do, and it decides an uninstall by one signal: the
terminal's site directory is unchanged afterwards, so nothing was removed, so the package may be the
one a completed install put in the kernel. That inference has two causes it cannot tell apart —
pip skipped the package because it is not installed there, and a person answered `n` to pip's own
`Proceed (Y/n)?`. The second is the reported defect: a package present in both bases was asked
about twice, once per interpreter, and the second question was not the person's.

The terminal's pip reports which of the two happened, and it reports it before the completion runs:
`pip show <name>` answers 0 for a distribution that interpreter has and 1 for one it does not. The
prompt itself is pip's, and its answer is not readable by the shell (`pip uninstall` reads the tty
directly).

## Decision drivers

- A decision a person makes is not asked again for another interpreter.
- A package the terminal never had is still completed for the kernel — the case ADR-0220 exists for.
- pip's own output and status pass through untouched, and the notice's meaning stays true: it says
  what happened, never what might have.
- One rule, no per-package knowledge, and nothing read off a file the shell would have to parse.

## Options considered

| Option | Pro | Con |
|---|---|---|
| Keep the site's mtime as the only signal | No extra work | Cannot tell "not installed" from "declined"; the reported double question |
| Parse pip's `WARNING: Skipping … as it is not installed.` from the output | pip's own report | Needs pip's streams captured, which the completion must not do |
| Ask `pip show` for each named package before acting | pip's own report, exit status only, no output touched | One extra pip invocation on the ambiguous path |
| Never complete an uninstall | No second question | Loses ADR-0220's half: a package the terminal never had stays unremovable from the kernel |

## Decision

**Complete an uninstall for the kernel only when the terminal's site is unchanged and `pip show`
reports that interpreter without every package the command names.** The walk skips flags, takes
`-r`/`--requirement`'s value with it, and refuses to guess when no package is named at all: a
requirement file's list belongs to pip. A declined uninstall of a package the terminal has prints
nothing beyond pip's own output, because nothing was removed and nothing is being completed.

The first implementation collected the names and looped over the list; the Space's shell is zsh,
where an unquoted expansion is one word, so `pip show` received every name joined by newlines,
failed, and the completion ran anyway. The walk over the arguments is now the only form, which needs
no list and no word splitting.

## Consequences

Easy: a declined uninstall ends where the person ended it, and the case ADR-0220 exists for — pip
skipped a package the terminal never had — still completes.

Hard, and knowingly: an uninstall costs one extra `pip show` when the site did not change, and a
package named with an extra (`pkg[extra]`) is not a distribution name pip reports, so it is read as
absent and completed — the kernel's pip then answers for it. A requirement file (`pip uninstall -r`)
is not completed at all, which is narrower than ADR-0220 and deliberate: the list is pip's to read,
and a second question about a file's contents is worse than none.
