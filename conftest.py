"""Makes the platform's shared test fixtures visible to every test path.

pytest scopes a conftest's fixtures to its own directory, so `clean_db` and the
clients in `server/tests/conftest.py` were invisible to `apps/*/tests` once each
plugin's tests moved into its own folder.

Imported, not moved: they are the platform's fixtures and `server/tests/conftest.py`
is where anyone looks for them. Imported rather than registered via
`pytest_plugins = ["server.tests.conftest"]`, which pytest rejects at collection
time -- that file is already registered as a conftest, and a module cannot be
both ("Plugin already registered under a different name").
"""

from server.tests.conftest import (  # noqa: F401 -- re-exported as root fixtures
    clean_db,
    client,
    core_db,
    demo_client,
)
