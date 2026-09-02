from fastapi import FastAPI


def create_app(settings=None, apps_dir=None) -> FastAPI:
    app = FastAPI(title="Superin", version="0.1.0")

    @app.get("/health")
    async def health() -> dict:
        return {"status": "ok"}

    return app
