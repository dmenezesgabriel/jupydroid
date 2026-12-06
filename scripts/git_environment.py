#!/usr/bin/env python3
"""Git commands run against the directory they name, never the repository that started them.

**Why.** `git commit` exports `GIT_DIR`, `GIT_INDEX_FILE` and the `GIT_AUTHOR_*` names to the hooks
it runs, and a hook that starts a test which runs `git init` in a temporary directory passes them
on. Git then ignores the temporary directory and acts on the repository the hook belongs to. On
2026-12-05 a commit made from a linked worktree set `core.bare = true` in the shared repository's
`.git/config` this way, and the same mechanism made a test run `git filter-repo` against the shared
repository on 2026-11-16 (fixed inside `rewrite_history.py` only).

Every script and test that runs git with an inherited environment passes
`env=environment_without_git()`, so a hook's `GIT_DIR` cannot reach their fixtures.

```python
subprocess.run(["git", "-C", str(repo), "init"], check=True, env=environment_without_git())
```

Tests in git_environment_test.py.
"""

from __future__ import annotations

import os


def environment_without_git(environment: dict[str, str] | None = None) -> dict[str, str]:
    """[environment] (or this process's) without any variable git exports to a hook.

    Args:
        environment: the mapping to filter; None reads `os.environ`.

    Returns:
        A new mapping holding every entry whose name does not start with `GIT_`.

    ```python
    environment_without_git({"GIT_DIR": "/x", "PATH": "/bin"})   # {"PATH": "/bin"}
    ```
    """
    source = os.environ if environment is None else environment
    return {name: value for name, value in source.items() if not name.startswith("GIT_")}
