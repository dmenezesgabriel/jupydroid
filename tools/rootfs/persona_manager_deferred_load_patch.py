"""Runs jupyter_ai_persona_manager's load off the path a Space's Run waits on.

`jupyter_server` imports every enabled extension package and runs its `initialize()` before it binds
(`usr/lib/python3.12/site-packages/jupyter_server/serverapp.py`, `init_server_extensions` then
`load_server_extensions`), and only after the bind does `_post_start` await each extension's
`_start_jupyter_server_extension` hook (`.../jupyter_server/extension/manager.py`,
`start_all_extensions`). The persona manager's package imports the whole chat stack at module scope -
`jupyterlab_chat`, `jupyter_ydoc`, `pycrdt`, `pydantic` - which the server's own log measured at
0.87 s (`Extension package jupyter_ai_persona_manager took 0.8728s to import`), and it initializes
its handlers and its `PersonaManager` trait before the bind as well.

This patch makes the package import cheap and moves the rest into that post-bind hook, on a worker
thread through `asyncio.to_thread`, so the loop answers `api/status` while the imports run: the shape
`mcp_lazy_import_patch.py` already gave the MCP extension (ADR-0223).

- `__init__.py` keeps `__version__` and the extension-points function; its public names are resolved
  on first use through PEP 562 `__getattr__`, which is what a persona's `from jupyter_ai_persona_manager
  import BasePersona` needs when a chat starts.
- `extension.py` drops its module-scope imports of the handlers, `PersonaManager` and the event
  schemas; registers the handlers and runs the upstream `initialize_settings` body from
  `_start_jupyter_server_extension`; and initializes any chat that connected while the load ran, since
  the router's chat-init observer was not registered yet and such a chat would otherwise carry no
  personas for its lifetime.
- `_link_jupyter_server_extension` is untouched: its `ContentsManager` config must be in place before
  the server builds its configurables, which is before the bind.

What is edited is jupyter_ai_persona_manager 0.2.2's `__init__.py` and `extension.py`; unchanged on
https://github.com/jupyter-ai-contrib/jupyter-ai-persona-manager at d5ed04bc6dfa (v0.2.2).

Each edit must match exactly once, so a release that changes the file fails the image build here,
which is the moment to check whether upstream has made the cut and this can go.
"""

import importlib.util
import pathlib
import sys

LAZY_IMPORTS = """\
from .base_persona import BasePersona, PersonaDefaults, PreparationState
from .auth_manager import PersonaAuthManager, PersonaNotAuthenticated
from .doc_markers import (
    ContractLevel,
    get_contract_level,
    mark_consumer_api,
    mark_optional,
    mark_recommended,
    mark_required,
    mark_subclass_api,
)
from .persona_manager import PersonaManager, PersonaRequirementsUnmet
from .persona_events import (
    PersonaManagerSessionState,
    PersonaSessionState,
    register_persona_event_schemas,
)
from .awareness_models import (
    CommandOption,
    ModelConfiguration,
    ModelOption,
    ModelSpec,
    PersonaOption,
    SettingConfiguration,
    SettingOption,
    Usage,
)
from .mcp_server_models import McpSettings, McpServerHttp, McpServerStdio
from .extension import PersonaManagerExtension
"""

LAZY_TABLE = """\
import importlib

# Resolved on first use, not at import: this package is imported before the server binds, and every
# module named here belongs to the chat stack the first request does not need. `_load_all` is what
# the extension's deferred start hook calls on its worker thread; `__getattr__` keeps
# `from jupyter_ai_persona_manager import BasePersona` working for the personas a chat loads later.
_LAZY = {
    "BasePersona": "base_persona",
    "PersonaDefaults": "base_persona",
    "PreparationState": "base_persona",
    "PersonaAuthManager": "auth_manager",
    "PersonaNotAuthenticated": "auth_manager",
    "ContractLevel": "doc_markers",
    "get_contract_level": "doc_markers",
    "mark_consumer_api": "doc_markers",
    "mark_optional": "doc_markers",
    "mark_recommended": "doc_markers",
    "mark_required": "doc_markers",
    "mark_subclass_api": "doc_markers",
    "PersonaManager": "persona_manager",
    "PersonaRequirementsUnmet": "persona_manager",
    "PersonaManagerSessionState": "persona_events",
    "PersonaSessionState": "persona_events",
    "register_persona_event_schemas": "persona_events",
    "CommandOption": "awareness_models",
    "ModelConfiguration": "awareness_models",
    "ModelOption": "awareness_models",
    "ModelSpec": "awareness_models",
    "PersonaOption": "awareness_models",
    "SettingConfiguration": "awareness_models",
    "SettingOption": "awareness_models",
    "Usage": "awareness_models",
    "McpSettings": "mcp_server_models",
    "McpServerHttp": "mcp_server_models",
    "McpServerStdio": "mcp_server_models",
    "PersonaManagerExtension": "extension",
}


def _load_all():
    \"\"\"Import every module `_LAZY` names; the deferred start hook runs this on a worker thread.\"\"\"
    for module_name in sorted(set(_LAZY.values())):
        importlib.import_module(f".{module_name}", __name__)


def __getattr__(name):
    \"\"\"Resolve a public name on first use, after the deferred load or a persona's own import.\"\"\"
    module_name = _LAZY.get(name)
    if module_name is None:
        raise AttributeError(f"module {__name__!r} has no attribute {name!r}")
    value = getattr(importlib.import_module(f".{module_name}", __name__), name)
    globals()[name] = value
    return value
"""

POINTS_UNPATCHED = """\
def _jupyter_server_extension_points():
    return [{"module": "jupyter_ai_persona_manager", "app": PersonaManagerExtension}]
"""

POINTS_PATCHED = """\
def _jupyter_server_extension_points():
    # Imported here because returning the app is what makes jupyter_server import this package before
    # it binds: this keeps that import to the server-side app, not the models and the persona manager.
    from .extension import PersonaManagerExtension

    return [{"module": "jupyter_ai_persona_manager", "app": PersonaManagerExtension}]
"""

HEAVY_IMPORTS = """\
from jupyter_ai_persona_manager.handlers import (
    AvatarHandler,
    CancelHandler,
    MessageHandler,
    build_avatar_cache,
)

from .persona_manager import PersonaManager
from .persona_events import register_persona_event_schemas
"""

LAZY_HELPERS = """\
def _persona_handlers():
    \"\"\"The extension's three routes, imported when the deferred load runs.\"\"\"
    from jupyter_ai_persona_manager.handlers import AvatarHandler, CancelHandler, MessageHandler

    return [
        (r"/api/ai/avatars/(.*)", AvatarHandler),
        (r"/api/ai/message/(.*)", MessageHandler),
        (r"/api/ai/personas/cancel", CancelHandler),
    ]


def _persona_runtime():
    \"\"\"Import every module the extension's live path needs; the deferred hook runs this on a thread.\"\"\"
    from jupyter_ai_persona_manager import _load_all

    _load_all()


def _persona_manager_class():
    \"\"\"The class the `persona_manager_class` trait defaults to, imported when a chat needs it.\"\"\"
    from .persona_manager import PersonaManager

    return PersonaManager


class PersonaManagerExtension(ExtensionApp):
"""

HANDLERS_ATTRIBUTE = """\
    handlers = [
        (r"/api/ai/avatars/(.*)", AvatarHandler),
        (r"/api/ai/message/(.*)", MessageHandler),
        (r"/api/ai/personas/cancel", CancelHandler),
    ]
"""

EMPTY_HANDLERS = """\
    # Filled by `_persona_handlers()` in the deferred start: their modules are the heavy import.
    handlers = []
"""

PERSONA_MANAGER_TRAIT = """\
    persona_manager_class = Type(
        klass=PersonaManager,
        default_value=PersonaManager,
        config=True,
        help="The `PersonaManager` class.",
    )
"""

DEFERRED_TRAIT = """\
    persona_manager_class = Type(
        klass=object,
        allow_none=True,
        default_value=None,
        config=True,
        help="The `PersonaManager` class, resolved when the deferred load runs.",
    )
"""

SETTINGS_HEAD = """\
    def initialize_settings(self):
        \"\"\"Initialize persona manager settings and router integration.\"\"\"
        start = time.time()

        # Ensure 'jupyter-ai.persona-managers' is in `self.settings`, which gets
        # copied to `self.serverapp.web_app.settings` after this method returns
        if 'jupyter-ai' not in self.settings:
            self.settings['jupyter-ai'] = {}
        if 'persona-managers' not in self.settings['jupyter-ai']:
            self.settings['jupyter-ai']['persona-managers'] = {}
"""

SETTINGS_HEAD_DEFERRED = """\
    def initialize_settings(self):
        \"\"\"Nothing before the bind: everything below needs the modules the deferred load imports.\"\"\"

    def _initialize_persona_settings(self):
        \"\"\"Initialize persona manager settings and router integration, after the socket answers.\"\"\"
        from .persona_events import register_persona_event_schemas

        start = time.time()

        # Written straight into the web app's settings: `_prepare_settings` copied `self.settings`
        # before the socket was bound, and nothing copies it again after this returns.
        web_app_settings = self.serverapp.web_app.settings
        if 'jupyter-ai' not in web_app_settings:
            web_app_settings['jupyter-ai'] = {}
        if 'persona-managers' not in web_app_settings['jupyter-ai']:
            web_app_settings['jupyter-ai']['persona-managers'] = {}
"""

DEFAULT_PERSONA_HEAD = """\
        PersonaManagerClass = self.persona_manager_class
        class_config = self.config.get(PersonaManagerClass.__name__, {})
"""

DEFAULT_PERSONA_HEAD_DEFERRED = """\
        PersonaManagerClass = self.persona_manager_class or _persona_manager_class()
        class_config = self.config.get(PersonaManagerClass.__name__, {})
"""

INIT_PERSONA_MANAGER = """\
            PersonaManagerClass = self.persona_manager_class
            persona_manager = PersonaManagerClass(
"""

INIT_PERSONA_MANAGER_DEFERRED = """\
            PersonaManagerClass = self.persona_manager_class or _persona_manager_class()
            persona_manager = PersonaManagerClass(
"""

AVATAR_CACHE = """\
        # Rebuild avatar cache to include the new personas
        build_avatar_cache(persona_managers_by_chat_id)
"""

AVATAR_CACHE_DEFERRED = """\
        # Rebuild avatar cache to include the new personas
        from jupyter_ai_persona_manager.handlers import build_avatar_cache

        build_avatar_cache(persona_managers_by_chat_id)
"""

ROUTER_REFERENCE = """\
            # Store reference to router for later use
            self.router = router
"""

ROUTER_REFERENCE_DEFERRED = """\
            # Store reference to router for later use
            self.router = router

            # A chat that connected while the deferred load ran reached the router before this
            # extension's chat-init observer existed; initialize it here instead of leaving it
            # persona-less for its lifetime.
            self._adopt_live_chats()
"""

STOP_EXTENSION = """\
    async def stop_extension(self):
        \"\"\"
        Public method called by Jupyter Server when the server is stopping.
        \"\"\"
"""

DEFERRED_START = """\
    async def _start_jupyter_server_extension(self, serverapp):
        \"\"\"Load the extension behind the answered socket: its imports are the boot's largest cost.

        `jupyter_server` imports every enabled extension package and runs its `initialize()` before it
        binds, then awaits the start hooks on the loop that answers requests
        (usr/lib/python3.12/site-packages/jupyter_server/extension/manager.py,
        `start_all_extensions`). The imports run on a worker, so the loop answers `api/status` while
        they load, and the handlers and settings land when it returns.
        \"\"\"
        await asyncio.to_thread(_persona_runtime)
        self.handlers = _persona_handlers()
        self._prepare_handlers()
        self._initialize_persona_settings()

    def _adopt_live_chats(self):
        \"\"\"Initialize any chat that connected while the deferred load ran.

        `chats_by_id` is jupyterlab_chat's live map, published in the web app's settings; a chat
        already initialized is left alone, so this can run after a normal chat-init callback too.
        \"\"\"
        settings = self.serverapp.web_app.settings
        managed = settings['jupyter-ai']['persona-managers']
        for chat_id, chat in list(settings.get("chats_by_id", {}).items()):
            if chat_id not in managed:
                self._on_router_chat_init(chat_id, chat)

    async def stop_extension(self):
        \"\"\"
        Public method called by Jupyter Server when the server is stopping.
        \"\"\"
"""


def package_path() -> pathlib.Path:
    found = importlib.util.find_spec("jupyter_ai_persona_manager")
    if found is None or found.origin is None:
        sys.exit(f"jupyter_ai_persona_manager has no file origin, expected an installed package: {found!r}")
    return pathlib.Path(found.origin).parent


def replace_once(source: str, old: str, new: str) -> str:
    count = source.count(old)
    if count != 1:
        sys.exit(f"source holds {count} copies of {old.splitlines()[0]!r}, expected exactly 1")
    return source.replace(old, new)


path = package_path()
init_source = (path / "__init__.py").read_text()
init_source = replace_once(init_source, LAZY_IMPORTS, LAZY_TABLE)
init_source = replace_once(init_source, POINTS_UNPATCHED, POINTS_PATCHED)
(path / "__init__.py").write_text(init_source)

extension_source = (path / "extension.py").read_text()
extension_source = replace_once(extension_source, HEAVY_IMPORTS, "")
extension_source = replace_once(
    extension_source,
    "class PersonaManagerExtension(ExtensionApp):\n",
    LAZY_HELPERS,
)
extension_source = replace_once(extension_source, HANDLERS_ATTRIBUTE, EMPTY_HANDLERS)
extension_source = replace_once(extension_source, PERSONA_MANAGER_TRAIT, DEFERRED_TRAIT)
extension_source = replace_once(extension_source, SETTINGS_HEAD, SETTINGS_HEAD_DEFERRED)
extension_source = replace_once(extension_source, DEFAULT_PERSONA_HEAD, DEFAULT_PERSONA_HEAD_DEFERRED)
extension_source = replace_once(extension_source, INIT_PERSONA_MANAGER, INIT_PERSONA_MANAGER_DEFERRED)
extension_source = replace_once(extension_source, AVATAR_CACHE, AVATAR_CACHE_DEFERRED)
extension_source = replace_once(extension_source, ROUTER_REFERENCE, ROUTER_REFERENCE_DEFERRED)
extension_source = replace_once(extension_source, STOP_EXTENSION, DEFERRED_START)
(path / "extension.py").write_text(extension_source)

compile(init_source, str(path / "__init__.py"), "exec")
compile(extension_source, str(path / "extension.py"), "exec")
print(f"moved the persona manager's load into its deferred start hook in {path}")
