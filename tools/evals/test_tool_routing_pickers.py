"""The routing eval's pickers (chat-ask spec §5.1): they read the ask event's data, never the reply's prose."""

from tools.evals.tool_routing import Expect, Reply, _answer, _offers

_IDS = {"Trứng": "i2", "Đường": "i3"}
_CONFIRM = {
    "question": "Xoa Luong?",
    "options": [{"label": "Xoa", "value": "tok", "destructive": True}, {"label": "Thoi", "value": "keep"}],
}
_ITEMS = {
    "question": "Xoa mon nao?",
    "multi": True,
    "options": [{"label": "Sữa", "value": "i1"}, {"label": "Trứng", "value": "i2"}, {"label": "Đường", "value": "i3"}],
}
_CURRENCY = {
    "question": "Ghi 14 bang tien nao?",
    "options": [{"label": "VND", "value": "VND"}, {"label": "USD", "value": "USD"}],
}


def test_a_confirm_offers_exactly_one_destructive_option():
    assert _offers(_CONFIRM, Expect(destructive=True), {})
    assert not _offers(_CONFIRM, Expect(), {})
    assert not _offers(_CURRENCY, Expect(destructive=True), {})
    assert not _offers(None, Expect(destructive=True), {})


def test_an_item_pick_leaves_the_destructive_marks_unchecked():
    # The ASK rule lets the model mark the items of a delete pick destructive: None reads no mark either way.
    marked = {**_ITEMS, "options": [{**o, "destructive": True} for o in _ITEMS["options"]]}
    assert _offers(marked, Expect(destructive=None, multi=True, ids_of=("Trứng",)), _IDS)
    assert _offers(_ITEMS, Expect(destructive=None, multi=True, ids_of=("Trứng",)), _IDS)
    assert not _offers(marked, Expect(multi=True, ids_of=("Trứng",)), _IDS)


def test_an_ask_must_offer_the_seeded_ids_values_and_multi_flag_expected():
    assert _offers(_ITEMS, Expect(multi=True, ids_of=("Trứng", "Đường")), _IDS)
    assert not _offers(_ITEMS, Expect(multi=False), _IDS)
    assert not _offers(_ITEMS, Expect(ids_of=("Muối",)), _IDS)
    assert _offers(_CURRENCY, Expect(values=("VND", "USD")), {})
    assert not _offers(_CURRENCY, Expect(values=("EUR",)), {})


def test_the_destructive_and_keep_pickers_tap_one_option_each():
    assert _answer(_CONFIRM, Reply(Expect(destructive=True), pick="destructive"), {}) == ("Xoa", ["tok"])
    assert _answer(_CONFIRM, Reply(Expect(destructive=True), pick="keep"), {}) == ("Thoi", ["keep"])


def test_a_keep_pick_among_several_safe_options_fails_the_run():
    ask = {**_CONFIRM, "options": [*_CONFIRM["options"], {"label": "Sua", "value": "edit"}]}
    assert _answer(ask, Reply(Expect(destructive=True), pick="keep"), {}) is None


def test_a_names_pick_taps_every_named_option_in_the_asks_order():
    reply = Reply(Expect(multi=True), names=("Đường", "Trứng"))
    assert _answer(_ITEMS, reply, _IDS) == ("Trứng, Đường", ["i2", "i3"])
    assert _answer(_ITEMS, Reply(Expect(multi=True), names=("Đường", "Muối")), _IDS) is None


def test_a_value_pick_taps_that_value_and_a_typed_reply_sends_no_values():
    assert _answer(_CURRENCY, Reply(Expect(values=("USD",)), value="USD"), {}) == ("USD", ["USD"])
    assert _answer(_CURRENCY, Reply(Expect(), value="EUR"), {}) is None
    assert _answer(_CONFIRM, Reply(Expect(destructive=True), typed="u xoa di"), {}) == ("u xoa di", None)
