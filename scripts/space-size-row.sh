#!/usr/bin/env bash
# Sourced by the drivers that hold a Space's home row to the tree it weighs. Not executable alone.
#
# The rule is the item's claim: the figure on a Space's row is the `SpaceSizes` port's reading of
# that Space's own tree (ADR-0204), so it is held to the bytes the tree sums to **read from inside
# the app's uid** - `run-as` - because `files/spaces/<id>` is the app's private storage. The bytes
# are the port's own rule: apparent `st_size` over regular files, a link neither followed nor
# charged, which is what `du -b -s` is not (it also charges each directory entry).
#
# Source order matters: `maestro-run.sh` first, for `APP`, `ROOT_DIR` and `device_adb`.
#
#   . "$ROOT/scripts/maestro-run.sh"
#   . "$ROOT/scripts/space-size-row.sh"
#   bytes="$(space_disk_bytes base "$dir/files.txt")"
#   capture_row "$dir/row.xml" || fail "no dump of the home"
#   row_holds_tree "$dir/row.xml" base "$bytes" || fail "the row does not read the tree"
# shellcheck shell=bash

# The Space a driver weighs unless it says otherwise: the one the Spaces home lists on every
# device, because base is provisioned at first launch.
SPACE_ROW_SPACE="${SPACE_ROW_SPACE:-base}"

# A command in the app's own uid. Single-quoted inside the adb command, so [command] carries no
# quote of its own; a double-quoted argument is what the caller passes.
space_run_as() { # space_run_as <command>
  local adb
  mapfile -t adb < <(device_adb)
  "${adb[@]}" shell "run-as $APP sh -c '$1'"
}

# The Space's directory, relative to the app's data dir.
space_tree() { # space_tree <space id>
  printf 'files/spaces/%s' "$1"
}

# Writes every regular file's `st_size` under the Space to [out], one per line, and prints their
# sum. The per-file sizes are kept so a reader can re-add them.
space_disk_bytes() { # space_disk_bytes <space id> <file sizes file>
  local sizes
  sizes="$(space_run_as "find $(space_tree "$1") -type f -printf \"%s\n\"" | tr -d '\r')"
  printf '%s\n' "$sizes" | sed '/^$/d' >"$2"
  printf '%s\n' "$sizes" | awk '{ total += $1 } END { print total + 0 }'
}

# The screen's own tree, as `uiautomator dump` reports it: the only place the row's text and the
# wording a screen reader is given can be read.
capture_row() { # capture_row <dump file>
  local adb remote="/sdcard/jupydroid-space-row.xml"
  mapfile -t adb < <(device_adb)
  "${adb[@]}" shell uiautomator dump "$remote" >/dev/null 2>&1 || true
  "${adb[@]}" pull "$remote" "$1" >/dev/null
  "${adb[@]}" shell rm -f "$remote"
  [ -s "$1" ] || { echo "uiautomator wrote no dump to '$remote'" >&2; return 1; }
}

# An act on a Space clears its figure and the walk reads it again about two seconds later
# (ADR-0204), so a dump taken the moment a button flips is the loading state the home draws on
# purpose - no figure and no spinner. Waits for the reading to land, then leaves the dump in place.
wait_for_row() { # wait_for_row <dump file> [<tries>]
  local tries="${2:-30}" attempt=0
  while [ "$attempt" -lt "$tries" ]; do
    capture_row "$1" || true
    python3 "$ROOT_DIR/read_space_size_row.py" --dump "$1" --space "$SPACE_ROW_SPACE" >/dev/null 2>&1 &&
      return 0
    sleep 1
    attempt=$((attempt + 1))
  done
  echo "the row still carries no size after ${tries}s (dump: '$1')" >&2
  return 1
}

# [space]'s row in [dump] must be the reading of [bytes]: the label it draws is what the formatter
# would phrase that many bytes as (read_space_size_row.py). Prints the row and the window either
# way, so a refusal says which figure the screen showed.
row_holds_tree() { # row_holds_tree <dump file> <space id> <bytes>
  python3 "$ROOT_DIR/read_space_size_row.py" --dump "$1" --space "$2" --bytes "$3"
}
