# opencode 1.19.3's splash, as the pty delivered it

`stream.bin` is every byte opencode 1.19.3 wrote into a Space's terminal on `SM-X216B`, recorded
through a pty of its own by `scripts/record_terminal_stream.py` and run by
`scripts/opencode-draws-whole-cells-driver.sh` (`.maestro/opencode-draws-whole-cells.yaml` opens
base, starts a terminal and records there). `size.txt` is the grid it was recorded at, `74` columns
by `25` rows, read from the pty with `TIOCGWINSZ` when the recording started - a frame drawn at 74
columns and replayed at 40 is a different frame, so a replay uses this number and no other.

The stream is opencode's own output and nothing else: the recorder starts after the shell has read
the command that launched it, so no typed line and no shell prompt is in it, and no prompt was ever
submitted - the frame is the splash, its prompt box, its border, its footer and its tip.

`OpencodeSplashReplayTest` replays it through `TerminalEmulator` and asserts the cells the frame is
made of: the logo's blocks, the prompt box's border, the footer's `ctrl+p commands` and the version
line. What the pixels look like is `TerminalCanvasTest`'s; this fixture is the model's side of it.

Re-record with `nice -n 10 scripts/opencode-draws-whole-cells-driver.sh` on the tablet and replace
both files from its evidence directory.
