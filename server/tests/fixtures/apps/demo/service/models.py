from beanie import Document
from pydantic import BaseModel


class DemoEchoOut(BaseModel):
    message: str


class DemoThing(Document):
    user_id: str
    label: str
    flagged: bool = False

    class Settings:
        name = "demo.things"
