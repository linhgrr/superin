"""The test suite's one LifespanManager.

asgi_lifespan's default startup_timeout is 5s. A full run starts the app once per HTTP
test, each time against a freshly dropped database, so every startup re-creates every
Beanie index; on a loaded machine that crossed 5s and surfaced as 1-7 TimeoutError
errors per run, each passing when its module ran alone. A slow start is not what these
tests check, so the budget is generous; a startup that hangs still fails, only later.
"""

from functools import partial

from asgi_lifespan import LifespanManager as _LifespanManager

LifespanManager = partial(_LifespanManager, startup_timeout=30)
