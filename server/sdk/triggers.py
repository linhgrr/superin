"""Structured proactive events produced by plugin triggers.

A trigger is an async callable taking an ``AppContext`` and returning a list of
``TriggerEvent`` values. Events contain only machine-readable data; clients own
localization and all user-visible notification text.
"""

from dataclasses import dataclass


@dataclass(frozen=True)
class TriggerEvent:
    key: str
    type: str
    params: dict[str, str]
    # False → templated (client localizes by `type`). True → the agent composes
    # the prose server-side; the templated `type`+`params` stay the fallback.
    compose: bool = False
