import pytest


@pytest.mark.parametrize("page", ["privacy", "terms"])
async def test_legal_page_is_served_in_both_languages_without_sign_in(client, page):
    resp = await client.get(f"/legal/{page}")
    assert resp.status_code == 200
    assert resp.headers["content-type"].startswith("text/html")
    # The app links to #vi or #en, so both anchors must exist.
    assert 'id="vi"' in resp.text and 'id="en"' in resp.text


async def test_only_the_two_legal_pages_exist(client):
    # A path parameter must not become a way to read other files.
    assert (await client.get("/legal/..%2Fconfig.py")).status_code in {404, 422}
    assert (await client.get("/legal/cookies")).status_code in {404, 422}
