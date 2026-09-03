import pytest

from server.config import Settings
from server.main import create_app
from server.tests.conftest import FIXTURE_APPS, TEST_DB


def test_blank_jwt_secret_is_refused():
    with pytest.raises(ValueError):
        create_app(settings=Settings(mongo_db=TEST_DB, jwt_secret=""), apps_dir=FIXTURE_APPS)


def _mounted_paths(app) -> set[str]:
    """Flatten every route path FastAPI serves, included sub-routers and all.

    Not a plain `{r.path for r in app.routes}`: this FastAPI version wraps
    `include_router` results in `_IncludedRouter`, which has no `.path` of
    its own — the real routes live on `.original_router.routes`, offset by
    whatever prefix `include_router` applied (here, none; each router already
    carries its own prefix from construction).
    """
    paths: set[str] = set()
    for route in app.routes:
        if (path := getattr(route, "path", None)) is not None:
            paths.add(path)
        original_router = getattr(route, "original_router", None)
        if original_router is not None:
            prefix = getattr(getattr(route, "include_context", None), "prefix", "") or ""
            for sub in original_router.routes:
                if (sub_path := getattr(sub, "path", None)) is not None:
                    paths.add(prefix + sub_path)
    return paths


def test_auth_and_billing_routers_are_mounted():
    app = create_app(settings=Settings(mongo_db=TEST_DB, jwt_secret="s"), apps_dir=FIXTURE_APPS)
    paths = _mounted_paths(app)
    assert "/v1/auth/google" in paths
    assert "/v1/auth/refresh" in paths
    assert "/v1/auth/logout" in paths
    assert "/v1/billing/verify" in paths
