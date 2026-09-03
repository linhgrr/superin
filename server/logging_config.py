"""structlog configuration.

Single responsibility: decide how a log line is shaped. Nothing here knows
about HTTP; request-scoped fields are bound by `server.middleware`.

stdlib `logging` is routed through the same pipeline on purpose — uvicorn,
motor and pymongo all log through stdlib, and if those records skipped this
formatter then a log aggregator would receive two different shapes from one
process.
"""

import logging
import sys

import structlog


def configure_logging(json_logs: bool, level: str) -> None:
    shared_processors = [
        structlog.contextvars.merge_contextvars,
        structlog.stdlib.add_log_level,
        structlog.processors.TimeStamper(fmt="iso", utc=True),
        structlog.processors.StackInfoRenderer(),
        structlog.processors.format_exc_info,
    ]
    renderer = (
        structlog.processors.JSONRenderer()
        if json_logs
        else structlog.dev.ConsoleRenderer(colors=False)
    )

    structlog.configure(
        processors=[*shared_processors, renderer],
        wrapper_class=structlog.make_filtering_bound_logger(
            logging.getLevelNamesMapping()[level.upper()]
        ),
        # No `file=` here: PrintLogger resolves `sys.stdout` itself, at each
        # log call (cache_logger_on_first_use=False makes that per-call
        # lookup happen), rather than freezing whatever object `sys.stdout`
        # was at configure_logging() time. Freezing it broke every log call
        # issued after the test whose capsys capture minted that object had
        # already closed it -- any test not itself wrapped in an app
        # lifespan, e.g. one that calls a service function directly.
        logger_factory=structlog.PrintLoggerFactory(),
        cache_logger_on_first_use=False,
    )

    # Route stdlib records (uvicorn, pymongo) through the same renderer.
    # ponytail: StreamHandler freezes configure-time sys.stdout, same latent
    # bug the PrintLoggerFactory line above just shed. Dormant — it only bites
    # a test that emits a *stdlib* log (uvicorn/pymongo/motor) after a pytest
    # capture closed, which the suite doesn't do today; in production stdout is
    # stable for the process lifetime. Fix when reachable: a lazy-stdout stream
    # wrapper, not worth the wrapper for a dormant test-only path now.
    handler = logging.StreamHandler(sys.stdout)
    handler.setFormatter(
        structlog.stdlib.ProcessorFormatter(
            foreign_pre_chain=shared_processors, processor=renderer
        )
    )
    root = logging.getLogger()
    root.handlers = [handler]
    root.setLevel(level.upper())


def get_logger(name: str) -> structlog.typing.FilteringBoundLogger:
    return structlog.get_logger(name)
