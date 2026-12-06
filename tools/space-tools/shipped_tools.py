"""Where the Space's runtime scripts ship from, for the tests that pin them.

The scripts are APK assets the app opens by name (`app/src/main/assets/space-tools`), so the tests
that exercise them live here, outside the tree the APK packages.
"""

import os

_REPOSITORY_ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))

SHIPPED_TOOLS_DIR = os.path.join(_REPOSITORY_ROOT, "app", "src", "main", "assets", "space-tools")
