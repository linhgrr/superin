"""The privacy policy and terms of use, as static pages. The Play listing and the app's
Profile link here. At the root rather than under `/v1`: these are pages meant for people,
not API routes, and their URLs are pasted into Play Console, so they have to stay put."""

from pathlib import Path
from typing import Literal

from fastapi import APIRouter
from fastapi.responses import FileResponse

_PAGES = Path(__file__).parent / "legal"

router = APIRouter()


@router.get("/legal/{page}", include_in_schema=False)
async def legal_page(page: Literal["privacy", "terms"]) -> FileResponse:
    return FileResponse(_PAGES / f"{page}.html", media_type="text/html; charset=utf-8")
