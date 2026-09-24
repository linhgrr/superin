from .api import router
from .models import DemoThing
from .tools import TOOLS
from .triggers import TRIGGERS

DOCUMENTS: list = [DemoThing]

# Same shape as a real plugin's (apps/todo/service/__init__.py): the loader reads
# these three names off the module, so they are its public surface.
__all__ = ["DOCUMENTS", "TOOLS", "TRIGGERS", "router"]
