from pydantic import BaseModel


class DemoEchoOut(BaseModel):
    message: str
